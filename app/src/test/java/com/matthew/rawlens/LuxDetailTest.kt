// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class LuxDetailTest {
    private val lens = MfsrSettings(enabled=true, engine=MfsrEngine.LKR,
        lkrFullRes=true, lkrHdr=LkrHdrMode.WINDOW)
    private val base = SensorExposure(4935, 60_000_000L)
    private val p = CaptureExposureMode.PROGRAM

    @Test fun strongReplacesDetailAndKeepsTwoNormalFramesAndTheSelectedBudget() {
        for (n in 2..59) {
            val prefix = when (n) {
                2 -> emptyList()
                3 -> listOf(-3f)
                else -> listOf(2f) + List((n+23)/24){ -3f }
            }
            val planned = prefix + List(n-prefix.size) { 0f }
            for (mode in listOf(p,CaptureExposureMode.AUTO,CaptureExposureMode.ZSL)) {
                val ev = X9uBurst.forward(mode,lens.copy(lkrFullRes=false),n,base,false,false)
                assertEquals(planned, ev.toList())
            }
            val zsl = LkrHdrDecision.decide(LkrHdrMode.WINDOW,null,0.0,false,n).evs
            assertEquals(prefix, Lucid.capture(zsl).toList())
            assertTrue(n - zsl.size >= 2)
            val title = LuxBurstInfo.label(n,lens.copy(lkrFullRes=false),p,false,false)
            assertTrue(title.contains("${n-prefix.size} × 0 EV"))
        }
    }

    @Test fun matchingPhoneSceneAndSavedMode() {
        assertEquals(LkrHdrMode.WINDOW, MfsrSettings.fromPreferences(mapOf("lkr_hdr" to "DETAIL")).lkrHdr)
        val ev = X9uBurst.forward(p,lens,24,base,false,false)
        val ns = ev.map { X9uBurst.sensor(base,it,1000L..500_000_000L,50..10000).exposureNanos }
        assertEquals(listOf(240_000_000L,7_500_000L) + List(22){60_000_000L},ns)
        assertEquals(1_567_500_000L,ns.sum())
        assertEquals("STRONG\n+2/-3 EV",LucidHdrText.of(lens.lkrHdr,24).tile)
        assertTrue(LucidHdrText.choice(lens.lkrHdr,24).contains("22 standard exposures"))
        assertTrue(LucidHdrText.choice(lens.lkrHdr,6).contains("4 standard exposures"))
        assertEquals("1 × +2   1 × -3   22 × 0 EV",LuxBurstInfo.label(24,lens,p,false,false).lines()[1])
    }

    @Test fun savedDetailMigratesToStrongAndOffStaysOff() {
        for (n in 2..30) {
            fun sequence(m: LkrHdrMode) = X9uBurst.forward(p,lens.copy(lkrHdr=m),n,base,false,false).toList()
            assertEquals(List(n){0f},sequence(LkrHdrMode.OFF))
            assertEquals(sequence(LkrHdrMode.WINDOW),sequence(MfsrSettings.fromPreferences(mapOf("lkr_hdr" to "DETAIL")).lkrHdr))
        }
    }

    @Test fun outputScaleUsesTheActualSavedGridAndRespectsZoom() {
        assertEquals(2.0,luxOutputScale(4096,8192,LkrZoom.X1),0.0)
        assertEquals(1.0,luxOutputScale(4096,4096,LkrZoom.X1),0.0)
        assertEquals(1.5,luxOutputScale(4096,4096,LkrZoom.X1_5),0.0)
        assertEquals(2.0,luxOutputScale(4096,5460,LkrZoom.X1_5),0.0)
        assertEquals(2.0,luxOutputScale(4096,4096,LkrZoom.X2),0.0)
    }

    @Test fun galleryDiameterMatchesTheDialRimOnConstrainedAndWideLayouts() {
        for (d in listOf(1f, 1.7f, 2.625f, 3f, 3.5f)) for (dp in 36..92) {
            val side = (dp*d).toInt()
            val r = CaptureFace.radius(side,d)
            val face = CaptureFace.diameter(side,d)
            assertTrue(face in 1..side)
            assertTrue(abs(face - (2*r + r/28f)) <= 0.501f)
        }
    }
}
