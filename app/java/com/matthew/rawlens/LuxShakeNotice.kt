// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

/** The gyroscope supplies evidence of movement, never proof of blur.
 * A smooth pan should not cause the shutter hint to retrigger. */
internal class LuxShakeNotice {
    companion object {
        const val KEY = "rawlux_tele_shake_warning"
        const val DEFAULT = true
        const val FIRST_MS = 300L // the gyro window must belong to this burst
        const val SAMPLE_MS = 160L
        const val DISPLAY_MS = 1_850L
        const val COOLDOWN_MS = 7_000L
        // A 1/60 s hard limit on long lenses, stricter at short telephoto focal lengths.
        fun slow(equivalent:Float, nanos:Long) =
            LuxSteadyPreview.tele(equivalent) && nanos >= 16_666_666L &&
                nanos * 1e-9 * equivalent >= 1.5
        fun risk(equivalent:Float, nanos:Long, jitter:Float):Boolean =
            slow(equivalent,nanos) && jitter.isFinite() && jitter >= .050f &&
                nanos * 1e-9 * equivalent * jitter / 36 >= .0072
    }
    private var hits = 0
    private var quiet = 0
    private var armed = true
    private var next = 0L
    private var last = -1L
    fun reset(keepCooldown:Boolean = false) {
        hits = 0
        quiet = 0
        armed = true
        if (!keepCooldown) next = 0L
        last = -1L
    }
    fun show(now:Long, risk:Boolean?, free:Boolean):Boolean {
        if (risk == null) { reset(); return false }
        if (last >= 0L && now-last !in 0L..650L) { hits = 0; quiet = 0 }
        last = now
        if (!risk) {
            hits = 0
            quiet = minOf(3,quiet+1)
            if (quiet == 3) armed = true
            return false
        }
        quiet = 0
        hits = minOf(3,hits+1)
        if (!armed || !free || hits < 3 || now < next) return false
        armed = false
        next = now + COOLDOWN_MS
        return true
    }
}

/** Camera handler owns the plan. The UI can only see the shutter time after
 * Camera2 starts the burst. A merge, preview frame or queued shot cannot arm it. */
internal class LuxShakeBurst {
    companion object {
        const val LONG_NS = 1_500_000_000L
        fun qualifies(equivalent:Float, baseNs:Long, iso:Int, aperture:Float?,
                      exposures:LongArray):Boolean {
            if (exposures.size < 2 || !LuxShakeNotice.slow(equivalent,baseNs)) return false
            // Extra daylight guard from the metered base, never a short HDR bracket.
            if (iso > 0 && aperture != null && aperture.isFinite() && aperture > 0f &&
                aperture.toDouble()*aperture*100.0 >= 2048.0*iso*baseNs*1e-9) return false
            var remaining = LONG_NS
            for (time in exposures) {
                if (time <= 0L) return false
                remaining -= minOf(time,remaining)
            }
            return remaining == 0L
        }
    }

    private var plannedId = -1
    private var baseNs = 0L
    @Volatile private var activeId = -1
    fun plan(id:Int, equivalent:Float, nanos:Long, iso:Int, aperture:Float?, exposures:LongArray) {
        if (activeId != -1) return
        plannedId = if (qualifies(equivalent,nanos,iso,aperture,exposures)) id else -1
        baseNs = nanos
    }
    fun started(id:Int):Boolean {
        if (id < 0 || id != plannedId || activeId != -1) return false
        activeId = id
        return true
    }
    fun exposure(id:Int):Long? = if (id >= 0 && activeId == id) baseNs else null
    fun end():Boolean {
        val wasActive = activeId != -1
        activeId = -1
        plannedId = -1
        return wasActive
    }
}
