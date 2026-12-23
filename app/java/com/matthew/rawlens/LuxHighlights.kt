// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** Sparse read-only check on the packed float RGB returned by LK-R, in reference units.
 * Includes reconstructed channels. It cannot determine which exposures contributed,
 * whether a texture is resolved or how the final display will render the region. */
internal data class LuxHighlights(val total: Int, val over: Int, val overTwo: Int) {
    fun description(): String = String.format(Locale.US,
        "Merged highlights (%d samples, before lens shading): %.3f%% above 1.02x and %.3f%% above 2x reference white in any channel.",
        total, 100.0 * over / total, 100.0 * overTwo / total)

    companion object {
        private const val GRID = 384

        // Stagger the centre sample across neighbouring cells to avoid always
        // measuring the same subpixel phase on a 2x reconstruction.
        private fun positions(size: Int): IntArray {
            val count = minOf(size, GRID)
            return IntArray(count) { i ->
                val mid = ((2L * i + 1) * size / (2 * count)).toInt()
                if (size >= 2 * count && i % 2 == 0) mid - 1 else mid
            }
        }

        fun sample(rgb: ByteBuffer, width: Int, height: Int): LuxHighlights? {
            if (width <= 0 || height <= 0 || width.toLong() * height > rgb.limit() / 12) return null
            val data = rgb.duplicate().order(ByteOrder.nativeOrder())
            data.position(0)
            val values = data.asFloatBuffer()
            val xs = positions(width)
            var seen = 0
            var over = 0
            var overTwo = 0
            for (y in positions(height)) {
                val row = width * y
                for (x in xs) {
                    val index = (row + x) * 3
                    val peak = maxOf(values[index], values[index+1], values[index+2])
                    if (!peak.isFinite()) continue
                    seen++
                    if (peak > 1.02f) over++
                    if (peak > 2f) overTwo++
                }
            }
            return if (seen == 0) null else LuxHighlights(seen, over, overTwo)
        }
    }
}
