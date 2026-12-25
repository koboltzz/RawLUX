// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.Context
import android.graphics.Bitmap
import kotlin.math.log2

/** Taken at shutter time for queued LK-R jobs. JPEG only, independent of RAW controls. */
data class LuxJpeg(val chroma: Int = Lucid.DEFAULT_COLOR, val luma: Int = DEFAULT_LUMA, val sharp: Int = 0,
                   val edgeCleanup: Boolean = DEFAULT_EDGE,
                   val contours: Boolean = sharp > 0, val directionalChroma: Boolean = false,
                   val colorCheck: Boolean = false,
                   val adaptiveRaw: Boolean = false,
                   // B18 archived jobs keep the earlier single-frame veto.
                   val burstGuided: Boolean = adaptiveRaw,
                   val motion: Boolean = false,
                   val gyro: Boolean = false) {
    internal fun experimentFlags(): Int =
        (if (contours && sharp > 0) 1 else 0) or (if (directionalChroma) 2 else 0)

    // Keep archived B8-B15 edge flags separate from the current slider behavior.
    // Bit 4 only extends the directional filter when there is measured high ISO.
    internal fun finishingFlags(iso: Int?) = experimentFlags() or
        if (directionalChroma && (iso ?: 0) >= 3200) 4 else 0

    internal fun outputFlags(iso: Int?, liveLkr: Boolean): Int =
        finishingFlags(iso) or if (liveLkr && directionalChroma && !burstGuided) 8 else 0

    internal fun finishingInfo(iso: Int?) =
        (if (experimentFlags() and 1 != 0) " · Contour sharpening" else "") +
        (if (directionalChroma) " · Directional chroma" else "") +
        (if (finishingFlags(iso) and 4 != 0) " · Shadow color cleanup" else "")

    companion object {
        const val LUMA = "lux_jpeg_luma"
        const val SHARP = "lux_jpeg_edges"
        const val FRESH_SHARP = 15
        const val AUTO_EDGES = "lux_fresh_edge_seed"
        const val DEFAULT_LUMA = 0
        const val EDGE = "lux_jpeg_edge_color"
        const val DEFAULT_EDGE = false
        const val DIRECTIONAL = "lux_jpeg_directional_chroma"
        /** Run before onboarding or migrations create preferences. An old install
         * without an explicit key used Off. Never replace that implicit choice. */
        fun seedDirectionalDefault(context: Context) {
            val p = LkrTuning.prefs(context)
            if (p.contains(DIRECTIONAL) || p.all.isNotEmpty()) return
            val state = context.getSharedPreferences("rawlux_migration_state", Context.MODE_PRIVATE)
            if (!state.getBoolean("offered", false)) p.edit().putBoolean(DIRECTIONAL,true).putInt(SHARP,FRESH_SHARP).putBoolean(AUTO_EDGES,true).apply()
        }

        fun allowColorCheck(adaptive: Boolean, directional: Boolean, saved: Boolean) =
            adaptive && directional && saved

        fun read(context: Context) = LkrTuning.prefs(context).let {
            LuxJpeg(it.getInt(Lucid.COLOR, Lucid.DEFAULT_COLOR), it.getInt(LUMA, DEFAULT_LUMA), it.getInt(SHARP, 0),
                it.getBoolean(EDGE, DEFAULT_EDGE), directionalChroma = it.getBoolean(DIRECTIONAL,false),
                colorCheck = allowColorCheck(it.getBoolean(LuxColorReference.ADAPTIVE,true),
                    it.getBoolean(DIRECTIONAL,false), it.getBoolean(LuxColorReference.KEY,true)),
                gyro = it.getBoolean(LuxGyro.KEY,false),
                adaptiveRaw = it.getBoolean(LuxColorReference.ADAPTIVE,true),
                motion = it.getBoolean(LuxMotion.KEY,false))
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

    internal fun applyTo(context: Context, bitmap: Bitmap, iso: Int?, liveLkr: Boolean, reference: LuxColorReference? = null, times: LuxStages? = null): String {
        val (base, residual, smooth, edges) = strengths(iso)
        if (base <= 0f && smooth <= 0f && edges <= 0f && !directionalChroma) return "Off"
        val start = if (times != null) android.os.SystemClock.elapsedRealtime() else 0L
        val plan = runCatching {
            val thermal = context.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus
            val cores = Runtime.getRuntime().availableProcessors()
            val ram = MergeMemoryBudget.systemHeadroomBytes(context)
            times?.jpegThermal = thermal ?: -1
            times?.jpegRamMiB = ram?.div(X9uPolicy.MIB) ?: -1L
            times?.jpegCores = cores
            X9uPolicy.jpegPlan(
                RawLuxProgress.saverOr { LkrTuning.prefs(context).getBoolean(X9uPolicy.SAVER, false) },
                thermal, cores, ram, bitmap.width.toLong() * bitmap.height)
        }.getOrElse { X9uPolicy.Plan(1, "unavailable") }
        val requested = plan.requested
        val edgeStats = measureEdge(liveLkr, residual)
        // The three legacy counters keep their meaning. Additional entries
        // report directional CPU, longest band wall time and shadow CPU.
        val profile = if (times != null) IntArray(6) else null
        val used = X9uResidual.finish(bitmap, base, residual, smooth, edges, requested, liveLkr, edgeStats, outputFlags(iso,liveLkr),
            reference?.forShadows(bitmap.width,bitmap.height), profile)
        // Edge cleanup uses the presence of its own output to select the
        // image correction, even when diagnostic counters are disabled.
        if (times == null || profile == null) return ""
        if (used > 0) {
            reference?.let { profile.copyInto(it.counters(), endIndex=3) }
            times.directionalCpuMs = profile[3]
            times.directionalMaxMs = profile[4]
            times.shadowCpuMs = profile[5]
        }
        times.jpegThreads = used
        times.jpegReason = when {
            used <= 0 -> "skipped"
            used < requested -> "native_limit"
            else -> plan.reason
        }
        times.finishMs = android.os.SystemClock.elapsedRealtime() - start
        if (used <= 0) return "Skipped"
        return "Chroma ${Math.round(base*100)}% (slider ${chroma.coerceIn(0,100)}%) · Luma ${Math.round(smooth*100)}% · Edges ${Math.round(edges*100)}% · " +
            "$used CPU " + (if (used == 1) "thread" else "threads") + " · " +
            (android.os.SystemClock.elapsedRealtime() - start) + " ms" + edgeInfo(liveLkr, edgeStats) + finishingInfo(iso) +
            if (directionalChroma && profile[3] >= 0)
                " · Directional filter ${profile[3]} ms CPU" else ""
    }
}
