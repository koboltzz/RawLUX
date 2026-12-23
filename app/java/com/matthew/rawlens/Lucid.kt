// SPDX-License-Identifier: GPL-3.0-or-later
// RawLUX LK-R capture settings
package com.matthew.rawlens

import kotlin.math.log2

internal object Lucid {
    const val COLOR = "lucid_color_final"
    const val DEFAULT_COLOR = 100
    const val SHORT_S = "lucid_s_three"
    const val MAX_FRAMES = 48

    fun canQueue(inUse: Int, next: Int) = next > 0 && inUse >= 0 &&
        (inUse == 0 || next <= MAX_FRAMES - inUse)

    fun chroma(iso: Int?, slider: Int): Float {
        if (iso == null || iso <= 400) return 0f
        return slider.coerceIn(0,100) * .01f * (log2(iso / 400f) / 4f).coerceIn(0f,1f)
    }

    // A clipped area can be recovered by one registered short exposure.
    // Add a backup per 24 inputs, never a sequence of slow +2 EV frames.
    fun shortCount(n: Int) = if (n < 3) 0 else 1 + (n - 1) / 24

    fun bracket(n: Int, window: Boolean): FloatArray {
        val short = FloatArray(shortCount(n)) { if (window) -3f else -2f }
        return if (n >= 4) short + 2f else short
    }
    fun capture(evs: FloatArray) = (evs.filter { it > 0 } + evs.filter { it < 0 }).toFloatArray()

    fun frames(n: Int, s: Boolean, limit: Boolean) = if (s && limit) minOf(3,n) else n
    private val sKeys = setOf("lkr_full_res", "lkr_zoom", "mfsr_full_res")
    fun pref(key: String, s: Boolean) = if (s && key in sKeys) "lucid_s_" + key else key
    fun from(values: Map<String,*>, s: Boolean): MfsrSettings {
        val normal = MfsrSettings.fromPreferences(values)
        if (!s) return normal
        return normal.copy(
            lkrFullRes = values[pref("lkr_full_res", true)] as? Boolean ?: false,
            mfsrFullRes = values[pref("mfsr_full_res", true)] as? Boolean ?: false,
            lkrZoom = LkrZoom.entries.firstOrNull { it.name == values[pref("lkr_zoom",true)] && it != LkrZoom.FULL_2X } ?: LkrZoom.X1)
    }
    private val deviceKeys = setOf("last_camera_id","selected_lens_ids","lens_switcher_names",
        "lens_switcher_order","lens_setup_complete","raw_stream_mode")
    fun allow(store: String, key: String, x9u: Boolean): Boolean =
        x9u || (store == SettingsBackup.STORE_MAIN && key !in deviceKeys)
}
