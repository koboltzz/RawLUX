// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

/** A single forward LK-R capture on the camera handler. A tap never flushes
 * the HAL. Only unsubmitted requests may be removed from this capture. */
internal class LuxBurstWindow(val planned: Int, private val pipelined: Boolean) {
    companion object {
        // Lead chosen from X9 Ultra timing traces and the queue model. This is a
        // request lead, not a limit on burst length or frames held for merge.
        const val LEAD = 5
        // Allow a second window for metadata/RAW delivery. If delivery stalls,
        // exert back pressure and refill from the next successful/lost pair.
        const val MAX_OUTSTANDING = 2 * LEAD
        const val HANDHELD_NS = 62_500_000L
        fun canRetap(manualNanos: Long?) = manualNanos == null || manualNanos <= HANDHELD_NS

        // Put a short exposure first and a base frame second. Both a complete
        // and a shortened shot have a normal reference. Preserve every offset.
        fun shortFirst(stops: FloatArray): FloatArray {
            if (stops.size < 2) return stops
            val base = stops.indexOfFirst { it == 0f }
            if (base < 0) return stops
            val bracket = stops.indexOfFirst { it < 0f }
            if (bracket < 0 || (bracket == 0 && base == 1)) return stops
            val result = FloatArray(stops.size)
            result[0] = stops[bracket]
            var dest = 2
            for (i in stops.indices) if (i != bracket && i != base) result[dest++] = stops[i]
            return result
        }
    }

    var submitted = 0
        private set
    var resolved = 0
        private set
    var received = 0
        private set
    var interrupted = false
        private set
    private var started = 0
    private var hasBase = false

    // A group completion must not mark the camera idle while a more recent
    // group is running. These IDs are scoped to this shot on the camera thread.
    private val sequences = HashSet<Int>()
    fun trackSequence(id: Int) { sequences.add(id) }
    fun completeSequence(id: Int): Boolean {
        sequences.remove(id)
        return sequences.isNotEmpty()
    }
    val sequenceActive get() = sequences.isNotEmpty()

    fun interrupt() { interrupted = true }
    fun started(index: Int) { if (index in 1..submitted) started = maxOf(started,index) }
    fun resolved(arrived: Boolean, base: Boolean = true) {
        check(resolved < submitted)
        resolved++
        if (arrived) {
            received++
            hasBase = hasBase || base
        }
    }
    private val drained get() = resolved == submitted
    val canFinish get() = drained && (submitted == planned || (interrupted && received >= 2 && hasBase))

    fun next(): IntRange {
        if (canFinish || submitted >= planned) return IntRange.EMPTY
        val first = submitted
        val step = when {
            // Compatibility fallback. Never pipeline if the device refused it.
            !pipelined -> if (drained) 1 else 0
            // A second press can arrive while the requests are being built.
            // If already interrupted then, send just the minimum pair.
            first == 0 -> if (interrupted) 2 else LEAD
            // Do not refill on a cut. Replace losses one at a time only after
            // the prior requests drain and the minimum is still missing.
            interrupted -> if (drained) 1 else 0
            submitted - resolved >= MAX_OUTSTANDING -> 0
            // Camera2 starts are one-based. A completed/lost pair can stand
            // in for a missing start but must not count twice. In steady state
            // this sends one new request on every start, including the first.
            submitted - maxOf(started, resolved) < LEAD -> 1
            else -> 0
        }
        if (step == 0) return IntRange.EMPTY
        submitted = minOf(planned, first + step)
        return first until submitted
    }
}

/** One accepted press per camera handoff. Both sides of the last-frame
 * boundary have the same key. Returning true consumes an already queued tap. */
internal class LuxRetapGate {
    private var accepted: Int? = null
    fun submit(token:Int, after:Int, enqueue:()->Boolean, acknowledge:()->Unit):Boolean {
        val key=when {
            token>=0 -> token+1
            after>=0 -> after
            else -> return false
        }
        if (accepted==key) return true
        if (!enqueue()) return false
        accepted=key
        acknowledge()
        return true
    }
}

/** A brief lens handoff should not flash the shutter grey. Input availability
 * still follows the camera. A stalled or failed handoff must become visible. */
internal class LuxLensHandoff {
    companion object { const val GRACE_MS = 850L }
    private var until = 0L
    private var wasDisabled = false
    fun begin(now: Long) { until=now+GRACE_MS; wasDisabled=false }
    fun alpha(enabled: Boolean, now: Long): Float {
        if (enabled && wasDisabled) until=0L
        wasDisabled=!enabled
        return if (enabled || now<until) 1f else .45f
    }
}
