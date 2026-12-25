// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class LuxB12Test {
    @Test fun legacyOffAndFreshDefaultAreIsoIndependent() {
        assertEquals(0, LuxJpeg().sharp)
        assertEquals(15, LucidDenoise.SHARP.home)
        assertEquals("0% · Off", LucidDenoise.SHARP.valueText(0))
        for (iso in listOf(null, 50, 1600, 7131, 16000)) {
            val off = LuxJpeg(82, 45, 0).strengths(iso)
            for (p in -1..101) {
                val v = LuxJpeg(82, 45, p).strengths(iso)
                assertArrayEquals(off.copyOf(3), v.copyOf(3), 0f)
                assertEquals(p.coerceIn(0, 100) / 100f, v[3], 0f)
            }
        }
    }

    @Test fun guidedJsonImportRetainsAllEdgeValuesAndOtherOptions() {
        val store = SettingsBackup.STORE_MAIN
        for (p in 0..100) {
            val saved = mapOf(store to mapOf(LuxJpeg.SHARP to p, LuxJpeg.LUMA to 48,
                LuxDiskQueue.LIVE to false, LuxDiskQueue.LOCAL to true, Lucid.COLOR to 86))
            val read = SettingsBackup.fromJson(SettingsBackup.toJson(saved))
            val plan = LuxMigration.plan(read, mapOf(store to mapOf(LuxJpeg.SHARP to 21)))
            assertEquals(saved, plan.values)
            assertEquals(0, plan.ignored)
        }
    }

    @Test fun invalidSettingsCannotActivateSharpening() {
        val store = SettingsBackup.STORE_MAIN
        for (bad in listOf<Any>(-1, 101, 42L, true, "65", .65f)) {
            val plan = LuxMigration.plan(mapOf(store to mapOf(LuxJpeg.SHARP to bad, LuxJpeg.LUMA to 38)),emptyMap())
            assertEquals(mapOf(LuxJpeg.LUMA to 38), plan.values[store])
            assertEquals(1, plan.ignored)
        }
    }

    @Test fun parallelChannelIsFileOnly() {
        val regular = "app.rawlux.r1_1"
        assertEquals(LuxMigration.Source(regular,false), LuxMigration.parallelSource("$regular.beta"))
        assertNull(LuxMigration.parallelSource(regular))
        assertNull(LuxMigration.parallelSource("$regular.extra.beta"))
        assertNull(LuxMigration.parallelSource("camera.beta"))
        assertFalse(LuxMigration.older(regular,"$regular.beta"))
    }
}
