// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens
import org.junit.Assert.*
import org.junit.Test

class LuxShakeBurstTest {
    private val t = 62_500_000L
    private fun allowed(n:Int,ns:Long,eq:Float=230f,iso:Int=500,f:Float?=3.5f) =
        LuxShakeBurst.qualifies(eq,ns,iso,f,LongArray(n) { ns })

    @Test fun longExposureOrManyFrames() {
        assertTrue(allowed(30,t))
        assertTrue(allowed(30,60_000_000L,70f))
        assertTrue(allowed(6,250_000_000L))
        assertTrue(allowed(24,t))
        assertFalse(allowed(23,t))
        assertFalse(allowed(6,t))
        assertFalse(allowed(1,4_000_000_000L))
        assertTrue(allowed(30,50_000_000L))
        assertFalse(allowed(30,49_999_999L))
        assertFalse(allowed(30,0L))
    }
    @Test fun fastOrBrightOrNonTeleIsSilent() {
        assertFalse(allowed(400,8_000_000L,1000f))
        assertFalse(allowed(150,16_000_000L))
        assertTrue(allowed(100,16_666_666L))
        assertFalse(allowed(100,16_666_666L,70f))
        assertFalse(allowed(30,t,23f))
        assertFalse(allowed(30,t,Float.NaN))
        assertFalse(allowed(100,20_000_000L,230f,25,4f))
        assertTrue(allowed(100,20_000_000L,230f,800,null))
        assertFalse(LuxShakeNotice.risk(230f,t,.049f))
        assertTrue(LuxShakeNotice.risk(230f,t,.051f))
        assertFalse(LuxShakeNotice.risk(70f,t,.055f))
        assertTrue(LuxShakeNotice.risk(70f,t,.065f))
        assertFalse(LuxShakeNotice.risk(230f,t,Float.NaN))
    }
    @Test fun bracketsUseSumAndNormalShutter() {
        val plan = LongArray(24) { t }
        plan[0] = t/16
        assertFalse(LuxShakeBurst.qualifies(70f,t,500,2.2f,plan))
        assertTrue(LuxShakeBurst.qualifies(70f,t,500,2.2f,plan + t))
        assertFalse(LuxShakeBurst.qualifies(230f,t/16,500,3.5f,plan + t))
    }
    @Test fun onlyOnceBetweenSensorStartAndLastResult() {
        val b = LuxShakeBurst()
        assertFalse(b.started(1))
        b.plan(1,230f,t,600,3.5f,LongArray(30){t})
        assertNull(b.exposure(1))
        assertFalse(b.started(2))
        assertTrue(b.started(1))
        assertFalse(b.started(1))
        assertNull(b.exposure(2))
        assertEquals(t,b.exposure(1))
        assertTrue(b.end())
        assertNull(b.exposure(1))
        assertFalse(b.end())
        assertFalse(b.started(1))
        b.plan(2,230f,t,600,3.5f,LongArray(6){t})
        assertFalse(b.started(2))
        assertNull(b.exposure(2))
        b.plan(3,230f,t,600,3.5f,LongArray(30){t})
        assertFalse(b.end())
        assertFalse(b.started(3))
    }
    @Test fun renderingAndDebounce() {
        val hint=LuxShakeNotice()
        val dt=LuxShakeNotice.SAMPLE_MS
        val start=LuxShakeNotice.FIRST_MS
        assertFalse(hint.show(start,true,true))
        assertFalse(hint.show(start+dt,true,true))
        assertTrue(hint.show(start+dt*2,true,true))
        assertTrue(start+dt*2 in 500..800)
        hint.reset(keepCooldown = true)
        for (i in 0..3) assertFalse(hint.show(2200+i*dt,true,true))
        hint.reset(keepCooldown = true)
        for (i in 0..1) assertFalse(hint.show(8000+i*dt,true,true))
        assertTrue(hint.show(8000+2*dt,true,true))
        assertTrue(LuxShakeNotice.DEFAULT)
        assertEquals(6f,LuxShutterRing.strokeDp(1f,1f,0f),.001f)
        assertTrue(LuxShutterRing.strokeDp(1f,0f,0f)>LuxShutterRing.strokeDp(.5f,0f,0f))
    }
}
