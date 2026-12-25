// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.view.View
import android.widget.Toast

/** Reuse the B7 store and plain-text format. Each completed LK-R photo adds one line. */
internal object LuxLensMeasurements {
    const val LIMIT = 100
    const val COLLECT = "lens_collect"
    const val READINGS = "lens_readings"

    // Reuse the old opt-in. No new permission, no collection on a fresh install.
    // A queued job gets one session token. Switching off invalidates pending writes
    // even if the user re-enables diagnostics before that job completes.
    private var epoch = 0L
    fun enabled(settings: SharedPreferences) = settings.getBoolean(COLLECT, false)

    @Synchronized fun begin(settings: SharedPreferences): LuxStages? =
        if (enabled(settings)) LuxStages(epoch) else null

    fun startShot(settings: SharedPreferences) = begin(settings)?.apply { stageStartNs = System.nanoTime() }

    fun resumeShot(settings: SharedPreferences, session: LuxStages?): LuxStages? =
        session?.takeIf { active(settings, it) }

    @Synchronized fun active(settings: SharedPreferences, session: LuxStages): Boolean =
        session.epoch == epoch && enabled(settings)

    @Synchronized fun publish(settings: SharedPreferences, session: LuxStages, action: () -> Unit) {
        if (active(settings, session)) action()
    }

    fun records(text: String?): List<String> =
        text.orEmpty().lines().filter { it.isNotBlank() }.takeLast(LIMIT)

    fun append(previous: String?, row: String): String {
        if (previous.isNullOrBlank()) return row
        // Normal logs are already normalized. Avoid splitting up to 100 long records per shot.
        if (previous.startsWith('\n') || previous.endsWith('\n') || '\r' in previous || "\n\n" in previous)
            return (records(previous).takeLast(LIMIT - 1) + row).joinToString("\n")
        var start = previous.length
        repeat(LIMIT - 1) {
            start = previous.lastIndexOf('\n', start - 1)
            if (start < 0) return previous + "\n" + row
        }
        return buildString(previous.length - start + row.length) {
            append(previous, start + 1, previous.length)
            append('\n')
            append(row)
        }
    }

    /** Copy just the B7-B10 opt-in to the settings that can be transferred.
     * The diagnostic rows and last-merge text always remain device-local. */
    @Synchronized
    fun adoptPreviousChoice(settings: SharedPreferences, status: SharedPreferences) {
        if (status.contains(COLLECT)) {
            if (!settings.contains(COLLECT))
                settings.edit().putBoolean(COLLECT,status.getBoolean(COLLECT,false)).apply()
            status.edit().remove(COLLECT).apply()
        }
    }

    // Serialize the writer with opt-out so a pending write cannot undo a clear.
    @Synchronized
    fun setCollecting(prefs: SharedPreferences, enabled: Boolean, settings: SharedPreferences = prefs) {
        if (!enabled) epoch++
        val edit = settings.edit().putBoolean(COLLECT, enabled)
        if (!enabled && prefs === settings) edit.remove(READINGS)
        edit.apply()
        if (!enabled && prefs !== settings)
            prefs.edit().remove(READINGS).remove("last").remove("summary").apply()
    }

    @Synchronized
    fun record(prefs: SharedPreferences, settings: SharedPreferences = prefs, makeRow: () -> String) {
        if (!settings.getBoolean(COLLECT, false)) return
        val next = append(prefs.getString(READINGS, null), makeRow())
        prefs.edit().putString(READINGS, next).apply()
    }

    @Synchronized fun clearLocal(context: Context) {
        epoch++
        context.getSharedPreferences(X9uBurst.RECEIPT_STORE, Context.MODE_PRIVATE)
            .edit().remove(READINGS).remove("last").remove("summary").apply()
        context.getSharedPreferences("rawlux_merge_timing", Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun addControls(page: SettingsPage) {
        val kit = page.kit
        val host = kit.activity
        val prefs = host.getSharedPreferences(X9uBurst.RECEIPT_STORE, Context.MODE_PRIVATE)
        val settings = LkrTuning.prefs(host)
        val copy = kit.settingsButton("Copy lens measurements")
        fun current() = records(prefs.getString(READINGS, null))
        fun refresh() {
            val count = if (enabled(settings)) current().size else 0
            copy.text = when {
                !enabled(settings) -> "Copy lens measurements · Diagnostics off"
                count == 0 -> "Copy lens measurements · No records yet"
                else -> "Copy lens measurements · $count/$LIMIT LK-R photos"
            }
            copy.isEnabled = count > 0
            copy.alpha = if (count > 0) 1f else .5f
        }
        page.content.addView(kit.sectionTitle("LK-R diagnostics"))
        page.content.addView(kit.luxSwitch("Performance diagnostics",
            "Keeps lens data and burst, queue, merge and save times for the last $LIMIT LK-R photos on this device. " +
                "Also checks app responsiveness and memory use. No images or location. " +
                "Off by default. Turning it off clears the measurements and last merge report.",
            enabled(settings)) { enabled ->
            setCollecting(prefs, enabled, settings)
            (host as? MainActivity)?.updatePerformanceDiagnostics(enabled)
            if (!enabled) host.getSharedPreferences("rawlux_merge_timing", Context.MODE_PRIVATE).edit().clear().apply()
            refresh()
        })
        copy.setOnClickListener {
            if (!enabled(settings)) return@setOnClickListener
            val rows = current()
            if (rows.isEmpty()) return@setOnClickListener
            val clip = ClipData.newPlainText("RawLUX lens measurements", rows.joinToString("\n"))
            host.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            Toast.makeText(host, "Lens measurements copied", Toast.LENGTH_SHORT).show()
        }
        // A queued merge may finish while Debug is open. Listen only while visible.
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == READINGS || key == null) refresh()
        }
        copy.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                prefs.registerOnSharedPreferenceChangeListener(listener)
                refresh()
            }
            override fun onViewDetachedFromWindow(v: View) {
                prefs.unregisterOnSharedPreferenceChangeListener(listener)
            }
        })
        refresh()
        page.content.addView(copy)
    }
}
