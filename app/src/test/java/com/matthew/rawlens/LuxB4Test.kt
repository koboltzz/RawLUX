// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*
import java.io.IOException
import com.matthew.rawlens.LuxPreviewRecovery.Action.*

class LuxB4Test {
    private val main = SettingsBackup.STORE_MAIN
    private val raw = RawFormatPreferenceStore.PREFS_NAME

    @Test fun noRetryLoopDuringPersistentStarvation() {
        val guard = LuxPreviewRecovery()
        val states = (0L..100000L step 1000L).map { guard.poll(it,true,true) }
        assertEquals(listOf(7,21),states.indices.filter { states[it] == REOPEN })
        assertEquals(CLEAR, states[4])
        assertEquals(RETRY, states[5])
        assertEquals(RETRY, states.last())
    }

    @Test fun captureAndBackgroundDoNotBuildUpRetries() {
        val guard = LuxPreviewRecovery()
        assertEquals(CLEAR,guard.poll(0,true,true))
        assertEquals(CLEAR,guard.poll(8000,false,true))
        assertEquals(CLEAR,guard.poll(30000,true,true))
        assertEquals(REOPEN,guard.poll(37000,true,true))
        assertEquals(CLEAR,guard.poll(99000,false,true))
    }

    @Test fun manualRetryAndSingleFrameCannotCauseLoop() {
        val g = LuxPreviewRecovery()
        g.manual(0)
        assertEquals(RETRY,g.poll(14000,true,true))
        g.poll(15000,true,false)
        g.poll(16000,true,true)
        assertEquals(RETRY,g.poll(90000,true,true))
        g.poll(91000,true,false)
        g.poll(95000,true,false)
        g.poll(96000,true,true)
        assertEquals(REOPEN,g.poll(103000,true,true))
    }

    @Test fun densePreviewKeepsBudgetForCameraCallbacks() {
        assertEquals(36L,LuxPreviewDetail.interval(20,27,true))
        assertEquals(54L,LuxPreviewDetail.interval(20,27,false))
        assertEquals(68L,LuxPreviewDetail.interval(20,34,true))
        assertEquals(66L,LuxPreviewDetail.interval(66,21,true))
        assertEquals(20L,LuxPreviewDetail.interval(20,9,true))
    }

    @Test fun inputRateIsSeparateFromRenderRateAndResetsBetweenSessions() {
        val c = LuxPreviewDetail.Cadence()
        repeat(9) { c.frame(1_000_000_000L + it*62_500_000L) }
        assertEquals(16f,c.fps,.0001f)
        c.frame(3_000_000_000L)
        assertEquals(0f,c.fps,0f)
        repeat(10) { c.frame(3_050_000_000L + it*50_000_000L) }
        assertEquals(20f,c.fps,.0001f)
        c.frame(1_500_000L)
        assertEquals(0f,c.fps,0f)
    }

    @Test fun rawPeakingUsesCurrentImageOnly() {
        for (src in listOf(VfGpuImport.cpuFragmentShader(true),VfGpuImport.gpuFragmentShader())) {
            assertTrue(src.contains("u_luxPeak"))
            assertTrue(src.contains("luxMask=luxEdge"))
            assertTrue(src.indexOf("enc=mix(enc,u_luxPeak") > src.indexOf("enc = photoCube(enc)"))
            assertFalse(src.contains("@OUT@"))
        }
        assertFalse(VfGpuImport.cpuFragmentShader(false).contains("luxMask"))
    }

    @Test fun releaseOrderChecksNumericRevisionsAndRejectsOtherCallers() {
        assertTrue(LuxMigration.older("app.rawlux.r1_9","app.rawlux.r1_10"))
        assertTrue(LuxMigration.older("app.rawlux.r1_9999","app.rawlux.r2_0"))
        listOf("app.rawlux.r1_1","app.rawlux.r1_0","app.rawlux.r1_01","app.rawlux.r1_2.debug",
            "x.app.rawlux.r2_0","app.rawlux.r2_0.fake","app.rawlux.r2_000","app.rawlux.r2_9999999999")
            .forEach { assertFalse(it, LuxMigration.older("app.rawlux.r1_1",it)) }
        assertEquals("R1.0", LuxMigration.label(LuxMigration.LEGACY))
    }

    @Test fun detectLatestEarlierVersionOnce() {
        val older = LuxMigration.Source(LuxMigration.LEGACY,false)
        val newer = LuxMigration.Source("app.rawlux.r1_1",true)
        val self = LuxMigration.Source("app.rawlux.r1_2",true)
        assertEquals(listOf(newer,older),LuxMigration.sources(self.pkg,
            listOf(older,newer.copy(direct=false),self,newer,older)))
    }

    @Test fun rawLuxValuesRoundTripWithoutAlteringTypes() {
        val values = mapOf(main to mapOf<String,Any>(
            LuxAutoHighlight.ADAPTIVE to false, LuxAutoBracket.KEY to false, LuxJpeg.SHARP to 31,
            LuxDiskQueue.LIVE to true, LuxDiskQueue.FAST_PACK to false, LuxDiskQueue.LOCAL to false, LuxSteadyPreview.KEY to true,
            LuxDiskQueue.SAVER_LIVE to true, LuxMotion.KEY to false,
            LuxJpeg.LUMA to 14, LuxJpeg.EDGE to true, Lucid.COLOR to 78, "lkr_hdr" to "WINDOW",
            "viewfinder_guide" to "THIRDS","viewfinder_grid" to true,
            "jpeg_agx_contrast" to 1.47f, "selected_lens_ids" to setOf("1","2")),
            raw to mapOf("cam" to "RAW10"),RawSizePreferenceStore.PREFS_NAME to mapOf("cam" to "4096x3072"),
            "rawlens_extended_shutter" to mapOf("2" to true),
            "oppo_native_fullres" to mapOf("enabled" to true))
        val plan = LuxMigration.plan(SettingsBackup.fromJson(SettingsBackup.toJson(values)),emptyMap())
        assertEquals(values, plan.values)
        assertEquals(21, plan.count)
        assertTrue(plan.review.isEmpty())
    }

