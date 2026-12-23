// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

/** Process lifetime, independent of the current viewfinder and its camera session.
 * The development lock serializes jobs, even across a recreated Activity.
 * Queue estimates weight each accepted job by its actual input frame count. */
internal class LuxQueue {
    data class State(val index: Int, val total: Int, val photo: Int, val queue: Int) {
        val compact get() = if (total == 1) "LK-R  $photo%" else "$index/$total  $photo% · Queue $queue%"
        fun hideStatus(status: String) = status.startsWith("READY", ignoreCase = true)
        val detail get() = "Photo $index/$total · $photo%   Queue $queue%"
    }
    private var sequence = 0L
    private var done = 0
    private var doneFrames = 0L
    private val pending = linkedMapOf<Long, Int>()
    private var active: Long? = null
    private var phase = 0
    private var percent = 0

    @Synchronized fun admit(frames: Int): Long = (++sequence).also { pending[it] = frames.coerceAtLeast(1) }
    @Synchronized fun start(id: Long) {
        if (id !in pending) return
        active = id
        phase = 1
        percent = 1
    }
    @Synchronized fun advance(id: Long, value: Int) {
        if (active == id) phase = maxOf(phase, value.coerceIn(0, 99))
    }
    @Synchronized fun finish(id: Long, rejected: Boolean = false) {
        val frames = pending.remove(id) ?: return
        if (!rejected) {
            ++done
            doneFrames += frames
        }
        if (active == id) {
            active = null
            phase = 0
            percent = 0
        }
        if (pending.isEmpty()) {
            done = 0
            doneFrames = 0
        }
    }
    // A second capture invalidates this sample, even if its queue entry gets cancelled.
    @Synchronized fun singleShot(): Long? =
        active?.takeIf { it == sequence && done == 0 && pending.size == 1 }
    @Synchronized fun snapshot(tiles: () -> Int): State? {
        if (pending.isEmpty()) return null
        // Estimates until native work starts, then count completed tiles. The
        // remaining quarter covers RAW development, finishing, encoding and EXIF.
        val current = if (phase == 5) 5 + tiles().coerceIn(0,100) * 72 / 100 else phase
        percent = maxOf(percent, current)
        val total = done + pending.size
        val frames = doneFrames + pending.values.sum()
        val currentFrames = active?.let { pending[it] } ?: 0
        val overall = (100L * doneFrames + currentFrames.toLong() * percent) / frames
        return State(done + 1, total, percent, overall.toInt())
    }
}

internal object RawLuxProgress {
    val queue = LuxQueue()
    private val ticket = ThreadLocal<Long>()
    fun begin(id: Long) {
        ticket.set(id)
        queue.start(id)
    }
    fun stage(percent: Int) {
        val id = ticket.get() ?: return
        if (percent == 5) LkrBridge.nativeProgress(true)
        queue.advance(id, percent)
    }
    fun finish(id: Long) {
        queue.finish(id)
        ticket.remove()
    }
    fun read() = queue.snapshot { LkrBridge.nativeProgress(false) }
}
