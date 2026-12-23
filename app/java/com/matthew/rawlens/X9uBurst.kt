// SPDX-License-Identifier: GPL-3.0-or-later
// X9U modification, 2026-12-22
package com.matthew.rawlens

import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import java.util.Locale

/** Pure scheduling, control and measurement code, shared with JVM tests. */
internal object X9uBurst {
    const val RECEIPT_STORE = "x9u_lkr_status"

    const val KEY_ADAPTIVE = "x9u_adaptive_denoise"

    data class Tuning(val mu: Float, val amount: Float)

    /** Nominal noise grows with the inverse square root of the number of frames.
     * This is a bounded tuning rule, not a prediction of SNR for a bracketed shot. */
    fun tune(frames: Int, scale: Int, base: Float, adaptive: Boolean): Tuning {
        val strength = if (base.isFinite()) base.coerceIn(0.1f, 3f) else 0.6f
        val boost = if (adaptive && scale == 2 && frames in 2..23)
            (kotlin.math.sqrt(24f / frames) - 1f).coerceIn(0f, 1.25f) else 0f
        return Tuning((strength * (1f + boost * 2f / 3f)).coerceAtMost(3f),
            (0.30f * boost * strength / 0.6f).coerceAtMost(0.45f))
    }

    fun forward(mode: CaptureExposureMode, settings: MfsrSettings, count: Int,
                base: SensorExposure?, recordingCraw: Boolean, night: Boolean): FloatArray {
        val zero = FloatArray(count)
        if (!settings.isOn(MfsrEngine.LKR) || recordingCraw || night || base == null ||
            mode !in listOf(CaptureExposureMode.PROGRAM, CaptureExposureMode.AUTO, CaptureExposureMode.ZSL) ||
            (!settings.lkrHdr.grouped && settings.lkrHdr != LkrHdrMode.ON)) return zero
        val evs = LkrHdrDecision.decide(settings.lkrHdr, null, 0.0,
            base.exposureNanos * 2.0.pow(LkrHdrDecision.LONG_EV.toDouble()) <= 125_000_000L, count).evs
        // Fresh bursts start with all long exposures, followed immediately by the short group.
        Lucid.capture(evs).copyInto(zero)
        return zero
    }

    /** Keep ISO fixed and spend photons on the long exposure. Reduce ISO only if the
     * short exposure would fall below the shortest shutter. No digital brightening. */
    fun sensor(base: SensorExposure, ev: Float, time: LongRange, iso: IntRange): SensorExposure {
        if (ev == 0f) return base
        val desired = (base.exposureNanos * 2.0.pow(ev.toDouble())).roundToLong().coerceAtLeast(1)
        val shutter = desired.coerceIn(time)
        val gain = if (ev < 0 && shutter > desired)
            (base.iso.toDouble() * desired / shutter).roundToInt() else base.iso
        return SensorExposure(gain.coerceIn(iso), shutter)
    }

    /** A lost or late Camera2 buffer must not change which frame is the reference.
     * Return the actual number of received tail frames, not the number requested. */
    fun <T> arrange(frames: List<T>, index: (T) -> Int, ev: (T) -> Float): Pair<List<T>, Int> {
        val (head, tail) = frames.sortedBy(index).partition { ev(it) == 0f }
        return (head + tail.sortedBy { ev(it) > 0f }) to tail.size
    }

    /** Same exposure units as the native LK-R HDR path. */
    fun energy(nanos: Long?, iso: Int?): Float? {
        if (nanos == null || nanos <= 0L || iso == null || iso <= 0) return null
        return (nanos.toDouble() * iso / 1e9).toFloat()
    }

    fun receipt(camera: String, received: Int, energies: List<Float?>, bracket: Boolean,
                capture: List<Float?> = emptyList()): String {
        val first = energies.firstOrNull()
        fun relative(ordered: List<Float?>) = if (first == null || ordered.any { it == null }) "Missing exposure data"
            else ordered.joinToString("  ") {
                val ev = log2(it!!.toDouble() / first)
                if (kotlin.math.abs(ev) < 0.05) "0" else String.format(Locale.US, "%+.1f", ev)
            } + " EV"
        return "ID $camera · " + (if (bracket) "HDR" else "No bracket") +
            " · ${energies.size}/$received RAW" +
            (if (capture.isEmpty()) "" else "\nCapture order: ${relative(capture)}") +
            "\nMerge order: ${relative(energies)}"
    }
}
