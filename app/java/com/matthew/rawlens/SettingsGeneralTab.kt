// SPDX-FileCopyrightText: 2026 RawLens contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.matthew.rawlens

import com.matthew.rawlens.MainActivity.Companion.KEY_FOCUS_MAGNIFIER
import com.matthew.rawlens.MainActivity.Companion.KEY_FOCUS_PEAKING_COLOR

import com.matthew.rawlens.MainActivity.Companion.KEY_FOCUS_PEAKING

import com.matthew.rawlens.MainActivity.Companion.LOCATION_PERMISSION

import com.matthew.rawlens.MainActivity.Companion.KEY_DNG_COMPRESSION

import com.matthew.rawlens.MainActivity.Companion.KEY_DNG_WRITER_BACKEND


import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.PowerManager
import android.net.Uri
import android.hardware.SensorManager
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Button
import android.widget.ProgressBar
import android.widget.ImageButton
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.graphics.Typeface
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import java.io.File
import java.util.Locale
import android.os.Build
import android.os.SystemClock

/** Settings → General. Moved verbatim from MainActivity.showSettings (showGeneralTab). */
internal fun MainActivity.showGeneralSettings(p: SettingsPage) {
    val content = p.content
    fun sectionTitle(text: String): TextView = p.kit.sectionTitle(text)
    fun sectionDesc(text: String): TextView = p.kit.sectionDesc(text)
    fun polish() = p.kit.polish()
    fun markActive(active: Button) = p.markActive(active)
    val generalTab = p.tabs[0]
        content.removeAllViews()
        val saverPrefs = LkrTuning.prefs(this)
        fun saving() = saverPrefs.getBoolean(X9uPolicy.SAVER,false)
        val menu = p.preview
        val resolution = Button(this)
        val resolutionHint = p.kit.inlineHint("")
        fun refreshResolution() {
            val locked = saving()
            resolution.isEnabled = !locked
            resolution.alpha = if (locked) .45f else 1f
            resolution.text = "Preview resolution: " + menu.label(vfResolution,locked)
            resolutionHint.text = menu.hint(locked)
        }
        resolution.setOnClickListener {
            if (saving()) return@setOnClickListener
            menu.choose(this,vfResolution) { selected ->
                selectVfResolution(selected)
                refreshResolution()
            }
        }
        refreshResolution()

        val queue = p.kit.settingsCheck("CRAW Live v2", LuxDiskQueue.liveEnabled(saverPrefs))
        val queueHint = p.kit.inlineHint("")
        val am = getSystemService(android.app.ActivityManager::class.java)
        val ram = android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }.totalMem / (1024*1024)
        var refreshingQueue = false
        fun refreshQueue() {
            refreshingQueue = true
            val saver = saving()
            val live = LuxDiskQueue.liveEnabled(saverPrefs)
            queue.isChecked = live
            queue.isEnabled = !saver
            queue.alpha = if (saver) .45f else 1f
            queueHint.text = if (saver) {
                "Battery saver uses Original RAW. The single merge worker skips CRAW decompression to keep long queues moving. New bursts need more temporary storage. Your CRAW choice returns when you turn Battery saver off."
            } else {
                (if (live) "CRAW Live v2" else "Original RAW") + "\n" +
                    "CRAW saves temporary storage with lossless compression. Original RAW uses less CPU for packing. Both need similar RAM during merging. Busy bursts can use Original RAW.\n" +
                    LuxDiskQueue.recommendation(false, am?.isLowRamDevice == true, ram,
                        Runtime.getRuntime().availableProcessors())
            }
            refreshingQueue = false
        }
        queue.setOnCheckedChangeListener { _, checked ->
            if (!refreshingQueue && !saving()) {
                saverPrefs.edit().putBoolean(LuxDiskQueue.LIVE, checked).apply()
                refreshQueue()
            }
        }
        refreshQueue()
        content.addView(sectionTitle("Battery"))
        content.addView(p.kit.luxSwitch("Battery saver", menu.saverDescription(), saving()) { checked ->
            saverPrefs.edit().putBoolean(X9uPolicy.SAVER,checked).apply()
            applyLuxSaver(checked)
            refreshQueue()
            refreshResolution()
        })
        content.addView(queue)
        content.addView(queueHint)
        content.addView(sectionDesc("The RAW preview changes immediately. Your previous choice returns when you turn Battery saver off. Android power saving and heavy load can reduce resolution further."))
        content.addView(sectionDesc("From the next merge, LK-R uses one worker with short pauses and JPEG filters use one thread. With Battery saver off, they use up to three and four workers respectively."))
        content.addView(sectionDesc((if (LuxLensMeasurements.enabled(saverPrefs)) LuxMergeTiming.read(this) else LuxMergeTiming.EXAMPLE) + " The energy example assumes a 25% drop in power. It is not a battery measurement."))
        content.addView(p.kit.settingsCheck("Pause camera while in Settings", pauseCameraInSettings()).apply {
            setOnCheckedChangeListener { _, on ->
                lensPreferences().edit().putBoolean(KEY_PAUSE_CAMERA_IN_SETTINGS, on).apply()
                if (on) pauseCameraForSettings() else startCameraWhenReady()
            }
        })
        content.addView(sectionDesc("Saves battery by closing the camera while Settings is open. Active recordings continue."))

        content.addView(sectionTitle("Shutter"))
        content.addView(SettingsSwitch(this).apply {
            text = "Shutter sound"
            isChecked = lensPreferences().getBoolean(KEY_SHUTTER_SOUND, true)
            setOnCheckedChangeListener { _, enabled ->
                lensPreferences().edit().putBoolean(KEY_SHUTTER_SOUND, enabled).apply()
            }
        })
        content.addView(sectionDesc("Classic film SLR click. Follows Android silent/vibrate mode and system sound volume. Touch vibration follows Android's haptic feedback setting."))
        val hapticsEnabled = lensPreferences().getBoolean(KEY_SHUTTER_HAPTICS, true)
        val hapticsStrength = lensPreferences().getInt(
            KEY_SHUTTER_HAPTICS_STRENGTH, DEFAULT_SHUTTER_HAPTICS_STRENGTH
        ).coerceIn(0, 100)
        val strengthLabel = TextView(this).apply {
            text = "Vibration strength: $hapticsStrength%"
            setTextColor(getColor(R.color.text_secondary))
        }
        val strengthSlider = SettingsSlider(this).apply {
            max = 100
            progress = hapticsStrength
            contentDescription = "Shutter button vibration strength"
            isEnabled = hapticsEnabled
            setOnSettingsSliderChangeListener(object : SettingsSlider.OnSettingsSliderChangeListener {
                override fun onProgressChanged(seekBar: SettingsSlider, progress: Int, fromUser: Boolean) {
                    strengthLabel.text = "Vibration strength: $progress%"
                    if (fromUser) lensPreferences().edit().putInt(KEY_SHUTTER_HAPTICS_STRENGTH, progress).apply()
                }
                override fun onStartTrackingTouch(seekBar: SettingsSlider) = Unit
                override fun onStopTrackingTouch(seekBar: SettingsSlider) = Unit
            })
        }
        content.addView(SettingsSwitch(this).apply {
            text = "Shutter button vibration"
            isChecked = hapticsEnabled
            setOnCheckedChangeListener { _, enabled ->
                lensPreferences().edit().putBoolean(KEY_SHUTTER_HAPTICS, enabled).apply()
                strengthSlider.isEnabled = enabled
                strengthLabel.visibility = if (enabled) View.VISIBLE else View.GONE
                strengthSlider.visibility = strengthLabel.visibility
            }
        })
        strengthLabel.visibility = if (hapticsEnabled) View.VISIBLE else View.GONE
        strengthSlider.visibility = strengthLabel.visibility
        content.addView(strengthLabel)
        content.addView(strengthSlider)
        content.addView(sectionDesc("Feel a short vibration when the shutter accepts a tap. Set the strength to 0% to turn it off. On phones without intensity control, strength adjusts pulse length."))
        content.addView(sectionTitle("RAW capture"))
        content.addView(p.kit.navRow("DNG sensor calibration", "Black and white levels, noise and color") {
            showDngMetadataOverrideEditor()
        })
        content.addView(p.kit.navRow("Vendor keys", "Per-lens session and request settings") {
            showVendorKeysEditor()
        })
        content.addView(Button(this).apply {
            fun refresh() { text = "DNG writer backend: ${dngWriterBackend().label}" }
            refresh()
            setOnClickListener {
                val entries = DngWriterBackend.entries.toTypedArray()
                val current = dngWriterBackend()
                RawLensDialogBuilder(this@showGeneralSettings)
                    .setTitle("DNG writer backend")
                    .setSingleChoiceItems(entries.map { it.label }.toTypedArray(), current.ordinal) { dialog, which ->
                        val selected = entries[which]
                        lensPreferences().edit().putString(KEY_DNG_WRITER_BACKEND, selected.preferenceValue).apply()
                        setStatus("WRITER • ${selected.name}")
                        refresh()
                        dialog.dismiss()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })
        content.addView(TextView(this).apply {
            tag = "settings-description"
            text = "Android DngCreator is the default. AUTO falls back to TinyDNG. Compatibility applies lens shading to single-frame Bayer pixels for editors such as RapidRAW: permanent correction, larger uncompressed 32-bit files, no JXL. It requires a shading map or shading already applied by the camera. It does not straighten distortion or change merged/AI DNG saves."
            setTextColor(getColor(R.color.text_secondary))
            textSize = 11f
        })
        content.addView(Button(this).apply {
            fun refresh() { text = "DNG compression: ${dngCompression().label}" }
            refresh()
            setOnClickListener {
                val entries = DngCompression.entries.toTypedArray()
                val current = dngCompression()
                RawLensDialogBuilder(this@showGeneralSettings)
                    .setTitle("DNG compression")
                    .setSingleChoiceItems(entries.map { it.label }.toTypedArray(), current.ordinal) { dialog, which ->
                        val selected = entries[which]
                        lensPreferences().edit().putString(KEY_DNG_COMPRESSION, selected.preferenceValue).apply()
                        setStatus("DNG • ${selected.name}")
                        refresh()
                        dialog.dismiss()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })
        content.addView(TextView(this).apply {
            tag = "settings-description"
            text = "Lossless JPEG uses standard DNG compression for Bayer DNGs, including packed captures and 16-bit HDR+ merges. " +
                "JXL stores the mosaic losslessly (DNG 1.7, like iPhone ProRAW) at roughly half the size. " +
                "Needs Lightroom / Adobe DNG Converter 16+ or Apple Photos — darktable and most LibRaw tools cannot read JXL DNGs yet. " +
                "Single-frame and HDR+ merged DNGs; packed, float, and linear DNGs do not use JXL. " +
                "Both compression formats preserve capture location."
            setTextColor(getColor(R.color.text_secondary))
            textSize = 11f
        })

        content.addView(SettingsSwitch(this).apply {
            text = "Lossless compression for linear DNGs"
            isChecked = lensPreferences().getBoolean(LinearRgbDngSaver.KEY_LOSSLESS_JPEG, false)
            setOnCheckedChangeListener { _, checked ->
                lensPreferences().edit().putBoolean(LinearRgbDngSaver.KEY_LOSSLESS_JPEG, checked).apply()
            }
        })
        content.addView(sectionDesc(
            "Uses lossless JPEG for MFSR and LK-R Lite DNGs. Leave off for the widest RAW editor compatibility."
        ))

        content.addView(sectionTitle("Viewfinder"))
        content.addView(resolution)
        content.addView(resolutionHint)
        val steady = lensPreferences().getBoolean(LuxSteadyPreview.KEY, false)
        val warning = LuxSwitchRow(p.kit, "Camera shake warning",
            "With Steady viewfinder on, warns about sustained shake during long telephoto bursts. Hold steady to reduce blur at slow shutter speeds.",
            lensPreferences().getBoolean(LuxShakeNotice.KEY,LuxShakeNotice.DEFAULT)) { enabled ->
            lensPreferences().edit().putBoolean(LuxShakeNotice.KEY, enabled).apply()
            refreshSteadyPreview()
        }
        fun refreshWarning(enabled: Boolean) {
            warning.disabledBecause(if (enabled) null else
                "Turn on Steady viewfinder above to restore your saved choice. The warning alerts you to shake that the stabilized preview can hide.")
        }
        refreshWarning(steady)
        content.addView(p.kit.luxSwitch("Steady viewfinder",
            "Smooths the RAW photo preview on all supported rear lenses. Preview zoom is 3%, or 5% from 55 mm equivalent. Photos and OIS stay unchanged.",
            steady) { enabled ->
            lensPreferences().edit().putBoolean(LuxSteadyPreview.KEY, enabled).apply()
            refreshWarning(enabled)
            refreshSteadyPreview()
        })
        content.addView(warning.view)
        content.addView(Button(this).apply {
            fun refresh() { text = "RAW camera streams: ${controller.rawStreamMode().label}" }
            refresh()
            setOnClickListener {
                p.kit.chooseEnum("RAW camera streams", controller.rawStreamMode(), { it.label }) { picked ->
                    controller.setRawStreamMode(picked)
                    refresh()
                }
            }
        })
        content.addView(sectionDesc(
            "Automatic uses camera detection. RAW only also disables the ISP viewfinder. " +
                "Preview + RAW requires both streams. Switch back to Automatic if the camera cannot start."
        ))
        content.addView(p.kit.settingsCheck(
            "Physical camera compatibility", controller.physicalCameraCompatibilityEnabled()
        ).apply {
            setOnCheckedChangeListener { _, checked ->
                controller.setPhysicalCameraCompatibilityEnabled(checked)
            }
        })
        content.addView(sectionDesc(
            "Uses the Xiaomi 13 Ultra workaround for eligible lenses by opening them through " +
                "their logical camera. Try it if focus or exposure misbehaves on an auxiliary lens. " +
                "Turn it off if lens switching or stabilization gets worse."
        ))
        content.addView(p.kit.settingsCheck("Always use ISP preview", ispPreviewAlways()).apply {
            setOnCheckedChangeListener { _, checked ->
                setIspPreviewAlways(checked)
                setStatus(if (checked) "ISP PREVIEW • ON" else "ISP PREVIEW • OFF")
            }
        })
        content.addView(p.kit.sectionDesc(
            "Shows the camera's own ISP preview (no noise reduction, no sharpening) instead of " +
                "the RAW viewfinder, including full-resolution capture: less GPU, battery and heat while framing, but not the RAW " +
                "look. Some phones cannot run a preview stream together with RAW; they stay on " +
                "the RAW viewfinder."
        ))
        content.addView(Button(this).apply {
            text = "Preview: " + vfPreviewModeChoice().let { (mode, label) -> label(mode) }
            setOnClickListener {
                val (mode, modeLabel) = vfPreviewModeChoice()
                p.kit.chooseEnum("Preview", mode, modeLabel) { picked ->
                    selectVfPreviewMode(picked)
                    text = "Preview: " + vfPreviewModeChoice().let { (mode, label) -> label(mode) }
                }
            }
        })
        content.addView(Button(this).apply {
            fun refresh() { text = "Exposure overlay: ${rawExposureSettings.overlay.label}" }
            refresh()
            setOnClickListener {
                p.kit.chooseEnum("Exposure overlay", rawExposureSettings.overlay, { it.label }) { picked ->
                    saveRawExposureAssist(rawExposureSettings.copy(overlay = picked))
                    refresh()
                }
            }
        })
        content.addView(SettingsSwitch(this).apply {
            text = "RAW exposure meter"
            isChecked = rawExposureSettings.spotMeter
            setOnCheckedChangeListener { _, enabled -> saveRawExposureAssist(rawExposureSettings.copy(spotMeter = enabled)) }
        })
        content.addView(Button(this).apply {
            fun refresh() { text = "RAW meter: ${rawExposureSettings.meterMode.label}" }
            refresh()
            setOnClickListener {
                p.kit.chooseEnum("RAW meter", rawExposureSettings.meterMode, { it.label }) { picked ->
                    saveRawExposureAssist(rawExposureSettings.copy(meterMode = picked))
                    refresh()
                }
            }
        })
        content.addView(sectionDesc("RAW values before white balance, tone mapping or LOG gain. Spot follows the photo AE target; recording uses centre. Average shows the whole frame's mean EV and estimated clipped area (any RAW channel); recording measures its crop. Sparse sampling can miss tiny clipped highlights. This readout does not change exposure. Zebras mark clipping and the measured noise floor with diagonal stripes, using a learned model when available; without a reliable estimate they mark the black floor. False colour maps −10 to 0 RAW EV. Waiting means no fresh RAW data."))
        content.addView(sectionTitle("Gestures"))
        content.addView(SettingsSwitch(this).apply {
            text = "Swipe on the viewfinder opens panels"
            setTextColor(getColor(R.color.text_primary))
            isChecked = lensPreferences().getBoolean(MainActivity.KEY_PREVIEW_PANEL_SWIPE, true)
            setOnCheckedChangeListener { _, enabled ->
                lensPreferences().edit().putBoolean(MainActivity.KEY_PREVIEW_PANEL_SWIPE, enabled).apply()
            }
        })
        content.addView(sectionDesc("A quick, long swipe down opens Settings, up opens quick controls. Swipes that start next to a ruler or the histogram, while the focus loupe is up, or within a second of tapping to focus are ignored. In Settings, swipe right from anywhere to go back. Double-tap a settings slider to reset it; hold ISO, SS, AF or EV to set it back to Auto; ALL AUTO in quick controls resets them all. On a ruler, moving it means manual; the button beside it shows AUTO, MANUAL (tap = back to Auto) or LOCKED; hold it to lock (focus ruler = AF-ON, exposure rulers = AE-L)."))
        content.addView(sectionTitle("Focus assist"))
        content.addView(SettingsSwitch(this).apply {
            text = "Focus peaking"
            setTextColor(getColor(R.color.text_primary))
            isChecked = focusPeakingEnabled
            setOnCheckedChangeListener { _, enabled ->
                focusPeakingEnabled = enabled
                lensPreferences().edit().putBoolean(KEY_FOCUS_PEAKING, enabled).apply()
                controller.setFocusPeakingEnabled(enabled)
                videoRecorder?.focusPeakingEnabled = enabled
                encodedVideoRecorder?.focusPeakingEnabled = enabled
                if (!enabled) setFocusPeakingVisible(false)
                setStatus(if (enabled) "PEAKING ON" else "PEAKING OFF")
            }
        })
        content.addView(sectionDesc("Draws thin colored contours along sharp edges during manual focus and tap-to-focus. The highlights appear only in the viewfinder."))
        content.addView(SettingsSwitch(this).apply {
            text = "Focus magnifier"
            setTextColor(getColor(R.color.text_primary))
            isChecked = focusPeakingOverlay.magnifierEnabled
            setOnCheckedChangeListener { _, enabled ->
                focusPeakingOverlay.magnifierEnabled = enabled
                lensPreferences().edit().putBoolean(KEY_FOCUS_MAGNIFIER, enabled).apply()
            }
        })
        content.addView(sectionDesc("Shows a 4× inset around the focus point while peaking is active."))
        content.addView(Button(this).apply {
            fun refresh() {
                text = "Peaking color: ${focusPeakingColor.label}"
            }
            refresh()
            setOnClickListener {
                p.kit.chooseEnum("Peaking color", focusPeakingColor, { it.label }) { picked ->
                    focusPeakingColor = picked
                    lensPreferences().edit()
                        .putString(KEY_FOCUS_PEAKING_COLOR, focusPeakingColor.preferenceValue).apply()
                    focusPeakingOverlay.peakingColor = focusPeakingColor
                    refresh()
                    setStatus("PEAKING • ${focusPeakingColor.label}")
                }
            }
        })
        content.addView(sectionDesc("Overlays, logs, and capture debug output live under the Debug tab."))
        content.addView(sectionTitle("Location"))
        var suppressGpsToggle = false
        content.addView(SettingsSwitch(this).apply {
            text = "Save GPS location (photos + MP4 video)"
            setTextColor(getColor(R.color.text_primary))
            isChecked = gpsEnabled()
            setOnCheckedChangeListener { button, enabled ->
                if (suppressGpsToggle) return@setOnCheckedChangeListener
                if (enabled == gpsEnabled()) return@setOnCheckedChangeListener
                if (enabled) {
                    if (gpsProvider?.hasPermission() == true) {
                        setGpsEnabled(true)
                    } else {
                        suppressGpsToggle = true
                        button.isChecked = false
                        suppressGpsToggle = false
                        requestPermissions(
                            GpsLocationProvider.permissions(), LOCATION_PERMISSION
                        )
                    }
                } else {
                    setGpsEnabled(false)
                }
            }
        })

        content.addView(sectionTitle("Settings backup"))
        content.addView(sectionDesc("You’re in RawLUX " + BuildConfig.VERSION_NAME +
            ". To move your settings to another version, export a JSON file here, then return to the other app to import it."))
        content.addView(Button(this).apply {
            text = "Import from previous RawLUX"
            setOnClickListener { previousRelease.choose() }
        })
        content.addView(sectionDesc("Copy saved choices from an installed release. Settings missing from the older version keep their current values. R1.0 requires its JSON export."))
        content.addView(sectionDesc("A full JSON backup includes RawLUX, JPEG, video, exposure, burst, denoise, lenses, DNG and PROGRAM settings. File import replaces the included stores. Reconnect folders and custom LUT files separately."))
        content.addView(Button(this).apply {
            text = "Export settings to JSON"
            setOnClickListener { settingsTransfer.export() }
        })
        content.addView(Button(this).apply {
            text = "Import settings from JSON"
            setOnClickListener {
                LuxPanel(this@showGeneralSettings, "Import settings?")
                    .body("This replaces the settings included in the file. Export first to keep a backup.")
                    .action("Choose file") { settingsTransfer.import() }
                    .action("Cancel").show()
            }
        })
        markActive(generalTab)
        polish()
        p.kit.collapseSection("RAW capture", "RAW capture", "DNG calibration, compression and vendor keys")
        p.kit.collapseSection("Viewfinder", "Viewfinder", "Camera streams, preview, exposure overlay and RAW meter")
        p.kit.collapseSection("Settings backup", LuxMigration.BACKUP_PAGE, "Previous RawLUX version or JSON file")
}
