// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

/** Optional host timings. No device clocks, sleeps, SharedPreferences I/O or camera simulation. */
class LuxB24TimingTest {
    @Volatile private var sink = 0
    private val meter = LuxAutoHighlight.Meter(1,"4",300,1500,60_000_000L,0f,.2f,.05f)
    private val plan = LuxAutoHighlight.Plan(FloatArray(30), "Low clipping")
    private val samples = List(30) { LuxInputTiming.Sample(1_000_000_000L + it*60_100_000L,60_000_000L) }
    private val main = ">>>>> Dispatching to Handler (android.view.Choreographer\u0024FrameHandler) {ab12} android.view.Choreographer@0000"
    private val end = "<<<<< Finished to Handler (android.view.Choreographer\u0024FrameHandler) {ab12}"

    private fun dispatch(on: Boolean, count: Int): Double {
        val begin = System.nanoTime()
        repeat(count) { i ->
            if (on) DeviceImpactProbe.observeDispatch(main, 1_000_000L * (i+1))
            sink += i and 1
            if (on) DeviceImpactProbe.observeDispatch(end, 1_000_000L * (i+1) + 10_000L)
        }
        return (System.nanoTime() - begin).toDouble() / count
    }

    private fun burst(on: Boolean, count: Int): Double {
        val begin = System.nanoTime()
        repeat(count) {
            val window = LuxBurstWindow(30,true)
            if (on) sink += LuxAutoHighlight.decision(plan,meter,141L).length
            window.next()
            for (i in 1..30) {
                window.started(i)
                window.next()
                window.resolved(true)
            }
            check(window.canFinish)
            sink += window.received
        }
        return (System.nanoTime() - begin).toDouble() / count
    }

    private fun store(on: Boolean, count: Int): Double {
        val stages = LuxStages()
        val metadata = "ID=4 ISO=1500 " + "x".repeat(680)
        var log = List(100) { metadata + stages.measurement() }.joinToString("\n")
        val begin = System.nanoTime()
        repeat(count) {
            if (on) {
                val timing = requireNotNull(LuxInputTiming.capture(samples))
                val row = metadata + timing.measurement() + " " + stages.measurement()
                log = LuxLensMeasurements.append(log, row)
            }
            sink += log.length
        }
        val end = System.nanoTime()
        assertEquals(100,LuxLensMeasurements.records(log).size)
        return (end - begin).toDouble() / count
    }

    @Test fun alternatingPairedRuns() {
        if (System.getProperty("rawLuxNativeScoringTest") != "1") return
        for (pair in -4..11) for (half in 0..1) {
            val on = (pair + half) and 1 == 1
            val d = dispatch(on,100_000)
            val b = burst(on,20_000)
            val s = store(on,200)
            if (pair >= 0) println("B24HOST,$pair,$on,$d,$b,$s")
        }
    }
}
