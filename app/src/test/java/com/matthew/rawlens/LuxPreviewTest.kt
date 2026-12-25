// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class LuxPreviewTest {
    @Test fun onscreenCropAndLoupeRoundTrip() {
        for (box in listOf(698, 933, 1440, 1920)) for (pixels in listOf(640, 1080, 1920, 4096)) {
            for (factor in listOf(1f, 1.5f, 2f)) {
                val axis = LuxPreviewAxis((1f - factor) * box / 2f, box * factor, pixels)
                assertEquals(pixels / 2, axis.toBuffer(box / 2f))
                assertEquals((pixels * (1f - 1f / factor) * .5f + .5f).toInt(), axis.toBuffer(0f))
                assertEquals(pixels, axis.toBuffer(0f) + axis.toBuffer(box.toFloat()))
                for (i in 0..100) {
                    val screen = i * box / 100f
                    val buffer = axis.toBuffer(screen)
                    assertTrue(abs(axis.toScreen(buffer) - screen) <= .501f * box * factor / pixels)
                    assertEquals(axis.toScreen(buffer), LuxPreviewAxis.zoom(buffer * box.toFloat() / pixels, box, factor), .001f)
                }
            }
        }
    }

    @Test fun touchAndFaceProjectionIncludeOffAxisCrop() {
        for (factor in listOf(1f, 1.5f, 2f)) for (box in listOf(700, 930)) {
            val left = LuxPreviewAxis.zoom(-50f, box, factor)
            val right = LuxPreviewAxis.zoom(box + 50f, box, factor)
            for (point in listOf(0f, .25f, .5f, .9f, 1f)) {
                val screen = point * box
                val normalized = (screen - left) / (right - left)
                assertEquals(screen, LuxPreviewAxis.zoom(normalized * (box + 100) - 50, box, factor), .001f)
            }
        }
    }

    @Test fun queuedPhotosUseTheSaverModeOfTheJobActuallyInProgress() {
        val q = LuxQueue()
        val a = q.admit(6)
        val b = q.admit(8)
        q.start(a,true)
        assertEquals(true,q.snapshot { 0 }?.saver)
        q.finish(a)
        q.start(b,false)
        assertEquals(false,q.snapshot { 0 }?.saver)
        q.finish(b)
        assertNull(q.snapshot { 0 })
    }

    @Test fun saverMessageOnlyOnMerges() {
        val state = LuxQueue.State(2, 4, 41, 36)
        assertEquals("RawLUX ${BuildConfig.VERSION_NAME} · Processing photos", LuxMergeNotice.title(null, true))
        assertEquals("RawLUX ${BuildConfig.VERSION_NAME} · Merging photos", LuxMergeNotice.title(state, false))
        assertEquals("RawLUX ${BuildConfig.VERSION_NAME} · Battery Saver", LuxMergeNotice.title(state, true))
        assertEquals(state.detail, LuxMergeNotice.detail(state, false))
        assertFalse(LuxMergeNotice.detail(null, true).contains("Slower"))
        assertEquals("Slower merge · 2/4 · 41% · Queue 36%", LuxMergeNotice.detail(state, true))
        assertEquals("Slower merge · 41%", LuxMergeNotice.detail(LuxQueue.State(1,1,41,41), true))
    }
}
