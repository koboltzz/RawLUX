// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class LuxHighlightsTest {
    private val lens = MfsrSettings(enabled=true, engine=MfsrEngine.LKR,
        lkrFullRes=true, lkrHdr=LkrHdrMode.HIGHLIGHTS)
    private val base = SensorExposure(5120, 66_666_667L)
    private val p = CaptureExposureMode.PROGRAM

    @Test fun shortGroupAtTheStartAndNoLongForEveryBudget() {
        for (n in 2..59) {
            val prefix = List(when (n) { 2 -> 0; in 3..24 -> 1; in 25..48 -> 2; else -> 3 }) { -3f }
            val planned = prefix + List(n-prefix.size) { 0f }
            for (mode in listOf(p,CaptureExposureMode.AUTO,CaptureExposureMode.ZSL)) {
                val ev = X9uBurst.forward(mode,lens.copy(lkrFullRes=false),n,base,false,false)
                assertEquals(planned, ev.toList())
            }
            for (fits in listOf(false,true)) {
                val zsl = LkrHdrDecision.decide(lens.lkrHdr,null,0.0,fits,n).evs
                assertEquals(prefix, Lucid.capture(zsl).toList())
                assertTrue(n - zsl.size >= 2)
            }
            val label = LuxBurstInfo.label(n,lens.copy(lkrFullRes=false),p,false,false)
            assertTrue(label.contains("${n-prefix.size} × 0 EV"))
        }
    }

    @Test fun twentyFourFrameProgramCaptureAndReadout() {
        assertEquals(lens.lkrHdr, MfsrSettings.fromPreferences(mapOf("lkr_hdr" to "HIGHLIGHTS")).lkrHdr)
        val ev = X9uBurst.forward(p,lens,24,base,false,false)
        val times = ev.map { X9uBurst.sensor(base,it,1000L..500_000_000L,50..10000) }
        assertEquals(SensorExposure(5120,8_333_333L),times.first())
        assertEquals(List(23){base},times.drop(1))
        assertEquals(1_541_666_674L,times.sumOf { it.exposureNanos })
        assertEquals("1 SHORT\n-3 EV",LucidHdrText.of(lens.lkrHdr,24).tile)
        assertTrue(LucidHdrText.choice(lens.lkrHdr,24).contains("23 standard exposures"))
        assertTrue(LucidHdrText.choice(lens.lkrHdr,6).contains("5 standard exposures"))
        assertEquals("1 × -3   23 × 0 EV",LuxBurstInfo.label(24,lens,p,false,false).lines()[1])
    }

    @Test fun captureAndMergeOrderHaveDifferentFirstFrames() {
        val ev = X9uBurst.forward(p,lens,24,base,false,false)
        val (ordered, count) = X9uBurst.arrange(ev.indices.reversed().toList(),{it},{ev[it]})
        assertEquals(1,count)
        assertEquals((1..23).toList()+0, ordered)
        val lost = X9uBurst.arrange((1..23).toList(),{it},{ev[it]})
        assertEquals(0,lost.second)
        for (m in listOf(CaptureExposureMode.MANUAL, CaptureExposureMode.SHUTTER_PRIORITY))
            assertTrue(X9uBurst.forward(m,lens,24,base,false,false).all { it == 0f })
        assertTrue(X9uBurst.forward(p,lens,24,base,false,true).all { it==0f })
        assertTrue(X9uBurst.forward(p,lens,24,base,true,false).all { it==0f })
        assertTrue(X9uBurst.forward(p,lens,24,null,false,false).all { it==0f })
    }

    @Test fun highlightReportCountsPositionsOnceAndPreservesNativeStorage() {
        val values = floatArrayOf(1.02f,.9f,.89f, 0f,1.08f,1.77f, 2f,2f,2f, 1f,0f,4f)
        val rgb = ByteBuffer.allocateDirect(48).order(ByteOrder.nativeOrder())
        rgb.asFloatBuffer().put(values)
        rgb.position(12)
        val report = LuxHighlights.sample(rgb,2,2)!!
        assertEquals(LuxHighlights(4,3,1),report)
        assertTrue(report.description().contains("75.000% above 1.02x and 25.000% above 2x"))
        assertEquals(12,rgb.position())
        assertEquals(48,rgb.limit())
        assertEquals(ByteOrder.nativeOrder(),rgb.order())
        rgb.rewind()
        val post = FloatArray(values.size)
        rgb.asFloatBuffer().get(post)
        assertArrayEquals(values,post,0f)
    }

    @Test fun sparseReportHandlesOddSizesAndInvalidSources() {
        val w = 833
        val h = 797
        val rgb = ByteBuffer.allocate(w*h*12).order(ByteOrder.nativeOrder())
        val view = rgb.asFloatBuffer()
        for(i in 0 until w*h) view.put(i*3+2,if((i%w)%2==1) 2.5f else 0f)
        val result = LuxHighlights.sample(rgb.asReadOnlyBuffer(),w,h)!!
        assertEquals(384*384,result.total)
        assertTrue(result.over in 1 until result.total)
        assertEquals(result.over,result.overTwo)
        assertNull(LuxHighlights.sample(rgb,Int.MAX_VALUE,Int.MAX_VALUE))
        assertNull(LuxHighlights.sample(rgb,0,9))
        assertNull(LuxHighlights.sample(rgb,w,h+1))
        rgb.limit(12)
        view.put(0,Float.NaN)
        assertNull(LuxHighlights.sample(rgb,1,1))
        view.put(0,0f)
        assertEquals(LuxHighlights(1,0,0),LuxHighlights.sample(rgb,1,1))
    }
}
