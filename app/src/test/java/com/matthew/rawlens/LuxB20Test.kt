// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import com.matthew.rawlens.LuxInputTiming.Sample
import org.junit.Assert.*
import org.junit.Test

class LuxB20Test {
    @Test fun everyStartCanRefillImmediatelyWithoutWaitingForPairs() {
        for (n in 2..59) {
            val w = LuxBurstWindow(n, true)
            assertEquals(0 until minOf(n, 5), w.next())
            for (i in 1..n) {
                w.started(i)
                val refill = w.next()
                if (i + 5 <= n) assertEquals((i+4)..(i+4), refill)
                else assertTrue(refill.isEmpty())
                assertEquals(minOf(n, i + 5), w.submitted)
                w.started(i)
                assertTrue(w.next().isEmpty())
                if (i > 1) w.resolved(true)
                assertTrue(w.next().isEmpty())
                assertFalse(w.canFinish)
            }
            w.resolved(true)
            assertTrue(w.canFinish)
            assertEquals(n, w.received)
        }
    }

    @Test fun retapAfterOneStartDrainsOnlySubmittedFramesEvenWithoutCompletedMetadata() {
        val w = LuxBurstWindow(30, true)
        assertEquals(0..4, w.next())
        w.started(1)
        assertEquals(5..5, w.next())
        w.interrupt()
        for (i in 1..6) {
            w.started(i)
            assertTrue(w.next().isEmpty())
            assertFalse(w.canFinish)
            w.resolved(true, i != 1)
            assertTrue(w.next().isEmpty())
        }
        assertEquals(6, w.received)
        assertTrue(w.canFinish)
    }

    @Test fun cutBeforeAnySubmissionUsesOnlyTheMinimumPair() {
        for (n in 2..59) for (pipeline in listOf(false, true)) {
            val w = LuxBurstWindow(n, pipeline)
            w.interrupt()
            assertEquals(if (pipeline) 0..1 else 0..0, w.next())
            w.started(1)
            assertTrue(w.next().isEmpty())
            w.resolved(true,false)
            if (!pipeline) assertEquals(1..1, w.next())
            w.resolved(true,true)
            assertTrue(w.canFinish)
            assertTrue(w.next().isEmpty())
            assertEquals(2, w.submitted)
        }
    }

    @Test fun sameShotCanReplaceALostZeroEvAfterDraining() {
        val w = LuxBurstWindow(30, true)
        w.next()
        w.interrupt()
        // Four bracket frames arrive out of order. The 0 EV frame is lost.
        for (i in 1..4) {
            w.resolved(true,false)
            assertTrue(w.next().isEmpty())
        }
        w.resolved(false)
        assertEquals(5..5, w.next())
        w.resolved(false)
        assertEquals(6..6, w.next())
        w.resolved(true,true)
        assertEquals(5,w.received)
        assertTrue(w.canFinish)
    }

    @Test fun outOfOrderCompletionDoesNotUnlockOtherSequences() {
        val w = LuxBurstWindow(30, true)
        assertFalse(w.sequenceActive)
        w.trackSequence(100)
        w.trackSequence(102)
        w.trackSequence(106)
        assertTrue(w.completeSequence(102))
        assertTrue(w.completeSequence(102))
        assertTrue(w.completeSequence(100))
        assertTrue(w.sequenceActive)
        assertFalse(w.completeSequence(106))
        assertFalse(w.sequenceActive)
    }

    @Test fun delayedReadbackIsBoundedAndResumesEvenWithNoMoreStarts() {
        val w = LuxBurstWindow(30, true)
        w.next()
        for (i in 1..10) {
            w.started(i)
            w.next()
            assertTrue(w.submitted <= 10)
        }
        assertEquals(10, w.submitted)
        while (!w.canFinish) {
            assertTrue(w.resolved < w.submitted)
            w.resolved(true)
            val added = w.next()
            assertTrue(added.count() <= 1)
            assertTrue(w.submitted - w.resolved <= 10)
        }
        assertEquals(30, w.received)
    }

    @Test fun missingStartsAndRandomResultOrderNeverOverrunOrLoseACut() {
        val rng = java.util.Random(117020)
        repeat(10000) {
            val n = 2 + rng.nextInt(58)
            val pipelined = rng.nextBoolean()
            val w = LuxBurstWindow(n, pipelined)
            val failures = BooleanArray(n) { rng.nextInt(5) == 0 }
            val base = BooleanArray(n) { it == 1 || (it != 0 && rng.nextBoolean()) }
            val cutAt = rng.nextInt(2*n + 2)
            var submitted = 0
            var starts = 0
            var cut = -1
            var event = 0
            var received = 0
            var normal = false
            val pending = ArrayList<Int>()
            while (!w.canFinish) {
                if (event++ == cutAt) {
                    cut = submitted
                    w.interrupt()
                    w.interrupt()
                    // A tap after the last pending result can finish immediately.
                    if (w.canFinish) break
                }
                val next = w.next()
                if (cut >= 0 && !next.isEmpty()) {
                    assertEquals(w.resolved, submitted)
                    assertTrue(received < 2 || !normal)
                    if (submitted > 0) assertEquals(1, next.count())
                }
                for (i in next) assertEquals(submitted++, i)
                assertTrue(submitted <= n)
                assertTrue(submitted - starts <= if (pipelined) 5 else 1)
                assertTrue(submitted - w.resolved <= if (pipelined) 10 else 1)
                if (starts < submitted && (pending.isEmpty() || rng.nextBoolean())) {
                    pending.add(starts++)
                    if (rng.nextInt(4) != 0) w.started(starts)
                } else {
                    assertTrue(pending.isNotEmpty())
                    val i = pending.removeAt(rng.nextInt(pending.size))
                    w.resolved(!failures[i], base[i])
                    if (!failures[i]) {
                        received++
                        normal = normal || base[i]
                    }
                }
            }
            assertTrue(pending.isEmpty())
            assertEquals(submitted, w.resolved)
            assertEquals(submitted, starts)
            assertEquals(received, w.received)
            assertTrue(n == submitted || (cut >= 0 && normal && received >= 2))
            assertTrue(w.next().isEmpty())
        }
    }

    @Test fun captureSpanIncludesReceivedFramesBeforeSharpnessRejection() {
        val start = 1_209_098_789_349_334L
        val samples = listOf(0, 60_132, 360_793, 420_926, 661_454, 721_587)
            .map { Sample(start + it * 1000L, 60_000_000L) }
        val value = requireNotNull(LuxInputTiming.capture(samples.reversed()))
        assertEquals("Capture span · 781.6 ms · 6 frames\nLongest start interval · 300.7 ms", value.summary())
        assertEquals("captureSpanMs=781.6 maxStartIntervalMs=300.7", value.measurement())
        assertTrue(LuxInputTiming.capture(samples.drop(1))!!.spanNs < value.spanNs)
        assertEquals(400_000_000L, LuxInputTiming.capture(listOf(
            Sample(start+100_000_000L, 10_000_000), Sample(start,400_000_000)))!!.spanNs)
        for (bad in listOf(samples[0], Sample(0,1), Sample(start+1,null),
            Sample(start+1,-1), Sample(Long.MAX_VALUE,Long.MAX_VALUE))) {
            assertNull(LuxInputTiming.capture(samples + bad))
        }
        assertNull(LuxInputTiming.capture(emptyList()))
    }
}
