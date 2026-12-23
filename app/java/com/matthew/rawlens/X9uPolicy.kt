// SPDX-License-Identifier: GPL-3.0-or-later
// RawLUX camera changes, 2026-12-22
package com.matthew.rawlens

import kotlin.math.log2
import kotlin.math.sqrt

internal object X9uPolicy {
    const val SAVER = "x9u_battery_saver"
    const val CHROMA = "x9u_high_iso_chroma"
    const val MAX_PHOTOS = 8
    const val MIB = 1024L * 1024L
    const val RESERVE = 512 * MIB

    fun chroma(iso: Int?, frames: Int, enabled: Boolean): Float {
        if (!enabled || iso == null || iso <= 800 || frames < 2) return 0f
        val ramp = (log2(iso / 800f) / 3f).coerceIn(0f, 1f)
        return .78f * ramp * sqrt(6f / frames).coerceAtMost(1f)
    }

    /** The capture dial does not control the LK-R worker count. Android can expose
     * only part of the CPU set to a process. Keep thermal and RAM guardrails. */
    data class Plan(val requested: Int, val reason: String) {
        fun description(actual: Int, allowed: Int, tiles: Int): String {
            val used = actual.coerceIn(1, requested)
            val limit = allowed.coerceIn(used, requested)
            val notes = mutableListOf<String>()
            if (used == requested || requested < 3) notes += reason
            if (limit < requested) notes += if (tiles in 1 until requested) "tile count" else "solver memory limit"
            if (used < limit) notes += "GPU context limit"
            val count = if (used == 1) "1 worker" else "$used workers"
            val wanted = if (used == requested) "" else " ($requested requested)"
            return "LK-R uses $count$wanted · " + notes.joinToString(" + ")
        }
    }

    fun plan(saver: Boolean, thermal: Int?, cores: Int, ram: Long?, scale: Int, frames: Int): Plan =
        when {
            saver -> Plan(1, "Battery saver")
            thermal != null && thermal >= 3 -> Plan(1, "thermal limit")
            cores < 3 -> Plan(1, "$cores CPUs available")
            thermal == null -> Plan(2, "temperature unavailable")
            thermal >= 2 -> Plan(2, "thermal limit")
            ram == null -> Plan(2, "memory status unavailable")
            ram < 3072 * MIB -> Plan(2, "low memory headroom")
            cores < 6 -> Plan(2, "$cores CPUs available")
            scale != 1 && frames !in 2..8 -> Plan(2, "long 2× burst")
            else -> Plan(3, "full speed")
        }

    fun workers(saver: Boolean, thermal: Int, cores: Int, ram: Long?, scale: Int, frames: Int): Int =
        plan(saver, thermal, cores, ram, scale, frames).requested

    /** CPU-only finishing is separate from the Vulkan tile workers. */
    fun jpegThreads(saver: Boolean, thermal: Int?, cores: Int, ram: Long?, pixels: Long): Int =
        when {
            pixels < 1_000_000L || saver || thermal == null || thermal >= 3 || cores < 4 ||
                ram == null || ram < RESERVE -> 1
            thermal >= 2 || cores < 6 || ram < 1024 * MIB -> 2
            thermal == 1 || cores < 8 -> 3
            else -> 4
        }

    // Only the active merge needs a full working set. Waiting jobs may be file-backed.
    fun limit(ramLimit: Int, ram: Long?, disk: Long, input: Long): Int {
        if (input <= 0 || ram == null) return ramLimit.coerceIn(1, MAX_PHOTOS)
        if (ram < RESERVE + input) return 1
        if (disk < RESERVE + input + input / 4) return ramLimit.coerceIn(1, MAX_PHOTOS)
        return MAX_PHOTOS
    }
}
