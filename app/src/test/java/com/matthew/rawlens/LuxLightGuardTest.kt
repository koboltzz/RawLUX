// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class LuxLightGuardTest {
    @Test fun noProcessingOnOtherEnginesOrSingleExposure() {
        for (bracket in listOf(true,false))
            assertEquals("", LuxLightGuard.run(false,bracket) { error("Other engine") })
        assertTrue(LuxLightGuard.run(true,false) { error("No bracket") }.endsWith("(no EV bracket)"))
    }
    @Test fun oneCallAndUnambiguousDiagnostics() {
        var calls = 0
        for ((n, suffix) in listOf(-1 to "unavailable",0 to "0 pixels",1 to "1 pixel",70000 to "70000 pixels")) {
            assertTrue(LuxLightGuard.run(true,true) { calls++; n }.endsWith(suffix))
        }
        assertEquals(4,calls)
    }
}
