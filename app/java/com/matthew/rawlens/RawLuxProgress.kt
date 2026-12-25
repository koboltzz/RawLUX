// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

/** Process lifetime, independent of the current viewfinder and its camera session.
 * The development lock serializes jobs, even across a recreated Activity.
 * Queue estimates weight each accepted job by its actual input frame count. */
internal class LuxQueue {
    data class State(val index: Int, val total: Int, val photo: Int, val queue: Int,
                     val saver: Boolean? = null, val stopping: Int = 0) {
        val compact get() = when {
            total == 0 -> "Discarding · $stopping"
            total == 1 -> "LK-R  $photo%"
            else -> "$index/$total  $photo% · Queue $queue%"
        }
        fun hideStatus(status: String) = status.startsWith("READY", ignoreCase = true)
        val detail get() = if (total == 0) "Discarding $stopping unsaved " +
            (if (stopping == 1) "photo" else "photos")
            else "Photo $index/$total · $photo%   Queue $queue%"
    }
    private var sequence = 0L
    private var done = 0
    private var doneFrames = 0L
    private val pending = linkedMapOf<Long, Int>()
    private var discardLimit = 0L
    // Saving a DNG/JPEG pair is one commit. A cancellation can never split it.
    private val publishing = mutableSetOf<Long>()
    data class Candidates(val through: Long, val count: Int, val stopping: Int)

    @Synchronized fun candidates(through: Long = Long.MAX_VALUE): Candidates {
        var last = 0L
        var count = 0
        var stopping = 0
        for (id in pending.keys) {
            if (id in publishing) continue
            if (id <= discardLimit) stopping++
            else if (id <= through) { last = id; count++ }
        }
        return Candidates(last, count, stopping)
    }
    @Synchronized fun discard(through: Long): Int {
        if (through <= discardLimit || through > sequence) return 0
        val count = candidates(through).count
        if (count > 0) {
            discardLimit = through
            // A new shutter press belongs to a fresh group even if old RAW
            // buffers are still being returned by the writer.
            if (pending.keys.all { it <= through && it !in publishing }) {
                done = 0
                doneFrames = 0L
            }
        }
        return count
    }
    @Synchronized fun cancelled(id: Long) =
        id <= discardLimit && id in pending && id !in publishing
    @Synchronized fun seal(id: Long): Boolean {
        if (id !in pending || cancelled(id)) return false
        publishing.add(id)
        return true
    }
    private var active: Long? = null
    private var activeSaver: Boolean? = null
    private var phase = 0
    private var percent = 0

    @Synchronized fun admit(frames: Int): Long = (++sequence).also { pending[it] = frames.coerceAtLeast(1) }
    @Synchronized fun start(id: Long, saver: Boolean? = null) {
        if (id !in pending) return
        active = id
        activeSaver = saver
        phase = 1
        percent = 1
    }
    @Synchronized fun advance(id: Long, value: Int) {
        if (active == id) phase = maxOf(phase, value.coerceIn(0, 99))
    }
    @Synchronized fun finish(id: Long, rejected: Boolean = false) {
        val dropped = cancelled(id)
        val frames = pending.remove(id) ?: return
        publishing.remove(id)
        if (!rejected && !dropped) {
            ++done
            doneFrames += frames
        }
        if (active == id) {
            active = null
            activeSaver = null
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
        // The lifetime of a RAW buffer may exceed the lifetime of the photo.
        // Cancelled tickets stay owned until cleanup but have no progress weight.
        var stopping = 0
        var frames = doneFrames
        for ((id,count) in pending) {
            if (id <= discardLimit && id !in publishing) stopping++ else frames += count
        }
        if (stopping == pending.size) return State(0,0,0,0,stopping = stopping)
        val working = active?.takeUnless { cancelled(it) }
        val current = when {
            working == null -> 0
            phase == 5 -> 5 + tiles().coerceIn(0,100) * 72 / 100
            else -> phase
        }
        percent = if (working == null) 0 else maxOf(percent, current)
        val total = done + pending.size - stopping
        val currentFrames = working?.let { pending[it] } ?: 0
        val overall = (100L * doneFrames + currentFrames.toLong() * percent) / frames
        return State(done + 1, total, percent, overall.toInt(),
            activeSaver.takeIf { working != null }, stopping)
    }
}

internal class LuxDiscarded : RuntimeException("Stopped by photographer")

internal object RawLuxProgress {
    val queue = LuxQueue()
    private val ticket = ThreadLocal<Long>()
    private val currentSaver = ThreadLocal<Boolean>()
    fun saverOr(default: () -> Boolean) = currentSaver.get() ?: default()
    fun begin(id: Long, saver: Boolean) {
        ticket.set(id)
        currentSaver.set(saver)
        queue.start(id, saver)
    }
    private val nativeJobs = java.util.concurrent.atomic.AtomicInteger()
    fun requestDiscard(through: Long): Int {
        val n = queue.discard(through)
        // Cold staging must never load the Vulkan libraries on the notification thread.
        if (n > 0 && nativeJobs.get() > 0) LkrBridge.nativeDiscardThrough(through)
        return n
    }
    fun bindNative() {
        LkrBridge.nativeBindQueue(ticket.get() ?: 0L)
        nativeJobs.incrementAndGet()
    }
    fun unbindNative() {
        nativeJobs.decrementAndGet()
        LkrBridge.nativeBindQueue(0L)
    }
    fun checkpoint(id: Long? = ticket.get()) {
        if (id != null && queue.cancelled(id)) throw LuxDiscarded()
    }
    fun seal() {
        val id = ticket.get() ?: return
        if (!queue.seal(id)) throw LuxDiscarded()
    }
    fun stage(percent: Int) {
        val id = ticket.get() ?: return
        if (percent >= 94) seal() else checkpoint(id)
        if (percent == 5) LkrBridge.nativeProgress(true)
        queue.advance(id, percent)
    }
    fun finish(id: Long) {
        queue.finish(id)
        currentSaver.remove()
        ticket.remove()
    }
    fun read() = queue.snapshot { LkrBridge.nativeProgress(false) }
}

internal object LuxMergeNotice {
    val app = "RawLUX " + BuildConfig.VERSION_NAME
    fun title(state: LuxQueue.State?, saver: Boolean) = when {
        state == null -> "$app · Processing photos"
        saver -> "$app · Battery Saver"
        else -> "$app · Merging photos"
    }

    fun detail(state: LuxQueue.State?, saver: Boolean) = when {
        state == null -> "Photo processing continues in the background"
        !saver || state.total == 0 -> state.detail
        state.total == 1 -> "Slower merge · ${state.photo}%"
        else -> "Slower merge · ${state.index}/${state.total} · ${state.photo}% · Queue ${state.queue}%"
    }
}
