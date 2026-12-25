// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.util.Locale

/** Sensor times for received and retained LK-R frames, excluding processing. */
internal object LuxInputTiming {
    data class Sample(val start: Long, val duration: Long?)
    data class Capture(val frames: Int, val spanNs: Long, val maxStartNs: Long) {
        private fun number(ns: Long) = String.format(Locale.US, "%.1f", ns / 1e6)
        fun summary() = "Capture span · ${number(spanNs)} ms · $frames frames" +
            "\nLongest start interval · ${number(maxStartNs)} ms"
        fun measurement() = "captureSpanMs=${number(spanNs)} maxStartIntervalMs=${number(maxStartNs)}"
    }

    /** Use all received frames before sharpness rejection or HDR reordering.
     * Missing or approximate sensor metadata cannot establish the true span. */
    fun capture(samples: List<Sample>): Capture? {
        if (samples.size < 2) return null
        val frames = samples.sortedBy { it.start }
        val origin = frames.first().start
        if (origin <= 0L) return null
        var span = 0L
        var longest = 0L
        var previous = origin
        for ((i, frame) in frames.withIndex()) {
            val duration = frame.duration ?: return null
            val offset = frame.start - origin
            if (duration <= 0 || duration > Long.MAX_VALUE - offset) return null
            if (i > 0 && frame.start <= previous) return null
            span = maxOf(span, offset + duration)
            longest = maxOf(longest, frame.start - previous)
            previous = frame.start
        }
        return Capture(frames.size, span, longest)
    }

    fun from(frames: List<RawFrameMetadata>): String = report(frames.map {
        Sample(it.timestampNanos, it.exposureTimeNanos)
    })

    private fun ms(ns: Double) = String.format(Locale.US, "%.1f ms", ns / 1e6)

    fun report(samples: List<Sample>): String {
        if (samples.isEmpty()) return "No sensor timing"
        val valid = samples.filter { it.start > 0L }
        val count = valid.map { it.start }.distinct().size
        val n = samples.size
        val clocks = if (valid.size < n) "Incomplete timestamps ($count unique for $n inputs)"
            else if (count == 1) "1 distinct sensor timestamp for $n inputs"
            else "$count distinct sensor timestamps for $n inputs"
        val times = samples.mapNotNull { it.duration?.takeIf { ns -> ns > 0L } }
        if (times.size != n) return "$clocks\nExposure timing incomplete"
        val sum = "Exposure sum ${ms(times.sumOf { it.toDouble() })}"
        if (count != n) return "$clocks\n$sum"
        // Merge order differs from capture order in a bracket. A long exposure
        // can also end after a later short one. Subtract the origin in Long.
        val first = samples.minOf { it.start }
        val span = samples.maxOf { (it.start - first).toDouble() + it.duration!!.toDouble() }
        return "$clocks\nInput span ${ms(span)} · $sum"
    }
}
