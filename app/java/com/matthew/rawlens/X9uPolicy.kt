// SPDX-License-Identifier: GPL-3.0-or-later
// X9U.2, 2026-12-22
package com.matthew.rawlens

import kotlin.math.log2
import kotlin.math.sqrt

internal object X9uPolicy {
    const val SAVER = "x9u_battery_saver"
    const val CHROMA = "x9u_high_iso_chroma"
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
    fun jpegPlan(saver: Boolean, thermal: Int?, cores: Int, ram: Long?, pixels: Long): Plan =
        when {
            pixels < 1_000_000L -> Plan(1, "small")
            saver -> Plan(1, "saver")
            thermal == null -> Plan(1, "no_temperature")
            thermal >= 3 -> Plan(1, "hot")
            cores < 4 -> Plan(1, "cores")
            ram == null -> Plan(1, "no_memory_status")
            // A second finishing band is small compared with staging a full
            // RAW. Keep a safe margin and do not change the queue reserve.
            ram < RESERVE && pixels in 12_000_000L..55_000_000L &&
                ram >= 384*MIB && thermal <= 1 && cores >= 6 -> Plan(2, "large_photo")
            ram < RESERVE -> Plan(1, "memory")
            thermal >= 2 -> Plan(2, "warm")
            cores < 6 -> Plan(2, "cores")
            ram < 1024*MIB -> Plan(2, "memory")
            thermal == 1 -> Plan(3, "mild")
            cores < 8 -> Plan(3, "cores")
            else -> Plan(4, "full")
        }

    fun jpegThreads(saver: Boolean, thermal: Int?, cores: Int, ram: Long?, pixels: Long) =
        jpegPlan(saver, thermal, cores, ram, pixels).requested
}
