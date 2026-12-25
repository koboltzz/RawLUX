// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.util.Locale

/** One frozen record shared by the DNG and JPEG save paths, including JPEG-only captures. */
internal fun sharpMergeProvenance(
    merged: MfsrMerge.MfsrResult,
    settings: MfsrSettings,
    selectedCount: Int,
    frames: List<RawFrameMetadata>,
    referenceSelection: String,
    dialMark: String? = null,
    requested: Int = selectedCount,
    autoFrom: LkrHdrMode? = null,
    diagnostics: Boolean = true
): MergeProvenance {
    val lkr = settings.engine == MfsrEngine.LKR
    val ref = merged.refMetadata
    val details = buildString {
        append("- Burst setting: $requested\n")
        if (autoFrom != null) append("- Auto Highlight · saved preset ${autoFrom.label}\n")
        if (dialMark != null) append("- Capture dial: $dialMark\n")
        append("- Output: ${merged.width}x${merged.height}\n")
        if (lkr) {
            append("- Merge: LK-R (Lucas-Kanade Reloaded)\n")
            if (autoFrom == null) append("- EV preset setting: ${settings.lkrHdr.label} (see measured exposures below)\n")
            append("- Zoom: ${settings.lkrZoom.factor}x\n")
            append("- Reconstruction scale: ${if (settings.lkrZoom == LkrZoom.X1 && !settings.lkrFullRes) 1 else 2}x\n")
            ref.focusDistanceM?.takeIf { it.isFinite() && it > 0f }?.let {
                append(String.format(Locale.US, "- Reference focus (reported): %.2f m\n", it))
            }
            append("- Frame counts describe merge inputs. Local weights can vary across the image.\n")
            append("- LK prior: learned (in-loop UNet)\n")
        } else {
            append("- Merge: MFSR (Multi-Frame Super-Resolution)\n")
            append("- High-frequency rejection: ${settings.s3}\n")
            append("- Learned noise requested: ${settings.learnedNoise}\n")
            append("- Colour-difference zipper fix: ${settings.zipperFix}\n")
            append("- Reconstruction: ${if (settings.twoBand && settings.zipperFix) "two-band" else "Wronski kernels"}\n")
        }
        append("\nBase Frame Selection:\n- Selection method: $referenceSelection\n")
        val index = frames.indexOfFirst { it.timestampNanos == ref.timestampNanos }
        append("- Reference: ${if (index >= 0) "frame ${index + 1} of ${frames.size}" else "unknown"}\n")
        if (lkr && diagnostics) append("- " + LuxInputTiming.from(frames).replace("\n", "\n- ") + "\n")
        if (diagnostics) {
            val first = frames.minOfOrNull { it.timestampNanos } ?: 0L
            append("\nFrames (merge input order):\n")
            frames.forEachIndexed { i, frame ->
                val exposure = frame.exposureTimeNanos?.takeIf { it > 0 }
                    ?.let { String.format(Locale.US, "%.3f ms", it / 1e6) } ?: "? ms"
                append("- F${i + 1}: $exposure, ISO ${frame.sensitivityIso ?: "?"}")
                if (i == index) append(" (reference)")
                if (lkr && first > 0 && frame.timestampNanos >= first) {
                    val offset = (frame.timestampNanos - first) / 1e6
                    append(String.format(Locale.US, " [start +%.3f ms]", offset))
                }
                append('\n')
            }
            append("\nTIMINGS\n- Merge: ${merged.mergeMs} ms\n")
            append(merged.mergeDetails)
        }
        append("- Source dimensions: ${ref.imageWidth}x${ref.imageHeight}\n")
        append("- Reference frame: ${ref.frameNumber}\n")
    }
    return MergeProvenance(
        algorithmVersion = if (lkr) "RawLens-LK-R/lkr-lite" else "RawLens-MFSR/scale1-sr-pipeline",
        selectedFrames = selectedCount, acceptedFrames = merged.keptCount,
        rejectedFrames = selectedCount - merged.keptCount,
        referenceTimestampNs = ref.timestampNanos,
        outputScale = luxOutputScale(ref.imageWidth, merged.width, if (lkr) settings.lkrZoom else LkrZoom.X1),
        sourceCameraId = ref.cameraId,
        lensShadingApplied = RawPreDemosaicPipeline.lensShadingModel(ref) != null,
        effectiveFrames = merged.keptCount.toDouble(), engineLabel = settings.label, details = details,
        requestedBurst = requested, burstType = settings.mergeFileSuffix()
    )
}

internal fun MfsrSettings.mergeFileSuffix(): String =
    if (engine == MfsrEngine.LKR) CaptureFileNames.TYPE_LKR else CaptureFileNames.TYPE_MFSR

/** Ratio on the saved image, independent of the internal solve grid. */
internal fun luxOutputScale(inputWidth: Int, outputWidth: Int, zoom: LkrZoom): Double {
    if (inputWidth <= 0 || outputWidth <= 0) return 1.0
    val cropWidth = zoom.crop(inputWidth, inputWidth)?.get(2) ?: inputWidth
    return (kotlin.math.round(outputWidth * 100.0 / cropWidth.coerceAtLeast(1)) / 100.0).coerceAtLeast(1.0)
}
