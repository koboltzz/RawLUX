// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Test
import org.junit.Assert.*

class LuxB26Test {
    @Test fun rotatedPagesStayInTheInsetSafeRectangle() {
        for (size in listOf(320 to 568,360 to 800,411 to 891,540 to 1024,840 to 960,860 to 420)) {
            for ((l,t,r,b) in listOf(listOf(0,0,0,0), listOf(0,38,10,26),listOf(14,32,0,208))) {
                val w=size.first-l-r
                val h=size.second-t-b
                for (d in -720..720 step 90) {
                    val space=LuxMenuGeometry.space(w,h,d)
                    assertEquals(d%180!=0,space.quarter)
                    val page=LuxMenuGeometry.center(l,t,w,h,space.w,space.h)
                    val pw=if (space.quarter) page.height else page.width
                    val ph=if (space.quarter) page.width else page.height
                    assertEquals(w,pw)
                    assertEquals(h,ph)
                    // Pivot is the centre of the child. Bound rounding to half a pixel.
                    assertTrue(kotlin.math.abs(2*page.left+page.width-(2*l+w))<=1)
                    assertTrue(kotlin.math.abs(2*page.top+page.height-(2*t+h))<=1)
                }
            }
        }
    }

    @Test fun longNoticesFitAtThePhotographersBottomEdge() {
        for (d in listOf(90,270,-90,-270)) for(w in listOf(320,393,600,1080)) {
            val a=50
            val b=50+w*4/3
            val labelW=b-a-114
            for (labelH in listOf(30,46,68)) {
                val pos=LuxMenuGeometry.notice(w,a,b,labelW,labelH,d,12)
                val x=pos.left+labelW/2
                val y=pos.top+labelH/2
                assertTrue(y-labelW/2>=a+56)
                assertTrue(y+labelW/2<=b-56)
                if ((d+360)%360==90) assertEquals(w-12,x+labelH/2)
                else assertEquals(12,x-labelH/2)
            }
        }
    }

    @Test fun searchForEitherLookPointsAtTheVisibleSelector() {
        for (text in listOf("AgX Base","RawLUX Calibrated · OPPO X9U","AgX profile")) {
            val item=LuxSettingsSearch.find(text,emptyList()).single()
            assertEquals(1,item.page)
            assertEquals("AgX profile",item.title)
        }
    }

    @Test fun profilesPreserveOutputAndCustomChoices() {
        val s=JpegOutputSettings(jpegQuality=91,ultraHdr=false)
        val a=X9uDefaults.agx(s)
        val b=X9uDefaults.base(a)
        assertEquals("RawLUX Calibrated · OPPO X9U",X9uDefaults.profileName(a))
        assertEquals("AgX Base",X9uDefaults.profileName(b))
        assertEquals("Custom",X9uDefaults.profileName(a.copy(agxContrast=1.42f)))
        assertEquals(a,X9uDefaults.agx(b))
        assertEquals(s.copy(toneMapper=PhotoToneMapper.AGX),b)
        assertEquals(1.5f,a.agxContrast,0f)
        assertEquals(.75f,a.highlightShoulder,0f)
        assertEquals(91,a.jpegQuality)
        assertFalse(a.ultraHdr)
        for ((key,cal) in mapOf("jpeg_agx_contrast" to 1.5f,"jpeg_agx_saturation" to 1.08f,
                "jpeg_agx_purity" to 0f,"jpeg_highlight_shoulder" to .75f)) {
            assertEquals(cal,X9uDefaults.initialValue(key,cal,true))
            assertEquals(1f,X9uDefaults.initialValue(key,cal,false))
        }
        assertEquals(96,X9uDefaults.initialValue("jpeg_quality",96,false))
    }
}
