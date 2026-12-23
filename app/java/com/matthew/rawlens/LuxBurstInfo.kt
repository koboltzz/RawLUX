// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

/** Reflect the active mode and its ceiling without mutating the shared user preference. */
internal object LuxBurstInfo {
    fun maxShots(n: Int) = (Lucid.MAX_FRAMES / n.coerceAtLeast(1)).coerceIn(1, X9uPolicy.MAX_PHOTOS)

    fun label(configured: Int, settings: MfsrSettings, mode: CaptureExposureMode,
              shortS: Boolean, saveForLater: Boolean): String {
        if (saveForLater) return "Offline capture · Merge settings apply when developing"
        if (!settings.isOn(MfsrEngine.LKR)) return ""
        val s = mode == CaptureExposureMode.SHUTTER_PRIORITY
        val n = Lucid.frames(settings.activeFrameCount(configured), s, shortS)
        val hdr = settings.lkrHdr
        val stops = when {
            s -> "Fixed shutter · HDR off"
            mode == CaptureExposureMode.MANUAL -> "Manual exposure · HDR off"
            hdr == LkrHdrMode.AUTO && mode != CaptureExposureMode.ZSL -> "Auto HDR requires ZSL"
            hdr.grouped -> {
                val plan = Lucid.capture(LkrHdrDecision.decide(hdr, null, 0.0, false, n).evs)
                val counts = plan.toList().groupingBy { it }.eachCount()
                val evs = counts.map { (ev, qty) ->
                    "$qty × " + (if (ev > 0) "+" else "") + ev.toInt()
                } + "${n - plan.size} × 0"
                evs.joinToString("   ") + " EV"
            }
            else -> LucidHdrText.of(hdr, n).full
        }
        val queue = if (settings.keepSourceBurst) "Source burst on · Queue depends on memory"
            else if (maxShots(n) == 1) "One photo at a time"
            else "Up to ${maxShots(n)} photos in queue"
        val name = if (!s && mode != CaptureExposureMode.MANUAL && hdr.grouped) " · ${hdr.label}" else ""
        return "LK-R in ${mode.dialMark} · $n frames$name\n$stops\n$queue"
    }
}
