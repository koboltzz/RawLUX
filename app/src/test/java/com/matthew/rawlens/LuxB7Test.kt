// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class LuxB7Test {
    private val tele = LuxPreviewMenu(4096,3072,1080,1440)
    private val wide = LuxPreviewMenu(4080,3064,1080,1440)

    @Test fun packedGridTracksTheRealCpuCap() {
        assertEquals(listOf("408 × 306","512 × 384","512 × 384","2048 × 1536"),
            VfResolution.OPTIONS.map { tele.grid(it) })
        assertEquals(listOf("408 × 306","510 × 382","510 × 382","2040 × 1532"),
            VfResolution.OPTIONS.map { wide.grid(it) })
        assertEquals(4,VfResolution.OPTIONS.map { tele.label(it) }.distinct().size)
    }
    @Test fun displayIsNotTheInputGrid() {
        assertEquals(listOf("360 × 480","480 × 640","720 × 960","1080 × 1440"),
            VfResolution.OPTIONS.map { tele.display(it) })
        assertEquals("1080 × 1440",wide.display(1080))
        assertEquals("810 × 1080",tele.display(1080,true))
        val small = LuxPreviewMenu(4096,3072,600,800)
        assertEquals("600 × 800",small.display(1080,true))
    }
    @Test fun lockedGridIgnoresManualPresetAndIsLensSpecific() {
        for (choice in VfResolution.OPTIONS) {
            assertEquals("1024 × 768",tele.grid(choice,true))
            assertEquals("1020 × 766",wide.grid(choice,true))
            assertEquals("810 × 1080",wide.display(choice,true))
            assertEquals(tele.label(1080,true),tele.label(choice,true))
            assertTrue(wide.hint(true).contains("1020 × 766"))
        }
        assertTrue(tele.saverDescription().contains("1024 × 768"))
        assertTrue(tele.saverDescription().contains("Photo resolution"))
        assertEquals("2048 × 1536",tele.grid(1080))
    }
    @Test fun zeroCopyAndSoftwareFallbackAreDistinct() {
        val gpu = LuxPreviewMenu(4096,3072,gpu=true)
        assertEquals("682 × 512",gpu.grid(960))
        assertEquals("1024 × 768",gpu.grid(1080,true))
        val fallback = LuxPreviewMenu(4096,3072,native=false)
        assertEquals("512 × 384",fallback.grid(1080))
        assertEquals("512 × 384",fallback.grid(1080,true))
        assertNull(LuxPreviewMenu(4096,3072,bgu=true).grid(1080))
    }
    @Test fun unknownCameraDoesNotReportInventedPixelCounts() {
        val unknown = LuxPreviewMenu()
        assertNull(unknown.grid(1080))
        assertNull(unknown.display(1080))
        assertFalse(unknown.label(1080,true).contains("×"))
        assertTrue(unknown.hint(true).contains("Battery saver"))
    }
    @Test fun systemRecordingAndMergeLimitsStayInForce() {
        for (chosen in VfResolution.OPTIONS) {
            assertEquals(chosen,LuxPreviewDetail.renderEdge(chosen,false,false))
            assertEquals(VfResolution.MAX,LuxPreviewDetail.renderEdge(chosen,true,false))
            for (cap in listOf(
                VfResolution.effectiveEdge(chosen,true,false),
                VfResolution.effectiveEdge(chosen,false,true),
                VfResolution.effectiveEdge(chosen,false,false,true))) {
                assertEquals(cap,LuxPreviewDetail.renderEdge(cap,true,true))
            }
        }
    }
}
