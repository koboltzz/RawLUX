// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class LuxB27Test {
    @Test fun onlyAnEarlyMeasuredShortMatchesTheNormalStack() {
        val ref = LuxMotion.Sample(500000000,60000000,400)
        val normals = listOf(ref,ref.copy(stamp=560000000),ref.copy(stamp=620000000))
        val early = ref.copy(stamp=492500000,duration=7500000)
        val g = requireNotNull(LuxMotion.guide(normals + early))
        assertEquals(3,g.index)
        assertEquals(-.5625f,g.dt,1e-6f)
        assertEquals(.125f,g.signal,1e-6f)
        assertNotNull(LuxMotion.guide(normals + early.copy(duration=937500)))
        assertNull(LuxMotion.guide(normals.take(2)+early))
        assertNull(LuxMotion.guide(normals+early.copy(stamp=100000000)))
        assertNull(LuxMotion.guide(normals+early.copy(stamp=520000000)))
        assertNull(LuxMotion.guide(normals+early.copy(iso=75)))
        assertNull(LuxMotion.guide(normals+early.copy(duration=120000000)))
        assertNull(LuxMotion.guide(normals+early+early))
        assertNull(LuxMotion.guide(normals+listOf(null,early)))
        assertNull(LuxMotion.guide(normals+ref))
    }

    @Test fun shortSupportRejectsTruncationAndOutOfBoundsCrop() {
        org.junit.Assume.assumeTrue(System.getProperty("rawLuxNativeScoringTest") == "1")
        val b=ByteBuffer.allocateDirect(256*256*2)
        val grid=ByteBuffer.allocateDirect(8*8*12)
        val mask=ByteBuffer.allocateDirect(64)
        fun support(x: Int=0, frame: ByteBuffer=b, out: ByteBuffer=mask) =
            LuxMotionNative.support(b,frame,256,256,512,0,x,0,256,256,-.5625f,.125f,64f,1023f,grid,out)
        assertEquals(0,support())
        assertEquals(-1,support(2))
        assertEquals(-1,support(frame=mask))
        assertEquals(-1,support(out=ByteBuffer.allocateDirect(63)))
    }

    @Test fun ntrlResponseIsFiniteAndPreservesTheTransformSettings() {
        assertEquals(107811,LuxNtrl.nodes.size)
        val black=LuxNtrl.map(floatArrayOf(0f,0f,0f),false)
        for(v in black)assertEquals(.00069648f/12.92f,v,1e-7f)
        for(gamut in listOf(false,true)) for(i in 0..127) {
            val result=LuxNtrl.map(floatArrayOf(i/64f,i/100f,i*4f),gamut)
            assertTrue(result.all { it.isFinite() && it in 0f..1.00001f })
        }
        val s=JpegOutputSettings(toneMapper=PhotoToneMapper.NTRL)
        val changed=s.copy(toneLook=ToneLookSettings(ntrlExposureEv=1f,ntrlContrast=1.2f,ntrlSaturation=.9f))
        val input=floatArrayOf(.18f,.18f,.18f)
        val a=AgxDisplayTransform.acescgToOutputLinearSrgb(input,s)
        val b=AgxDisplayTransform.acescgToOutputLinearSrgb(input,changed)
        assertTrue(b[1]>a[1])
        assertEquals(2f,ToneLook.values(changed)[8],1e-5f)
        assertEquals(1f,ToneLook.values(changed.copy(toneMapper=PhotoToneMapper.ACES_2))[8],1e-5f)
        assertEquals(changed.toneLook,X9uDefaults.agx(changed).toneLook)
        assertEquals(0f,ToneLookSettings(ntrlExposureEv=Float.NaN).bounded().ntrlExposureEv,0f)
        assertEquals(5,PhotoToneMapper.fromPreference("NTRL").shaderMode)
    }

    @Test fun relocatedControlsResolveToTheirVisiblePages() {
        assertEquals(4,LuxSettingsSearch.find("Separate DNG brackets",emptyList()).single().page)
        assertEquals(3,LuxSettingsSearch.find("Manual EV brackets",emptyList()).single().page)
        assertEquals(1,LuxSettingsSearch.find("NTRL contrast",emptyList()).single().page)
        assertEquals("AgX profile",LuxSettingsSearch.find("OPPO X9U",emptyList()).single().title)
    }
}
