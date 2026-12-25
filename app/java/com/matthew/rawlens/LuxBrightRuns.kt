// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import kotlin.math.abs

/** Centroid of green runs on the existing sparse full-frame meter grid. */
data class EttrBrightArea(val ppm: Int, val x: Float, val y: Float) {
    internal fun matches(other: EttrBrightArea) =
        abs(x - other.x) < .07f && abs(y - other.y) < .07f &&
            ppm.toDouble() / other.ppm in .5..2.0
}

/** Count adjacent near-white greens, not isolated bright pixels. The
 * metering stride is odd, so green sites repeat every two columns. */
internal class LuxBrightRuns {
    private var lastY = -1
    private var lastX = -1
    private var length = 0
    private var rows = 0
    private var lastRun = -1
    private var count = 0
    private var sumX = 0L
    private var sumY = 0L

    fun add(x: Int, y: Int, step: Int) {
        length = if (y == lastY && x - lastX == 2 * step) length + 1 else 1
        lastX = x
        lastY = y
        if (length < 3) return
        if (lastRun != y) { lastRun = y; rows++ }
        // On the third site include the first two exactly once.
        val n = if (length == 3) 3 else 1
        count += n
        sumX += if (n == 3) 3L * (x - 2*step) else x.toLong()
        sumY += n.toLong() * y
    }

    fun area(width: Int, height: Int, total: Int): EttrBrightArea? {
        if (rows < 3 || count < 12 || total < count || width <= 0 || height <= 0) return null
        val ppm = (count * 1_000_000L / total).toInt()
        if (ppm < 1500) return null
        return EttrBrightArea(ppm, sumX.toFloat() / count / width, sumY.toFloat() / count / height)
    }
}
