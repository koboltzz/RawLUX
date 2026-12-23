// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test
import com.matthew.rawlens.LuxInputTiming.Sample

class RawLuxDetailFilterTest {
    private val t0 = 5_000_000_000_000L
    private fun replay(times: List<Double>): List<Sample> {
        var clock = t0
        return times.map { ms ->
            val t = (ms * 1e6).toLong()
            val sample = Sample(clock, t)
            clock += t + 1_000_000L
            sample
        }
    }

    @Test fun timingUsesSensorOrderAndSkipsPreviewAndMergeTime() {
        val s = replay(listOf(240.0,7.5) + List(4) { 60.0 })
        assertEquals("6 distinct sensor timestamps for 6 inputs\nInput span 492.5 ms · Exposure sum 487.5 ms",
            LuxInputTiming.report(s.reversed()))
        val long = replay(List(4) { 240.0 } + listOf(15.0,15.0,7.5,7.5) + List(16) { 60.0 })
        assertEquals("24 distinct sensor timestamps for 24 inputs\nInput span 1988.0 ms · Exposure sum 1965.0 ms",
            LuxInputTiming.report(long.drop(8) + long.take(8)))
    }

    @Test fun incompleteOrRepeatedClocksNeverClaimAnInputSpan() {
        val s = replay(listOf(35.0, 40.0))
        for (f in listOf(s.first(), Sample(0,1L), Sample(t0+1,0L), Sample(t0+1,null))) {
            assertFalse("Input span" in LuxInputTiming.report(s+f))
        }
        assertTrue("1 distinct sensor timestamp for 2 inputs" in LuxInputTiming.report(listOf(s[0],s[0])))
        assertEquals("No sensor timing", LuxInputTiming.report(emptyList()))
        assertTrue("Input span 85.0 ms" in LuxInputTiming.report(s + Sample(t0 + 1_000_000L,84_000_000L)))
    }

    @Test fun frameCountAndIsoAffectSeparateControls() {
        for (n in 2..59) {
            val v = X9uBurst.tune(n,2,.6f,true)
            if (n >= 24) assertEquals(X9uBurst.Tuning(.6f,0f),v)
            else assertTrue(v.mu > .6f && v.amount > 0f)
            if (n == 6) {
                assertEquals(1f,v.mu,.0001f)
                assertEquals(.3f,v.amount,.0001f)
            }
        }
        val jpeg = LuxJpeg(chroma = 100)
        for ((iso,pct) in listOf(755 to 23,804 to 25,2269 to 63,16000 to 100)) {
            val scaled = jpeg.strengths(iso)
            assertEquals(pct,Math.round(scaled[0] * 100))
            assertEquals(0f,scaled[2],0f)
            assertEquals(0f,scaled[3],0f)
        }
    }

    @Test fun oddCountsKeepUniqueInputsAndContinuousStrength() {
        for(n in listOf(3,9,11,17,27)) {
            val t = replay(List(n) { 60.0 })
            assertTrue("$n distinct sensor timestamps" in LuxInputTiming.report(t.reversed()))
            assertTrue(X9uBurst.tune(n,2,.6f,true).mu >= X9uBurst.tune(n+1,2,.6f,true).mu)
        }
        assertTrue("softer lines" in LucidDenoise.SHARP.hint)
        assertEquals(0, LucidDenoise.SHARP.home)
    }
}
