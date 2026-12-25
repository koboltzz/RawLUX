// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class LuxRevision39Test {
    private val lens = MfsrSettings(enabled=true,engine=MfsrEngine.LKR,lkrFullRes=false)
    private val p = CaptureExposureMode.PROGRAM

    @Test fun mirroredControlsOnOddAndEvenScreens() {
        for (d in listOf(1f, 1.7f, 1.889f, 2.625f, 3f, 3.5f, 4f)) {
            fun px(dp: Int) = (d*dp).roundToInt()
            for (w in px(230)..px(540)) for (dial in listOf(70,86)) {
                val s = CaptureSpacing.fit(w,d,px(72),px(48),px(dial),px(14),px(8))
                val sizes = listOf(s.face, s.inner, s.ring, s.inner, s.face)
                val centres = List(5) { w*.5f + s.offset(it) }
                assertEquals(s.face, CaptureFace.diameter(s.dial,d))
                assertTrue(s.face>0)
                assertTrue(centres[0] >= s.dial*.5f - .001f)
                for (i in 0..4) assertEquals(w.toFloat(), centres[i]+centres[4-i], .001f)
                val gaps = (0..3).map { centres[it+1] - centres[it] - .5f*(sizes[it]+sizes[it+1]) }
                assertEquals(gaps[0],gaps[3],.001f)
                assertEquals(gaps[1],gaps[2],.001f)
                assertTrue(gaps.min() >= -.001f)
                assertTrue(centres[4]-centres[3] >= .5f*(s.dial+s.inner)-.001f)
            }
        }
    }

    @Test fun theFinishingRingClearsBothNeighborButtons() {
        for (d in listOf(1f, 1.7f, 1.889f, 2.625f, 3f, 3.5f, 4f)) {
            fun px(dp: Int) = (d*dp).roundToInt()
            for (w in listOf(210,230,270,300,320,359,360,394,411,540)) {
                val ring=px(if (w<360) 72 else 80)
                val dial=px(if (w<360) 70 else 76)
                val s=CaptureSpacing.fit(px(w),d,ring,px(48),dial,px(14),px(8))
                val old=CaptureSpacing.fit(px(w),d,ring,px(48),dial,px(8),px(14))
                if (w>=300) assertEquals((px(14)-px(8)).toFloat(),s.near-old.near,.001f)
                for (n in 0..100) {
                    val t=n/100f
                    val radius=LuxShutterRing.outerRadius(s.ring*.5f,d,s.shutterClearance,1f,1f-t,t)
                    assertTrue(radius+0.5f < s.offset(3)-.5f*s.inner)
                    assertTrue(-radius-0.5f > s.offset(1)+.5f*s.inner)
                }
            }
        }
    }

    @Test fun burstTagIsLastEvenWithLutOrMismatch() {
        for(n in 1..59) for(ext in listOf("jpg","jxl","dng")) {
            val name = CaptureFileNames.fileName(1797980860000L,"LK-R",ext,n)
            assertTrue(name.endsWith("_LK-R_N${n}${CaptureFileNames.REVISION}.$ext"))
            assertTrue(CaptureFileNames.withLutName(name,"Blue Sky.cube").endsWith("_Blue-Sky_N${n}${CaptureFileNames.REVISION}.$ext"))
        }
        assertEquals(30,lens.copy(lkrFullRes=true).activeFrameCount(48))
        assertTrue(CaptureFileNames.singleJpeg(1L).endsWith("${CaptureFileNames.REVISION}.jpg"))
        assertTrue(CaptureFileNames.fileName(1L,null,"craw",6).endsWith("001.craw"))
        assertEquals(100,LuxJpeg().chroma)
    }

    @Test fun thresholdOnlyAffectsEnabledPhotographicBracketsForThisShot() {
        for (n in 2..59) for (choice in LkrHdrMode.entries) for (dial in CaptureExposureMode.entries) {
            val cfg = lens.copy(lkrHdr=choice)
            val ring = dial == CaptureExposureMode.ZSL
            fun result(iso: Int, on: Boolean = true) = LuxAutoBracket.resolve(on,cfg,dial,iso,n,ring)
            val change = (dial==p || dial==CaptureExposureMode.AUTO || ring) && n>=3 &&
                choice!=LkrHdrMode.OFF && (choice!=LkrHdrMode.AUTO || ring)
            val high = if(change) LkrHdrMode.HIGHLIGHTS else choice
            assertEquals(choice,result(1599))
            assertEquals(high,result(1600))
            assertEquals(high,result(16000))
            assertEquals(choice,result(100))
            assertEquals(choice,result(16000,false))
            assertEquals(choice,LuxAutoBracket.resolve(true,cfg.copy(enabled=false),dial,6400,n,ring))
            assertEquals(choice,LuxAutoBracket.resolve(true,cfg.copy(engine=MfsrEngine.MFSR),dial,6400,n,ring))
            assertEquals(choice,cfg.lkrHdr)
            if (change) {
                val evs = X9uBurst.forward(dial,cfg.copy(lkrHdr=high),n,SensorExposure(16000,60000000),false,false)
                assertEquals((n+23)/24,evs.count{ it == -3f })
                assertTrue(evs.none{ it>0 })
            }
        }
        assertEquals(LkrHdrMode.AUTO,LuxAutoBracket.resolve(true,lens.copy(lkrHdr=LkrHdrMode.AUTO),CaptureExposureMode.ZSL,6400,24,false))
    }

    @Test fun exposureTable() {
        for (n in 2..59) for (mode in LkrHdrMode.entries) {
            val settings = lens.copy(lkrHdr=mode)
            fun run(ms:Long) = X9uBurst.forward(p, settings,n,SensorExposure(400,ms*1000000), false,false)
            val slow=run(60)
            val fast=run(10)
            for (evs in listOf(slow,fast)) {
                assertEquals(n, evs.size)
                assertTrue(evs.count{it==0f} >= 2)
                assertTrue(evs.count{it>0f} <= 1)
                assertTrue(evs.dropWhile{it>0}.dropWhile{it<0}.all{it==0f})
                val merged = X9uBurst.arrange(evs.indices.reversed().toList(),{it},{evs[it]})
                assertEquals(evs.count{it!=0f},merged.second)
                assertTrue(merged.first.take(n-merged.second).all{evs[it]==0f})
                assertTrue(merged.first.takeLast(merged.second).all{evs[it]!=0f})
            }
            val noise=RawNoiseEstimate(2e-5,1e-4,16,DoubleArray(0))
            val scene=LkrHdrDecision.Stats(.02,.2,.05,noise)
            fun ring(stat: LkrHdrDecision.Stats, longFits: Boolean) =
                LkrHdrDecision.decide(mode,stat,.01,longFits,n).evs
            for(fits in listOf(true,false)) for(clip in listOf(0.0,.02)) for(read in listOf(noise,null)) {
                val plan=ring(scene.copy(clippedFraction=clip,noise=read),fits)
                assertTrue(n-plan.size>=2)
                if(mode==LkrHdrMode.AUTO) {
                    assertEquals(if(clip>0) minOf(2,n-2) else 0,plan.count{it<0})
                    assertEquals(fits && read!=null && n-plan.count{it<0}>=3,plan.any{it>0})
                } else {
                    val live = if (fits) fast else slow
                    assertEquals(live.filter{it!=0f},Lucid.capture(plan).toList())
                }
            }
            fun steps(xs: FloatArray) = xs.filter { it!=0f }.joinToString(" ") { it.toString().removeSuffix(".0") }.ifEmpty { "none" }
            println("SCHEDULE|$n|${mode.name}|${n.coerceAtMost(30)}|${steps(slow)}|${steps(fast)}|${steps(ring(scene,false))}|${steps(ring(scene,true))}")
        }
    }
}
