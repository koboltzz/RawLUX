// SPDX-FileCopyrightText: 2026 RawLens contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.matthew.rawlens

import android.content.Context
import android.hardware.camera2.TotalCaptureResult
import android.os.SystemClock

/**
 * Save settings a ZSL merge job reads, frozen at shutter time like every
 * other save (W4): the job runs later on the writer thread.
 */
internal data class ZslMergeSaveSettings(
    val dngBackend: DngWriterBackend,
    val dngOverrides: DngMetadataOverrides,
    val dngCompression: DngCompression,
    val developedFormat: DevelopedFormat,
    val jxl: JxlOutputSettings,
    val exposureMode: CaptureExposureMode,
    val focusView: Pair<Float, Float>?,
    val boundPhysicalId: String?,
    val luxJpeg: LuxJpeg = LuxJpeg(),
    val requestedBurst: Int? = null,
    val autoFrom: LkrHdrMode? = null,
    val meterNote: String? = null,
)

/**
 * ZSL merge save jobs (HDR+ and MFSR), run on the writer thread with
 * settings frozen at shutter time. Extracted verbatim from
 * RawCameraController (ZSL merge jobs, docs/refactor/controller-remaining-plan.md);
 * the controller keeps ring selection, queue admission and completion.
 */
internal class HdrPlusZslSaveJob(private val context: Context, private val host: Host) {
    interface Host : RawFrameSaveJob.Host {
        /** Shared HDR+ Vulkan merge (lazily created, synchronized). */
        fun hdrPlusProcessor(): HdrPlusMerge
        /** Releases RAW reader slots as soon as merging finishes, before development/save. */
        fun releaseInputs()
        /** Gyro tracker running: per-frame gyro is reported only then. */
        fun gyroRunning(): Boolean
        fun reportSelection(used: Int, total: Int) {}
        /**
         * Frees the shared developer's idle GPU session (AMaZE EGL context,
         * retained scratch textures, merged-develop context) before a merge
         * measures its memory headroom. Writer thread only; the developer is
         * recreated lazily for the save tail.
         */
        fun releaseDevelopCaches() {}
    }

    private data class HdrPlusFrameInput(
        val frame: BufferedRawFrame,
        val metadata: RawFrameMetadata,
        val result: TotalCaptureResult,
        val layout: RawPlaneLayout,
        val normalization: RawNormalization,
        val crop: RawCrop
    )

