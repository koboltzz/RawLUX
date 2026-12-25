// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

/** UI clock, independent of session callbacks. A broken open need not produce any callback.
 * Restarts keep the budget. A brief single buffer or a session change cannot reset it. */
internal class LuxPreviewRecovery {
    enum class Action { CLEAR, REOPEN, RETRY }
    private var missingSince = -1L
    private var healthySince = -1L
    private var attempts = 0

    fun poll(now: Long, eligible: Boolean, starved: Boolean): Action {
        if (!eligible) {
            missingSince = -1L
            healthySince = -1L
            return Action.CLEAR
        }
        if (!starved) {
            missingSince = -1L
            if (healthySince < 0L) healthySince = now
            if (now - healthySince >= 4000L) attempts = 0
            return Action.CLEAR
        }
        healthySince = -1L
        if (missingSince < 0L) missingSince = now
        val delay = now - missingSince
        if (attempts < 2 && delay >= (if (attempts == 0) 7000L else 14000L)) {
            attempts++
            missingSince = now
            return Action.REOPEN
        }
        return if (delay >= 5000L) Action.RETRY else Action.CLEAR
    }

    fun manual(now: Long) {
        missingSince = now
        attempts = 2
    }
}
