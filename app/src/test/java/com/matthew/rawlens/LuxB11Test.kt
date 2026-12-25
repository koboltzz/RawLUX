// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Test
import org.junit.Assert.*

class LuxB11Test {
    @Test fun onlyConfirmedSnapshotIsAffected() {
        val q = LuxQueue()
        val a = q.admit(6)
        val b = q.admit(13)
        q.start(a)
        val p = LuxDiscardPrompt(q)
        val visible = p.ui(5)
        val c = q.admit(30)
        assertNull(p.action(LuxDiscardPrompt.ASK,visible.through,0,10))
        val confirm = p.ui(11)
        assertEquals(2,confirm.count)
        assertTrue(confirm.asking)
        assertNull(p.action(LuxDiscardPrompt.DISCARD,c,confirm.confirmation,12))
        assertEquals(b,p.action(LuxDiscardPrompt.DISCARD,b,confirm.confirmation,13))
        assertEquals(2,q.discard(b))
        assertNull(p.action(LuxDiscardPrompt.DISCARD,b,confirm.confirmation,14))
        assertTrue(q.cancelled(a))
        assertTrue(q.cancelled(b))
        assertFalse(q.cancelled(c))
        assertFalse(q.seal(a))
        assertEquals(2,p.ui(15).stopping)
        q.finish(a)
        q.finish(b)
        q.start(c)
        assertEquals(1,q.snapshot { 0 }!!.total)
        assertTrue(q.seal(c))
        assertFalse(q.cancelled(c))
        assertEquals(0,q.discard(c))
        q.finish(c)
        assertNull(q.snapshot { 0 })
    }
    @Test fun oldConfirmationsExpireAndKeepIsSafe() {
        val q = LuxQueue()
        val a = q.admit(10)
        val p = LuxDiscardPrompt(q)
        p.action(LuxDiscardPrompt.ASK,a,0,0)
        val first = p.ui(1).confirmation
        assertNull(p.action(LuxDiscardPrompt.DISCARD,a,first,10_000))
        assertFalse(p.ui(10_001).asking)
        p.action(LuxDiscardPrompt.ASK,a,0,10_002)
        assertNull(p.action(LuxDiscardPrompt.DISCARD,a,first,10_003))
        val second = p.ui(10_004)
        assertTrue(second.asking)
        assertNull(p.action(LuxDiscardPrompt.KEEP,a,second.confirmation,10_005))
        assertFalse(p.ui(10_006).asking)
        assertFalse(q.cancelled(a))
        assertEquals(0,q.discard(a+1))
        assertFalse(q.cancelled(q.admit(40)))
    }
    @Test fun atomicSaveWinsAndNeverSplitsADngPair() {
        val q = LuxQueue()
        val a = q.admit(2)
        val b = q.admit(4)
        val p = LuxDiscardPrompt(q)
        p.action(LuxDiscardPrompt.ASK,b,0,0)
        assertTrue(q.seal(a))
        assertEquals(1,p.ui(10).count)
        assertEquals(1,q.discard(b))
        assertTrue(q.seal(a))
        assertFalse(q.cancelled(a))
        assertTrue(q.cancelled(b))
        assertFalse(p.ui(12).asking)
        assertEquals(0,q.discard(b))
    }
    @Test fun sustainedShakeRequiresRearming() {
        val p = LuxShakeNotice()
        assertFalse(p.show(0,true,true))
        assertFalse(p.show(320,true,true))
        assertTrue(p.show(640,true,true))
        for (i in 3..80) assertFalse(p.show(i*320L,true,true))
        for (i in 81..83) assertFalse(p.show(i*320L,false,true))
        for (i in 84..85) assertFalse(p.show(i*320L,true,true))
        assertTrue(p.show(86*320L,true,true))
        for (i in 87..89) assertFalse(p.show(i*320L,false,true))
        for (i in 90..100) assertFalse(p.show(i*320L,true,true))
        assertFalse(LuxShakeNotice.risk(230f,60_000_000L,.04f))
        assertFalse(LuxShakeNotice.risk(23f,60_000_000L,.15f))
        assertFalse(LuxShakeNotice.risk(230f,2_000_000L,.15f))
        assertTrue(LuxShakeNotice.risk(230f,60_000_000L,.06f))
    }
    @Test fun ringGrowthFollowsFrameCounts() {
        for(n in 2..59) {
            val a = (0..n).map { LuxShutterRing.level(it,n) }
            val delta = a.zipWithNext { x,y -> y-x }
            assertTrue(delta.zipWithNext().all { it.first>0 && it.second>it.first })
            assertEquals(a.last(),LuxShutterRing.level(n+1,n))
        }
        assertEquals(0f,LuxShutterRing.level(0,0))
        assertTrue(LuxShutterRing.FINISH_MS >= 1000)
    }
}

