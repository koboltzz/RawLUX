// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.util.Locale

/** Sensor time of the inputs retained by LK-R. Excludes viewfinder and processing time. */
internal object LuxInputTiming {
    data class Sample(val start: Long, val duration: Long?)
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
