// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.Context
import kotlin.math.abs
import kotlin.math.roundToInt

/** A relative elapsed-time comparison for the user's most recent eligible LK-R setup.
 * Saved locally. The energy example always uses a hypothetical power change. */
internal object LuxMergeTiming {
    private const val WINDOW = 5
    private const val MIN_SAMPLES = 3
    private const val MAX_SETUPS = 12
    private const val INTRO = "One worker with pauses limits peak load."
    const val EXAMPLE = "$INTRO A 30% longer merge at 25% lower power uses about 2.5% less energy per merge."

    internal fun history(list: String?, sample: Long? = null): List<Long> = buildList {
        list?.split(',')?.mapNotNull { it.toLongOrNull() }?.filter { it > 0 }?.let { addAll(it) }
        if (sample != null && sample > 0) add(sample)
    }.takeLast(WINDOW)

    private fun median(list: List<Long>): Double {
        val x = list.sorted()
        return (x[(x.size - 1) / 2].toDouble() + x[x.size / 2]) * 0.5
    }

    private fun change(percent: Int, up: String, down: String, equal: String) = when {
        percent > 0 -> "$percent% $up"
        percent < 0 -> "${abs(percent)}% $down"
        else -> equal
    }

    fun hint(normal: List<Long>, saver: List<Long>, label: String): String {
        if (minOf(normal.size, saver.size) < MIN_SAMPLES ||
            normal.any { it <= 0 } || saver.any { it <= 0 }) return EXAMPLE
        val ratio = median(saver) / median(normal)
        val time = change(((ratio - 1.0)*100).roundToInt(), "longer", "faster", "similar time")
        val energy = change(((ratio * 0.75 - 1.0)*100).roundToInt(), "more", "less", "similar")
        return "One worker with pauses. On this phone ($label), about $time. " +
            "At 25% lower power, that would mean $energy energy per merge."
    }

    @Synchronized fun record(context: Context, key: String, saver: Boolean, durationMs: Long,
                             frames: Int, width: Int, height: Int) {
        if (durationMs <= 0) return
        val prefs = context.getSharedPreferences("rawlux_merge_timing", Context.MODE_PRIVATE)
        val prefix = key.hashCode().toUInt().toString(16)
        // Retain full keys to avoid comparing two unrelated setups in case of a hash collision.
        val known = prefs.getString(prefix, null) == key
        fun times(suffix: String, value: Long?) = history(
            if (known) prefs.getString(prefix + suffix, null) else null, value)
        val normal = times(".normal", durationMs.takeUnless { saver })
        val eco = times(".eco", durationMs.takeIf { saver })
        val order = listOf(prefix) + prefs.getString("order", null).orEmpty().split(',')
            .filter { it.isNotBlank() && it != prefix }
        val mp = (width.toDouble() * height / 1e6).roundToInt()
        val edit = prefs.edit()
        for (old in order.drop(MAX_SETUPS)) edit.remove(old).remove("$old.normal").remove("$old.eco")
        edit.putString("order",order.take(MAX_SETUPS).joinToString(","))
            .putString(prefix, key)
            .putString("$prefix.normal",normal.joinToString(","))
            .putString("$prefix.eco",eco.joinToString(","))
            .putString("hint",hint(normal, eco, "$frames frames, $mp MP")).apply()
    }

    fun read(context: Context) = context.getSharedPreferences("rawlux_merge_timing", Context.MODE_PRIVATE)
        .getString("hint", null) ?: EXAMPLE
}
