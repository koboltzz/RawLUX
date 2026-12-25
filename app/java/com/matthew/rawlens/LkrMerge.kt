// SPDX-FileCopyrightText: 2026 RawLens contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.matthew.rawlens

import android.content.Context
import android.os.SystemClock
import com.rawlens.srpipeline.SrpBridge
import java.nio.ByteOrder

/**
 * LK-Reloaded burst merge (third method next to MFSR and HDR+), offline
 * over decoded takes. Frames go to native as the runner's direct uint16
 * buffers (no Java-heap unpack); the result reuses [MfsrMerge.MfsrResult]
 * so the DNG / JPEG / JXL tail is shared with MFSR.
 *
 * Noise is estimated natively from the burst (never the Camera2/DNG
 * NoiseProfile). Reference = first frame of [frames].
 */
internal object LkrMerge {
    private const val LOG_TAG = "RawLensCamera"
    private val prewarmed = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Compiles LK-R's Vulkan pipelines into the persistent cache on a low-priority daemon thread,
     * once per process, so the first merge does not pay pipeline creation (4.8 s cold on Mali for
     * 3 workers, 27 ms warm). Background priority keeps it off the viewfinder's way.
     */
    fun prewarm(context: Context) {
        if (!prewarmed.compareAndSet(false, true)) return
        val dir = context.codeCacheDir.absolutePath
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try {
                configureUnet(context)
                val ms = LkrBridge.nativePrewarm(dir)
                Log.i(LOG_TAG, "LK-R prewarm: pipelines cached in $ms ms")
            } catch (failure: Throwable) {
                prewarmed.set(false)
                Log.w(LOG_TAG, "LK-R prewarm failed; the first merge builds its pipelines", failure)
            }
        }, "lkr-prewarm").apply { isDaemon = true; start() }
    }
    private val unetConfigured = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * LK-R's in-loop learned prior (2026-12-05, replaces the DCT pass at 2x and, with its own model, 1x): copies the UNet model assets
     * (GitHub: LiteRT on the NPU; everywhere else: Vulkan) to app files once and hands the paths to the
     * native merge. lkr_unet.bin (all builds) is unet_small: the Vulkan network (unet_conv.comp) when there is no
     * NPU model (F-Droid, no NPU); within 0.3 dB of the NPU model, phone crop2x 2.49 s vs NPU 2.45 s.
     */
    @Synchronized fun configureUnet(context: Context) {
        if (!unetConfigured.compareAndSet(false, true)) return
        fun copy(name: String): String? = try {
            val out = java.io.File(context.filesDir, name)
            context.assets.open("models/$name").use { input ->
                val bytes = input.readBytes()
                if (!out.isFile || out.length() != bytes.size.toLong() || !out.readBytes().contentEquals(bytes)) out.writeBytes(bytes)
            }
            out.absolutePath
        } catch (_: java.io.IOException) { null }
        // Learned rejection weights (2026-12-05; replaces LK-R's hand rules + rescue when the asset ships)
        copy("lkr_wnet.bin")?.let { LkrBridge.nativeSetWnet(it); Log.i(LOG_TAG, "LK-R learned rejection: $it") }
        // Snapdragon Hexagon runtime (GitHub build: QnnRuntime downloads it on Wi-Fi; absent class = F-Droid)
        try {
            val q = Class.forName("com.matthew.rawlens.QnnRuntime")
            val dir = q.getMethod("readyDir", Context::class.java).invoke(null, context) as String?
            if (dir != null) LkrBridge.nativeSetQnnDir(dir) else q.getMethod("ensureAsync", Context::class.java).invoke(null, context)
            Log.i(LOG_TAG, "LK-R Hexagon runtime: ${dir ?: "absent"}")
        } catch (_: ClassNotFoundException) {
        } catch (e: ReflectiveOperationException) { Log.w(LOG_TAG, "QnnRuntime: $e") }
        // 2x model lkr_unet.*, 1x model lkr_unet1.* (each scale stays DCT without its model)
        for ((scale, base) in listOf(2 to "lkr_unet", 1 to "lkr_unet1")) {
            val tflite = copy("$base.tflite")
            val bin = copy("$base.bin")
            if (tflite != null || bin != null) LkrBridge.nativeSetUnet(scale, tflite, bin)
            Log.i(LOG_TAG, "LK-R UNet prior ${scale}x: tflite=${tflite != null} bin=${bin != null}")
        }
    }

    /** Sensors deeper than this are staged as plain 16-bit: packing 14 bits saves only an eighth. */
    private const val MAX_PACKED_BITS = 12

    data class Settings(
        val scale: Int = 1,
        /** LR tile edge; 0 = native auto (416 at 1x, 320 at 2x: fastest on Mali-G615). */
        val tile: Int = 0,
        val overlap: Int = 32,
        /** Regularise with the Vulkan sliding-DCT x-step; false = no prior. */
        val dctPrior: Boolean = false,
        /** Learned post-fit network on the NPU (Settings -> Merge -> "Network"). */
        val network: Boolean = false,
        /** Sensor sub-rectangle `[x, y, w, h]`, or null for full frame. */
        val crop: IntArray? = null,
        /** LK-R Lab overrides (Settings -> Merge), NaN = code default; null = all defaults. */
        val tuning: FloatArray? = null,
        /** Zoom: 1.5x / 2x solve the centre crop at x2; output stays the sensor size. Overrides scale / crop. */
        val zoom: LkrZoom = LkrZoom.X1,
        /** Keep the x2 solve: 1x -> whole frame at x2; 1.5x / 2x -> crop at x2, no downsample. */
        val fullRes: Boolean = false,
        /** The frames are an LK-R HDR capture (0 EV reference first, then short / long frames). */
        val hdrBracket: Boolean = false,
        val localNoise: Boolean = false,
        val shortDenoise: Boolean? = null,
        val npuDenoise: Boolean = false,
        val noPrior: Boolean = false,
        /** Rebuild clipped highlights from the unclipped neighbours' local colour (Settings -> Merge). */
        val highlightRecovery: Boolean = true,
        val denoiseStrength: Float = 0.6f,
        val colorReference: LuxColorReference? = null,
        val times: LuxStages? = null,
        val motion: LuxMotion? = null
    )

    fun mergeDecoded(
        context: Context,
        frames: List<OfflineBurstFrame>,
        settings: Settings = Settings(),
        stats: FloatArray = FloatArray(LkrBridge.STATS_SIZE)
    ): MfsrMerge.MfsrResult? {
        if (frames.size < 2) return null
        val ref = frames[0]
        if (frames.any { it.width != ref.width || it.height != ref.height || it.rowStride != ref.rowStride }) {
            Log.w(LOG_TAG, "mixed frame geometries, aborting")
            return null
        }
        settings.colorReference?.prepare(ref.width,ref.height,frames.size) { i ->
            frames[i].metadata.let { it.exposureTimeNanos to it.sensitivityIso }
        }
        return mergeBuffers(context, frames.map { it.pixels.duplicate().also { b -> b.rewind() } },
            ref.width, ref.height, ref.rowStride, ref.normalization, ref.metadata, null, settings, stats)
    }

    /**
     * Live ZSL / burst merge over Camera2 RAW frames (reference first, as
     * [MfsrMerge.prepare] orders them). Reads each Image plane in place;
     * the caller releases the Images after this returns.
     *
     * With [releaseInputs] the frames are first copied into native memory, packed
     * losslessly at the sensor's bit depth when that is 12 bits or less (10-bit
     * sensor: 1.25 instead of 2 bytes per sample), and [releaseInputs] is called
     * before the merge starts: the camera gets its buffers back for the whole
     * merge instead of after it. The merge reads the same sample values, so the
     * result is bit-identical. If staging fails the Images are merged in place.
     */
    fun mergeLive(
        context: Context,
        ordered: List<MfsrMerge.MfsrFrame>,
        settings: Settings = Settings(),
        stats: FloatArray = FloatArray(LkrBridge.STATS_SIZE),
        releaseInputs: (() -> Unit)? = null
    ): MfsrMerge.MfsrResult? {
        if (ordered.size < 2) return null
        val ref = ordered[0]
        val w = ref.metadata.imageWidth
        val h = ref.metadata.imageHeight
        val planes = ordered.map { it.frame.view() }
        val stride = planes[0].rowStride
        val format = planes[0].format
        val packed = PackedRawFormat.ofInt(format)
        if (planes.any { it.width != w || it.height != h || it.format != format || it.buffer == null } ||
            packed == null && planes.any { it.rowStride != stride || it.pixelStride != 2 }) {
            Log.w(LOG_TAG, "live merge: mixed or unsupported RAW layouts, aborting")
            return null
        }
        // Only an HDR capture merges with exposures: a normal burst stays bit-identical even if AE drifted.
        settings.motion?.select(ordered, settings.hdrBracket)
        val exposures = if (settings.hdrBracket) hdrExposures(ordered.map { it.metadata }) else null
        settings.colorReference?.prepare(w,h,ordered.size) { i ->
            ordered[i].metadata.let { it.exposureTimeNanos to it.sensitivityIso }
        }
        if (packed != null) {
            val decoded = ArrayList<java.nio.ByteBuffer>(planes.size)
            try {
                planes.forEach {
                    RawLuxProgress.checkpoint()
                    decoded += it.unpackPackedForMerge(packed)
                }
                releaseInputs?.invoke()
                return mergeBuffers(context, decoded, w, h, w * 2, ref.norm, ref.metadata,
                    ref.frame.result, settings, stats, packedBits = 0, exposures = exposures)
            } finally {
                decoded.forEach(SrpBridge::nativeFreeDirect)
            }
        }
        val sources = planes.map { requireNotNull(it.buffer).duplicate().also { b -> b.rewind() } }
        // Already staged at the shutter (tight RAW16 native copies): merge them
        // directly; the caller frees them after this returns.
        if (stride == w * 2 && ordered.all { it.frame.staged != null }) {
            return mergeBuffers(context, sources, w, h, w * 2, ref.norm, ref.metadata,
                ref.frame.result, settings, stats, packedBits = 0, exposures = exposures)
        }
        if (releaseInputs != null) {
            val t0 = if (settings.times != null) SystemClock.elapsedRealtime() else 0L
            // The local stability pass needs uint16 reference planes, also on
            // devices that store 10 or 12 meaningful bits in RAW_SENSOR rows.
            val keepLinear = settings.localNoise && !settings.noPrior && settings.denoiseStrength > 0f
            val staged = stageFrames(sources, w, h, stride / 2, stageBits(ref.norm.whiteLevel,keepLinear))
            if (staged != null) {
                if (settings.times != null) Log.i(LOG_TAG, "lkr staged ${staged.buffers.size} frames at ${staged.bits} bits, " +
                    "${staged.buffers.sumOf { it.capacity().toLong() } / (1024 * 1024)} MB in " +
                    "${SystemClock.elapsedRealtime() - t0} ms; camera buffers released")
                releaseInputs()
                try {
                    return mergeBuffers(context, staged.buffers, w, h, w * 2, ref.norm, ref.metadata,
                        ref.frame.result, settings, stats, packedBits = if (staged.bits < 16) staged.bits else 0,
                        exposures = exposures)
                } finally {
                    staged.buffers.forEach(SrpBridge::nativeFreeDirect)
                }
            }
            Log.w(LOG_TAG, "lkr staging failed; merging the camera buffers in place")
        }
        return mergeBuffers(context, sources,
            w, h, stride, ref.norm, ref.metadata, ref.frame.result, settings, stats, exposures = exposures)
    }

    /**
     * Raw-domain exposure (ExposureTime x ISO) of each frame from its own capture result, for an HDR
     * bracket (reference first); null when every frame has the reference's exposure (a normal burst) or a
     * result lacks the values. "Same" = within one ISO step's rounding (the HAL reports what it applied).
     */
    internal fun hdrExposures(results: List<RawFrameMetadata>): FloatArray? {
        // RawFrameMetadataFactory chooses the bound physical sensor if available.
        val ex = FloatArray(results.size)
        for ((i, r) in results.withIndex()) {
            ex[i] = X9uBurst.energy(r.exposureTimeNanos, r.sensitivityIso) ?: return null
        }
        return if (isBracket(ex)) ex else null
    }

    /** True when some exposure differs from the reference's (frame 0) by more than the HAL's rounding. */
    internal fun isBracket(exposures: FloatArray): Boolean =
        exposures.size >= 2 && exposures.all { it > 0f } &&
            exposures.any { kotlin.math.abs(kotlin.math.ln(it / exposures[0])) > BRACKET_LOG_TOLERANCE }

    /** |ln ratio| above which two exposures count as different: 1/6 EV, far above HAL rounding, far below a bracket step. */
    private val BRACKET_LOG_TOLERANCE = kotlin.math.ln(2.0).toFloat() / 6f

    private class Staged(val buffers: List<java.nio.ByteBuffer>, val bits: Int)

    /**
     * Bits per sample for staging: what the white level needs, when that is at most
     * [MAX_PACKED_BITS] (above it packing saves little); otherwise plain 16.
     */
    internal fun stageBits(whiteLevel: Float, keepLinear: Boolean = false): Int {
        if (keepLinear) return 16
        val white = whiteLevel.toInt()
        if (white <= 0) return 16
        val bits = 32 - Integer.numberOfLeadingZeros(white)
        return if (bits <= MAX_PACKED_BITS) bits else 16
    }

    /** All frames at [bits]; if a sample does not fit (or memory is short) once more at 16; else null. */
    private fun stageFrames(sources: List<java.nio.ByteBuffer>, w: Int, h: Int, stridePx: Int, bits: Int): Staged? {
        for (attempt in if (bits < 16) listOf(bits, 16) else listOf(16)) {
            val out = ArrayList<java.nio.ByteBuffer>(sources.size)
            for (src in sources) {
                val staged = LkrBridge.nativeStage(src, w, h, stridePx, attempt) ?: break
                out.add(staged)
            }
            if (out.size == sources.size) return Staged(out, attempt)
            out.forEach(SrpBridge::nativeFreeDirect)
        }
        return null
    }

    // The JNI configuration is process-wide. Set strength and exposures together for this job.
    @Synchronized private fun mergeBuffers(
        context: Context,
        buffers: List<java.nio.ByteBuffer>,
        w: Int, h: Int, rowStrideBytes: Int,
        norm: RawNormalization,
        metadata: RawFrameMetadata,
        result: android.hardware.camera2.CaptureResult?,
        requested: Settings,
        stats: FloatArray,
        packedBits: Int = -1,
        exposures: FloatArray? = null
    ): MfsrMerge.MfsrResult? {
        val times = requested.times
        if (times != null && times.inputStart >= 0)
            times.inputAndLockMs = SystemClock.elapsedRealtime() - times.inputStart
        // Zoom: centre crop solved at x2; the native side area-resamples the
        // solve to the sensor size (1.5x), 2x already lands on it.
        val zoomed = requested.zoom == LkrZoom.X1_5 || requested.zoom == LkrZoom.X2
        val settings = when {
            zoomed -> requested.copy(scale = 2, crop = requested.zoom.crop(w, h))
            requested.zoom == LkrZoom.FULL_2X || requested.fullRes -> requested.copy(scale = 2, crop = null)
            else -> requested
        }
        val outW = if (zoomed && !requested.fullRes) w else 0
        val outH = if (zoomed && !requested.fullRes) h else 0
        val cfa = MfsrMerge.dngCodesFor(norm.sensorPattern)
        val neutral = metadata.neutralColorPoint?.toDoubleArray()
        val wb = if (neutral != null && neutral.size == 3 && neutral[0] > 0 && neutral[2] > 0)
            floatArrayOf((neutral[1] / neutral[0]).toFloat(), 1f, (neutral[1] / neutral[2]).toFloat())
        else floatArrayOf(1f, 1f, 1f)
        configureUnet(context)
        val prefs = LkrTuning.prefs(context)
        val saver = RawLuxProgress.saverOr { prefs.getBoolean(X9uPolicy.SAVER, false) }
        val power = context.getSystemService(android.os.PowerManager::class.java)
        fun thermalStatus() = runCatching { power?.currentThermalStatus }.getOrNull()
        RawLuxProgress.checkpoint()
        val waitStart = if (times != null) SystemClock.elapsedRealtime() else 0L
        LkrBridge.nativeAwaitShot()
        times?.waitBeforeMs = SystemClock.elapsedRealtime() - waitStart
        RawLuxProgress.checkpoint()
        val thermal = thermalStatus()
        val cores = Runtime.getRuntime().availableProcessors()
        val ram = MergeMemoryBudget.systemHeadroomBytes(context)
        val plan = X9uPolicy.plan(saver, thermal, cores, ram, settings.scale, buffers.size)
        val workers = plan.requested
        // Lucid restores the X9U.1 linear path. The color pass is done on the finished JPEG bitmap.
        val chroma = 0f
        LkrBridge.nativeSetWorkers(workers)
        val tuning = X9uBurst.tune(buffers.size, settings.scale, settings.denoiseStrength,
            !settings.noPrior && (settings.shortDenoise ?: prefs.getBoolean(X9uBurst.KEY_ADAPTIVE, true)))
        LkrBridge.nativeSetCacheDir(context.codeCacheDir.absolutePath)
        // Learned per-device noise model as prior for the burst's own fit (as HDR+);
        // the native side declines when it is untrained for this ISO.
        val noiseSource = RawNoiseModel.Source.of(metadata)
        LkrBridge.nativeSetNoiseModel(
            noiseSource?.let { RawNoiseModel.storePath(RawNoiseModel.noiseDir(context), it) },
            noiseSource?.iso?.toFloat() ?: 0f)
        // The old post-fit colour network ("AI colour-dot cleanup") is retired (2026-12-05): the in-loop UNet
        // removes colour dots itself; stacking both only cost time and colour.
        LkrBridge.nativeSetPrior(false)
        LkrBridge.nativeSetNpuDenoise(settings.npuDenoise, settings.noPrior)
        LkrBridge.nativeSetHighlightRecovery(settings.highlightRecovery)
        LkrBridge.nativeSetDenoiseStrength(tuning.mu)
        LkrBridge.nativeSetExposures(exposures)
        if (times != null && exposures != null) Log.i(LOG_TAG, "lkr HDR bracket exposures (ref first): ${exposures.joinToString { "%.4g".format(it) }}")
        val sample = if (times != null) RawLuxProgress.queue.singleShot() else null
        val t0 = SystemClock.elapsedRealtime()
        // packedBits >= 0: frames from LkrBridge.nativeStage (tight rows, packed when > 0).
        val diagnostics = if (times == null) null else runCatching {
            LkrMergeDiagnostics(context) { LuxLensMeasurements.active(prefs, times) }
        }.getOrNull()
        settings.motion?.let {
            RawLuxProgress.checkpoint()
            it.track(buffers, w, h, rowStrideBytes, packedBits, settings.crop,
                norm.blackLevels.average().toFloat(), norm.whiteLevel)
        }
        RawLuxProgress.bindNative()
        val nativeStart = if (times != null) SystemClock.elapsedRealtime() else 0L
        val rgb = try {
            RawLuxProgress.checkpoint()
            if (packedBits >= 0) LkrBridge.nativeMergeStaged(
                buffers.toTypedArray(), w, h, packedBits, cfa, norm.blackLevels.toFloatArray(),
                norm.whiteLevel, wb, settings.scale, settings.tile, settings.overlap, settings.crop,
                settings.dctPrior,
                stats,
                settings.tuning,
                outW, outH, settings.colorReference?.request(), times != null
            ) else LkrBridge.nativeMerge(
                buffers.toTypedArray(), w, h, rowStrideBytes / 2, cfa, norm.blackLevels.toFloatArray(),
                norm.whiteLevel, wb, settings.scale, settings.tile, settings.overlap, settings.crop,
                settings.dctPrior,
                stats,
                settings.tuning,
                outW, outH, settings.colorReference?.request(), times != null
            )
        } finally {
            times?.coreMs = SystemClock.elapsedRealtime() - nativeStart
            RawLuxProgress.unbindNative()
            diagnostics?.close()
            if (times != null) LkrBridge.nativeLastProfile().lineSequence().filter { it.isNotBlank() }.forEach {
                Log.i(LOG_TAG, "LK-R native: $it")
            }
        } ?: return null
        rgb.order(ByteOrder.nativeOrder())
        val ow = stats[LkrBridge.STAT_OUT_W].toInt()
        // > 1: HDR bracket merge, or highlight reconstruction rebuilt clipped channels above the clip.
        val hdrWhite = stats[LkrBridge.STAT_HDR_WHITE].takeIf { it.isFinite() && it > 1f } ?: 1f
        val oh = stats[LkrBridge.STAT_OUT_H].toInt()
        val postStart = if (times != null) SystemClock.elapsedRealtime() else 0L
        LkrBridge.nativeAwaitShot()
        times?.waitAfterMs = SystemClock.elapsedRealtime() - postStart
        val actualWorkers = stats[LkrBridge.STAT_WORKERS].toInt().coerceIn(1, workers)
        // Sample the native result before denoise and lens shading. The HDR white
        // returned by the solver alone says nothing about the area above reference white.
        val highlightReport = if (times != null) LuxHighlights.sample(rgb, ow, oh)?.description() else null
        val flatStart = if (times != null) SystemClock.elapsedRealtime() else 0L
        val reduced = X9uResidual.reduce(rgb, ow, oh, stats[LkrBridge.STAT_NOISE_A],
            stats[LkrBridge.STAT_NOISE_B], tuning.amount, chroma, wb[0], wb[2], actualWorkers)
        val linearRows = packedBits <= 0 && rowStrideBytes == w * 2
        val local = settings.localNoise && !settings.noPrior && linearRows &&
            X9uResidual.adaptive(rgb,ow,oh,stats[LkrBridge.STAT_NOISE_A],stats[LkrBridge.STAT_NOISE_B],
                settings.denoiseStrength,buffers,w,h,settings.crop,norm.blackLevels.average().toFloat(),norm.whiteLevel,exposures)
        val mergeDone = SystemClock.elapsedRealtime()
        times?.linearMs = mergeDone - flatStart
        times?.movedWindows = stats.getOrNull(LkrBridge.STAT_MOVED_WINDOWS)?.toInt() ?: 0
        times?.sceneCells = stats.getOrNull(LkrBridge.STAT_SCENE_CELLS)?.toInt() ?: 0
        times?.sceneSeams = stats.getOrNull(LkrBridge.STAT_SCENE_SEAMS)?.toInt() ?: 0
        times?.sceneBias = stats.getOrNull(LkrBridge.STAT_SCENE_BIAS)?.toInt() ?: 0
        times?.scenePixels = stats.getOrNull(LkrBridge.STAT_SCENE_PIXELS)?.toInt() ?: 0
        times?.clippedWindows = stats.getOrNull(LkrBridge.STAT_CLIPPED_WINDOWS)?.toInt() ?: 0
        times?.tileRescues = stats.getOrNull(LkrBridge.STAT_TILE_RESCUES)?.toInt() ?: 0
        times?.rangeRescues = stats.getOrNull(LkrBridge.STAT_RANGE_RESCUES)?.toInt() ?: 0
        times?.rawWorkers = actualWorkers
        times?.localApplied = local
        val flatMs = if (times != null && (reduced || local)) mergeDone - flatStart else 0L
        val mergeMs = mergeDone - t0
        val tiles = stats[LkrBridge.STAT_TILES].toInt()
        val allowed = stats.getOrNull(LkrBridge.STAT_ALLOWED_WORKERS)?.toInt()?.takeIf { it > 0 } ?: workers
        val decision = if (times == null) null else plan.description(actualWorkers, allowed, tiles)
        if (times != null && sample != null && sample == RawLuxProgress.queue.singleShot() && thermal != null && thermal in 0..1 &&
            thermal == thermalStatus() && (saver || actualWorkers >= 2)) {
            // Keep a small, local timing history. It must never prevent an image from being saved.
            runCatching {
                val key = listOf(metadata.cameraId, w, h, ow, oh, buffers.size, settings.zoom.name,
                    settings.scale, tiles, exposures != null, settings.noPrior, settings.npuDenoise,
                    settings.tuning.contentHashCode(), tuning.mu, tuning.amount, local,
                    settings.dctPrior, settings.highlightRecovery, settings.denoiseStrength, settings.motion != null,
                    stats[LkrBridge.STAT_BACKEND].toInt(), thermal, power?.isInteractive,
                    power?.isPowerSaveMode).joinToString("|")
                LuxLensMeasurements.publish(prefs, times) {
                    LuxMergeTiming.record(context, key, saver, mergeMs, buffers.size, ow, oh)
                }
            }.onFailure { Log.w(LOG_TAG, "LK-R timing unavailable", it) }
        }
        val filterStatus = if (times == null) null else (if(local) "Local NR · " else "") + String.format(java.util.Locale.US,
            "LK-R %.2f · flat %.0f%% · ISO %s\n%s · %.1f s",
            tuning.mu, if (reduced) tuning.amount * 100f else 0f,
            metadata.sensitivityIso?.toString() ?: "?", decision, mergeMs / 1000.0)
        // Lens shading on the merged RGB, as MFSR does (sensor-resolution maps); blown highlights stay white
        // through the gains (the merge made them neutral; see MfsrMerge.shadePixel).
        // Zoomed output maps each pixel back to its sensor position in the crop.
        val beforeShading = if (times != null) SystemClock.elapsedRealtime() else 0L
        val region = settings.crop ?: intArrayOf(0, 0, w, h)
        RawPreDemosaicPipeline.lensShadingModel(metadata)?.let {
            // Output pixel -> RAW buffer position -> sensor position (buffer origin on the sensor + binning scale,
            // as the single-frame develop does; 2026-12-05 white-corner fix for cropped / binned RAW readouts).
            val (ox, oy) = RawPreDemosaicPipeline.shadingOrigin(metadata)
            val k = RawPreDemosaicPipeline.shadingScale(metadata, w, h)
            if (times != null) Log.i(LOG_TAG, "lkr lens shading: origin $ox,$oy scale $k buffer ${w}x$h active ${metadata.activeArray?.width}x${metadata.activeArray?.height}")
            MfsrMerge.applyShadingMapped(rgb.asFloatBuffer(), ow, oh, it,
                ox + (region[0] * k).toInt(), oy + (region[1] * k).toInt(),
                region[2] * k / ow, region[3] * k / oh, highlightWb = wb, white = hdrWhite)
        }
        val shadingMs = if (times != null) SystemClock.elapsedRealtime() - beforeShading else 0L
        times?.shadingMs = shadingMs
        rgb.rewind()
        if (times != null) Log.i(LOG_TAG, "lkr ${ow}x$oh s=${settings.scale} K=${buffers.size} tiles=${stats[LkrBridge.STAT_TILES].toInt()} " +
            "sigma=%.5f merge %d ms (coarse %.0f tiles %.0f gpu %.0f prior %.0f)".format(
                stats[LkrBridge.STAT_SIGMA], mergeMs, stats[LkrBridge.STAT_MS_COARSE],
                stats[LkrBridge.STAT_MS_TILES], stats[LkrBridge.STAT_MS_GPU], stats[LkrBridge.STAT_MS_PRIOR]))
        return MfsrMerge.MfsrResult(rgb, ow, oh, buffers.size, mergeMs, metadata, result,
            if (times == null) "" else buildString {
                append("- Tile size: ${if (settings.tile > 0) settings.tile.toString() else "auto"}, overlap: ${settings.overlap}\n")
                append("- Lens shading: $shadingMs ms\n")
                append("- Tiles: ${stats[LkrBridge.STAT_TILES].toInt()}\n")
                append("- Denoise: $filterStatus\n")
                append("- Flat-area filter (included in merge): $flatMs ms\n")
                append("- Crop (x, y, width, height): ${region.joinToString()}\n")
                append("- Noise sigma: ${stats[LkrBridge.STAT_SIGMA]}\n")
                append("- Coarse alignment: ${stats[LkrBridge.STAT_MS_COARSE]} ms\n")
                append("- Tile processing: ${stats[LkrBridge.STAT_MS_TILES]} ms\n")
                append("- GPU: ${stats[LkrBridge.STAT_MS_GPU]} ms\n")
                append("- Prior time: ${stats[LkrBridge.STAT_MS_PRIOR]} ms\n")
                if (highlightReport != null) append("- $highlightReport\n")
                if (hdrWhite > 1f) append("- HDR white (bracket / highlight reconstruction): ${"%.2f".format(hdrWhite)}x the reference clip\n")
            }, hdrWhite = hdrWhite, hdrBracket = exposures != null, filterStatus = filterStatus,
            highlightReport = highlightReport)
    }
}
