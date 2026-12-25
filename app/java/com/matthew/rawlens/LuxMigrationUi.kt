// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import kotlin.concurrent.thread

/** Import is initiated from the newer version. We never write the older app. */
internal class LuxMigrationUi(private val host: MainActivity) {
    companion object { const val PICK_PREVIOUS = 0x4c62 }
    private val state by lazy { host.getSharedPreferences("rawlux_migration_state", Context.MODE_PRIVATE) }
    private val pm get() = host.packageManager
    private var checking = false
    private var busy = false
    private val alive get() = !host.isFinishing && !host.isDestroyed

    @Suppress("DEPRECATION")
    private fun verified(pkg: String): Boolean = runCatching {
        if (!LuxMigration.older(pkg, host.packageName)) return@runCatching false
        val provider = pm.resolveContentProvider("$pkg.settings", 0) ?: return@runCatching false
        provider.packageName == pkg && provider.authority == "$pkg.settings" && provider.exported &&
            pm.checkSignatures(host.packageName, pkg) == PackageManager.SIGNATURE_MATCH
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun sources(): List<LuxMigration.Source> {
        LuxMigration.parallelSource(host.packageName)?.let { original ->
            return if (runCatching { pm.getPackageInfo(original.pkg, 0) }.isSuccess)
                listOf(original) else emptyList()
        }
        val supported = runCatching {
            pm.queryIntentContentProviders(Intent(LuxMigration.ACTION), 0).mapNotNull { item ->
                val info = item.providerInfo ?: return@mapNotNull null
                val pkg = info.packageName
                if (info.authority != "$pkg.settings" || !LuxMigration.older(pkg, host.packageName)) null
                else LuxMigration.Source(pkg, verified(pkg))
            }
        }.getOrDefault(emptyList())
        // A release can be visible through its authority even when the OEM
        // does not return the implicit provider intent. Probe known IDs only.
        val known = listOfNotNull(LuxMigration.previous(host.packageName), LuxMigration.LEGACY)
            .distinct().mapNotNull { pkg ->
                if (verified(pkg)) LuxMigration.Source(pkg, true) else runCatching {
                    pm.getPackageInfo(pkg, 0)
                    LuxMigration.Source(pkg, false)
                }.getOrNull()
            }
        return LuxMigration.sources(host.packageName, supported + known)
    }

    private val changesKey get() = "news_" + BuildConfig.VERSION_CODE
    private fun releaseNotes(panel: LuxPanel) = panel
        .section("Capture",
            "The Find X9 Ultra starts at 8 frames on a fresh install. Auto Highlight can use one short frame. Tap the format badge between bursts while the queue runs.")
        .section("Image quality",
            "Choose NTRL or AgX under Photo. Try Directional chroma denoise and Edge sharpening under JPEG options. LK-R checks for conflicting tiles in JPEG and DNG.")
        .section("Controls",
            "Search settings as you type. Hold Grid to switch layouts. Find Battery saver, preview resolution and CRAW Live v2 in General.")
        .section("Experimental",
            "Gyro-assisted sharpness and Motion deblur are unfinished. Both are off by default in Debug.")

    fun whatsNew(allowImport: Boolean = false) {
        state.edit().putBoolean(changesKey,true).apply()
        val panel = releaseNotes(LuxPanel(host,"What’s new · " + BuildConfig.VERSION_NAME))
            .section("Settings transfer",
                "In-place updates keep your settings. To copy them from a separate installation, open General → Backup & restore.")
            .action("Done")
        if (allowImport) panel.action("Import previous settings") { choose() }
        panel.show()
    }

    /** The release prompt belongs to the installation. Importing an old file
     * cannot trigger it again. In-place beta upgrades only get change notes. */
    fun onFocus() {
        if (checking || busy || !alive) return
        if (!state.getBoolean("waitingForExport", false) && state.getBoolean("offered", false) &&
            state.getBoolean(changesKey,false)) return
        checking = true
        host.window.decorView.postDelayed({
            checking = false
            if (!alive || !host.activityResumed || host.videoRecording || host.previewPower.running || busy) return@postDelayed
            val waiting = state.getBoolean("waitingForExport", false)
            if (waiting) {
                state.edit().remove("waitingForExport").apply()
                chooseJson()
            } else if (host.hasWindowFocus() && host.settingsDialog == null) {
                if (!state.getBoolean("offered", false)) {
                    state.edit().putBoolean("offered",true).putBoolean(changesKey,true).apply()
                    val prior = sources().firstOrNull()
                    if (prior == null) whatsNew(allowImport = LuxMigration.parallelSource(host.packageName) != null)
                    else offer(prior,first = true)
                } else if (!state.getBoolean(changesKey,false)) whatsNew(allowImport = sources().isNotEmpty())
            }
        }, 750L)
    }

    fun choose() {
        if (busy) return
        val options = sources()
        when (options.size) {
            0 -> chooseJson()
            1 -> offer(options.first())
            else -> {
                val panel = LuxPanel(host,"Import from RawLUX")
                for (option in options) panel.action(option.title + if (option.direct) "" else " · JSON") { offer(option) }
                panel.action("Cancel").show()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun offer(source: LuxMigration.Source, first: Boolean = false) {
        val version = LuxMigration.displayVersion(source.pkg, runCatching {
            pm.getPackageInfo(source.pkg, 0).versionName
        }.getOrNull())
        val panel = LuxPanel(host,"RawLUX $version found")
        if (source.direct) {
            panel.body("Use your saved settings in this release? Matching choices here will be replaced. ${source.title} stays unchanged.")
                .action("Import settings") {
                    load(Uri.parse("content://${source.pkg}.settings${LuxMigration.PATH}"), source.pkg)
                }.action("Choose JSON instead") { pick() }
        } else {
            val route = Intent(LuxMigration.OPEN_BACKUP).setPackage(source.pkg)
            val backup = route.resolveActivity(pm)?.takeIf { it.packageName == source.pkg }
            val launch = if (backup != null) route.setComponent(backup).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                else pm.getLaunchIntentForPackage(source.pkg)
            panel.body("Android keeps each installation’s settings separate. To copy yours, export a JSON file from the older app. If you already have one, choose it below.")
                .section("1. Export in $version",
                    if (backup != null) "On the Backup & restore screen, tap Export settings to JSON."
                    else "This version opens the camera. Go to Settings → General → Backup & restore → Export settings to JSON.")
                .section("2. Return to " + BuildConfig.VERSION_NAME, "Choose the file to replace matching settings here.")
                .action("Choose JSON") { pick() }
            if (launch != null) panel.action(if (backup != null) "Backup in $version" else "Open $version to export") {
                state.edit().putBoolean("waitingForExport",true).apply()
                runCatching { host.startActivity(launch) }.onFailure {
                    state.edit().remove("waitingForExport").apply()
                    chooseJson()
                }
            }
        }
        panel.action("Later") { if (first) whatsNew() }.show()
    }

    private fun chooseJson() {
        LuxPanel(host,"Import into " + BuildConfig.VERSION_NAME)
            .body("Choose the JSON exported by your older RawLUX. Only saved choices will be replaced. Export your current settings first if you need a backup.")
            .action("Choose JSON") { pick() }.action("Cancel").show()
    }

    private fun pick() = host.settingsTransfer.import(PICK_PREVIOUS)
    fun fromFile(uri: Uri) = load(uri, null)

    private fun load(uri: Uri, pkg: String?) {
        if (busy || !alive) return
        busy = true
        // Recheck the signer on selection. A file chosen through SAF has its
        // own explicit user grant. Never dereference a path from backup data.
        thread(name = "RawLUX-settings-import") {
            val result = runCatching {
                if (pkg != null) require(verified(pkg))
                require(uri.scheme == "content")
                val incoming = SettingsBackup.fromJson(host.settingsTransfer.read(uri))
                val before = host.luxSnapshot()
                val luts = EncodedVideoLutLibrary(host).entries().map { it.name }.toSet()
                val plan = LuxMigration.plan(incoming, before, luts)
                plan to before
            }
            host.runOnUiThread {
                busy = false
                if (!alive) return@runOnUiThread
                val (plan, before) = result.getOrElse {
                    failure("No changes were made. Choose an exported RawLUX settings JSON file.")
                    return@runOnUiThread
                }
                try {
                    host.settingsTransfer.overlay(plan, before)
                } catch (error: Exception) {
                    failure(if (error.suppressed.isEmpty()) "Could not save settings. Your previous choices were restored."
                        else "Saving and rollback failed. Check free space and restore a saved backup.")
                    return@runOnUiThread
                }
                val count = "${plan.count} saved values imported." +
                    if (plan.ignored > 0) " ${plan.ignored} skipped." else ""
                val panel = LuxPanel(host,"Settings imported").body(count)
                if (plan.review.isNotEmpty()) {
                    panel.section("New or missing settings",
                        "Settings absent from the backup keep their current values.")
                    for (hint in plan.review) {
                        val parts = hint.split('\n',limit=2)
                        if (parts.size == 2) panel.section(parts.first(),parts.last()) else panel.body(hint)
                    }
                }
                releaseNotes(panel)
                state.edit().putBoolean(changesKey,true).apply()
                panel.action("Reload RawLUX") { host.recreate() }.show(cancelable=false)
            }
        }
    }
    private fun failure(reason: String) {
        LuxPanel(host,"Import failed").body(reason)
            .action("Choose JSON") { pick() }.action("Cancel").show()
    }
}
