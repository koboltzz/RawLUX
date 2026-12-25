// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class LuxAutoHighlightTest {
    private val base = SensorExposure(100, 800_000L)
    private fun sample(noise: Float, clip: Float = .01f, shadows: Float = 0f) =
        LuxAutoHighlight.Meter(4, "3", 400, base.iso, base.exposureNanos, clip, shadows, noise)
    private fun plan(n: Int, m: LuxAutoHighlight.Meter?, steady: Boolean = false,
                     min: Long = 1L, exp: SensorExposure = base) =
        LuxAutoHighlight.plan(n, exp, m, min..200_000_000L, 100..12800, steady)

    @Test fun noWarmingOrOldMeterInformationAcrossSessions() {
        val m = sample(.05f)
        assertTrue(m.matches(4,"3",650,base))
        assertFalse(m.matches(5,"3",650,base))
        assertFalse(m.matches(4,"0",650,base))
        assertFalse(m.matches(4,"3",1301,base))
        assertFalse(m.matches(4,"3",650,SensorExposure(200,base.exposureNanos/2)))
        assertFalse(m.matches(4,"3",650,SensorExposure(100,2*base.exposureNanos)))
        assertTrue(plan(6,null).stops.all { it == 0f })
    }

    @Test fun scheduleAndFrameBudget() {
        for (n in 1..59) {
            for ((sigma,ev) in listOf(.21f to 0f,.16f to (if(n < 12) 0f else -3f),
                .09f to (if(n < 19) -4f else -5f),.044f to -5f)) {
                val p = plan(n,sample(sigma))
                assertEquals(n,p.stops.size)
                assertEquals(if (n < 6) 0f else ev, p.stops[0],0f)
                assertTrue(p.stops.drop(1).all { it == 0f })
                assertTrue(plan(n,sample(sigma,0f,.6f),true).stops.all { it == 0f })
                val full = plan(n,sample(sigma,.08f,.50f),true)
                assertTrue(full.stops.first() <= 0f)
                assertTrue(full.stops.drop(1).all { it == 0f })
                if (n < 6) assertTrue(full.stops.all { it == 0f })
                assertTrue(full.stops.count { it == 0f } >= minOf(n,5))
            }
        }
        assertEquals("Auto Highlight · Noise Protection · 6× 0 EV",plan(6,sample(.21f)).message)
        assertEquals(listOf(-6f,0f,0f),plan(30,sample(.05f,.06f,.3f),true).stops.take(3))
        assertEquals(listOf(-6f,0f),plan(24,sample(.05f,.06f,.3f)).stops.take(2))
        assertEquals(-4f,plan(30,sample(.05f,.08f),min=50_000L).stops[0],0f)
        assertTrue(plan(30,sample(.05f),min=250_000L).stops.all { it == 0f })
        assertFalse(plan(30,sample(.05f,.08f,.3f),true,exp=SensorExposure(100,1_100_000L)).stops.any { it > 0f })
    }

    @Test fun respectsOffAndOtherDials() {
        val lens = MfsrSettings(enabled=true,engine=MfsrEngine.LKR,lkrHdr=LkrHdrMode.X9U)
        for (dial in CaptureExposureMode.entries) {
            assertEquals(dial == CaptureExposureMode.PROGRAM,LuxAutoHighlight.active(true,lens,dial))
            assertFalse(LuxAutoHighlight.active(true,lens.copy(lkrHdr=LkrHdrMode.OFF),dial))
            assertFalse(LuxAutoHighlight.active(false,lens,dial))
            assertFalse(LuxAutoHighlight.active(true,lens.copy(engine=MfsrEngine.MFSR),dial))
        }
    }

    @Test fun fullFrameMeterRejectsHotPixelsButCanSeeOneClippedChannel() {
        val bins = Array(4) { IntArray(256).apply { this[100]=980; this[1]=20 } }
        fun meter() = LuxAutoHighlight.meter(bins,4,"3",0,100,1_000_000,.05f)!!
        bins[0][255]=1
        assertEquals(0f,meter().clip,0f)
        bins[0][255]=10
        assertEquals(.0099f,meter().clip,.0001f)
        assertEquals(.02f,meter().shadow,.0001f)
        assertNull(LuxAutoHighlight.meter(emptyArray(),4,"3",0,0,0,.1f))
    }

    @Test fun curveAndNoiseLimits() {
        val profile = doubleArrayOf(.1,0.0,.0003,0.0,.0003,0.0,.1,0.0)
        assertEquals(.10f,LuxAutoHighlight.noise(800,50,profile),.0001f)
        assertEquals(0f,LuxAutoHighlight.strength(.201f),0f)
        assertEquals(1f,LuxAutoHighlight.strength(.045f),0f)
        assertEquals(.5f,LuxAutoHighlight.strength(.13f),.00001f)
        assertEquals(0f,LuxAutoHighlight.strength(Float.NaN),0f)
        assertEquals(256,LuxAgxCurve.delta.size)
        assertEquals(0f,LuxAgxCurve.delta[0],.000001f)
        assertTrue(LuxAgxCurve.delta.all { it in -.007f.. .024f })
    }
}
