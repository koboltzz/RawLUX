// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens
import org.junit.Assert.*
import org.junit.Test

class LuxBurstTest {
    private val full = MfsrSettings(enabled=true,engine=MfsrEngine.LKR,
        lkrFullRes=true,lkrHdr=LkrHdrMode.WINDOW)
    private val base = SensorExposure(400,10_000_000L)
    private val p = CaptureExposureMode.PROGRAM

    @Test fun everySliderPositionAndResolutionUsesTheEffectiveCount() {
        for (requested in 1..59) for (zoom in LkrZoom.entries) for (hi in listOf(false,true)) {
            val settings = full.copy(lkrFullRes=hi,lkrZoom=zoom)
            val limit = if (zoom == LkrZoom.X1 && !hi) 59 else 30
            val n = requested.coerceIn(2,limit)
            assertEquals(n,settings.activeFrameCount(requested))
            for (format in CaptureFormat.entries) {
                val count = ZslPolicy.zslSelectedFrameCountFor(HdrPlusSettings(),requested,format,settings)
                assertEquals(n,count)
                assertEquals(1,ZslPolicy.availabilitySlotCountFor(HdrPlusSettings(),requested,format,settings))
            }
            assertTrue(LuxBurstInfo.label(requested,settings,p,true,false).contains("Program Mode · $n frames"))
            val s = CaptureExposureMode.SHUTTER_PRIORITY
            assertTrue(LuxBurstInfo.label(requested,settings,s,true,false).contains("Shutter Mode · " + minOf(3,n) + " frames"))
            assertTrue(LuxBurstInfo.label(requested,settings,s,false,false).contains("Shutter Mode · $n frames"))
        }
    }

    @Test fun burstSummaryDescribesOnePhotoWithoutPredictingQueueDepth() {
        assertEquals("Selected · 1 frame", LuxBurstInfo.selected(1))
        assertEquals("Selected · 34 frames", LuxBurstInfo.selected(34))
        for (requested in 1..59) for (high in listOf(false, true)) {
            val settings = full.copy(lkrFullRes = high)
            for (mode in CaptureExposureMode.entries) for (auto in listOf(true, false)) {
                val plan = LuxBurstInfo.label(requested, settings, mode, false, false, auto)
                assertTrue(plan.contains(" Mode · ${settings.activeFrameCount(requested)} frames"))
                assertEquals(2, plan.lines().size)
                assertFalse(plan.contains("queue", ignoreCase = true))
                assertFalse(plan.contains("One photo at a time"))
                assertEquals(auto && mode == p, plan.contains("Auto Highlight"))
            }
        }
        assertEquals("LK-R in Program Mode · 2 frames\nAuto Highlight · 2× 0 EV",
            LuxBurstInfo.label(1, full, p, false, false, true))
        assertEquals("LK-R in Program Mode · 30 frames\nAuto Highlight · 30× 0 EV or 1 short exposure + 29× 0 EV, depending on light and noise",
            LuxBurstInfo.label(34, full, p, false, false, true))
        assertTrue(LuxBurstInfo.label(34, full.copy(lkrFullRes = false), p, false, false, true)
            .contains("34 frames"))
        assertTrue(LuxBurstInfo.label(6, full.copy(keepSourceBurst = true), p, false, false, true)
            .contains("Saving source frames"))
        assertFalse(LuxBurstInfo.label(6, full, p, false, true, true).contains("Auto Highlight"))
        assertEquals("", LuxBurstInfo.label(6, full.copy(enabled = false), p, false, false, true))
    }

    @Test fun everyFixedBracketMatchesActualRequestsAndTheUi() {
        for (n in 2..59) for (hdr in listOf(LkrHdrMode.WINDOW,LkrHdrMode.X9U)) {
            val setting=full.copy(lkrFullRes=false,lkrHdr=hdr)
            val evs=X9uBurst.forward(p,setting,n,base,false,false)
            val side=if (n<4) 0 else 1
            val shorts=if (n==2) 0 else (n+23)/24
            val mid=if(hdr==LkrHdrMode.WINDOW) 0 else shorts
            val zero=n-side-shorts
            assertTrue(zero>=2)
            val planned = List(side){2f}+List(mid){-2f}+List(shorts-mid){-3f}+List(zero){0f}
            assertEquals(planned, evs.toList())
            assertEquals(planned, X9uBurst.forward(CaptureExposureMode.AUTO,setting,n,base,false,false).toList())
            assertEquals(planned.filter { it!=0f },Lucid.capture(LkrHdrDecision.decide(hdr,null,0.0,false,n).evs).toList())
            val label=LuxBurstInfo.label(n,setting,p,false,false).lines()[1].removeSuffix(" EV")
            val expanded=label.split("   ").flatMap {
                val parts=it.split(" × ")
                List(parts[0].toInt()) { parts[1].toFloat() }
            }
            assertEquals(planned,expanded)
        }
    }

