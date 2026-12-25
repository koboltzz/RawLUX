// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import kotlin.math.abs

/** Paired, reversed order. Discard the start of every block to let the
 * surface and the fuel gauge settle. Units are mA for the entire handset. */
internal class LuxPowerSamples {
    companion object {
        const val BLOCKS = 4
        const val SETTLE = 5
        const val READINGS = 20
        const val BLOCK = SETTLE + READINGS
        const val SECONDS = BLOCKS * BLOCK
        fun saving(block: Int) = block == 1 || block == 2
        fun validCurrent(ua: Int) = ua in -20_000_000..-1
    }
    private val current = Array(BLOCKS) { mutableListOf<Int>() }
    private val fps = Array(BLOCKS) { mutableListOf<Float>() }
    // A missing fuel-gauge value must not suppress a valid FPS sample.
    fun sample(block: Int, microAmps: Int?, frameRate: Float): Boolean {
        if (block !in current.indices || (microAmps != null && !validCurrent(microAmps)) ||
            !frameRate.isFinite() || frameRate <= 0f || fps[block].size >= READINGS) return false
        if (microAmps != null) current[block].add(-microAmps)
        fps[block].add(frameRate)
        return true
    }

    data class Rates(val high: Double, val saver: Double)
    fun rates(): Rates? {
        if (fps.any { it.size != READINGS }) return null
        return Rates((fps[0].average() + fps[3].average()) / 2,
            (fps[1].average() + fps[2].average()) / 2)
    }

    data class Result(val high: Double, val saver: Double, val highFps: Double, val saverFps: Double,
                      val difference: Double, val consistent: Boolean)
    fun result(): Result? {
        if (current.any { it.size < READINGS * 3 / 4 } || current.flatMap { it }.distinct().size < 3) return null
        val means = current.map { it.average()/1000.0 }
        val rates = rates() ?: return null
        val normal = (means[0] + means[3])/2
        val low = (means[1] + means[2])/2
        val d1 = (means[1] / means[0] - 1)*100
        val d2 = (means[2] / means[3] - 1)*100
        val change = (low / normal - 1)*100
        return Result(normal,low,rates.high,rates.saver,change,
            d1*d2 > 0 && abs(change) >= 2.0 && abs(d1-d2) <= 10.0)
    }
}