    /**
     * HDR+ ZSL burst merge on Vulkan (upstream merge_hdrplus 1:1 port):
     * coarse-to-fine tile alignment per alternate, then the robust
     * spatial or frequency merge toward the middle reference. One merged
     * CFA DNG out (plus JPEG when the capture format includes it).
     * Mirrors the HDR save tail.
     */
    fun run(
        selected: List<BufferedRawFrame>,
        settings: HdrPlusSettings,
        c: android.hardware.camera2.CameraCharacteristics,
        orientation: Int,
        cameraId: String,
        outputFormat: CaptureFormat,
        outputSettings: JpegOutputSettings,
        denoise: DenoiseSettings,
        captureTimeMillis: Long,
        captureGps: GpsLocation?,
        saveSettings: ZslMergeSaveSettings
    ) {
        val developedFormat = saveSettings.developedFormat
        val jxlSettings = saveSettings.jxl
        if (settings.keepSourceBurst) {
            val saver = DngSaver(context)
            val backend = saveSettings.dngBackend
            val overrides = saveSettings.dngOverrides
            // Source DNGs need the live Images: the controller never stages these bursts.
            check(selected.none { it.staged != null }) { "keepSourceBurst needs camera Images" }
            selected.forEachIndexed { index, frame ->
                val metadata = RawFrameMetadataFactory.capture(
                    cameraId, frame.image, c, frame.result, orientation,
                    levelOverrides = saveSettings.dngOverrides, boundPhysicalId = saveSettings.boundPhysicalId
                )
                val buffer = frame.image.planes.single().buffer
                val position = buffer.position()
                val limit = buffer.limit()
                try {
                    val sensorResult = physicalCaptureResult(frame.result, saveSettings.boundPhysicalId) ?: frame.result
                    saver.save(
                        frame.image, c, sensorResult, orientation, overrides, metadata, backend,
                        fileNameSuffix = "F%02d".format(index),
                        captureId = captureTimeMillis,
                        gps = captureGps,
                        dngCompression = saveSettings.dngCompression
                    )
                } finally {
                    buffer.limit(limit)
                    buffer.position(position)
                }
            }
        }
        val inputs = selected.map { frame ->
            val metadata = RawFrameMetadataFactory.capture(
                cameraId, frame.view(), c, frame.result, orientation,
                levelOverrides = saveSettings.dngOverrides, boundPhysicalId = saveSettings.boundPhysicalId
            )
            val geometry = metadata.bufferGeometry as? RawBufferGeometry.Supported
                ?: throw UnsupportedOperationException("HDR+ RAW geometry is not supported")
            val normalization = metadata.normalizationOrNull()
                ?: throw UnsupportedOperationException("HDR+ normalization metadata is missing")
            metadata.rawDevelopmentUnsupportedReason?.let { error(it) }
            val plane = frame.view()
            val packed = PackedRawFormat.ofInt(plane.format) != null
            HdrPlusFrameInput(
                frame = frame, metadata = metadata, result = frame.result,
                layout = RawPlaneLayout(metadata.imageWidth, metadata.imageHeight,
                    if (packed) plane.width * Short.SIZE_BYTES else plane.rowStride,
                    if (packed) Short.SIZE_BYTES else plane.pixelStride,
                    geometry.sensorOriginX, geometry.sensorOriginY),
                normalization = normalization, crop = geometry.processingCrop
            )
        }
        val referenceIndex = inputs.size / 2
        host.releaseDevelopCaches()
        host.reportSaveState("HDR+ MERGING")
        val tMerge0 = SystemClock.elapsedRealtime()
        val mergedRaw = try {
            host.hdrPlusProcessor().merge(
                inputs.map {
                    HdrPlusMerge.FrameInput(
                        it.frame.image.takeIf { _ -> it.frame.staged == null }, it.layout, it.crop, it.normalization,
                        timestampNanos = it.frame.timestampNanos,
                        gyroRadiansPerSecond = it.frame.motionRadiansPerSecond,
                        sensitivityIso = it.metadata.sensitivityIso ?: 0,
                        pixels = it.frame.staged?.buffer?.duplicate()?.also { b -> b.rewind() }
                    )
                },
                referenceIndex, settings,
                noiseSource = RawNoiseModel.Source.of(inputs[referenceIndex].metadata)
            )
        } finally {
            host.releaseInputs()
        } ?: run {
            Log.e(LOG_TAG, "HDR+ merge returned null")
            host.reportSaveState("HDR+ ERROR")
            return
        }
        val mergeMs = SystemClock.elapsedRealtime() - tMerge0
        // The decision was computed inside our own synchronized merge call;
        // fall back to keep-all only if the volatile was never published.
        val decision = host.hdrPlusProcessor().lastDecision
            ?.takeIf {
                it.keepIndices.size >= HdrPlusSettings.MIN_MERGE_FRAMES &&
                    it.keepIndices.all { index -> index in inputs.indices } &&
                    it.refIndex in it.keepIndices.indices
            }
            ?: HdrPlusAutoDecision(
                strength = settings.strength, highQuality = settings.highQuality,
                keepIndices = inputs.indices.toList(),
                refIndex = referenceIndex.coerceIn(inputs.indices),
                droppedIndices = emptyList(), strengthAuto = false, pathAuto = false
            )
        val keptInputs = decision.keepIndices.map { inputs[it] }
        Log.i(LOG_TAG, "HDR+ timing merge=${mergeMs}ms " +
            "frames=${keptInputs.size}/${inputs.size} ${mergedRaw.width}x${mergedRaw.height}")
        val refInput = keptInputs[decision.refIndex]
        val refMetadata = refInput.metadata.copy(
            compositeSourceCount = inputs.size,
            compositeUsedCount = keptInputs.size
        )
        val refResult = refInput.result
        val merged = requireNotNull(RawPreDemosaicPipeline.process(
            mergedRaw, refMetadata, PreDemosaicSettings()).cfa)
        val developer = host.developer()
        var referenceDng: String? = null
        val timings = host.hdrPlusProcessor().lastTimings
        val motion = host.hdrPlusProcessor().lastMotion
        // Same snapshot discipline as lastTimings: merge is synchronized
        // and this read follows our own merge call on the saver thread.
        val gyroReported = host.gyroRunning()
        // Per-frame strengths reach provenance only when they actually
        // vary (uniform reads as the burst strength line) — and never
        // when strength maps drove the merge (the maps supersede them).
        val frameStrengths = if (decision.strengthMaps != null) null
        else decision.frameStrengths?.takeIf { it.toSet().size > 1 }
        val provenance = HdrPlusProvenance(
            mergedFrames = keptInputs.size, selectedFrames = inputs.size,
            rejectedFrames = decision.droppedIndices.size,
            highQuality = decision.highQuality,
            strength = decision.strength,
            tileSize = HdrPlusSettings.TILE_SIZE,
            searchDistance = HdrPlusSettings.SEARCH_DISTANCE,
            referenceIndex = decision.refIndex,
            referenceTimestampNs = refMetadata.timestampNanos,
            referenceFrameNumber = refMetadata.frameNumber,
            sourceWidth = refMetadata.imageWidth, sourceHeight = refMetadata.imageHeight,
            sourceCameraId = refMetadata.cameraId,
            mergeMs = mergeMs,
            packMs = timings.packMs, gpuMs = timings.gpuMs, unpackMs = timings.unpackMs,
            mapsActive = decision.strengthMaps != null,
            frames = keptInputs.mapIndexed { keptPos, input ->
                // Delta vs the immediate capture-order predecessor
                // (which may itself have been dropped).
                val origIndex = decision.keepIndices[keptPos]
                val delta = motion?.pairDeltas?.getOrNull(origIndex - 1)
                    ?.takeIf { it.isFinite() }?.toFloat()
                HdrPlusFrameInfo(
                    input.metadata.exposureTimeNanos, input.metadata.sensitivityIso,
                    deltaVsPrev = delta,
                    gyroRadiansPerSecond =
                        input.frame.motionRadiansPerSecond.takeIf { gyroReported },
                    mergeStrength = frameStrengths?.getOrNull(keptPos)
                )
            }
        )
        // B&W photosite mode: one Vulkan pass on the merged CFA feeds both the
        // monochrome DNG and the develop. Any failure keeps the colour path.
        val mono = if (outputSettings.mono.enabled && !refMetadata.quadBayer) runCatching {
            developer.monoFromCfa(merged, refMetadata, outputSettings,
                wantMono = outputFormat.includesDng, wantPacked = outputFormat.includesJpeg, merged = true)
        }.onFailure { Log.w(LOG_TAG, "HDR+ B&W failed; saving colour", it) }.getOrNull() else null
        try {
        if (outputFormat.includesDng) {
            if (mono != null) {
                referenceDng = MonoDngWriter.save(context, mono, refMetadata, captureTimeMillis, captureGps,
                    CaptureFileNames.TYPE_HDRPLUS, HdrPlusDngWriter.provenanceBlock(provenance), saveSettings.requestedBurst ?: inputs.size)
            }
            if (mono == null || outputSettings.mono.keepColorDng) {
                val colorDng = DngSaver(context).saveMerged(
                    merged, refMetadata, captureTimeMillis, gps = captureGps,
                    displayName = CaptureFileNames.hdrPlusDng(captureTimeMillis, saveSettings.requestedBurst ?: inputs.size),
                    sixteenBit = true, hdrPlusProvenance = provenance,
                    dngCompression = saveSettings.dngCompression
                )
                if (referenceDng == null) referenceDng = colorDng
            }
        }
        if (outputFormat.includesJpeg) {
            // The HDR+ average lives in the single-frame normalized domain, so the
            // merged develop meters through the LDR adaptive path on the merged CFA
            // itself (same highlight guards as single-frame). The DNG above stays
            // linear and dark; only this developed still lifts.
            if (developedFormat == DevelopedFormat.JXL) {
                val developed = developMergedOrMonoJxl(mono, merged, refMetadata,
                    RawDevelopmentSettings(
                        denoise = denoise,
                        exposureEv = 0.0,
                        adaptiveExposureStrength = adaptivePreviewStrength(
                            saveSettings.exposureMode, outputSettings
                        ),
                        adaptiveExposureTuning = AdaptiveExposureTuning.fromOutputSettings(
                            outputSettings, saveSettings.focusView
                        )
                    ), look = outputSettings, jxl = jxlSettings)
                host.publishDevelopedJxlScope(developed)
                JxlSaver(context).save(developed, refMetadata, refResult,
                    captureTimeMillis = captureTimeMillis,
                    typeSuffix = CaptureFileNames.TYPE_HDRPLUS, burstFrames = saveSettings.requestedBurst ?: inputs.size, gps = captureGps)
                host.reportSaveState(if (referenceDng != null) "HDR+ MERGED+DNG • JXL" else "HDR+ MERGED • JXL")
            } else {
                val developed = developMergedOrMonoJpeg(mono, merged, refMetadata,
                    RawDevelopmentSettings(
                        denoise = denoise,
                        exposureEv = 0.0,
                        adaptiveExposureStrength = adaptivePreviewStrength(
                            saveSettings.exposureMode, outputSettings
                        ),
                        adaptiveExposureTuning = AdaptiveExposureTuning.fromOutputSettings(
                            outputSettings, saveSettings.focusView
                        )
                    ), outputSettings)
                try {
                    JpegSaver(context).save(developed, refMetadata,
                        refResult, captureTimeMillis = captureTimeMillis,
                        typeSuffix = CaptureFileNames.TYPE_HDRPLUS, burstFrames = saveSettings.requestedBurst ?: inputs.size, gps = captureGps,
                        description = HdrPlusDngWriter.provenanceBlock(provenance),
                        monochromeMode = mono?.mode)
                    host.publishDevelopedScope(developed.bitmap)
                    host.reportSaveState(if (referenceDng != null) "HDR+ MERGED+DNG" else "HDR+ MERGED")
                } finally {
                    recycleUltraHdrGainmapContents(developed)
                    developed.bitmap.recycle()
                }
            }
        } else {
            host.reportSaveState("HDR+ DNG SAVED")
        }
        } finally {
            mono?.close()
        }
    }