    @Test fun everyFrameBudgetUsesRealBytes() {
        val space = LuxSpace()
        for (n in 2..59) {
            val cost=LuxSpace.estimate(4080L*3064,n,if (n<=30) 2 else 1,CaptureFormat.JPEG,true)
            val actual=cost.input+cost.output+X9uPolicy.RESERVE
            assertTrue(space.fits(actual,cost,null))
            assertFalse(space.fits(actual-1,cost,null))
            val held = List(80) { space.reserve(cost,false).also { it.staged() } }
            assertTrue(space.fits(64L*1024*1024*1024,cost,null))
            held.forEach { it.done() }
        }
    }

    @Test fun mixedQueuesWeightFramesIncludingRemainders() {
        val q=LuxQueue()
        val a=q.admit(27)
        val b=q.admit(11)
        val c=q.admit(9)
        q.start(a)
        q.advance(a,90)
        assertEquals(51,q.snapshot {0}!!.queue)
        q.finish(a)
        q.start(b)
        assertEquals(57,q.snapshot {0}!!.queue)
        q.finish(b)
        assertEquals(80,q.snapshot {0}!!.queue) // 38 completed frames of 47
        q.start(c)
        assertEquals(81,q.snapshot {0}!!.queue) // includes 1% of the final 9 frames
        q.finish(c)
        assertNull(q.snapshot {0})
    }

    @Test fun modeGuardrailsAndAdaptiveDenoiseForEveryLength() {
        var previous=Float.MAX_VALUE
        for(n in 2..59) {
            for (mode in LkrHdrMode.entries) {
                val s=full.copy(lkrHdr=mode,lkrFullRes=false)
                for(c in listOf(CaptureExposureMode.MANUAL, CaptureExposureMode.SHUTTER_PRIORITY))
                    assertTrue(X9uBurst.forward(c,s,n,base,false,false).all { it==0f })
                for (fits in listOf(false,true)) {
                    val plan=LkrHdrDecision.decide(mode,null,0.0,fits,n)
                    assertTrue(plan.evs.size<=n-2)
                }
                assertEquals(n,X9uBurst.forward(p,s,n,base,false,false).size)
            }
            val mu=X9uBurst.tune(n,2,.6f,true).mu
            assertTrue(mu in .6f..previous)
            if(n>=24) assertEquals(.6f,mu,.0001f)
            previous=mu
        }
    }

    @Test fun viewfinderKeepsHdrPlusDistinctFromBracketing() {
        for(n in 2..59) for(mode in LkrHdrMode.entries) {
            val main=full.copy(lkrHdr=mode).quickText(MfsrEngine.LKR,n,n,true,false,false)
            val button=LucidHdrText.of(mode,n).tile
            assertFalse(main.contains("HDR"))
            assertFalse(button.contains("HDR"))
            assertTrue(main.endsWith("${n.coerceAtMost(30)} frames"))
        }
        assertEquals("BALANCED\n±2 EV",LucidHdrText.of(LkrHdrMode.X9U,6).tile)
        assertEquals("EV BRACKET\nOFF",LucidHdrText.of(LkrHdrMode.OFF,6).tile)
    }

    @Test fun labeledHighlightChoicesExplainTheLimits() {
        for(n in 2..59) for(mode in LkrHdrMode.entries) {
            val row=LucidHdrText.choice(mode,n)
            assertTrue(row.startsWith(LucidHdrText.of(mode,n).line+"\n"))
            assertTrue(row.substringAfter("\n").isNotBlank())
        }
        assertTrue(LucidHdrText.choice(LkrHdrMode.ON,6).contains("125 ms"))
        assertTrue(LucidHdrText.choice(LkrHdrMode.WINDOW,3).contains("4 or more"))
        assertTrue(LucidHdrText.choice(LkrHdrMode.X9U,6).contains("clip"))
        assertEquals("STRONG\n+2/-3 EV",LucidHdrText.of(LkrHdrMode.WINDOW,6).tile)
        assertEquals("MAXIMUM\n-3/-6 EV",LucidHdrText.of(LkrHdrMode.ON,6).tile)
    }
}