    @Test fun invalidExperimentValuesCannotEnableNewFeatures() {
        val old = mapOf(main to mapOf("lkr_hdr" to "OFF", LuxDiskQueue.LIVE to "yes",
            LuxDiskQueue.LOCAL to 1, LuxSteadyPreview.KEY to "true"))
        val plan = LuxMigration.plan(old,emptyMap())
        assertEquals(mapOf("lkr_hdr" to "OFF"),plan.values[main])
        assertEquals(3,plan.ignored)
        assertTrue(plan.review.any { it.contains("CRAW Live queue") })
    }

    @Test fun olderBackupMissingKeysAreNotInvented() {
        val old = mapOf(main to mapOf("lkr_hdr" to "OFF","viewfinder_grid" to true,"jpeg_agx_contrast" to 1.5f))
        val dest = mapOf(main to mapOf(LuxAutoHighlight.ADAPTIVE to false,LuxAutoBracket.KEY to false))
        val plan = LuxMigration.plan(old,dest)
        assertEquals(old,plan.values)
        assertEquals(false,(dest.getValue(main)+plan.values.getValue(main))[LuxAutoHighlight.ADAPTIVE])
        for (feature in listOf("Adaptive Highlights","Auto Highlight","Grid layouts","RAW size","CRAW Live queue"))
            assertTrue(plan.review.any { it.contains(feature) })
    }

    @Test fun wrongTypesHistoryAndGrantedPathsDoNotCrossReleases() {
        val source = mapOf(main to mapOf("welcome_complete" to true,"sidecar_tree_uri" to "content://example",
            "viewfinder_guide" to "THIRDS","lux_agx_adaptive" to "true","jpeg_agx_contrast" to 8),
            "rawlux_migration_state" to mapOf("offered" to true))
        val plan = LuxMigration.plan(source,mapOf(main to mapOf("jpeg_agx_contrast" to 1.05f)))
        assertEquals(mapOf(main to mapOf("viewfinder_guide" to "THIRDS")),plan.values)
        assertEquals(2,plan.ignored)
        assertTrue(plan.review.any { it.contains("sidecar") })
        assertFalse(plan.review.any { it.contains("Grid layouts") })
    }

    @Test fun missingLutFileCannotReplaceAnAvailableSelection() {
        val old = mapOf(main to mapOf("lkr_hdr" to "WINDOW"),
            "photo_lut" to mapOf("selected" to "test.cube","adjust.test.cube.saturation" to 23))
        val skipped = LuxMigration.plan(old,emptyMap())
        assertFalse("selected" in skipped.values.getValue("photo_lut"))
        assertTrue(skipped.review.any { it.contains("LUT") })
        val present = LuxMigration.plan(old,emptyMap(),setOf("test.cube"))
        assertEquals(old,present.values)
    }

    @Test fun installedProfilePreservesAgxAndExposureCalibration() {
        val file = java.io.File("assets/x9u/RawLens-X9U-P.json")
        val profile = SettingsBackup.fromJson(file.readText())
        val result = LuxMigration.plan(profile,emptyMap())
        assertTrue(result.count>60)
        val before = profile.getValue(main)
        val after = result.values.getValue(main)
        for (k in listOf("jpeg_agx_contrast", "jpeg_agx_saturation", "capture_exposure_mode",
                         "lkr_hdr", "lkr_full_res", "selected_lens_ids")) {
            assertTrue(k, k in before)
            assertEquals(k, before[k], after[k])
        }
        assertEquals(profile[ProgramAeProfileStore.PREFS_NAME],result.values[ProgramAeProfileStore.PREFS_NAME].orEmpty())
    }

    @Test fun rejectFilesWithoutUsableCameraData() {
        assertThrows(IllegalArgumentException::class.java) { LuxMigration.plan(emptyMap(), emptyMap()) }
        assertThrows(IllegalArgumentException::class.java) {
            LuxMigration.plan(mapOf(main to mapOf("welcome_complete" to true)),emptyMap())
        }
    }

    @Test fun commitFailureRollsBackIncludingPreviouslyAbsentKeys() {
        val host=mock(Activity::class.java)
        fun editor(name:String):SharedPreferences.Editor {
            val prefs=mock(SharedPreferences::class.java)
            val edit=mock(SharedPreferences.Editor::class.java)
            `when`(host.getSharedPreferences(name,Context.MODE_PRIVATE)).thenReturn(prefs)
            `when`(prefs.edit()).thenReturn(edit)
            return edit
        }
        val a=editor(main)
        val b=editor(raw)
        `when`(a.commit()).thenReturn(true)
        `when`(b.commit()).thenReturn(false,true)
        val before=mapOf(main to mapOf("lkr_hdr" to "OFF"))
        val plan=LuxMigration.plan(linkedMapOf(main to mapOf("lkr_hdr" to "AUTO",LuxAutoBracket.KEY to true),
            raw to mapOf("tele" to "RAW10")),before)
        assertThrows(IOException::class.java) { SettingsTransfer(host,1,2) {}.overlay(plan,before) }
        verify(a).putString("lkr_hdr","OFF")
        verify(a).remove(LuxAutoBracket.KEY)
        verify(b).remove("tele")
        verify(a,never()).clear()
        verify(b,never()).clear()
    }
}
