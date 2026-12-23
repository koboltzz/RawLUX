// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.Context
import android.graphics.Bitmap
import kotlin.math.log2

/** Taken at shutter time for queued LK-R jobs. JPEG only, independent of RAW controls. */
data class LuxJpeg(val chroma: Int = Lucid.DEFAULT_COLOR, val luma: Int = DEFAULT_LUMA, val sharp: Int = 0,
                   val edgeCleanup: Boolean = DEFAULT_EDGE) {
    companion object {
        const val LUMA = "lux_jpeg_luma"
        const val SHARP = "lux_jpeg_edges"
        const val DEFAULT_LUMA = 0
        const val EDGE = "lux_jpeg_edge_color"
        const val DEFAULT_EDGE = false
        fun read(context: Context) = LkrTuning.prefs(context).let {
            LuxJpeg(it.getInt(Lucid.COLOR, Lucid.DEFAULT_COLOR), it.getInt(LUMA, DEFAULT_LUMA), it.getInt(SHARP, 0),
                it.getBoolean(EDGE, DEFAULT_EDGE))
        }
    }

    internal fun strengths(iso: Int?): FloatArray {
        val base = Lucid.chroma(iso, chroma)
        val high = if (iso == null || iso <= 1600) 0f else (log2(iso / 1600f) / 3f).coerceIn(0f,1f)
        return floatArrayOf(base, high * base, high * luma.coerceIn(0,100) / 100f,
            sharp.coerceIn(0,100) / 100f)
    }

    // A null output deliberately skips both the native scan and its timer.
    internal fun measureEdge(liveLkr: Boolean, residual: Float): IntArray? =
        if (edgeCleanup && liveLkr && residual > 0f) IntArray(2) else null

    internal fun edgeInfo(liveLkr: Boolean, stats: IntArray?): String {
        if (!liveLkr) return ""
        if (!edgeCleanup) return " · Edge cleanup off"
        if (stats == null) return " · Edge cleanup skipped"
        val tenths = (stats[1].toLong() + 50L) / 100L
        val time = if (stats[1] < 0) "" else if (tenths == 0L) " in <0.1 ms"
                   else " in ${tenths / 10}.${tenths % 10} ms"
        val sides = when (stats[0]) {
            0 -> "no affected sides"
            1 -> "1 affected side"
            else -> "${stats[0]} affected sides"
        }
        return " · Edge cleanup $sides$time"
    }

    internal fun applyTo(context: Context, bitmap: Bitmap, iso: Int?, liveLkr: Boolean): String {
        val (base, residual, smooth, edges) = strengths(iso)
        if (base <= 0f && smooth <= 0f && edges <= 0f) return "Off"
        val start = android.os.SystemClock.elapsedRealtime()
        val requested = runCatching {
            X9uPolicy.jpegThreads(
                LkrTuning.prefs(context).getBoolean(X9uPolicy.SAVER, false),
                context.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus,
                Runtime.getRuntime().availableProcessors(), MergeMemoryBudget.systemHeadroomBytes(context),
                bitmap.width.toLong() * bitmap.height)
        }.getOrDefault(1)
        val edgeStats = measureEdge(liveLkr, residual)
        val used = X9uResidual.finish(bitmap, base, residual, smooth, edges, requested, liveLkr, edgeStats)
        if (used <= 0) return "Skipped"
        return "Chroma ${Math.round(base*100)}% (slider ${chroma.coerceIn(0,100)}%) · Luma ${Math.round(smooth*100)}% · Edges ${Math.round(edges*100)}% · " +
            "$used CPU " + (if (used == 1) "thread" else "threads") + " · " +
            (android.os.SystemClock.elapsedRealtime() - start) + " ms" + edgeInfo(liveLkr, edgeStats)
    }
}
