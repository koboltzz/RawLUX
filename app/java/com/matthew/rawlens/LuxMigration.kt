// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

internal typealias LuxStores = Map<String, Map<String, Any>>

/** Release IDs, not build numbers: B3 and B4 use the same sandbox. */
internal object LuxMigration {
    const val LEGACY = "app.rawlux.r1_0"
    const val ACTION = "app.rawlux.action.READ_SETTINGS"
    const val OPEN_BACKUP = "app.rawlux.action.OPEN_BACKUP"
    const val BACKUP_PAGE = "Backup & restore"
    fun displayVersion(pkg: String, fromPackage: String?): String =
        fromPackage?.trim()?.takeIf { it.isNotBlank() }?.removePrefix("RawLUX ") ?: label(pkg)

    const val PATH = "/preferences.json"
    private val id = Regex("""app\.rawlux\.r([1-9][0-9]{0,3})_(0|[1-9][0-9]{0,3})""")
    fun revision(pkg: String): Int? = id.matchEntire(pkg)?.groupValues?.let {
        it[1].toInt() * 10000 + it[2].toInt()
    }
    fun older(source: String, destination: String): Boolean {
        val a = revision(source) ?: return false
        val b = revision(destination) ?: return false
        return a < b
    }
    fun previous(pkg: String): String? {
        if (pkg == "app.rawlux.r2_0") return LEGACY
        val rev = revision(pkg) ?: return null
        if (rev % 10000 == 0) return null
        return "app.rawlux.r${rev / 10000}_${rev % 10000 - 1}"
    }
    fun label(pkg: String) = "R" + pkg.substringAfterLast(".r").replace('_', '.').replace(".beta", " beta")
    // The test channel can import a user-selected file from the regular
    // channel. It never grants access via the same-signature provider.
    fun parallelSource(pkg: String): Source? {
        if (pkg.endsWith(".beta3")) {
            val base = pkg.removeSuffix(".beta3")
            return if (revision(base) != null) Source("$base.beta2", false) else null
        }
        if (pkg.endsWith(".beta2")) {
            val base = pkg.removeSuffix(".beta2")
            return if (revision(base) != null) Source("$base.beta", false) else null
        }
        if (!pkg.endsWith(".beta")) return null
        val regular = pkg.removeSuffix(".beta")
        return if (revision(regular) != null) Source(regular, false) else null
    }
    data class Source(val pkg: String, val direct: Boolean) {
        val title get() = "RawLUX " + label(pkg)
    }
    fun sources(target: String, found: List<Source>): List<Source> = found
        .filter { older(it.pkg, target) }.sortedByDescending { it.direct }.distinctBy { it.pkg }
        .sortedByDescending { revision(it.pkg) }

    // Local consent, granted URIs, onboarding and the state of ongoing work
    // are not user presets. Never import an installation's update/queue IDs.
    private val local = setOf(LuxJpeg.AUTO_EDGES, "lux_jpeg_contours", "welcome_complete", "processing_notifications_asked", "sidecar_tree_uri", "sidecar_first_install_prompted",
        "update_last_check_ms", "update_skipped_tag", "update_download_id", "update_download_tag",
        "vulkan_gate_noticed_version", "first_use_location_asked", "first_use_launch_count")
    fun portable(name: String, key: String) = name in SettingsBackup.KNOWN_STORES &&
        key !in local && !key.endsWith("_tree_uri") && !key.startsWith("encoded_video_breadcrumb")

    data class Plan(val values: LuxStores, val review: List<String>, val ignored: Int) {
        val count get() = values.values.sumOf { it.size }
    }

    /** Overlay only saved values. A key introduced later keeps the destination
     * default or the user's existing choice, even during a beta-to-beta test. */
    fun plan(source: LuxStores, current: LuxStores, installedLuts: Set<String> = emptySet()): Plan {
        require(!source[SettingsBackup.STORE_MAIN].isNullOrEmpty()) { "No camera settings" }
        var ignored = 0
        var missingLut = false
        val filtered = source.filterKeys { it in SettingsBackup.KNOWN_STORES }.mapValues { (name, entries) ->
            entries.filter { (key, value) ->
                val old = current[name]?.get(key)
                val sameType = old == null || value.javaClass == old.javaClass || (old is Set<*> && value is Set<*>)
                val schema = when {
                    name != SettingsBackup.STORE_MAIN -> true
                    key == LuxAutoBracket.KEY || key == LuxAutoHighlight.ADAPTIVE || key == "viewfinder_grid" ||
                        key == LuxGyro.KEY || key == LuxMotion.KEY || key == LuxDiskQueue.SAVER_LIVE || key == LuxDiskQueue.LIVE || key == LuxDiskQueue.FAST_PACK || key == LuxDiskQueue.LOCAL || key == LuxSteadyPreview.KEY ||
                        key == LuxJpeg.DIRECTIONAL || key == LuxColorReference.KEY || key == LuxColorReference.ADAPTIVE ||
                        key == LuxShakeNotice.KEY || key == LuxLensMeasurements.COLLECT -> value is Boolean
                    key == "viewfinder_guide" || key == "lkr_hdr" -> value is String
                    key == "vf_resolution" -> value is Int
                    key.startsWith("tone_ntrl_") -> value is Float && value.isFinite()
                    key == LuxJpeg.SHARP -> value is Int && value in 0..100
                    else -> true
                }
                val lutMissing = key == "selected" && (name == "photo_lut" || name == "encoded_video_monitor") &&
                    value != "off" && value != "technical709" && (value !is String || value !in installedLuts)
                missingLut = missingLut || lutMissing
                val accepted = !lutMissing && sameType && schema && portable(name, key)
                if (!accepted && key !in local) ignored++
                accepted
            }
        }.filterValues { it.isNotEmpty() }
        val main = requireNotNull(filtered[SettingsBackup.STORE_MAIN]) { "No transferable camera settings" }
        val review = buildList {
            if (LuxAutoBracket.KEY !in main)
                add("Auto Highlight · Exposure controls\nAdapts bracketing to light and burst length.")
            else if (LuxAutoHighlight.ADAPTIVE !in main)
                add("Auto Highlight · Exposure controls\nYour saved switch now uses light and burst length to choose exposures.")
            if (LuxAutoHighlight.ADAPTIVE !in main)
                add("Adaptive Highlights · Photo / AgX\nAdjusts bright tones in the JPEG.")
            if ("viewfinder_guide" !in main)
                add("Grid layouts · Monitor\nHold Grid to choose a layout.")
            if (RawFormatPreferenceStore.PREFS_NAME !in source || RawSizePreferenceStore.PREFS_NAME !in source)
                add("RAW size and format per lens were absent. Check your lens settings.")
            if (LuxDiskQueue.LIVE !in main)
                add("General · CRAW Live queue starts on unless Battery saver is active.")
            if (LuxDiskQueue.SAVER_LIVE !in main)
                add("General · Faster CRAW packing has been replaced by CRAW Live v2. Battery saver locks the queue to Original RAW.")
            if (LuxMotion.KEY !in main)
                add("Debug · Motion deblur is off by default.")
            if (LuxDiskQueue.LOCAL !in main)
                add("Merge · Local noise reduction is off by default.")
            if (missingLut) add("Import and select your custom LUT files separately.")
            if (source[SettingsBackup.STORE_MAIN]?.containsKey("sidecar_tree_uri") == true)
                add("Choose the sidecar folder again to grant access.")
        }
        return Plan(filtered, review, ignored)
    }
}
