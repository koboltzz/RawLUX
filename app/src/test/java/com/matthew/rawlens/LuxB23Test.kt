// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.SharedPreferences
import android.graphics.ImageFormat
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class LuxB23Test {
    @Test fun noStageCollectorOnFreshInstall() {
        val prefs = mock(SharedPreferences::class.java)
        assertNull(LuxLensMeasurements.begin(prefs))
        verify(prefs).getBoolean("lens_collect", false)
        verify(prefs, never()).edit()
    }

    @Test fun disablingInvalidatesInFlightReportsEvenAfterEnablingAgain() {
        val prefs = mock(SharedPreferences::class.java)
        val store = mock(SharedPreferences::class.java)
        val choice = mock(SharedPreferences.Editor::class.java, RETURNS_SELF)
        val report = mock(SharedPreferences.Editor::class.java, RETURNS_SELF)
        `when`(prefs.edit()).thenReturn(choice)
        `when`(store.edit()).thenReturn(report)
        `when`(prefs.getBoolean("lens_collect", false)).thenReturn(true)
        val old = requireNotNull(LuxLensMeasurements.begin(prefs))
        var reports = 0
        LuxLensMeasurements.publish(prefs,old) { reports++ }
        LuxLensMeasurements.setCollecting(store,false,prefs)
        verify(report).remove("lens_readings")
        verify(report).remove("last")
        verify(report).remove("summary")
        verify(report).apply()
        verify(choice).putBoolean("lens_collect",false)
        LuxLensMeasurements.setCollecting(store,true,prefs)
        LuxLensMeasurements.publish(prefs,old) { fail("A stale merge wrote a report") }
        val fresh = requireNotNull(LuxLensMeasurements.begin(prefs))
        LuxLensMeasurements.publish(prefs,fresh) { reports++ }
        assertEquals(2,reports)
    }

    @Test fun preservesExplicitChoiceAndMakesTheNewSwitchSearchable() {
        val source = requireNotNull(LuxMigration.parallelSource("app.rawlux.r1_1.beta3"))
        assertEquals("app.rawlux.r1_1.beta2",source.pkg)
        assertFalse(source.direct)
        val key = SettingsBackup.STORE_MAIN
        for (on in listOf(true,false)) {
            val prefs = mapOf(key to mapOf("lens_collect" to on))
            assertEquals(on,LuxMigration.plan(prefs,emptyMap()).values.getValue(key)["lens_collect"])
        }
        for (query in listOf("collect lens","performance diag")) {
            assertTrue(LuxSettingsSearch.find(query,emptyList()).any {
                it.page == 8 && it.title == "Performance diagnostics"
            })
        }
    }

    private fun decoded() = RawImageView(8,6,ImageFormat.RAW_SENSOR,1L,null,
        ByteBuffer.allocateDirect(96),16,2,1)

    @Test fun decodedCrawScoresByBufferFormatForAllPackedSources() {
        val raw = decoded()
        for (packed in PackedRawFormat.values()) {
            val fmt = packed.toImageFormat()
            assertTrue(raw.canScoreRaw16(8,6,fmt,true))
            assertFalse(raw.canScoreRaw16(8,6,fmt,false))
            assertFalse(raw.copy(fileBacked=true).canScoreRaw16(8,6,fmt,true))
            assertFalse(raw.copy(format=fmt).canScoreRaw16(8,6,fmt,true))
        }
        val padded = raw.copy(rowStride=18,buffer=ByteBuffer.allocateDirect(106))
        assertTrue(padded.canScoreRaw16(8,6,ImageFormat.RAW_SENSOR,false))
        assertFalse(padded.canScoreRaw16(8,6,ImageFormat.RAW10,true))
    }

    @Test fun unsafeOrInconsistentBuffersStayOnTheFallbackPath() {
        val raw = decoded()
        val invalid = listOf(raw.copy(buffer=null),raw.copy(pixelStride=1), raw.copy(planeCount=2),
            raw.copy(buffer=ByteBuffer.allocate(96)), raw.copy(buffer=ByteBuffer.allocateDirect(95)),
            raw.copy(buffer=ByteBuffer.allocateDirect(96).apply { position(2) }),
            raw.copy(rowStride=14),raw.copy(rowStride=15),raw.copy(height=4),raw.copy(width=4))
        for (img in invalid) assertFalse(img.canScoreRaw16(8,6,ImageFormat.RAW10,true))
        assertFalse(raw.canScoreRaw16(8,6,ImageFormat.JPEG,true))
    }

    @Test fun learningOnlyRemovesConfirmedDefectsAndKeepsSortedUniqueCandidates() {
        val old = HotPixelMap.Entry(4096,3072,2,intArrayOf(2,3,7,9,10))
        assertEquals(listOf(1,2,5,7,10),HotPixelMap.nextPending(old,intArrayOf(9,3,1,5,1),intArrayOf(3,9)))
        assertEquals(listOf(1,5),HotPixelMap.nextPending(null,intArrayOf(5,1,1),intArrayOf()))
    }

    @Test fun reportsSeparateSelectionPathsAndBytes() {
        val row = LuxStages().apply {
            raw16Scores=28
            kotlinScores=2
            releasedMiB=576
            hotLearnMs=40
            queuedBytes=91L
            rawBytes=105L
        }.measurement()
        for (s in listOf("scoreRaw16=28","scoreKotlin=2","scorePacked=0","rgbReleasedMiB=576",
            "hotLearnMs=40","queueBytes=91","sourceBytes=105")) assertTrue(s in row.split(' '))
    }
}
