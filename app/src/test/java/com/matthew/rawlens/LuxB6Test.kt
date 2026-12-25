// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class LuxB6Test {
    private fun runBlocks(reading: (Int, Int) -> Int?): LuxPowerSamples {
        val samples = LuxPowerSamples()
        repeat(LuxPowerSamples.BLOCKS) { block ->
            repeat(LuxPowerSamples.READINGS) { i ->
                assertTrue(samples.sample(block, reading(block, i),
                    if (LuxPowerSamples.saving(block)) 20f else 16f))
            }
        }
        return samples
    }

    @Test fun noCurrentStillReturnsFrameRates() {
        val s = runBlocks { _, _ -> null }
        assertNull(s.result())
        assertEquals(LuxPowerSamples.Rates(16.0,20.0),s.rates())
        assertFalse(s.sample(0,-1000000,30f))
    }

    @Test fun flatGaugeDoesNotLookLikeSavings() {
        val s = runBlocks { _, _ -> -987000 }
        assertNull(s.result())
        assertNotNull(s.rates())
    }

    @Test fun occasionalGapsDoNotChangeTheFpsAverage() {
        val s = runBlocks { b, i ->
            if (i%4 == 0) null else -1000*((if (LuxPowerSamples.saving(b)) 850 else 1000) + i%3)
        }
        val result = requireNotNull(s.result())
        assertEquals(16.0,result.highFps,0.0)
        assertEquals(20.0,result.saverFps,0.0)
        assertEquals(-15.0,result.difference,.1)
        assertTrue(result.consistent)
    }

    @Test fun sparseBlockInvalidatesOnlyCurrent() {
        val s = runBlocks { b, i ->
            if (b == 3 && i < 6) null else -900000-i
        }
        assertNull(s.result())
        assertNotNull(s.rates())
    }

    @Test fun incompleteTestDoesNotProduceAResult() {
        val s = LuxPowerSamples()
        assertFalse(s.sample(0,null,0f))
        assertFalse(s.sample(0,null,Float.NaN))
        repeat(4) { b -> repeat(19) { i -> assertTrue(s.sample(b,-200000-i,20f)) } }
        assertNull(s.rates())
        assertNull(s.result())
    }
}
