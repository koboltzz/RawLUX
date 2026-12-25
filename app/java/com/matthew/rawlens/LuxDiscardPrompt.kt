// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

/** The visible notification fixes the last eligible ticket. Shots admitted after
 * that snapshot stay safe even if the notification shade is left open. */
internal class LuxDiscardPrompt(private val queue: LuxQueue) {
    companion object {
        const val ASK = "app.rawlux.QUEUE_CANCEL"
        const val KEEP = "app.rawlux.QUEUE_KEEP"
        const val DISCARD = "app.rawlux.QUEUE_DISCARD"
        const val WINDOW_MS = 10_000L
    }
    data class Ui(val through: Long, val count: Int, val stopping: Int, val confirmation: Long) {
        val asking get() = confirmation != 0L
        val title get() = when {
            asking -> "${LuxMergeNotice.app} · Discard unsaved photos?"
            stopping > 0 -> "${LuxMergeNotice.app} · Stopping merges"
            else -> null
        }
        val text get() = when {
            asking -> if (count == 1) "1 unsaved photo will be lost." else "$count unsaved photos will be lost."
            stopping > 0 -> "Discarding $stopping unsaved " +
                (if (stopping == 1) "photo." else "photos.") +
                (if (count == 0) " Saved photos are safe." else " $count newer pending.")
            else -> null
        }
    }

    private var through = 0L
    private var serial = 0L
    private var until = 0L
    fun ui(now: Long): Ui {
        if (through != 0L && now < until) {
            val group = queue.candidates(through)
            if (group.count > 0) return Ui(through,group.count,group.stopping,serial)
        }
        through = 0L
        val group = queue.candidates()
        return Ui(group.through,group.count,group.stopping,0L)
    }

    // Only the second, matching action returns a cutoff for the worker threads.
    fun action(kind: String?, id: Long, token: Long, now: Long): Long? {
        val state = ui(now)
        if (kind == ASK && token == 0L && !state.asking && id > 0 && id <= state.through &&
            queue.candidates(id).count > 0) {
            through = id
            serial++
            until = now + WINDOW_MS
        } else if (state.asking && state.through == id && token == serial &&
            (kind == KEEP || kind == DISCARD)) {
            through = 0L
            if (kind == DISCARD) return id
        }
        return null
    }
}

