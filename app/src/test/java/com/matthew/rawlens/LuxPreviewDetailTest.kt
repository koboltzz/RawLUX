// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class LuxPreviewDetailTest {
    @Test fun bayerCoverageAndMeterStayIndependent() {
        for ((width,height) in listOf(4096 to 3072, 8192 to 6144, 4080 to 3060, 8160 to 6120)) {
            val edge = LuxPreviewDetail.linearEdge(width,height,1080,true)
            val before = RawPreviewGeometry.quadGeometry(width,height,null,1080)
            val after = RawPreviewGeometry.quadGeometry(width,height,null,edge)
            assertEquals(before.width*2, after.width)
            assertTrue(after.height*after.step <= height)
            assertTrue(after.width*after.step <= width)
            assertEquals(if (width > 6000) 4 else 2, after.step)
            assertEquals(if (width > 6000) 8 else 4, before.step)
            assertTrue(height-after.height*after.step < after.step*2)
        }
    }

    @Test fun cropAndInverseStayAlignedOnAllOrientations() {
        for (z in listOf(1f,1.5f,2f)) for (r in listOf(0,90,180,270)) for (m in listOf(false,true)) {
            for (x in listOf(0f,.2f,.5f,.82f,1f)) for (y in listOf(0f,.17f,.5f,.73f,1f)) {
                val (su,sv) = RawPreviewGeometry.sensorPoint(x,y,r,m)
                val (ux,uy) = RawPreviewGeometry.viewPoint(
                    LuxPreviewDetail.sample(su,z), LuxPreviewDetail.sample(sv,z), r,m)
                assertEquals(x,.5f+(ux-.5f)*z,1e-6f)
                assertEquals(y,.5f+(uy-.5f)*z,1e-6f)
            }
        }
        assertEquals(.25f,LuxPreviewDetail.sample(0f,2f),1e-6f)
        assertEquals(5f/6f,LuxPreviewDetail.sample(1f,1.5f),1e-6f)
    }

    @Test fun respectDisplaySettingsAndBudget() {
        for (edge in listOf(480,640,960)) assertEquals(edge,LuxPreviewDetail.linearEdge(4096,3072,edge,true))
        assertEquals(1080,LuxPreviewDetail.linearEdge(8192,6144,1080,false))
        assertEquals(1080,LuxPreviewDetail.linearEdge(16384,12288,1080,true))
        assertEquals(1080,LuxPreviewDetail.linearEdge(1920,1080,1080,true))
        assertEquals(1280,LuxPreviewDetail.maskEdge(1.5f,false))
        assertEquals(1280,LuxPreviewDetail.maskEdge(2f,false))
        assertEquals(1200,LuxPreviewDetail.maskEdge(1f,false))
        assertEquals(640,LuxPreviewDetail.maskEdge(2f,true))
    }

    @Test fun packedPhotoUsesAllCellsWithinBudget() {
        val width = 4096
        val height = 3072
        val old = RawPreviewGeometry.quadGeometry(width,height,null,VfResolution.CPU_MAX)
        assertEquals(512,old.width)
        assertEquals(384,old.height)
        val geo = RawPreviewGeometry.quadGeometry(width,height,null,
            LuxPreviewDetail.linearEdge(width,height,VfResolution.MAX,true))
        assertEquals(VfQuadGeometry(0,0,2048,1536,2),geo)
        assertTrue(LuxPreviewDetail.nativeCells(geo,true,2,true))
        assertFalse(LuxPreviewDetail.nativeCells(geo,false,2,true))
        assertFalse(LuxPreviewDetail.nativeCells(geo,true,4,true))
        assertFalse(LuxPreviewDetail.nativeCells(geo,true,2,false))
        assertFalse(LuxPreviewDetail.nativeCells(geo.copy(width=2304,height=2048),true,2,true))
        assertFalse(LuxPreviewDetail.nativeCells(old,true,2,true))
    }

    @Test fun presentationIsLimitedByTheActualViewAndByPowerPolicy() {
        val edge = LuxPreviewDetail.presentEdge(VfResolution.MAX,false)
        assertEquals(VfPresentSize.Size(1440,1920),VfPresentSize.forLayout(1440,1920,edge))
        assertEquals(VfPresentSize.Size(1264,1685),VfPresentSize.forLayout(1264,1685,edge))
        assertEquals(1080,LuxPreviewDetail.presentEdge(VfResolution.MAX,true))
        assertEquals(640,LuxPreviewDetail.presentEdge(640,false))
    }

    @Test fun maskSkipsSingleDelaysAndRecoversInSteps() {
        val budget = LuxPreviewDetail.MaskBudget()
        budget.complete(1280,98,80,100)
        budget.complete(1280,30,80,200)
        assertEquals(1280,budget.edge(2f,false,250))
        repeat(3) { budget.complete(1280,92,80,300+it*100L) }
        assertEquals(960,budget.edge(2f,false,510))
        repeat(3) { budget.complete(960,92,80,600+it*100L) }
        assertEquals(640,budget.edge(2f,false,810))
        assertEquals(960,budget.edge(2f,false,5900))
        assertEquals(1280,budget.edge(2f,false,10900))
        assertEquals(640,budget.edge(2f,true,10900))
    }

    @Test fun onlySustainedSlowFramesTriggerBackoff() {
        val load = LuxPreviewDetail.Load()
        repeat(4){load.drawn(100L*it,45,true)}
        assertTrue(load.available(400))
        load.drawn(400,10,true)
        repeat(4){load.drawn(500+50L*it,40,true)}
        assertTrue(load.available(700))
        load.drawn(700,41,true)
        assertFalse(load.available(701))
        repeat(10){load.drawn(800+50L*it,60,false)}
        assertTrue(load.available(10700))
    }
}
