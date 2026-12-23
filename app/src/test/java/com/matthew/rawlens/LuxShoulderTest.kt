// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class LuxShoulderTest {
    @Test fun neutralAgxShoulderAtFixedDevelopmentExposure() {
        val settings = JpegOutputSettings(toneMapper=PhotoToneMapper.AGX,agxLook=AgxLook.BASE,
            agxContrast=1.5f,agxSaturation=1.08f,agxPurityBoost=0f,agxHuePreservation=0f,
            agxShadowEv=10f,agxHighlightEv=6.5f,agxGamutCompression=0f,shadowLift=.30f,highlightRecovery=0f)
        fun ramp(s: Int) = (0..160).map { i ->
            AgxDisplayTransform.scopeCurve(i / 20f,settings.copy(highlightShoulder=s/100f))*255f
        }
        val base = ramp(100)
        for(s in 0..100 step 5) {
            val x = ramp(s)
            for(j in 0..17) assertEquals(base[j],x[j],.001f)
            assertTrue(x.all { it.isFinite() && it in 0f..255f })
            if(s==75) {
                assertTrue(x[80] > base[80])
                assertTrue(x[80]-x[40] > base[80]-base[40])
            }
            println("NEUTRAL|$s|" + x.joinToString(","))
        }
    }
}
