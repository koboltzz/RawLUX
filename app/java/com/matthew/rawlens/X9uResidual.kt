// SPDX-License-Identifier: GPL-3.0-or-later
// X9U modification, 2026-12-22
package com.matthew.rawlens

import java.nio.ByteBuffer

/** Optional extra pass on the LK-R output, before shading and AgX. */
internal object X9uResidual {
    private val ready by lazy {
        try {
            System.loadLibrary("x9uresidual")
            true
        } catch (e: UnsatisfiedLinkError) {
            Log.w("RawLensX9U", "Residual filter unavailable", e)
            false
        }
    }

    @JvmStatic private external fun nativePackedScore(source: ByteBuffer, w: Int, h: Int,
        stride: Int, bits: Int, cfa: IntArray, black: FloatArray): Double

    @JvmStatic private external fun nativeBackground(source: ByteBuffer, w: Int, h: Int,
        stride: Int, bits: Int, topGreen: Int, scores: FloatArray): Boolean

    fun background(plane: RawImageView, topGreen: Int): FloatArray? {
        val data = plane.buffer ?: return null
        if (!data.isDirect || !ready || plane.planeCount != 1) return null
        val bits = PackedRawFormat.ofInt(plane.format)?.bitsPerPixel
            ?: if (plane.format == android.graphics.ImageFormat.RAW_SENSOR && plane.pixelStride == 2) 16 else return null
        val scores = FloatArray(8)
        return try {
            scores.takeIf { nativeBackground(data.slice(),plane.width,plane.height,plane.rowStride,bits,topGreen,it) }
        } catch (_: UnsatisfiedLinkError) { null }
    }

    // A sliced direct buffer lets native bounds checks use exactly the
    // readable region even for a plane with a non-zero byte offset.
    fun packedScore(plane: RawImageView, packed: PackedRawFormat, cfa: IntArray, black: FloatArray): Double {
        val data = plane.buffer ?: return Double.NaN
        if (!data.isDirect || !ready) return Double.NaN
        return try {
            nativePackedScore(data.slice(), plane.width, plane.height, plane.rowStride, packed.bitsPerPixel, cfa, black)
        } catch (_: UnsatisfiedLinkError) { Double.NaN }
    }

    @JvmStatic private external fun nativeProtect(rgb: ByteBuffer, w: Int, h: Int,
        reference: ByteBuffer, results: IntArray?): Boolean

    fun protect(rgb: ByteBuffer, w: Int, h: Int, reference: ByteBuffer, results: IntArray?): Boolean =
        if (ready && rgb.isDirect && !rgb.isReadOnly && reference.isDirect && !reference.isReadOnly)
            try { nativeProtect(rgb,w,h,reference,results) } catch (_: UnsatisfiedLinkError) { false }
        else false

    @JvmStatic private external fun nativeLights(bitmap: android.graphics.Bitmap): Int
    fun recoverLightColour(bitmap: android.graphics.Bitmap): Int =
        if (bitmap.isMutable && bitmap.config == android.graphics.Bitmap.Config.ARGB_8888 && ready)
            try { nativeLights(bitmap) } catch (_: UnsatisfiedLinkError) { -1 }
        else -1

    @JvmStatic private external fun nativeFinish(bitmap: android.graphics.Bitmap, strength: Float,
        residual: Float, luma: Float, sharp: Float, workers: Int, liveLkr: Boolean, edgeStats: IntArray?, flags: Int,
        reference: ByteBuffer?, counters: IntArray?): Int

    fun finish(bitmap: android.graphics.Bitmap, strength: Float, residual: Float, luma: Float,
               sharp: Float, workers: Int, liveLkr: Boolean, edgeStats: IntArray?, flags: Int,
        reference: ByteBuffer?, counters: IntArray?): Int {
        if (!bitmap.isMutable || bitmap.config != android.graphics.Bitmap.Config.ARGB_8888 || !ready)
            return 0
        return try {
            nativeFinish(bitmap, strength, residual, luma, sharp, workers, liveLkr, edgeStats, flags, reference, counters)
        } catch (e: UnsatisfiedLinkError) {
            Log.w("RawLUX", "JPEG finishing skipped", e)
            0
        }
    }

    @JvmStatic private external fun nativeReduce(rgb: ByteBuffer, w: Int, h: Int,
                                                  a: Float, b: Float, amount: Float, chroma: Float,
                                                  wr: Float, wb: Float, workers: Int): Boolean

    fun reduce(rgb: ByteBuffer, w: Int, h: Int, a: Float, b: Float, amount: Float,
               chroma: Float, wr: Float, wb: Float, workers: Int): Boolean {
        if ((amount <= 0f && chroma <= 0f) || !rgb.isDirect || rgb.isReadOnly || !ready) return false
        return try {
            nativeReduce(rgb, w, h, a, b, amount, chroma, wr, wb, workers)
        } catch (e: UnsatisfiedLinkError) {
            Log.w("RawLensX9U", "Residual filter skipped", e)
            false
        }
    }
    @JvmStatic private external fun nativeAdaptive(rgb:ByteBuffer,w:Int,h:Int,a:Float,b:Float,
        level:Float,frames:Array<ByteBuffer>,sw:Int,sh:Int,crop:IntArray?,black:Float,white:Float):Boolean

    fun adaptive(rgb:ByteBuffer, w:Int, h:Int, a:Float, b:Float, level:Float, buffers:List<ByteBuffer>,
                 sw:Int, sh:Int, crop:IntArray?, black:Float, white:Float, exposures:FloatArray?):Boolean {
        if (!ready || !rgb.isDirect || rgb.isReadOnly || level<=0f) return false
        // Only equally exposed frames can vote on local stability. Never treat a bracket as motion.
        val peers = buffers.filterIndexed { i,_ -> exposures == null ||
            exposures[i] / exposures[0] in .89f..1.12f }
        if (peers.size < 2) return false
        return try {
            nativeAdaptive(rgb,w,h,a,b,level,peers.toTypedArray(),sw,sh,crop,black,white)
        } catch (_: UnsatisfiedLinkError) { false }
    }
}
