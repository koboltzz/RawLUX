// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class RawLuxChromaTest {
    @Test fun upperRangeRequiresHighIsoAndUpperSliderValues() {
        for (iso in listOf(null, 50,400,800,1600,3200,6400,8000,12800,16000,25000)) {
            for (step in 0..75) assertTrue(LuxJpeg(step).strengths(iso)[1] <= .75f)
            if (iso == null || iso <= 6400) assertTrue(LuxJpeg(100).strengths(iso)[1] <= .75f)
            if (iso != null && iso >= 12800) {
                for (step in 76..100) assertTrue(LuxJpeg(step).strengths(iso)[1] > .75f)
            }
        }
        assertEquals(100, LuxJpeg().chroma)
        assertEquals(.75f, LuxJpeg(75).strengths(16000)[1], .0001f)
        assertEquals(1f, LuxJpeg().strengths(16000)[1], .0001f)
        assertEquals(1f, LuxJpeg(100).strengths(16000)[1], .0001f)
    }

    @Test fun colorSettingCannotEnableLumaOrSharpening() {
        for (step in 0..100) {
            val a=LuxJpeg(step).strengths(16000)
            assertEquals(0f,a[2],0f)
            assertEquals(0f,a[3],0f)
        }
        assertEquals(0f,LuxJpeg(0).strengths(16000)[1],0f)
        assertEquals(0f,LuxJpeg(100).strengths(1600)[1],0f)
        assertEquals(100,LucidDenoise.CHROMA.home)
        assertTrue("75%" in LucidDenoise.CHROMA.hint)
    }
}
