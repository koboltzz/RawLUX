// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class LuxB9Test {
    @Test fun everyCutPointDrainsExactlyOnce() {
        for (parallel in listOf(false,true)) for (n in 2..59) for (cut in 0..n) {
            val window = LuxBurstWindow(n,parallel)
            val submitted = mutableListOf<Int>()
            fun send() {
                submitted += window.next()
                assertTrue(window.submitted-window.resolved <= if (parallel) LuxBurstWindow.MAX_OUTSTANDING else 1)
            }
            send()
            while (!window.canFinish) {
                val slot = window.resolved
                if (slot == cut) window.interrupt()
                assertTrue(slot < window.submitted)
                window.started(slot+1)
                send()
                window.resolved(true)
                send()
            }
            assertEquals((0 until window.resolved).toList(),submitted)
            assertEquals(window.received,window.resolved)
            val expected = if (parallel) cut + LuxBurstWindow.LEAD else maxOf(2, cut + 1)
            assertEquals(minOf(n, expected), window.received)
            assertEquals(window.resolved, window.submitted)
            assertTrue(window.next().isEmpty())
        }
    }

    @Test fun noStartedCallbacksAndFailedFirstFrameCannotHang() {
        for (parallel in listOf(true,false)) for (n in 2..59) for (losses in 0..n) {
            val w = LuxBurstWindow(n,parallel)
            val initial = if (parallel) minOf(LuxBurstWindow.LEAD, n) else 1
            assertEquals(0 until initial,w.next())
            w.interrupt()
            while (!w.canFinish) {
                assertTrue(w.submitted > w.resolved)
                w.resolved(w.resolved >= losses)
                w.next()
            }
            val drained = minOf(n,maxOf(initial,losses+2))
            assertEquals(drained-losses,w.received)
            assertEquals(drained, w.resolved)
        }
    }

    @Test fun overlappingStartCallbacksCannotAttachTheNextShot() {
        val w = LuxBurstWindow(48,true)
        assertEquals(0..4,w.next())
        w.started(1)
        assertEquals(5..5,w.next())
        w.started(2)
        assertEquals(6..6,w.next())
        w.resolved(true,false)
        assertTrue(w.next().isEmpty())
        w.resolved(true)
        assertTrue(w.next().isEmpty())
        w.interrupt()
        w.interrupt()
        repeat(5) {
            assertFalse(w.canFinish)
            w.started(it+3)
            w.resolved(it!=1)
            assertTrue(w.next().isEmpty())
        }
        assertEquals(6,w.received)
        assertTrue(w.canFinish)
    }

    @Test fun shortFirstThenReferenceIncludingVeryEarlyPress() {
        for (stops in listOf(floatArrayOf(1.5f,-5f,-5f,0f,0f),floatArrayOf(-4f,0f,0f),
            floatArrayOf(0f,1.5f,-3f,0f))) {
            val ordered = LuxBurstWindow.shortFirst(stops)
            assertTrue(ordered[0]<0)
            assertEquals(0f,ordered[1],0f)
            assertEquals(stops.sorted(), ordered.sorted())
        }
        val w = LuxBurstWindow(10,true)
        w.interrupt() // retap already received during request construction
        assertEquals(0..1,w.next())
        w.resolved(true,false)
        assertFalse(w.canFinish)
        w.resolved(true)
        assertTrue(w.canFinish)
    }

    @Test fun lostReferenceIsReplacedBeforeRestart() {
        val w = LuxBurstWindow(10,true)
        w.interrupt()
        w.next()
        w.resolved(true,false)
        w.resolved(false)
        assertEquals(2..2,w.next())
        w.resolved(true,false)
        assertFalse(w.canFinish)
        assertEquals(3..3,w.next())
        w.resolved(true,true)
        assertTrue(w.canFinish)
    }

    @Test fun longManualShutterStaysLocked() {
        assertTrue(LuxBurstWindow.canRetap(null))
        assertTrue(LuxBurstWindow.canRetap(62_500_000L))
        assertFalse(LuxBurstWindow.canRetap(62_500_001L))
        assertFalse(LuxBurstWindow.canRetap(1_000_000_000L))
    }

    @Test fun zoomAndResolutionDoNotChangeOwnedRecipe() {
        val old = MfsrSettings(enabled=true,engine=MfsrEngine.LKR)
        assertTrue(old.nextLkrOutputOnly(old.copy(lkrZoom=LkrZoom.X1_5)))
        assertTrue(old.nextLkrOutputOnly(old.withSuperResolution2x(true)))
        assertTrue(old.nextLkrOutputOnly(old.withSuperResolution2x(true).copy(lkrZoom=LkrZoom.X2)))
        assertFalse(old.nextLkrOutputOnly(old.copy(lkrDenoiseStrength=.88f)))
        assertFalse(old.nextLkrOutputOnly(old.copy(enabled=false)))
        assertFalse(old.nextLkrOutputOnly(old.copy(engine=MfsrEngine.MFSR)))
        assertFalse(old.lkrFullRes)
        assertEquals(LkrZoom.X1, old.lkrZoom)
    }

    @Test fun focalLengthAndRealExposureGateTheWarning() {
        for (eq in listOf(14f,23f,0f,Float.NaN,Float.POSITIVE_INFINITY)) {
            assertFalse(LuxSteadyPreview.shakeRisk(eq,60_000_000L,.2f))
            assertEquals(1.03f,LuxSteadyPreview.scale(eq),0f)
        }
        for(eq in listOf(70f,230f)) {
            assertFalse(LuxSteadyPreview.shakeRisk(eq,60_000_000L,.032f))
            assertTrue(LuxSteadyPreview.shakeRisk(eq,60_000_000L,.075f))
            assertFalse(LuxSteadyPreview.shakeRisk(eq,60_000_000L,.003f))
            assertFalse(LuxSteadyPreview.shakeRisk(eq,1_000_000L,.5f))
            assertEquals(1.05f,LuxSteadyPreview.scale(eq),0f)
        }
    }

    @Test fun longBurstsRejectOnlyOutliersWithEnoughOtherFrames() {
        for (n in 2..59) {
            val v = List(n) { if (it<n/2) .805 else 1.0 }
            val normal = BurstSharpness.plan(v,2,longLkr=true)
            assertTrue(normal.order.size >= n-n/12)
            if (n<12) assertEquals(n,normal.order.size)
            assertEquals(n,BurstSharpness.plan(List(n){1.0},2,longLkr=true).order.size)
        }
        val test = listOf(.82,.83) + List(28){1.0}
        assertEquals(30,BurstSharpness.plan(test,2).order.size)
        assertEquals(28,BurstSharpness.plan(test,2,longLkr=true).order.size)
    }

    @Test fun smallClipOnlyAtLowNoiseAndTenOrMore() {
        val base = SensorExposure(100,30_000_000)
        val meter = LuxAutoHighlight.Meter(1,"4",10L,100,30_000_000L,.0009f,0f,.05f)
        fun plan(n:Int,m:LuxAutoHighlight.Meter?) =
            LuxAutoHighlight.plan(n,base,m,10L..1_000_000_000L,100..6400,false)
        assertEquals("Low clipping", plan(9,meter).reason)
        assertEquals(-5f,plan(10,meter).stops[0],0f)
        assertEquals("Low clipping",plan(10,meter.copy(noise=.11f)).reason)
        assertEquals("Noise Protection",plan(10,meter.copy(noise=.18f)).reason)
        assertTrue(plan(10,null).message.contains("Meter unavailable"))
        assertTrue(LuxAutoHighlight.decision(plan(10,meter),meter,20L).contains("clipPpm=900"))
    }

    @Test fun noMenuDuplicatesOrHardCodedBurstBuild() {
        for (q in listOf("craw live","steady viewfinder")) {
            assertEquals(0,LuxSettingsSearch.find(q,emptyList()).single().page)
        }
        assertEquals(5,LuxSettingsSearch.find("local noise reduction",emptyList()).single().page)
        val suffix = BuildConfig.VERSION_NAME.replace('.','_').replace('-','_')
        for (n in listOf(1,6,10,48,59)) for(ext in listOf("jpg","dng","jxl"))
            assertTrue(CaptureFileNames.fileName(5L,"LK-R",ext,n).endsWith("_N${n}_$suffix.$ext"))
    }
}
