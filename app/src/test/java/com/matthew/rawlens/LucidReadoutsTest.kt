// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class LucidReadoutsTest {
    @Test fun chromaUsesTheSavedPercentAndShowsOffAtZero() {
        val c = LucidDenoise.CHROMA
        assertEquals("Chroma denoise",c.title)
        assertTrue(c.hint.contains("before JPEG"))
        assertEquals("100%",c.valueText(c.home))
        assertEquals("0% · Off",c.valueText(0))
        for (i in 1..100) assertEquals(i.toString()+"%",c.valueText(i))
    }

    @Test fun everyBaseSliderPositionDisplaysTheStoredStrength() {
        val b = LucidDenoise.BASE
        assertEquals("0.6", b.valueText(b.home))
        assertEquals("0.1", b.valueText(0))
        assertEquals("3.0", b.valueText(b.lastStep))
        for (p in 0..b.lastStep) {
            val v = LucidDenoise.strength(p)
            val settings = MfsrSettings(lkrDenoiseStrength = v)
            val reloaded = Lucid.from(settings.toPreferences(), false)
            assertEquals(v, b.valueText(p).toFloat(), 0f)
            assertEquals(p, LucidDenoise.step(reloaded.lkrDenoiseStrength))
        }
    }

    @Test fun windowReflectsCurrentBurstSize() {
        val six = LucidHdrText.of(LkrHdrMode.WINDOW, 6)
        assertEquals("Strong · +2 / -3 EV", six.full)
        assertEquals("STRONG\n+2/-3 EV", six.tile)
        val longer = LucidHdrText.of(LkrHdrMode.WINDOW, 24)
        assertEquals("Strong · +2 / -3 EV", longer.full)
        assertEquals("STRONG\n+2/-3 EV", longer.tile)
        assertEquals("Balanced · ±2 EV", LucidHdrText.of(LkrHdrMode.X9U, 24).full)
    }

    @Test fun deepShowsItsOptionalExposureOnlyWhenThereIsRoom() {
        assertEquals("Maximum · -3 EV", LucidHdrText.of(LkrHdrMode.ON, 3).full)
        assertEquals("Maximum · -3 / -6 EV", LucidHdrText.of(LkrHdrMode.ON, 4).full)
        val deep = LucidHdrText.of(LkrHdrMode.ON, 6)
        assertEquals("Maximum · -3 / -6 EV", deep.line)
        assertEquals("+1.5 EV if shutter time allows", deep.note)
        assertEquals("MAXIMUM\n-3/-6 EV", deep.tile)
    }

    @Test fun tinyBurstsAndAutoDoNotPromiseAFixedBracket() {
        for (mode in LkrHdrMode.entries) assertTrue(LucidHdrText.of(mode, 2).line.endsWith("0 EV"))
        assertEquals("Strong · -3 EV", LucidHdrText.of(LkrHdrMode.WINDOW, 3).full)
        assertEquals("Balanced · -2 EV", LucidHdrText.of(LkrHdrMode.X9U, 3).full)
        assertEquals("Off · 0 EV", LucidHdrText.of(LkrHdrMode.OFF, 6).full)
        assertEquals("Auto · ZSL Mode only\n-3 / -6 / +1.5 EV as needed",LucidHdrText.of(LkrHdrMode.AUTO, 6).full)
    }

    @Test fun windowLabelsTrackAllRequestedStopsFromTheCapturePlanner() {
        for (n in 3..59) {
            val planned = Lucid.capture(LkrHdrDecision.decide(LkrHdrMode.WINDOW, null, 0.0, false, n).evs)
            val displayed = LucidHdrText.of(LkrHdrMode.WINDOW, n).line.substringAfter(" · ")
                .removeSuffix(" EV").split(" / ").map { it.toFloat() }
            assertEquals(planned.distinct(), displayed)
        }
    }
}
