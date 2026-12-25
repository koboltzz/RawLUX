// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

/** Describe the next photo. Only the live capture state can say when the shutter is ready. */
internal object LuxBurstInfo {
    private fun modeName(mode: CaptureExposureMode) = when (mode) {
        CaptureExposureMode.AUTO -> "Auto Mode"
        CaptureExposureMode.PROGRAM -> "Program Mode"
        CaptureExposureMode.SHUTTER_PRIORITY -> "Shutter Mode"
        CaptureExposureMode.MANUAL -> "Manual Mode"
        CaptureExposureMode.ZSL -> "ZSL Mode"
    }

    fun selected(frames: Int) = "Selected · $frames " + if (frames == 1) "frame" else "frames"

    // Keep this directly under the control. SettingsKit moves tagged help into a dialog.
    fun details(selected: Int, settings: MfsrSettings, mode: CaptureExposureMode,
                limitShutter: Boolean, offline: Boolean, plan: String): String {
        if (offline) return "$plan\nThe saved frame count stays the same when you switch modes."
        if (!settings.isOn(MfsrEngine.LKR)) {
            return if (settings.isOn(MfsrEngine.MFSR))
                "MFSR in ${modeName(mode)} · ${settings.activeFrameCount(selected)} frames\nMFSR uses 2 to 30 frames per photo."
            else "${modeName(mode)} · LK-R is off. Your selection is saved for burst capture."
        }
        val full = settings.lkrFullRes || settings.lkrZoom != LkrZoom.X1
        val limits = when {
            mode == CaptureExposureMode.SHUTTER_PRIORITY && limitShutter ->
                "Short bursts in Shutter Mode limit this shot to 3 frames."
            full -> "2× output and RAW Crop use 2 to 30 frames. Sensor size supports up to 59."
            else -> "Sensor size uses 2 to 59 frames. 2× output and RAW Crop allow up to 30."
        }
        return "$plan\n$limits" + if (Lucid.frames(settings.activeFrameCount(selected),
                mode == CaptureExposureMode.SHUTTER_PRIORITY, limitShutter) != selected)
            " Your selection is preserved." else ""
    }

    fun label(configured: Int, settings: MfsrSettings, mode: CaptureExposureMode,
              shortS: Boolean, saveForLater: Boolean, autoHighlights: Boolean = false): String {
        if (saveForLater) return "Offline capture · Merge settings apply when developing"
        if (!settings.isOn(MfsrEngine.LKR)) return ""
        val s = mode == CaptureExposureMode.SHUTTER_PRIORITY
        val n = Lucid.frames(settings.activeFrameCount(configured), s, shortS)
        val hdr = settings.lkrHdr
        val automatic = LuxAutoHighlight.active(autoHighlights, settings, mode)
        val stops = when {
            automatic -> "Auto Highlight · " + if (n < 6) "$n× 0 EV" else "$n× 0 EV or 1 short exposure + ${n - 1}× 0 EV, depending on light and noise"
            s -> "Fixed shutter · HDR off"
            mode == CaptureExposureMode.MANUAL -> "Manual exposure · HDR off"
            hdr == LkrHdrMode.AUTO && mode != CaptureExposureMode.ZSL -> "Auto HDR requires ZSL Mode"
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
        val name = if (!automatic && !s && mode != CaptureExposureMode.MANUAL && hdr.grouped)
            " · ${hdr.label}" else ""
        val source = if (settings.keepSourceBurst) "\nSaving source frames can delay the next shot." else ""
        return "LK-R in ${modeName(mode)} · $n frames$name\n$stops$source"
    }
}
