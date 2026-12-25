// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

// Every field used by the still pipeline is copied at capture. No Android Image,
// CaptureResult, path to a LUT, or reference to mutable preferences survives.
internal data class LuxRecipe(
    val settings: MfsrSettings,
    val format: CaptureFormat,
    val look: JpegOutputSettings,
    val denoise: DenoiseSettings,
    val shutter: Long,
    val gps: GpsLocation?,
    val options: ZslMergeSaveSettings,
    val hdrTail: Int,
    val tuning: FloatArray?,
    val shortDenoise: Boolean,
    val localNoise: Boolean,
    val hotKey: String,
    val hotPeriod: Int,
    val handheld: Boolean,
    val fixHot: Boolean
)

internal data class LuxPlaneInfo(
    val meta: RawFrameMetadata,
    val timestamp: Long,
    val motion: Float,
    val approximate: Boolean,
    val format: Int,
    val stride: Int,
    val pixelStride: Int,
    val bytes: Int,
    val crc: Long,
    val gyroTravel: Float? = null
)

internal data class LuxArchive(
    val recipe: LuxRecipe,
    val live: Boolean,
    val frames: List<LuxPlaneInfo>
)
