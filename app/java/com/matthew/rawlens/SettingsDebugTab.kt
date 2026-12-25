// SPDX-FileCopyrightText: 2026 RawLens contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.matthew.rawlens

import com.matthew.rawlens.MainActivity.Companion.KEY_LOGCAT_FILE

import com.matthew.rawlens.MainActivity.Companion.KEY_RAW_VF_DEBUG_OVERLAY

import com.matthew.rawlens.MainActivity.Companion.KEY_DEBUG_OVERLAY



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

/** Settings → Debug. Moved verbatim from MainActivity.showSettings (showDebugTab). */
internal fun MainActivity.showDebugSettings(p: SettingsPage) {
    val content = p.content
    fun sectionTitle(text: String): TextView = p.kit.sectionTitle(text)
    fun polish() = p.kit.polish()
    fun markActive(active: Button) = p.markActive(active)
    val debugTab = p.tabs[8]
        rawZslSettingsStatus = null
        sidecarSettingsStatus = null
        content.removeAllViews()
        LuxLensMeasurements.addControls(p)
        content.addView(sectionTitle("Camera diagnostics"))
        content.addView(p.kit.sectionDesc("Choose one overlay at a time. Enabling an overlay turns the other one off."))
        // The two debug overlays stack on the same corner: enabling one
        // switches the other off. The guard stops the programmatic
        // uncheck from ping-ponging back through the other listener.
        var overlayExclusionGuard = false
        var cameraDebugSettingsSwitch: SettingsSwitch? = null
        var rawVfDebugSettingsSwitch: SettingsSwitch? = null
        content.addView(SettingsSwitch(this).apply {
            text = "Camera2 debug overlay"
            setTextColor(getColor(R.color.text_primary))
            isChecked = lensPreferences().getBoolean(KEY_DEBUG_OVERLAY, false)
            cameraDebugSettingsSwitch = this
            setOnCheckedChangeListener { _, enabled ->
                if (overlayExclusionGuard) return@setOnCheckedChangeListener
                lensPreferences().edit().putBoolean(KEY_DEBUG_OVERLAY, enabled).apply()
                debugOverlay.visibility = if (enabled) View.VISIBLE else View.GONE
                if (enabled) {
                    overlayExclusionGuard = true
                    try {
                        lensPreferences().edit().putBoolean(KEY_RAW_VF_DEBUG_OVERLAY, false).apply()
                        rawVfDebugSettingsSwitch?.isChecked = false
                        rawVfDebugOverlay.visibility = View.GONE
                    } finally {
                        overlayExclusionGuard = false
                    }
                    debugOverlay.post { positionWholeRotatedPanels() }
                }
            }
        })
        content.addView(SettingsSwitch(this).apply {
            text = "RAW viewfinder debug overlay"
            setTextColor(getColor(R.color.text_primary))
            isChecked = lensPreferences().getBoolean(KEY_RAW_VF_DEBUG_OVERLAY, false)
            rawVfDebugSettingsSwitch = this
            setOnCheckedChangeListener { _, enabled ->
                if (overlayExclusionGuard) return@setOnCheckedChangeListener
                lensPreferences().edit().putBoolean(KEY_RAW_VF_DEBUG_OVERLAY, enabled).apply()
                rawVfDebugOverlay.visibility = if (enabled) View.VISIBLE else View.GONE
                if (enabled) {
                    overlayExclusionGuard = true
                    try {
                        lensPreferences().edit().putBoolean(KEY_DEBUG_OVERLAY, false).apply()
                        cameraDebugSettingsSwitch?.isChecked = false
                        debugOverlay.visibility = View.GONE
                    } finally {
                        overlayExclusionGuard = false
                    }
                    rawVfDebugOverlay.post { positionWholeRotatedPanels() }
                }
            }
        })
        previewPower.addControls(p)
        val luxPrefs = LkrTuning.prefs(this@showDebugSettings)
        content.addView(sectionTitle("Experimental photo tools"))
        val gyroPrefs = LkrTuning.prefs(this)
        val gyroRow = LuxSwitchRow(p.kit, "Gyro-assisted sharpness",
            "Unfinished. Off by default. LK-R checks gyro readings against image detail when selecting frames. Results vary and a sharper frame may be missed. Requires synchronized sensor timing.",
            gyroPrefs.getBoolean(LuxGyro.KEY,false)) {
            gyroPrefs.edit().putBoolean(LuxGyro.KEY,it).apply()
            controllerIfReady?.refreshGyroRate()
        }
        if (getSystemService(android.hardware.SensorManager::class.java)?.getDefaultSensor(android.hardware.Sensor.TYPE_GYROSCOPE) == null)
            gyroRow.disabledBecause("No gyroscope is available. LK-R uses image sharpness alone.")
        else if (controllerIfReady?.gyroClockAvailable() == false)
            gyroRow.disabledBecause("This lens does not report synchronized camera timestamps. LK-R uses image sharpness alone. Your choice is kept for supported lenses.")
        content.addView(gyroRow.view)
        p.content.addView(p.kit.luxSwitch("Motion deblur",
            "Unfinished. Off by default. LK-R can miss motion or leave ghost images. The correction targets JPEGs. In Program Mode with Auto Highlight and 7+ frames, one short exposure may replace a normal frame in good light, also affecting the merged DNG.",
            luxPrefs.getBoolean(LuxMotion.KEY,false)) { enabled ->
            luxPrefs.edit().putBoolean(LuxMotion.KEY,enabled).apply()
        })
        content.addView(sectionTitle("RAW and JPEG protection"))
        val colorCheck = LuxSwitchRow(p.kit, "0 EV color check",
            "At ISO 3200 and above, checks shadow colours against matching 0 EV frames. Requires Adaptive RAW protection and Directional chroma denoise.",
            luxPrefs.getBoolean(LuxColorReference.KEY,true)) { enabled ->
            luxPrefs.edit().putBoolean(LuxColorReference.KEY,enabled).apply()
        }
        fun refreshColor(adaptive: Boolean) {
            val directional = luxPrefs.getBoolean(LuxJpeg.DIRECTIONAL,false)
            colorCheck.disabledBecause(when {
                !adaptive && !directional -> "Turn on Adaptive RAW protection here and Directional chroma denoise in JPEG finishing to restore your saved choice."
                !adaptive -> "Turn on Adaptive RAW protection above to restore your saved choice."
                !directional -> "Turn on Directional chroma denoise in JPEG options → JPEG finishing to restore your saved choice."
                else -> null
            })
        }
        val adaptive = luxPrefs.getBoolean(LuxColorReference.ADAPTIVE,true)
        p.content.addView(p.kit.luxSwitch("Adaptive RAW protection",
            "Uses matching frames to guide denoise, highlight protection and edge sharpening in new LK-R JPEGs. Turning it off also pauses the 0 EV color check. No extra exposures.",
            adaptive) { enabled ->
            luxPrefs.edit().putBoolean(LuxColorReference.ADAPTIVE,enabled).apply()
            refreshColor(enabled)
        })
        refreshColor(adaptive)
        content.addView(colorCheck.view)
        content.addView(sectionTitle("App log"))
        content.addView(SettingsSwitch(this).apply {
            text = "Save app logs"
            setTextColor(getColor(R.color.text_primary))
            isChecked = lensPreferences().getBoolean(KEY_LOGCAT_FILE, false)
            setOnCheckedChangeListener { _, enabled ->
                lensPreferences().edit().putBoolean(KEY_LOGCAT_FILE, enabled).apply()
                if (enabled) LogcatFileWriter.start(this@showDebugSettings)
                else LogcatFileWriter.stop()
            }
        })
        content.addView(Button(this).apply {
            text = "Share latest log"
            setOnClickListener { shareLatestLog() }
        })
        content.addView(TextView(this).apply {
            text = LogcatFileWriter.statusLine()
            setTextColor(getColor(R.color.text_primary))
            textSize = 11f
            setPadding(0, dp(4), 0, 0)
        })
        content.addView(TextView(this).apply {
            tag = "settings-description"
            text = "The app's own logcat streams to its private folder and is " +
                "mirrored to Download/RawLens/logs/ by itself (no permission " +
                "needed, no taps): 8 MB sessions, newest 5 kept, crashes " +
                "appended before the process dies. After a crash on launch, " +
                "the next start re-exports that session and offers to share it."
            setTextColor(getColor(R.color.text_secondary))
            textSize = 11f
        })
        markActive(debugTab)
        polish()
}