    private fun developMergedOrMonoJxl(
        mono: MonoFrame?, cfa: UnpackedRawCfa, metadata: RawFrameMetadata, settings: RawDevelopmentSettings,
        look: JpegOutputSettings, jxl: JxlOutputSettings,
    ): DevelopedJxl = if (mono != null) host.developer().developMonoJxl(mono, metadata, settings, look, jxl, merged = true)
        else host.developer().developMergedJxl(cfa, metadata, settings, look = look, jxl = jxl)

    private fun developMergedOrMonoJpeg(
        mono: MonoFrame?, cfa: UnpackedRawCfa, metadata: RawFrameMetadata, settings: RawDevelopmentSettings,
        outputSettings: JpegOutputSettings,
    ): DevelopedJpeg = if (mono != null) host.developer().developMonoJpeg(mono, metadata, settings, outputSettings, merged = true)
        else host.developer().developMergedJpeg(cfa, metadata, settings, outputSettings)

    private companion object {
        const val LOG_TAG = "RawLensCamera"
    }
}

internal class MfsrZslSaveJob(private val context: Context, private val host: HdrPlusZslSaveJob.Host) {
    /**
     * ZSL sharp merge job: unpack + sharpest-first order, native-resolve
     * SR merge (scale 1, RGB out), linear DNG via [LinearRgbDngSaver]
     * plus developed JPEG (Amaze bypassed through the sharp RGB tail;
     * same rcd_final color contract and AGX/encode as the CFA path).
     */
    fun run(
        selected: List<MergeFrame>,
        settings: MfsrSettings,
        c: android.hardware.camera2.CameraCharacteristics?,
        orientation: Int,
        cameraId: String,
        outputFormat: CaptureFormat,
        outputSettings: JpegOutputSettings,
        denoise: DenoiseSettings,
        captureTimeMillis: Long,
        captureGps: GpsLocation?,
        saveSettings: ZslMergeSaveSettings,
        /** LK-R HDR: the last [hdrTail] frames of [selected] are the short / long bracket frames. */
        hdrTail: Int = 0,
        recipe: LuxRecipe? = null,
        storage: String = "Camera buffers",
        times: LuxStages?
    ): Boolean {
        val developedFormat = saveSettings.developedFormat
        val jxlSettings = saveSettings.jxl
        if (settings.keepSourceBurst) {
            val saver = DngSaver(context)
            val backend = saveSettings.dngBackend
            val overrides = saveSettings.dngOverrides
            // Source DNGs need the live Images: the controller never stages these bursts.
            check(selected.none { it.staged != null }) { "keepSourceBurst needs camera Images" }
            val characteristics = requireNotNull(c)
            selected.forEachIndexed { index, source ->
                val frame = source as BufferedRawFrame
                val metadata = RawFrameMetadataFactory.capture(
                    cameraId, frame.image, characteristics, frame.result, orientation,
                    levelOverrides = saveSettings.dngOverrides, boundPhysicalId = saveSettings.boundPhysicalId
                )
                val buffer = frame.image.planes.single().buffer
                val position = buffer.position()
                val limit = buffer.limit()
                try {
                    val sensorResult = physicalCaptureResult(frame.result, saveSettings.boundPhysicalId) ?: frame.result
                    saver.save(
                        frame.image, characteristics, sensorResult, orientation, overrides, metadata, backend,
                        fileNameSuffix = "F%02d".format(index),
                        captureId = captureTimeMillis,
                        gps = captureGps,
                        dngCompression = saveSettings.dngCompression
                    )
                } finally {
                    buffer.limit(limit)
                    buffer.position(position)
                }
            }
        }
        host.reportSaveState("${settings.label} MERGING")
        val diagnostics = times != null
        val tMerge0 = if (diagnostics) SystemClock.elapsedRealtime() else 0L
        val colorReference = if (settings.engine == MfsrEngine.LKR && outputFormat.includesJpeg &&
            developedFormat == DevelopedFormat.JPEG && !LuxPublish.published(context,"photo"))
            LuxColorReference(saveSettings.luxJpeg, diagnostics) else null
        val motion = if (colorReference != null && saveSettings.luxJpeg.motion) LuxMotion(times) else null
        // Metadata only. Includes rejected inputs and works for both live and
        // restored queue jobs without changing the saved recipe or merge.
        val timing = if (diagnostics) LuxInputTiming.capture(selected.map { frame ->
            val duration = when (frame) {
                is BufferedRawFrame -> frame.exposureNanos.takeUnless { frame.metadataApproximate }
                is LuxStoredFrame -> frame.info.meta.exposureTimeNanos?.takeUnless { frame.info.approximate }
                else -> null
            }
            LuxInputTiming.Sample(frame.timestampNanos, duration)
        }) else null
        val captureEnergies = if (diagnostics) HashMap<Long, Float?>() else null
        val metadataOf = { frame: MergeFrame ->
            (if (frame is LuxStoredFrame) frame.info.meta else RawFrameMetadataFactory.capture(
                cameraId, frame.view(), requireNotNull(c), requireNotNull(frame.result), orientation,
                levelOverrides = saveSettings.dngOverrides, boundPhysicalId = saveSettings.boundPhysicalId
            )).also { metadata ->
                captureEnergies?.set(frame.timestampNanos, X9uBurst.energy(metadata.exposureTimeNanos, metadata.sensitivityIso))
            }
        }
        val hdr = hdrTail > 0 && settings.engine == MfsrEngine.LKR && selected.size - hdrTail >= 1
        // HDR: reference + blur rejection over the 0 EV frames only (a short frame is never the
        // reference); the bracket frames follow in merge order. Images stay open for the merge.
        val initialOrder = if (hdr) {
            val zero = selected.dropLast(hdrTail)
            val head = if (zero.size >= MfsrSettings.MIN_MERGE_FRAMES)
                MfsrMerge.prepare(zero, settings.lkrMiddleReference, nativeSharpness = true, times = times, gyro = saveSettings.luxJpeg.gyro, metadataOf = metadataOf)
            else MfsrMerge.describe(zero, metadataOf)
            // Never mix a differently exposed tail as if it were a base frame when
            // Camera2 omits exposure metadata. Preserve the ordinary base-only merge.
            fun measured(f: MfsrMerge.MfsrFrame) =
                X9uBurst.energy(f.metadata.exposureTimeNanos, f.metadata.sensitivityIso) != null
            head?.let {
                if (it.isEmpty() || !it.all(::measured)) it
                else it + MfsrMerge.describe(selected.takeLast(hdrTail), metadataOf).filter(::measured)
            }
        } else MfsrMerge.prepare(selected, settings.engine == MfsrEngine.LKR && settings.lkrMiddleReference,
            nativeSharpness = settings.engine == MfsrEngine.LKR, times = times, gyro = saveSettings.luxJpeg.gyro, metadataOf = metadataOf)
        val ordered = if (settings.engine == MfsrEngine.LKR && initialOrder != null)
            LucidSelection.prune(initialOrder) else initialOrder
        times?.selectMs = SystemClock.elapsedRealtime() - tMerge0
        if (times != null) Log.i(LOG_TAG,
            "LK-R selection=${times.selectMs}ms frames=${selected.size}")
        if (ordered.isNullOrEmpty()) {
            Log.e(LOG_TAG, "${settings.label} prepare produced no usable frames")
            host.reportSaveState("${settings.label} ERROR")
            host.releaseInputs()
            return false
        }
        times?.inputStart = SystemClock.elapsedRealtime()
        host.releaseDevelopCaches()
        val merged = try {
            RawLuxProgress.stage(5)
            // Same shutter / ZSL / save tail for both engines; only the merge differs.
            if (settings.engine == MfsrEngine.LKR)
                MergeGpuQuiet.during { LkrMerge.mergeLive(context, ordered,
                    LkrMerge.Settings(network = settings.lkrNetwork, npuDenoise = settings.lkrNpuDenoise, noPrior = settings.lkrNoPrior, highlightRecovery = settings.lkrHighlightRecovery, denoiseStrength = settings.lkrDenoiseStrength, dctPrior = settings.lkrDctPrior, tuning = if (recipe != null) recipe.tuning else LkrTuning.overrides(context),
                        localNoise = recipe?.localNoise ?: LkrTuning.prefs(context).getBoolean(LuxDiskQueue.LOCAL, false),
                        shortDenoise = recipe?.shortDenoise, colorReference = colorReference, times = times, motion = motion,
                        zoom = settings.lkrZoom, fullRes = settings.lkrFullRes, hdrBracket = hdr),
                    releaseInputs = host::releaseInputs) }
            else MergeGpuQuiet.during { MfsrMerge.merge(context, ordered, settings) }
        } finally {
            host.releaseInputs()
        } ?: run {
            RawLuxProgress.checkpoint()
            Log.e(LOG_TAG, "${settings.label} merge returned null")
            host.reportSaveState("${settings.label} ERROR")
            return false
        }
        try {
            RawLuxProgress.stage(79)
            val mergeMs = if (diagnostics) SystemClock.elapsedRealtime() - tMerge0 else 0L
            if (settings.engine == MfsrEngine.LKR) {
                host.reportSelection(merged.keptCount, selected.size)
            }
            if (times != null) LuxLensMeasurements.publish(LkrTuning.prefs(context), times) {
                val energies = ordered.take(merged.keptCount).map { f ->
                    X9uBurst.energy(f.metadata.exposureTimeNanos, f.metadata.sensitivityIso)
                }
                val captured = selected.sortedBy { it.timestampNanos }.map { captureEnergies?.get(it.timestampNanos) }
                val report = X9uBurst.receipt(cameraId, selected.size, energies, merged.hdrBracket, captured) +
                    (timing?.let { "\n" + it.summary() } ?: "") +
                    "\nQueue storage · " + storage + "\n" + times.summary() +
                    (saveSettings.meterNote?.let { "\nAuto Highlight · $it" } ?: "") +
                    "\n" + LuxInputTiming.from(ordered.take(merged.keptCount).map { it.metadata }) +
                    "\nBurst setting: ${saveSettings.requestedBurst ?: selected.size} · " +
                    (saveSettings.autoFrom?.let { "Auto Highlight (saved ${it.label})" } ?: settings.lkrHdr.label) +
                    "\nCapture dial: ${saveSettings.exposureMode.dialMark} · ${merged.width} × ${merged.height}" +
                    (merged.highlightReport?.let { "\n$it" } ?: "") +
                    (merged.filterStatus?.let { "\n$it" } ?: "") +
                    "\nExcluded before merge: " + (selected.size - ordered.size)
                Log.i(LOG_TAG, "LK-R Lucid $report")
                context.getSharedPreferences(X9uBurst.RECEIPT_STORE, Context.MODE_PRIVATE)
                    .edit().putString("last", report)
                    .putString("summary", listOfNotNull(
                        timing?.summary(),
                        merged.filterStatus?.substringAfterLast('\n')?.let { "Dial ${saveSettings.exposureMode.dialMark} · $it" }
                    ).joinToString("\n").ifEmpty { null }).apply()
            }
            if (diagnostics) Log.i(LOG_TAG, "${settings.label} timing merge=${mergeMs}ms frames=${merged.keptCount}/${selected.size} " +
                "${merged.width}x${merged.height}")
            val provenance = sharpMergeProvenance(merged, settings, selected.size,
                ordered.take(merged.keptCount).map { it.metadata },
                if (settings.engine == MfsrEngine.LKR && saveSettings.luxJpeg.gyro)
                    "auto (image sharpness, gyro assistance when supported)"
                else if (settings.engine == MfsrEngine.LKR && settings.lkrMiddleReference)
                    "auto (sharpest of the middle three, blur rejection)"
                else "auto (sharpness and blur rejection)", dialMark = saveSettings.exposureMode.dialMark,
                requested = saveSettings.requestedBurst ?: selected.size, autoFrom = saveSettings.autoFrom,
                diagnostics = diagnostics || settings.engine != MfsrEngine.LKR)
            // One row per completed burst, including dual-format saves.
            fun recordPhoto(format: String, developStart: Long = 0L, developMs: Long = -1L, curve: String = "NA") {
                if (times != null) runCatching {
                    LuxLensMeasurements.publish(LkrTuning.prefs(context), times) {
                        val status = context.getSharedPreferences(X9uBurst.RECEIPT_STORE, Context.MODE_PRIVATE)
                        val published = SystemClock.elapsedRealtime()
                        val processingMs = published - tMerge0
                        status.edit().putString("last",status.getString("last","").orEmpty() +
                            "\nMerge start to saved $format · $processingMs ms").apply()
                        LuxLensMeasurements.record(status,LkrTuning.prefs(context)) {
                            val m = merged.refMetadata
                            val jpegMs = if (format.startsWith("JPEG")) published - developStart - developMs else -1L
                            if (format.startsWith("JXL")) times.jxlSaveMs = published - developStart - developMs
                            if (times.stageStartNs != 0L) times.afterBurstMs = (System.nanoTime() - times.stageStartNs) / 1_000_000L
                            "ID=$cameraId f_mm=${m.focalLengthMm} f_number=${m.aperture} " +
                                "ISO=${m.sensitivityIso} ns=${m.exposureTimeNanos} noise=${m.noiseProfile?.toDoubleArray()?.joinToString(",")} " +
                                "size=${merged.width}x${merged.height} used=${merged.keptCount}/${selected.size} " +
                                "dial=${saveSettings.exposureMode.dialMark} auto=${saveSettings.autoFrom != null} " +
                                "hdr=${merged.hdrBracket} curve=$curve format=$format " +
                                "shot=${CaptureFileNames.stem(captureTimeMillis)} build=${BuildConfig.VERSION_NAME} " +
                                "requested=${saveSettings.requestedBurst ?: selected.size} " +
                                (timing?.let { it.measurement() + " " } ?: "") +
                                "mergeMs=$mergeMs developMs=$developMs jpegSaveMs=$jpegMs processingMs=$processingMs " +
                                (colorReference?.let { it.measurement() + " " } ?: "") +
                                times.measurement() + " " +
                                "queue=${storage.substringBefore(' ')} saver=${RawLuxProgress.saverOr { false }} " +
                                "workers=${times.rawWorkers} local=${times.localApplied} " +
                                (saveSettings.meterNote ?: "")
                        }
                    }
                }
            }
            var referenceDng: String? = null
            if (outputFormat.includesDng) {
                RawLuxProgress.seal()
                val dngStart = if (times != null) SystemClock.elapsedRealtime() else 0L
                referenceDng = if (LuxPublish.published(context,"dng")) "published"
                    else saveMfsrDng(merged, captureTimeMillis, captureGps, provenance)
                times?.dngSaveMs = SystemClock.elapsedRealtime() - dngStart
                if (!outputFormat.includesJpeg && times != null) recordPhoto("DNG")
                host.reportSaveState("${settings.label} DNG SAVED")
            }
            if (outputFormat.includesJpeg && !LuxPublish.published(context,"photo")) {
                // Meter merged camera-linear RGB; DNG above retains the merge values.
                val development = RawDevelopmentSettings(
                    denoise = denoise,
                    adaptiveExposureStrength = adaptivePreviewStrength(saveSettings.exposureMode, outputSettings),
                    adaptiveExposureTuning = AdaptiveExposureTuning.fromOutputSettings(
                        outputSettings, saveSettings.focusView
                    )
                )
                RawLuxProgress.stage(82)
                val developer = host.developer()
                if (developedFormat == DevelopedFormat.JXL) {
                    val jxlStart = if (times != null) SystemClock.elapsedRealtime() else 0L
                    val developed = developer.developMfsrJxl(merged.rgb, merged.width, merged.height,
                        merged.refMetadata, development,
                        look = outputSettings, jxl = jxlSettings, hdrWhite = if (merged.hdrBracket) merged.hdrWhite else 1f)
                    val jxlDevelopMs = if (times != null) SystemClock.elapsedRealtime() - jxlStart else -1L
                    host.publishDevelopedJxlScope(developed)
                    RawLuxProgress.stage(94)
                    JxlSaver(context).save(developed, merged.refMetadata, merged.refResult,
                        captureTimeMillis = captureTimeMillis,
                        typeSuffix = settings.mergeFileSuffix(), burstFrames = provenance.requestedBurst, gps = captureGps)
                    if (times != null) recordPhoto(if (referenceDng != null) "JXL+DNG" else "JXL", jxlStart, jxlDevelopMs)
                    host.reportSaveState(if (referenceDng != null) "${settings.label} MERGED+DNG • JXL" else "${settings.label} MERGED • JXL")
                } else {
                    val developStart = if (diagnostics) SystemClock.elapsedRealtime() else 0L
                    // Any requested DNG was written above. Correct the JPEG input before both SDR and gain map.
                    colorReference?.protect(merged.rgb, merged.width, merged.height)
                    if (motion != null) {
                        RawLuxProgress.checkpoint()
                        motion.applyTo(merged.rgb, merged.width, merged.height)
                        RawLuxProgress.checkpoint()
                    }
                    val developed = developer.developMfsrJpeg(merged.rgb, merged.width, merged.height,
                        merged.refMetadata, development, outputSettings, hdrWhite = if (merged.hdrBracket) merged.hdrWhite else 1f)
                    try {
                        // DNG is complete. Both JPEG layers own independent bitmaps.
                        // Free float RGB before the JPEG thread budget is sampled.
                        // The idempotent outer finally covers all failure paths.
                        val developMs = if (diagnostics) SystemClock.elapsedRealtime() - developStart else 0L
                        if (settings.engine == MfsrEngine.LKR) {
                            times?.releasedMiB = merged.rgb.capacity().toLong() / X9uPolicy.MIB
                            merged.release()
                        }
                        RawLuxProgress.stage(90)
                        JpegSaver(context, times).save(developed, merged.refMetadata,
                            merged.refResult, captureTimeMillis = captureTimeMillis,
                            typeSuffix = settings.mergeFileSuffix(), burstFrames = provenance.requestedBurst, gps = captureGps,
                            finishing = saveSettings.luxJpeg, recordLkr = settings.engine == MfsrEngine.LKR,
                            bracketed = merged.hdrBracket, colorReference = colorReference,
                            description = LinearRgbDngWriter.provenanceBlock(provenance) +
                                (if (diagnostics) "\n- JPEG development: $developMs ms" else ""))
                        if (times != null) recordPhoto(if (referenceDng != null) "JPEG+DNG" else "JPEG",
                            developStart, developMs, developed.settings.luxHighlightStrength.toString())
                        host.publishDevelopedScope(developed.bitmap)
                        host.reportSaveState(if (referenceDng != null) "${settings.label} MERGED+DNG" else "${settings.label} MERGED")
                    } finally {
                        recycleUltraHdrGainmapContents(developed)
                        developed.bitmap.recycle()
                    }
                }
            } else {
                host.reportSaveState("${settings.label} DNG SAVED")
            }
        } finally {
            // Native output (MfsrMerge): free once the DNG/JPEG tail is done.
            merged.release()
        }
        return true
    }


    private fun saveMfsrDng(
        merged: MfsrMerge.MfsrResult,
        captureTimeMillis: Long,
        captureGps: GpsLocation?,
        provenance: MergeProvenance
    ): String {
        merged.rgb.rewind()
        // C11: striped from the native merge buffer (no 150 MB heap copy)
        return LinearRgbDngSaver(context).saveLinearRgbStriped(
            merged.width, merged.height, merged.rgb.asFloatBuffer(),
            merged.refMetadata, provenance, captureId = captureTimeMillis, gps = captureGps,
            white = merged.hdrWhite, floatHdr = merged.hdrBracket
        )
    }

    private companion object {
        const val LOG_TAG = "RawLensCamera"
    }
}
