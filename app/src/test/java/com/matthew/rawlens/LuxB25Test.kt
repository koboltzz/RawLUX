// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.nio.ByteBuffer
import org.junit.Test
import org.junit.Assert.*
import java.lang.reflect.Proxy
import android.content.SharedPreferences

class LuxB25Test {
    @Test fun motionRequiresComparableShuttersAndUsesTheReferenceTimestamp() {
        assertFalse(LuxJpeg().motion)
        val r = LuxMotion.Sample(500_000_000L,60_000_000L,800)
        val a = r.copy(stamp=r.stamp-60_000_000L)
        val b = r.copy(stamp=r.stamp+60_000_000L)
        val c = r.copy(stamp=r.stamp+120_000_000L)
        assertNull(LuxMotion.pick(listOf(null,a,b,c)))
        assertNull(LuxMotion.pick(listOf(r,a,a)))
        assertNull(LuxMotion.pick(listOf(r,a,b.copy(iso=1600))))
        assertNull(LuxMotion.pick(listOf(r,b,c.copy(duration=2_000_000L))))
        assertNull(LuxMotion.pick(listOf(r,b,a.copy(stamp=100L))))
        assertEquals(LuxMotion.Pairing(2,3,1f,-1f),LuxMotion.pick(listOf(r,c,b,a)))
        assertEquals(LuxMotion.Pairing(1,2,1f,2f),LuxMotion.pick(listOf(r,b,c)))
    }

    @Test fun hostJniFailsClosedForEmptyOrTruncatedRaw() {
        if (System.getProperty("rawLuxStorage") != "1") return
        val b=ByteBuffer.allocateDirect(256*256*2)
        val grid=ByteBuffer.allocateDirect(12*64)
        val tiny=ByteBuffer.allocateDirect(1)
        assertEquals(-1,LuxMotionNative.track(tiny,b,b,256,256,512,0,0,0,256,256,1f,2f,grid))
        assertEquals(-1,LuxMotionNative.track(b,b,b,256,256,512,0,0,0,256,256,1f,2f,tiny))
        assertEquals(0,LuxMotionNative.track(b,b,b,256,256,512,0,0,0,256,256,-1f,1f,grid))
        assertEquals(-1,LuxMotionNative.restore(tiny,256,256,grid,256,256))
        assertEquals(0,LuxMotionNative.restore(ByteBuffer.allocateDirect(256*256*12),256,256,grid,256,256))
    }

    @Test fun saverIgnoresLegacyOverrideAndPreservesNormalQueue() {
        val values=mutableMapOf<String,Boolean>()
        val p=Proxy.newProxyInstance(javaClass.classLoader,arrayOf(SharedPreferences::class.java)) { _,method,args ->
            check(method.name=="getBoolean")
            values[args[0]] ?: args[1]
        } as SharedPreferences
        assertTrue(LuxDiskQueue.liveEnabled(p))
        values[LuxDiskQueue.LIVE]=false
        values[LuxDiskQueue.FAST_PACK]=true
        assertFalse(LuxDiskQueue.liveEnabled(p))
        values[X9uPolicy.SAVER]=true
        assertFalse(LuxDiskQueue.liveEnabled(p))
        values[LuxDiskQueue.SAVER_LIVE]=true
        assertFalse(LuxDiskQueue.liveEnabled(p))
        values[LuxDiskQueue.LIVE]=true
        assertFalse(LuxDiskQueue.liveEnabled(p))
        values[X9uPolicy.SAVER]=false
        assertTrue(LuxDiskQueue.liveEnabled(p))
        values[LuxDiskQueue.LIVE]=false
        values[X9uPolicy.SAVER]=false
        assertFalse(LuxDiskQueue.liveEnabled(p))
        assertTrue(LuxDiskQueue.recommendation(false,false,15500,8).contains("v2"))
        assertTrue(LuxDiskQueue.recommendation(true,false,15500,8).contains("Original"))
        assertTrue(LuxDiskQueue.recommendation(false,true,4100,8).contains("Original"))
        val main = SettingsBackup.STORE_MAIN
        val old = values + (LuxMotion.KEY to true)
        val prior = LuxMigration.plan(mapOf(main to mapOf(LuxDiskQueue.LIVE to true)),emptyMap())
        assertTrue(prior.review.any { it.contains("Motion deblur") })
        assertTrue(prior.review.any { it.contains("locks the queue") })
        val migrated = LuxMigration.plan(mapOf(main to old),emptyMap())
        assertEquals(true,migrated.values.getValue(main)[LuxMotion.KEY])
        assertEquals(true,migrated.values.getValue(main)[LuxDiskQueue.SAVER_LIVE])
    }
}
