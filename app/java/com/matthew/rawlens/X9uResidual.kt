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

    @JvmStatic private external fun nativeFinish(bitmap: android.graphics.Bitmap, strength: Float,
        residual: Float, luma: Float, sharp: Float, workers: Int, liveLkr: Boolean, edgeStats: IntArray?): Int

    fun finish(bitmap: android.graphics.Bitmap, strength: Float, residual: Float, luma: Float,
               sharp: Float, workers: Int, liveLkr: Boolean, edgeStats: IntArray?): Int {
        if (!bitmap.isMutable || bitmap.config != android.graphics.Bitmap.Config.ARGB_8888 || !ready)
            return 0
        return try {
            nativeFinish(bitmap, strength, residual, luma, sharp, workers, liveLkr, edgeStats)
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
}
