// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class LuxLensMeasurementsTest {
    @Test fun previousTwentyFiveSurviveAndRollOverAcrossLenses() {
        val rows = (1..128).map { "ID=${it % 3} ISO=$it" }
        var stored = rows.take(25).joinToString("\n")
        for (index in 25..127) {
            stored = LuxLensMeasurements.append(stored, rows[index])
            assertEquals(rows.take(index + 1).takeLast(100), LuxLensMeasurements.records(stored))
        }
    }

    @Test fun similarShotsCountIndividuallyAndBlankLinesAreIgnored() {
        assertTrue(LuxLensMeasurements.records(null).isEmpty())
        assertEquals("ID=3\nID=3", LuxLensMeasurements.append("\nID=3\r\n\n", "ID=3"))
    }

    @Test fun inactiveCollectorSkipsFormattingAndWriting() {
        val prefs = mock(SharedPreferences::class.java)
        LuxLensMeasurements.record(prefs) { error("Collection is off") }
        verify(prefs, never()).edit()
    }

    @Test fun offClearsOnlyTheLensLogAndKeepsTheLastMerge() {
        val prefs = mock(SharedPreferences::class.java)
        val editor = mock(SharedPreferences.Editor::class.java)
        `when`(prefs.edit()).thenReturn(editor)
        `when`(editor.putBoolean("lens_collect", false)).thenReturn(editor)
        LuxLensMeasurements.setCollecting(prefs, false)
        verify(editor).remove("lens_readings")
        verify(editor, never()).remove("last")
        verify(editor, never()).clear()
        verify(editor).apply()
    }
}
