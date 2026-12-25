// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*
import android.content.SharedPreferences

class LuxB24Test {
    @Test fun noGhostQueueDuringCleanupOrNextShot() {
        val q = LuxQueue()
        val cancelled = List(6) { q.admit(30) }
        q.start(cancelled[0])
        q.advance(cancelled[0],5)
        assertEquals(6, q.discard(cancelled.last()))
        val clearing = requireNotNull(q.snapshot { error("cancelled GPU progress") })
        assertEquals(0, clearing.total)
        assertEquals(6, clearing.stopping)
        assertEquals("Discarding · 6", clearing.compact)
        assertFalse(clearing.detail.contains('%'))
        assertTrue(clearing.hideStatus("READY"))
        val next = q.admit(2)
        assertEquals(1, q.snapshot { error("stale tile") }!!.total)
        q.start(next)
        q.advance(next,90)
        assertEquals(90, q.snapshot { 0 }!!.queue)
        cancelled.forEach { q.finish(it) }
        assertEquals(0, q.snapshot { 0 }!!.stopping)
        q.finish(next)
        assertNull(q.snapshot { 0 })
    }

    @Test fun publicationSurvivesDiscardAndDoesNotInflateTheQueue() {
        val q = LuxQueue()
        val writing = q.admit(30)
        q.start(writing)
        q.advance(writing,90)
        assertTrue(q.seal(writing))
        val queued = q.admit(12)
        assertEquals(1, q.discard(queued))
        val left = requireNotNull(q.snapshot { 0 })
        assertEquals(1, left.total)
        assertEquals(90, left.photo)
        assertEquals(90, left.queue)
        q.finish(writing)
        assertEquals(0, q.snapshot { 0 }!!.total)
        q.finish(queued)
        assertNull(q.snapshot { 0 })
    }

    @Test fun oneImmediateAcknowledgementAcrossFinalFrameBoundary() {
        val gate = LuxRetapGate()
        val events = mutableListOf<String>()
        val submit = { events.add("post") }
        val vibrate = { events.add("vibrate"); Unit }
        assertFalse(gate.submit(-1, -1, submit, vibrate))
        assertFalse(gate.submit(21, -1, { false }, vibrate))
        assertTrue(events.isEmpty())
        assertTrue(gate.submit(21, -1, submit, vibrate))
        assertEquals(listOf("post", "vibrate"), events)
        assertTrue(gate.submit(21, -1, submit, vibrate))
        assertTrue(gate.submit(-1, 22, submit, vibrate))
        assertEquals(2, events.size)
        assertTrue(gate.submit(24, -1, submit, vibrate))
        assertEquals(4, events.size)
    }

    @Test fun shortLensChangeOnlyMasksTheVisualTransition() {
        val handoff = LuxLensHandoff()
        assertTrue(handoff.alpha(false,10) < 1f)
        handoff.begin(100)
        assertEquals(1f, handoff.alpha(false,110),0f)
        assertEquals(1f, handoff.alpha(true,170),0f)
        assertTrue(handoff.alpha(false,180) < 1f)
        handoff.begin(200)
        assertEquals(1f, handoff.alpha(false,300),0f)
        assertTrue(handoff.alpha(false,200 + LuxLensHandoff.GRACE_MS) < 1f)
    }

    @Test fun backupUsesActualVersionNameBeforeFallback() {
        assertEquals("R1.1-B22", LuxMigration.displayVersion("app.rawlux.r1_1.beta2","R1.1-B22"))
        assertEquals("R1.0", LuxMigration.displayVersion("app.rawlux.r1_0",null))
        assertEquals("R1.1-B23", LuxMigration.displayVersion("app.rawlux.r1_1.beta3","RawLUX R1.1-B23"))
    }

    @Test fun offSkipsAndroidMemoryAndPerformanceApis() {
        MemoryLeakDiagnostics.configure(false)
        MemoryLeakDiagnostics.sample("disabled")
        MemoryLeakDiagnostics.sampleAsync("disabled")
        MemoryLeakDiagnostics.dumpReport()
        DeviceImpactProbe.serviceStarted("disabled")
        DeviceImpactProbe.noteTrimMemory(1)
        assertFalse(MemoryLeakDiagnostics.collecting)
    }

    @Test fun diagnosticsFollowTheShotAndDoNotRestartOnQueueResume() {
        val prefs = mock(SharedPreferences::class.java)
        val editor = mock(SharedPreferences.Editor::class.java, RETURNS_SELF)
        `when`(prefs.edit()).thenReturn(editor)
        val off = LuxLensMeasurements.startShot(prefs)
        `when`(prefs.getBoolean(LuxLensMeasurements.COLLECT,false)).thenReturn(true)
        assertNull(LuxLensMeasurements.resumeShot(prefs,off))
        val queued = requireNotNull(LuxLensMeasurements.startShot(prefs))
        assertSame(queued, LuxLensMeasurements.resumeShot(prefs,queued))
        LuxLensMeasurements.setCollecting(prefs,false)
        LuxLensMeasurements.setCollecting(prefs,true)
        assertNull(LuxLensMeasurements.resumeShot(prefs,queued))
        assertNotNull(LuxLensMeasurements.startShot(prefs))
    }

    @Test fun keepOneHundredAcrossDifferentFormats() {
        val formats = listOf("JPEG","DNG","JXL","JPEG+DNG","JXL+DNG")
        var data = ""
        val rows = List(321) { "ID=$it format=" + formats[it % formats.size] + " " + LuxStages().measurement() }
        rows.forEach { data = LuxLensMeasurements.append(data, it) }
        assertEquals(rows.takeLast(100), LuxLensMeasurements.records(data))
        assertEquals(100, LuxLensMeasurements.LIMIT)
    }
}
