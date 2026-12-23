// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class RawLuxEdgeFilterTest {
    @Test fun noEdgeCostByDefaultAndNoChangeToOtherSliders() {
        for (c in 0..100) for (iso in listOf(null, 100, 1600, 3200, 6400, 12800, 16000, 51200)) {
            val off = LuxJpeg(c, 21, 12)
            val on = off.copy(edgeCleanup = true)
            assertFalse(off.edgeCleanup)
            assertNull(off.measureEdge(true, off.strengths(iso)[1]))
            assertArrayEquals(off.strengths(iso), on.strengths(iso), 0f)
        }
        assertEquals(1f, LuxJpeg(100).strengths(16000)[1], 0f)
    }

    @Test fun enabledOnlyForLiveLkrWithHighIsoColorReduction() {
        val on = LuxJpeg(chroma = 100, edgeCleanup = true)
        for (low in listOf(null, 50, 400, 800, 1600)) assertNull(on.measureEdge(true, on.strengths(low)[1]))
        assertNull(on.measureEdge(true, on.copy(chroma = 0).strengths(16000)[1]))
        assertNull(on.measureEdge(false, 1f))
        val stats = on.measureEdge(true, on.strengths(16000)[1])
        assertEquals(2, stats!!.size)
        assertNotSame(stats, on.measureEdge(true, 1f))
    }

    @Test fun timeIsReportedSeparatelyForEachShot() {
        val on = LuxJpeg(edgeCleanup = true)
        assertEquals("", on.edgeInfo(false, null))
        assertTrue("off" in LuxJpeg().edgeInfo(true, null))
        assertTrue("skipped" in on.edgeInfo(true, null))
        assertTrue("4 affected sides in 4.2 ms" in on.edgeInfo(true, intArrayOf(4,4198)))
        assertTrue("no affected sides in <0.1 ms" in on.edgeInfo(true, intArrayOf(0,30)))
        assertFalse(" ms" in on.edgeInfo(true, intArrayOf(1,-1)))
    }
}
