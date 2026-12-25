// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens
import org.junit.Assert.*
import org.junit.Test

class LuxReleaseTest {
    @Test fun previousPublicVersion() {
        assertEquals("app.rawlux.r1_0",LuxMigration.previous("app.rawlux.r2_0"))
        assertEquals("app.rawlux.r2_0",LuxMigration.previous("app.rawlux.r2_1"))
        assertTrue(LuxMigration.older("app.rawlux.r1_0","app.rawlux.r2_0"))
    }
    @Test fun bothExperimentsLiveInDebug() {
        for (term in listOf("Gyro-assisted sharpness","Motion deblur")) {
            assertEquals(8, LuxSettingsSearch.find(term,emptyList()).single().page)
        }
        assertFalse(LuxJpeg().motion || LuxJpeg().gyro)
    }
}
