// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens
import org.junit.Assert.*
import org.junit.Test

class LucidTest {
    private val lkr=MfsrSettings(enabled=true,engine=MfsrEngine.LKR,lkrHdr=LkrHdrMode.X9U)
    private fun schedule(n:Int, mode:LkrHdrMode=LkrHdrMode.X9U) =
        X9uBurst.forward(CaptureExposureMode.PROGRAM,lkr.copy(lkrHdr=mode),n,SensorExposure(400,10_000_000L),false,false).toList()

    @Test fun proportionalGroups() {
        for(n in 4..59) {
            val side=(n+23)/24
            assertEquals(listOf(2f)+List(side){-2f}+List(n-1-side){0f},schedule(n))
        }
        assertEquals(listOf(2f,-2f)+List(22){0f},schedule(24))
        assertEquals(listOf(2f,-2f,0f,0f,0f,0f),schedule(6))
    }
    @Test fun window() {
        assertEquals(listOf(2f,-3f)+List(22){0f},schedule(24,LkrHdrMode.WINDOW))
        assertEquals(listOf(2f,-3f,0f,0f,0f,0f),schedule(6,LkrHdrMode.WINDOW))
        assertEquals(listOf(-3f,0f,0f),schedule(3,LkrHdrMode.WINDOW))
        assertEquals(listOf(0f,0f),schedule(2,LkrHdrMode.WINDOW))
        val s=lkr.copy(lkrHdr=LkrHdrMode.WINDOW)
        assertEquals(s.lkrHdr,MfsrSettings.fromPreferences(s.toPreferences()).lkrHdr)
    }
    @Test fun diskCapacityIncludesOutstandingOutputs() {
        val space = LuxSpace()
        val free = X9uPolicy.RESERVE + 99
        val cost = LuxSpace.Cost(55,30)
        assertTrue(space.fits(free,cost,null))
        val claim = space.reserve(cost,true)
        assertTrue(claim.compress)
        assertFalse(space.fits(free,cost,null))
        claim.staged()
        assertFalse(space.fits(free,cost,null))
        claim.done()
        claim.done()
        assertTrue(space.fits(free,cost,null))
    }
    @Test fun ramp() {
        for (iso in listOf(null,100,400)) assertEquals(0f,Lucid.chroma(iso,100),0f)
        assertEquals(.375f,Lucid.chroma(1600,75),.0001f)
        assertEquals(1f,Lucid.chroma(12700,Lucid.DEFAULT_COLOR),.0001f)
        assertEquals(0f,Lucid.chroma(12700,0),0f)
        assertEquals(1f,Lucid.chroma(12700,120),0f)
    }
    @Test fun separateSSettings() {
        val p=lkr.copy(lkrFullRes=true,lkrZoom=LkrZoom.X1_5)
        val v=p.toPreferences()
        val s=Lucid.from(v,true)
        assertFalse(s.lkrFullRes)
        assertEquals(LkrZoom.X1,s.lkrZoom)
        assertEquals(LkrZoom.X1_5,Lucid.from(v,false).lkrZoom)
        assertTrue(Lucid.from(v,false).lkrFullRes)
        assertEquals(3,Lucid.frames(24,true,true))
        assertEquals(24,Lucid.frames(24,true,false))
        assertEquals(24,Lucid.frames(24,false,true))
        assertEquals(1_000_000L,DEFAULT_SHUTTER_PRIORITY_NANOS)
        assertEquals("lucid_s_lkr_full_res",Lucid.pref("lkr_full_res",true))
        assertTrue(X9uBurst.forward(CaptureExposureMode.SHUTTER_PRIORITY,s,3,SensorExposure(400,1_000_000L),false,false).all { it==0f })
    }
    @Test fun profileIsolation() {
        val main=SettingsBackup.STORE_MAIN
        for(k in listOf("lens_setup_complete","lens_switcher_names","selected_lens_ids","last_camera_id","raw_stream_mode")) {
            assertFalse(Lucid.allow(main,k,false))
            assertTrue(Lucid.allow(main,k,true))
        }
        for(k in listOf("jpeg_tone_mapper","jpeg_agx_contrast","lkr_hdr","raw_zsl_frame_count")) assertTrue(Lucid.allow(main,k,false))
        assertFalse(Lucid.allow("rawlens_vendor_keys","profile_2",false))
        assertEquals("oppo_x9u_standard",DeviceLensProfiles.matching("CPH2841").single().id)
        assertEquals("oppo_x8u",DeviceLensProfiles.matching("PKJ110").single().id)
        assertTrue(DeviceLensProfiles.matching("unknown").isEmpty())
    }
    private fun sample(level:Float, energy:Float=1f, detail:Float=.02f) =
        LucidSelection.Sample(FloatArray(LucidSelection.W*LucidSelection.H){level},energy,detail)
    @Test fun rejectUnrelatedScene() {
        val shots=List(5){sample(.067f)}+sample(.7f)
        assertEquals((0..4).toList(),LucidSelection.choose(shots))
        assertEquals(listOf(1,2,3),LucidSelection.choose(listOf(sample(.6f))+List(3){sample(.05f)}))
    }
    @Test fun hdrTailsAndMotion() {
        val group=List(4){sample(.12f)}+sample(.03f,.25f)+sample(.48f,4f)
        assertEquals((0..5).toList(),LucidSelection.choose(group))
        assertEquals((0..5).toList(),LucidSelection.choose(group+sample(.48f,4f,.004f)))
    }
    @Test fun ambiguousAndTinyBurstsSurvive() {
        val shots=listOf(sample(.001f),sample(.001f),sample(.99f),sample(.97f))
        assertEquals(shots.indices.toList(),LucidSelection.choose(shots))
        assertEquals(listOf(0,1),LucidSelection.choose(listOf(sample(.06f),sample(.88f))))
    }
}
