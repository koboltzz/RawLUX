// SPDX-FileCopyrightText: 2026 RawLens contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.matthew.rawlens

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.hardware.camera2.CaptureResult
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.IOException

/** Pending-MediaStore JPEG writer. Every failure deletes its unpublished entry. */
class JpegSaver(private val context: Context) {
    private var times: LuxStages? = null
    internal constructor(context: Context, times: LuxStages?): this(context) { this.times = times }
    @Throws(IOException::class)
    /**
     * @param result retained for source compatibility; capture facts come from the frozen snapshot.
     */
    fun save(developed: DevelopedJpeg, metadata: RawFrameMetadata, result: CaptureResult?,
             captureTimeMillis: Long = System.currentTimeMillis(),
             typeSuffix: String? = null,
             gps: GpsLocation? = null,
             // Burst folder grouping, mirrors DngSaver.save: null keeps flat.
             subfolder: String? = null,
             description: String? = null,
             sourceCamera: Pair<String?, String?>? = null,
             onPublished: ((android.net.Uri) -> Unit)? = null,
             monochromeMode: MonoMode? = null,
             finishing: LuxJpeg = LuxJpeg.read(context), recordLkr: Boolean = false, burstFrames: Int? = null, bracketed: Boolean = false,
             colorReference: LuxColorReference? = null): String {
        val session = times
        val measure = session != null
        val startedAt = if (measure) SystemClock.elapsedRealtime() else 0L
        val bitmap = developed.bitmap
        // Single finishing point for SDR and the base layer of Ultra HDR. This happens
        // before any fallback encoder, so retrying the encoding never filters twice.
        val applied = try {
            finishing.applyTo(context, bitmap, metadata.sensitivityIso, liveLkr = recordLkr, reference = colorReference, times = times)
        } finally { colorReference?.finish() } + (if (measure && colorReference != null) " · " + colorReference.report() else "")
        // The narrow and wide guards run once on this shot before either encoder.
        val lightStart = if (measure) SystemClock.elapsedRealtime() else 0L
        val lightInfo = if (measure) LuxLightGuard.run(recordLkr, bracketed) { X9uResidual.recoverLightColour(bitmap) }
            else {
                if (recordLkr && bracketed) X9uResidual.recoverLightColour(bitmap)
                ""
            }
        times?.lightMs = SystemClock.elapsedRealtime() - lightStart
        if (recordLkr && session != null) LuxLensMeasurements.publish(LkrTuning.prefs(context), session) {
            val history = context.getSharedPreferences(X9uBurst.RECEIPT_STORE, Context.MODE_PRIVATE)
            history.edit().putString("last", history.getString("last","").orEmpty() +
                "\nJPEG finishing · " + applied + "\n" + lightInfo).apply()
        }
        RawLuxProgress.stage(95)
        val displayName = CaptureFileNames.withLutName(
            CaptureFileNames.fileName(captureTimeMillis, typeSuffix, "jpg", burstFrames), developed.settings.photoLut?.name)
        if (subfolder != null) BurstSidecar.requireSubfolder(subfolder)
        val relativePath = if (subfolder != null) "DCIM/RawLens/$subfolder" else "DCIM/RawLens"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
            put(MediaStore.Images.Media.DATE_TAKEN, captureTimeMillis)
            put(MediaStore.Images.Media.ORIENTATION, exifOrientationDegrees(metadata.exifOrientation))
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create pending JPEG media entry")
        val insertedAt = if (measure) SystemClock.elapsedRealtime() else 0L
        try {
            var ultraHdrEncoded = false
            if (developed.settings.ultraHdr) {
                // RAWR-parity Full Ultra HDR: native dual-encode (SDR base +
                // fitted gain map) + JPEG_R mux. A null map or any native
                // failure falls back to the SDR encode so a shot is never lost
                // to the HDR path (RAWR writeUltraHdrFallback parity).
                val gainmap = developed.gainmap
                if (gainmap == null) {
                    Log.w(LOG_TAG, "Ultra HDR develop produced no gain map; writing SDR fallback")
                    resolver.openFileDescriptor(uri, "rw")?.use { descriptor ->
                        NativeJpegEncoder.encode(bitmap, descriptor, developed.settings)
                    } ?: throw IOException("Could not open native JPEG output descriptor")
                } else {
                    try {
                        resolver.openFileDescriptor(uri, "rw")?.use { descriptor ->
                            NativeUltraHdrWriter.encode(bitmap, gainmap, descriptor, developed.settings)
                        } ?: throw IOException("Could not open Ultra HDR JPEG output descriptor")
                        ultraHdrEncoded = true
                    } catch (failure: IOException) {
                        Log.w(LOG_TAG, "Native Ultra HDR encode failed; writing SDR fallback", failure)
                        resolver.openFileDescriptor(uri, "rw")?.use { descriptor ->
                            NativeJpegEncoder.encode(bitmap, descriptor, developed.settings)
                        } ?: throw IOException("Could not open native JPEG output descriptor")
                    }
                }
            } else {
                resolver.openFileDescriptor(uri, "rw")?.use { descriptor ->
                    NativeJpegEncoder.encode(bitmap, descriptor, developed.settings)
                } ?: throw IOException("Could not open native JPEG output descriptor")
            }
            val encodedAt = if (measure) SystemClock.elapsedRealtime() else 0L

            resolver.openFileDescriptor(uri, "rw")?.use { descriptor ->
                ExifInterface(descriptor.fileDescriptor).apply {
                    setAttribute(ExifInterface.TAG_MAKE, if (sourceCamera == null) Build.MANUFACTURER else sourceCamera.first)
                    setAttribute(ExifInterface.TAG_MODEL, if (sourceCamera == null) Build.MODEL else sourceCamera.second)
                    setAttribute(ExifInterface.TAG_SOFTWARE, "RawLens scene-referred developer")
                    setAttribute(ExifInterface.TAG_ORIENTATION, metadata.exifOrientation.toString())
                    // EXIF's ColorSpace tag has no Display-P3 code; Android's JPEG encoder writes
                    // the Bitmap's ICC profile. Mark P3 as uncalibrated rather than falsely sRGB.
                    setAttribute(
                        ExifInterface.TAG_COLOR_SPACE,
                        (if (developed.settings.displayP3) ExifInterface.COLOR_SPACE_UNCALIBRATED
                        else ExifInterface.COLOR_SPACE_S_RGB).toString()
                    )
                    setAttribute(ExifInterface.TAG_IMAGE_WIDTH, bitmap.width.toString())
                    setAttribute(ExifInterface.TAG_IMAGE_LENGTH, bitmap.height.toString())
                    setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, bitmap.width.toString())
                    setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, bitmap.height.toString())
                    setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, metadata.sensitivityIso?.toString())
                    setAttribute(
                        ExifInterface.TAG_EXPOSURE_TIME,
                        metadata.exposureTimeNanos?.let { it / 1_000_000_000.0 }?.toString()
                    )
                    CaptureExifAttributes.writeTo(this, metadata, captureTimeMillis)
                    setAttribute(
                        ExifInterface.TAG_IMAGE_DESCRIPTION,
                        jpegImageDescription(
                            developed.settings, typeSuffix, description, metadata,
                            bitmap.width, bitmap.height, ultraHdrEncoded, if (measure) encodedAt - insertedAt else null, monochromeMode
                        ) + if (!measure) "" else "\nRawLUX ${BuildConfig.VERSION_NAME} JPEG finishing: " + applied.replace(" · ", ", ") +
                            (if (lightInfo.isEmpty()) "" else "\n$lightInfo")
                    )
                    // A missing fix writes no GPS tags at all: an absent geotag
                    // is truthful, a stale or zeroed one is not.
                    gps?.writeTo(this)
                    saveAttributes()
                }
            } ?: throw IOException("Could not reopen JPEG for EXIF metadata")
            val exifAt = if (measure) SystemClock.elapsedRealtime() else 0L

            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            LuxPublish.pending("photo",uri)
            if (resolver.update(uri, values, null, null) != 1) {
                throw IOException("Could not publish pending JPEG media entry")
            }
            val publishedAt = if (measure) SystemClock.elapsedRealtime() else 0L
            if (measure) Log.i(
                LOG_TAG,
                "JPEG save ${bitmap.width}x${bitmap.height} q=${developed.settings.jpegQuality} " +
                    "subsampling=${developed.settings.chromaSubsampling.label} " +
                    "encoder=${if (ultraHdrEncoded) "native JPEG/R" else "libjpeg-turbo"}: " +
                    "insert=${insertedAt - startedAt}ms encode=${encodedAt - insertedAt}ms exif=${exifAt - encodedAt}ms " +
                    "publish=${publishedAt - exifAt}ms total=${publishedAt - startedAt}ms"
            )
            onPublished?.invoke(uri)
            return displayName
        } catch (failure: Exception) {
            resolver.delete(uri, null, null)
            throw failure
        }
    }

    private fun exifOrientationDegrees(orientation: Int): Int = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
    }

    private companion object {
        const val LOG_TAG = "RawLensDevelop"
    }
}
