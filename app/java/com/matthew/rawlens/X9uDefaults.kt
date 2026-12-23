// SPDX-License-Identifier: GPL-3.0-or-later
// X9U modification, 2026-12-22
package com.matthew.rawlens

import android.content.Context

/** Private defaults for this application ID. Never reset later user choices on a cold launch. */
internal object X9uDefaults {
    const val ASSET = "x9u/RawLens-X9U-P.json"

    fun installOnce(context: Context) {
        val installed = context.getSharedPreferences("x9u_initialization", Context.MODE_PRIVATE)
        if (installed.getBoolean("installed", false)) return
        try {
            val text = context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val stores = SettingsBackup.fromJson(text)
            require(stores[SettingsBackup.STORE_MAIN]?.get("capture_exposure_mode") == CaptureExposureMode.PROGRAM.ordinal)
            val profile = DeviceLensProfiles.matching().firstOrNull()
            val x9u = profile?.id == "oppo_x9u_standard"
            val first = !context.getSharedPreferences(SettingsBackup.STORE_MAIN, Context.MODE_PRIVATE)
                .contains("selected_lens_ids")
            if (!x9u && first && profile != null) DeviceLensProfiles.apply(context, profile)
            for ((store, values) in stores) {
                val prefs = context.getSharedPreferences(store, Context.MODE_PRIVATE)
                val editor = prefs.edit()
                for ((key, value) in values) {
                    if (prefs.contains(key) || !Lucid.allow(store, key, x9u)) continue
                    when (value) {
                        is Boolean -> editor.putBoolean(key, value)
                        is Int -> editor.putInt(key, value)
                        is Float -> editor.putFloat(key, value)
                        is Long -> editor.putLong(key, value)
                        is String -> editor.putString(key, value)
                        is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                        else -> error("Invalid X9U profile field $key")
                    }
                }
                check(editor.commit())
            }
            installed.edit().putBoolean("installed", true).apply()
        } catch (e: Exception) {
            Log.e("RawLensX9U", "Could not initialize X9U defaults", e)
        }
    }

    /** Restore just the custom colour curve, leaving output formats and capture controls alone. */
    fun agx(s: JpegOutputSettings): JpegOutputSettings = s.copy(
        toneMapper = PhotoToneMapper.AGX, agxLook = AgxLook.BASE, agxContrast = 1.5f,
        agxPurityBoost = 0f, agxSaturation = 1.08f, agxHuePreservation = 0f,
        agxHighlightEv = 6.5f, agxShadowEv = 10f, agxGamutCompression = 0f,
        highlightShoulder = .75f
    )
}
