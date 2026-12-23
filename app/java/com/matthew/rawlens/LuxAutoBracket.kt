// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

/** Only the frozen sensor exposure or the press-moment RAW result is consulted.
 * The preview, the saved profile and other pending shots are never changed. */
internal object LuxAutoBracket {
    const val ISO = 1600
    const val KEY = "lux_auto_highlights"
    fun resolve(enabled: Boolean, settings: MfsrSettings, dial: CaptureExposureMode,
                iso: Int, count: Int, hasRingPlan: Boolean = false): LkrHdrMode {
        val choice = settings.lkrHdr
        if (!enabled || iso < ISO || count < 3 || !settings.isOn(MfsrEngine.LKR) ||
            dial == CaptureExposureMode.MANUAL || dial == CaptureExposureMode.SHUTTER_PRIORITY ||
            choice == LkrHdrMode.OFF || (choice == LkrHdrMode.AUTO && !hasRingPlan)) return choice
        return LkrHdrMode.HIGHLIGHTS
    }
}
