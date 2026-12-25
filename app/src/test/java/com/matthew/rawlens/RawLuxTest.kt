// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class RawLuxTest {
    @Test fun queuedPhotosSurviveNewStatusReader() {
        val q = LuxQueue()
        val ids = List(8) { q.admit(6) }
        q.start(ids[0])
        q.advance(ids[0], 5)
        val before = q.snapshot { 50 }!!
        assertEquals(41, before.photo)
        assertEquals(5, before.queue)
        // The gallery may cause an interval with no subscribers.
        val after = q.snapshot { 75 }!!
        assertEquals(59, after.photo)
        assertEquals(7, after.queue)
        assertTrue(after.hideStatus("READY"))
        assertFalse(after.hideStatus("CONTINUOUS AF"))
        assertFalse(after.hideStatus("CAPTURE ERROR"))
        assertEquals("1/8  59% · Queue 7%", after.compact)
        q.finish(ids.first())
        q.start(ids[1])
        q.advance(ids[1], 90)
        val next = q.snapshot { error("Unexpected tile read after merge") }!!
        assertEquals(2, next.index)
        assertEquals(23, next.queue)
        for (i in 1..7) {
            q.finish(ids[i])
            if (i < 7) q.start(ids[i+1])
        }
        assertNull(q.snapshot { 0 })
    }

    @Test fun rejectionAndErrorDoNotStrandQueueOrOvercount() {
        val q = LuxQueue()
        val first = q.admit(6)
        q.start(first)
        q.advance(first, 5)
        val refused = q.admit(6)
        q.finish(refused, rejected = true)
        q.finish(refused, rejected = true)
        assertEquals(LuxQueue.State(1,1,77,77), q.snapshot { 100 })
        assertEquals(77, q.snapshot { 20 }!!.photo)
        q.finish(first)
        val new = q.admit(6)
        q.start(new)
        q.finish(first)
        assertEquals(LuxQueue.State(1,1,1,1), q.snapshot { 50 })
        q.finish(new)
        assertNull(q.snapshot { 0 })
    }

    @Test fun phaseAndQueueTrackSeparateDenominators() {
        val q = LuxQueue()
        val a = q.admit(6)
        q.start(a)
        q.advance(a,82)
        val b = q.admit(6)
        assertEquals(LuxQueue.State(1,2,82,41),q.snapshot { 0 })
        q.finish(a)
        assertEquals(LuxQueue.State(2,2,0,50),q.snapshot { 0 })
        q.start(b)
        q.advance(b,95)
        assertEquals(LuxQueue.State(2,2,95,97),q.snapshot { 0 })
        q.finish(b)
        assertNull(q.snapshot { 0 })
    }

    @Test fun jpegControlsStaySeparateFromRawDenoise() {
        assertEquals(0.6f, LucidDenoise.strength(LucidDenoise.BASE.home), .00001f)
        assertEquals("99%", LucidDenoise.QUALITY.valueText(98))
        assertEquals("1%", LucidDenoise.QUALITY.valueText(0))
        assertEquals("100%", LucidDenoise.QUALITY.valueText(99))
        assertArrayEquals(floatArrayOf(.75f,.75f,0f,0f), LuxJpeg(75).strengths(16000),.00001f)
        assertArrayEquals(floatArrayOf(1f,1f,0f,0f), LuxJpeg().strengths(16000),.00001f)
        assertArrayEquals(FloatArray(4), LuxJpeg().strengths(200),0f)
        assertArrayEquals(floatArrayOf(0f,0f,0f,.45f), LuxJpeg(0,100,45).strengths(null),.00001f)
        assertArrayEquals(floatArrayOf(0f,0f,1f,0f), LuxJpeg(0,100,0).strengths(16000),.00001f)
        assertArrayEquals(floatArrayOf(0f,0f,0f,1f), LuxJpeg(0,100,100).strengths(1600),.00001f)
    }

    @Test fun highIsoRampIsMonotonicAndClamped() {
        var previous = FloatArray(4)
        for (iso in listOf(0,100,400,800,1599,1600,3200,6400,12800,16000,51200)) {
            val current = LuxJpeg(150,150,150).strengths(iso)
            for(i in 0..3) {
                assertTrue(current[i] in previous[i]..1f)
                previous[i] = current[i]
            }
        }
        assertArrayEquals(FloatArray(4), LuxJpeg(-1,-1,-1).strengths(16000),0f)
    }

    @Test fun revisionStaysLastWithLutAndFileGrouping() {
        val jpeg = CaptureFileNames.fileName(100L, CaptureFileNames.TYPE_LKR, "jpg")
        assertTrue(jpeg.endsWith("_LK-R${CaptureFileNames.REVISION}.jpg"))
        assertTrue(CaptureFileNames.withLutName(jpeg,"Test LUT.cube").endsWith("_LK-R_Test-LUT${CaptureFileNames.REVISION}.jpg"))
        assertTrue(CaptureFileNames.singleDng(100L).endsWith("${CaptureFileNames.REVISION}.dng"))
        assertTrue(CaptureFileNames.fileName(100L, "F02","jxl").endsWith("_F02${CaptureFileNames.REVISION}.jxl"))
        assertTrue(CaptureFileNames.burstCraw(100L).endsWith("_BURST.craw"))
        assertEquals("old_test.jpg",CaptureFileNames.withLutName("old.jpg","test"))
    }

    @Test fun lensKeysDoNotCrossOverToOtherRoutes() {
        val base = LensOption("2", "3x", true)
        val custom = base.copy(readout = VirtualLens.settingsKeyOf("S2"))
        val custom2 = base.copy(readout = VirtualLens.settingsKeyOf("S3"))
        assertEquals("2",base.profileKey())
        assertEquals("virtual:S2",custom.profileKey())
        assertNotEquals(custom.profileKey(),custom2.profileKey())
        assertEquals("2",base.copy(readout="50mp").profileKey())
    }
}
