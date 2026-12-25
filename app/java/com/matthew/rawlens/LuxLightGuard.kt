// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

/** Report what the JPEG pass did, independent of the ISO-based denoiser and
 * the optional image-border cleanup. Use the actual brackets of the merge. */
internal object LuxLightGuard {
    inline fun run(lkr: Boolean, bracketed: Boolean, correct: () -> Int): String {
        if (!lkr) return ""
        val label = "Light-source correction"
        if (!bracketed) return "$label skipped (no EV bracket)"
        val n = correct()
        return when {
            n < 0 -> "$label unavailable"
            n == 1 -> "$label changed 1 pixel"
            else -> "$label changed $n pixels"
        }
    }
}
