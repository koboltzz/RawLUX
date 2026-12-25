// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class X9uTest {
    private val st = SettingsBackup.fromJson(File("assets/" + X9uDefaults.ASSET).readText())
    private val m = st.getValue(SettingsBackup.STORE_MAIN)
    private val lkr = MfsrSettings.fromPreferences(m)
    private val mode = CaptureExposureMode.entries[m["capture_exposure_mode"] as Int]
    private val base = SensorExposure(400, 10_000_000L)
    private fun shots(n: Int = 6, s: MfsrSettings = lkr, b: SensorExposure? = base,
                      capture: CaptureExposureMode = mode, craw: Boolean = false, night: Boolean = false) =
        X9uBurst.forward(capture,s,n,b,craw,night)

    @Test fun sixFrameBoost() {
        assertEquals(true, m[X9uBurst.KEY_ADAPTIVE])
        assertEquals(.6f, lkr.lkrDenoiseStrength, .00001f)
        assertFalse(lkr.lkrNoPrior)
        val v = X9uBurst.tune(6, 2, lkr.lkrDenoiseStrength, true)
        assertEquals(1f, v.mu, .00001f)
        assertEquals(.3f, v.amount, .00001f)
        for (n in 2..23) {
            val f = X9uBurst.tune(n, 2, .6f, true)
            val g = X9uBurst.tune(n + 1, 2, .6f, true)
            assertTrue(f.mu >= g.mu && f.amount >= g.amount)
            assertTrue(f.mu > .6f && f.amount > 0f)
        }
    }
    @Test fun noBoostForNativeOrLongBursts() {
        val stock = X9uBurst.Tuning(.6f,0f)
        for (n in 1..36) {
            assertEquals(stock, X9uBurst.tune(n, 1, .6f, true))
            assertEquals(stock, X9uBurst.tune(n, 2, .6f, false))
            if (n !in 2..23) assertEquals(stock, X9uBurst.tune(n, 2, .6f, true))
        }
        assertEquals(X9uBurst.Tuning(3f,.45f), X9uBurst.tune(3, 2, 3f, true))
    }
    @Test fun eightEvenInJpegAndAfterResolutionSwitch() {
        for (f in CaptureFormat.entries) for (z in listOf(LkrZoom.X1, LkrZoom.X1_5, LkrZoom.X2))
            for (full in listOf(true,false)) {
                val s=lkr.copy(lkrZoom=z).withSuperResolution2x(full)
                assertEquals(full, s.superResolution2x)
                val n=ZslPolicy.zslSelectedFrameCountFor(HdrPlusSettings(),m["raw_zsl_frame_count"] as Int,f,s)
                assertEquals(8,n)
                assertArrayEquals(floatArrayOf(2f,-2f,0f,0f,0f,0f,0f,0f),shots(n,s),0f)
                assertEquals(1,ZslPolicy.availabilitySlotCountFor(HdrPlusSettings(),n,f,s))
                assertEquals("LK-R\n8 frames",s.quickText(MfsrEngine.LKR,n,0,true,false,false))
            }
        assertEquals(LkrZoom.X1,LkrZoom.X1.nextZoom().nextZoom().nextZoom())
        assertNull(LkrZoom.X1.crop(4096,3072))
        assertArrayEquals(intArrayOf(1024,768,2048,1536),LkrZoom.X2.crop(4096,3072))
    }
    @Test fun startup() {
        assertEquals(CaptureExposureMode.PROGRAM,mode)
        assertEquals(true,m["dynamic_exposure"])
        assertEquals(false,m["raw_zero_shutter_lag"])
        assertEquals("2",m["last_camera_id"])
        assertEquals(8,m["raw_zsl_frame_count"])
        assertEquals(6,X9uDefaults.initialValue("raw_zsl_frame_count",8,false))
        assertEquals(8,X9uDefaults.initialValue("raw_zsl_frame_count",8,true))
        assertFalse(m[LuxGyro.KEY] == true || m[LuxMotion.KEY] == true)
        assertTrue(lkr.isOn(MfsrEngine.LKR))
        assertEquals(LkrHdrMode.X9U,lkr.lkrHdr)
        assertTrue(lkr.lkrFullRes && lkr.lkrZoom == LkrZoom.X1)
        assertTrue(lkr.lkrHighlightRecovery && !lkr.keepSourceBurst)
        assertEquals("JPEG",m["capture_format"])
        assertEquals(true,m["jpeg_ultra_hdr"])
        assertEquals(lkr,MfsrSettings.fromPreferences(lkr.toPreferences()))
        assertEquals(st, SettingsBackup.fromJson(SettingsBackup.toJson(st)))
    }
    @Test fun agx() {
        assertEquals(PhotoToneMapper.AGX, PhotoToneMapper.fromPreference(m["jpeg_tone_mapper"] as String))
        val r=X9uDefaults.agx(JpegOutputSettings())
        assertEquals(r.agxLook.name,m["jpeg_agx_look"])
        assertEquals(r.agxPurityBoost,m["jpeg_agx_purity"])
        assertEquals(r.agxContrast,m["jpeg_agx_contrast"])
        assertEquals(1.50f, r.agxContrast, 0f)
        assertEquals(r.highlightShoulder,m["jpeg_highlight_shoulder"])
        assertEquals(.75f, r.highlightShoulder, 0f)
        val restored = X9uDefaults.agx(r.copy(highlightShoulder = .1f, highlightRecovery = .22f))
        assertEquals(.75f, restored.highlightShoulder, 0f)
        assertEquals(.22f, restored.highlightRecovery, 0f)
        assertEquals(r.agxSaturation,m["jpeg_agx_saturation"])
        assertEquals(r.agxShadowEv,m["jpeg_agx_shadow_ev"])
        assertEquals(r.agxHighlightEv,m["jpeg_agx_highlight_ev"])
        assertEquals(r.agxGamutCompression,m["jpeg_agx_gamut"])
        assertEquals(r.agxHuePreservation,m["jpeg_agx_hue"])
    }
    @Test fun realCameraProfiles() {
        assertEquals(setOf("3","2","4","5"),m["selected_lens_ids"])
        assertEquals("3,2,4,5",m["lens_switcher_order"])
        val v=st.getValue("rawlens_vendor_keys")
        assertEquals(setOf("profile_2","profile_4","profile_5"),v.keys)
        assertEquals("[]",st.getValue("rawlens_virtual_lenses")["lenses"])
        for (k in v.keys) {
            val p=VendorKeyProfile.fromJson(v[k] as String,true)
            val e=p.entries.single()
            assertTrue(e.enabled)
            assertEquals("android.lens.opticalStabilizationMode",e.name)
            assertEquals("0",e.value)
            assertEquals("request",e.scope.id)
        }
        val ae=st.getValue("rawlens_program_ae_v2")
        assertEquals(4,ae.size)
        for ((id,bias) in mapOf(2 to -.55f,3 to -.2f,4 to -.55f,5 to -.2f)) {
            val p=ProgramAeProfile.fromJson(ae["profile_$id"] as String)
            assertEquals(bias,p.evBias,.00001f)
            assertEquals(66_666_666L,p.shutterMaxNanos)
            assertFalse(p.useAutoSafeShutter)
        }
    }
    @Test fun bracketsEveryPressAndAlwaysKeepsTwoBases() {
        val wanted=floatArrayOf(2f,-2f,0f,0f,0f,0f)
        for (ms in listOf(1L,5L,40L,66L))
            assertArrayEquals(wanted,shots(b=SensorExposure(200,ms*1_000_000)),0f)
        assertArrayEquals(wanted,shots(capture=CaptureExposureMode.AUTO),0f)
        assertArrayEquals(wanted,shots(capture=CaptureExposureMode.ZSL),0f)
        assertArrayEquals(floatArrayOf(-2f,2f),LkrHdrDecision.decide(lkr.lkrHdr,null,0.0,false,6).evs,0f)
        assertArrayEquals(floatArrayOf(0f,0f),shots(2),0f)
        assertArrayEquals(floatArrayOf(-2f,0f,0f),shots(3),0f)
        for (n in 4..30) {
            val f=shots(n)
            assertEquals(n-1-(n+23)/24,f.count { it==0f })
            assertEquals(-2f,f[1])
            assertEquals(+2f,f[0])
        }
    }
    @Test fun avoidsUnrelatedModes() {
        for (a in listOf(shots(s=lkr.copy(lkrHdr=LkrHdrMode.OFF)),shots(s=lkr.copy(enabled=false)),
            shots(s=lkr.copy(engine=MfsrEngine.MFSR)),shots(b=null),shots(craw=true),shots(night=true),
            shots(capture=CaptureExposureMode.MANUAL),shots(capture=CaptureExposureMode.SHUTTER_PRIORITY)))
            assertArrayEquals(FloatArray(6),a,0f)
    }
    @Test fun deepUsesOriginalStops() {
        assertArrayEquals(floatArrayOf(1.5f,-3f,-6f,0f,0f,0f),shots(s=lkr.copy(lkrHdr=LkrHdrMode.ON)),0f)
    }
    @Test fun sensorHonoursLimits() {
        val t=100_000L..400_000_000L
        val s=50..6400
        assertEquals(SensorExposure(400,2_500_000L),X9uBurst.sensor(base,-2f,t,s))
        assertEquals(SensorExposure(400,40_000_000L),X9uBurst.sensor(base,2f,t,s))
        assertEquals(SensorExposure(400,266_666_664L),X9uBurst.sensor(SensorExposure(400,66_666_666L),2f,t,s))
        assertEquals(SensorExposure(200,100_000L),X9uBurst.sensor(SensorExposure(400,200_000L),-2f,t,s))
        assertEquals(SensorExposure(50,100_000L),X9uBurst.sensor(SensorExposure(50,200_000L),-2f,t,s))
        assertEquals(SensorExposure(400,400_000_000L),X9uBurst.sensor(SensorExposure(400,110_000_000L),2f,t,s))
    }
    @Test fun handlesOutOfOrderAndLostFrames() {
        val ev=shots()
        for(mask in 1..63) {
            val ids=(5 downTo 0).filter { (mask shr it) and 1 == 1 }
            val (order,tail)=X9uBurst.arrange(ids,{it},{ev[it]})
            assertEquals(listOf(2,3,4,5,1,0).filter { it in ids },order)
            assertEquals(ids.count{it==0 || it==1},tail)
            assertTrue(order.dropLast(tail).all{ev[it]==0f})
            assertTrue(order.takeLast(tail).all{ev[it]!=0f})
        }
    }
    @Test fun distinguishSensorFromMergeOrder() {
        val merge=listOf(1f,1f,1f,1f,.25f,4f)
        val chronological=listOf(4f,.25f,1f,1f,1f,1f)
        val report=X9uBurst.receipt("2",6,merge,true,chronological)
        assertTrue(report.contains("Capture order: +2.0  -2.0  0  0  0  0 EV"))
        assertTrue(report.contains("Merge order: 0  0  0  0  -2.0  +2.0 EV"))
    }
    @Test fun actualSensorReadback() {
        assertNull(X9uBurst.energy(0L,400))
        assertNull(X9uBurst.energy(1000L,null))
        val values=X9uBurst.arrange(shots().toList(),{0},{it}).first.map { val e=X9uBurst.sensor(base,it,1000L..300_000_000L,50..6400)
            X9uBurst.energy(e.exposureNanos,e.iso) }
        assertTrue(LkrMerge.isBracket(values.filterNotNull().toFloatArray()))
        assertEquals("ID 2 · HDR · 6/6 RAW\nMerge order: 0  0  0  0  -2.0  +2.0 EV",X9uBurst.receipt("2",6,values,true))
        assertTrue(X9uBurst.receipt("5",6,List(6){1f},false).contains("No bracket"))
    }
}
