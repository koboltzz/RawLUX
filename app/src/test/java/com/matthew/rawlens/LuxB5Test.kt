// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class LuxB5Test {
    @Test fun highIsUnchangedByDefault() {
        assertEquals(1920,LuxPreviewDetail.presentEdge(1080,false))
        assertEquals(1080,LuxPreviewDetail.presentEdge(1080,false,true))
        assertEquals(1080,LuxPreviewDetail.presentEdge(1080,true,false))
        for (edge in intArrayOf(480,640,960)) {
            assertEquals(edge,LuxPreviewDetail.presentEdge(edge,false,true))
            assertEquals(edge,LuxPreviewDetail.presentEdge(edge,false,false))
        }
    }

    @Test fun saverNeedsTheCorrectLayoutAndEs3() {
        for (g in listOf(VfQuadGeometry(0,0,1024,768,4),VfQuadGeometry(0,0,1020,766,4))) {
            assertTrue(LuxPreviewDetail.appSaverCells(g,true,2,true))
            assertFalse(LuxPreviewDetail.appSaverCells(g,false,2,true))
            assertFalse(LuxPreviewDetail.appSaverCells(g,true,1,true))
            assertFalse(LuxPreviewDetail.appSaverCells(g,true,2,false))
            assertFalse(LuxPreviewDetail.appSaverCells(g.copy(step=2),true,2,true))
            assertFalse(LuxPreviewDetail.appSaverCells(g.copy(width=1100),true,2,true))
        }
    }

    @Test fun reversedOrderBalancesSteadyDrift() {
        assertEquals(100,LuxPowerSamples.SECONDS)
        assertEquals(listOf(false,true,true,false),(0..3).map(LuxPowerSamples::saving))
        val r = sample(1000,910,920,1030)!!
        assertEquals(1015.0,r.high,.0001)
        assertEquals(915.0,r.saver,.0001)
        assertEquals(-9.8522,r.difference,.001)
        assertEquals(18.0,r.highFps,.01)
        assertEquals(20.0,r.saverFps,.01)
        assertTrue(r.consistent)
    }

    private fun sample(vararg ma:Int): LuxPowerSamples.Result? {
        val s=LuxPowerSamples()
        ma.forEachIndexed { index, value ->
            repeat(20) { assertTrue(s.sample(index,-value*1000,if(LuxPowerSamples.saving(index))20f else 18f)) }
            assertFalse(s.sample(index,-100,20f))
        }
        return s.result()
    }
    @Test fun noisyOrInvalidReadingsAreNotPresentedAsSavings() {
        assertNull(sample(1000,900,900))
        assertNull(sample(900,900,900,900))
        assertFalse(sample(1000,900,1050,1010)!!.consistent)
        assertFalse(sample(1000,990,1000,1010)!!.consistent)
        assertFalse(sample(1000,980,810,1010)!!.consistent)
        val r = sample(1000,1090,1110,1020)!!
        assertTrue(r.consistent && r.difference > 0)
    }
    @Test fun onlyDischargingDataAreConsidered() {
        val samples=LuxPowerSamples()
        for (x in intArrayOf(Int.MIN_VALUE,-20000001,0,300,Int.MAX_VALUE))
            assertFalse(samples.sample(0,x,20f))
        assertFalse(samples.sample(0,-123000,Float.NaN))
        assertFalse(samples.sample(-1,-123000,30f))
        assertFalse(samples.sample(0,-123000,0f))
    }

    @Test fun nextMinorFindsTheRightSource() {
        assertEquals("app.rawlux.r1_1",LuxMigration.previous("app.rawlux.r1_2"))
        assertEquals("app.rawlux.r1_9",LuxMigration.previous("app.rawlux.r1_10"))
        assertTrue(LuxMigration.older("app.rawlux.r1_9","app.rawlux.r1_10"))
        assertEquals("app.rawlux.r1_0",LuxMigration.previous("app.rawlux.r2_0"))
        assertNull(LuxMigration.previous("app.rawlux.r3_0"))
        assertNull(LuxMigration.previous("app.rawlux.r1_2.extra"))
    }

    @Test fun allStoresRoundTripAndOmittedKeysDoNotOverwrite() {
        val from = SettingsBackup.KNOWN_STORES.associateWith {
            mapOf("enabled" to true, "weight" to .25f, "index" to 3, "ev" to "preserve", "time" to 112L, "lens" to setOf("3x","10x"))
        }
        val again = SettingsBackup.fromJson(SettingsBackup.toJson(from))
        val plan = LuxMigration.plan(again, mapOf(SettingsBackup.STORE_MAIN to mapOf("future" to 123)))
        assertEquals(from,plan.values)
        assertEquals(from.size*6,plan.count)
        assertFalse(plan.values.getValue(SettingsBackup.STORE_MAIN).containsKey("future"))
        assertTrue(plan.review.any { "Adaptive Highlights" in it })
    }

    @Test fun localFocusIsGatedOnTheCurrentFrame() {
        for (src in listOf(VfGpuImport.cpuFragmentShader(true),VfGpuImport.gpuFragmentShader())) {
            assertTrue(src.contains("luxMask*=luxLocalFocus("))
            assertTrue(src.contains("smoothstep(.436,.66,ratio)"))
            assertTrue(src.indexOf("luxMask*=luxLocalFocus") < src.indexOf("mix(enc,u_luxPeak"))
            assertFalse(src.contains("u_previous"))
        }
        assertFalse(VfGpuImport.cpuFragmentShader(false).contains("luxLocalFocus"))
    }
}
