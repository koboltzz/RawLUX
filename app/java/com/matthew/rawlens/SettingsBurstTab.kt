// SPDX-FileCopyrightText: 2026 RawLens contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.matthew.rawlens

import com.matthew.rawlens.MainActivity.Companion.KEY_ZSL_HYBRID_TOPUP
import com.matthew.rawlens.MainActivity.Companion.KEY_ZSL_REACTION_LATENCY_MS

import com.matthew.rawlens.MainActivity.Companion.MAX_RAW_ZSL_FRAMES

import com.matthew.rawlens.MainActivity.Companion.MIN_RAW_ZSL_FRAMES

import com.matthew.rawlens.MainActivity.Companion.DEFAULT_RAW_ZSL_FRAME_COUNT

import com.matthew.rawlens.MainActivity.Companion.KEY_RAW_ZSL_FRAME_COUNT


import com.matthew.rawlens.MainActivity.Companion.KEY_HDR_BRACKET_STOPS
import com.matthew.rawlens.MainActivity.Companion.KEY_LKR_HDR_DEBUG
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

private const val LATENCY_STEP_MS = 10

/** Settings → Burst. Moved verbatim from MainActivity.showSettings (showBurstTab). */
internal fun MainActivity.showBurstSettings(p: SettingsPage) {
    val content = p.content
    fun sectionTitle(text: String): TextView = p.kit.sectionTitle(text)
    fun sectionDesc(text: String): TextView = p.kit.sectionDesc(text)
    fun settingsCheck(label: String, checked: Boolean): SettingsSwitch = p.kit.settingsCheck(label, checked)
    fun polish() = p.kit.polish()
    fun markActive(active: Button) = p.markActive(active)
    val burstTab = p.tabs[4]
        content.removeAllViews()
        var updatePlan: () -> Unit = {}
        content.addView(sectionTitle("Offline burst merges"))
        content.addView(sectionDesc(
            "Staged IMG_<ts>_BURST.craw takes merge here later via MFSR, LK-R or HDR+, " +
                "to DNG, JPEG, or both. RAW Video never lists."
        ))
        content.addView(p.kit.navRow("Merges", "Develop saved bursts") { openMerges() })
        content.addView(SettingsSwitch(this).apply {
            text = "Save bursts for later merging"
            setTextColor(getColor(R.color.text_primary))
            isChecked = burstCrawEnabled
            setOnCheckedChangeListener { _, enabled ->
                if (enabled != burstCrawEnabled) setBurstCrawEnabled(enabled)
                updatePlan()
            }
        })
        content.addView(sectionDesc(
            "When on, the shutter saves one IMG_<ts>_BURST.craw instead of merging " +
                "immediately. ZSL Mode saves the full buffer. Other modes capture a fresh burst."
        ))
        content.addView(sectionTitle("ZSL Mode"))
        content.addView(SettingsSwitch(this).apply {
            text = "RAW buffering in ZSL Mode"
            setTextColor(getColor(R.color.text_primary))
            isChecked = captureExposureMode == CaptureExposureMode.ZSL
            setOnCheckedChangeListener { _, enabled ->
                // Do not update the old ZSL preference independently: doing so left the
                // Settings UI enabled while the capture mode restored AUTO on reopen.
                if (enabled != (captureExposureMode == CaptureExposureMode.ZSL)) {
                    applyCaptureExposureMode(
                        if (enabled) CaptureExposureMode.ZSL else CaptureExposureMode.AUTO
                    )
                    updatePlan()
                }
            }
        })
        content.addView(sectionDesc("Keeps full-resolution RAW frames in camera memory. Unsupported devices fall back to normal RAW."))
        content.addView(sectionTitle("Burst length"))
        var selectedFrameCount = lensPreferences()
            .getInt(KEY_RAW_ZSL_FRAME_COUNT, DEFAULT_RAW_ZSL_FRAME_COUNT)
            .coerceIn(MIN_RAW_ZSL_FRAMES, MAX_RAW_ZSL_FRAMES)
        val frameCountLabel = TextView(this).apply {
            text = LuxBurstInfo.selected(selectedFrameCount)
            setTextColor(getColor(R.color.text_primary))
            textSize = 14f
            setPadding(dp(12), dp(8), dp(12), 0)
        }
        content.addView(frameCountLabel)
        val summary = TextView(this).apply {
            setTextColor(getColor(R.color.text_secondary))
            isSingleLine = false
        }
        val autoHighlights = LkrTuning.prefs(this).getBoolean(LuxAutoBracket.KEY,true)
        val shortS = LkrTuning.prefs(this).getBoolean(Lucid.SHORT_S,true)
        updatePlan = {
            val label = LuxBurstInfo.label(selectedFrameCount, mfsrSettings, captureExposureMode,
                shortS, burstCrawEnabled, autoHighlights)
            val n = mfsrSettings.activeFrameCount(selectedFrameCount)
            val canSwitch = captureExposureMode == CaptureExposureMode.ZSL && !burstCrawEnabled && LuxAutoBracket.resolve(autoHighlights, mfsrSettings,
                captureExposureMode, LuxAutoBracket.ISO, n, captureExposureMode == CaptureExposureMode.ZSL) != mfsrSettings.lkrHdr
            val info = LuxBurstInfo.details(selectedFrameCount, mfsrSettings, captureExposureMode,
                shortS, burstCrawEnabled, label)
            val subjectHint = n>=7 && !burstCrawEnabled &&
                LuxAutoHighlight.active(autoHighlights,mfsrSettings,captureExposureMode) &&
                LkrTuning.prefs(this).getBoolean(LuxMotion.KEY,false)
            val note = if (subjectHint) "\nMotion deblur can use one short frame in good light when saving JPEGs." else ""
            summary.text = info + note + if (canSwitch)
                "\nAuto at ISO ${LuxAutoBracket.ISO}+ · Highlights only when bracketing" else ""
            summary.visibility = View.VISIBLE
        }
        fun commitBurst() {
            if (lensPreferences().getInt(KEY_RAW_ZSL_FRAME_COUNT, DEFAULT_RAW_ZSL_FRAME_COUNT) == selectedFrameCount) return
            lensPreferences().edit().putInt(KEY_RAW_ZSL_FRAME_COUNT, selectedFrameCount).apply()
            controller.setRawZslFrameCount(selectedFrameCount)
            setStatus("BURST / MERGE ×$selectedFrameCount")
        }
        val countSlider = SettingsSlider(this).apply {
            max = MAX_RAW_ZSL_FRAMES - MIN_RAW_ZSL_FRAMES
            progress = selectedFrameCount - MIN_RAW_ZSL_FRAMES
            contentDescription = "Frames per photo"
            setLabelFormatter { LuxBurstInfo.selected(it.toInt() + MIN_RAW_ZSL_FRAMES) }
        }
        fun stepButton(delta: Int) = TextView(this).apply {
            text = if (delta < 0) "−" else "+"
            contentDescription = if (delta < 0) "One fewer frame" else "One more frame"
            gravity = android.view.Gravity.CENTER
            textSize = 23f
            setTextColor(getColor(R.color.accent))
            val attr = android.util.TypedValue()
            if (theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,attr,true))
                setBackgroundResource(attr.resourceId)
            setOnClickListener {
                countSlider.progress = countSlider.progress + delta
                commitBurst()
            }
        }
        val less = stepButton(-1)
        val more = stepButton(1)
        fun refreshBurst() {
            frameCountLabel.text = LuxBurstInfo.selected(selectedFrameCount)
            less.isEnabled = selectedFrameCount > MIN_RAW_ZSL_FRAMES
            more.isEnabled = selectedFrameCount < MAX_RAW_ZSL_FRAMES
            less.alpha = if (less.isEnabled) 1f else .35f
            more.alpha = if (more.isEnabled) 1f else .35f
            updatePlan()
        }
        refreshBurst()
        countSlider.setOnSettingsSliderChangeListener(object : SettingsSlider.OnSettingsSliderChangeListener {
            override fun onProgressChanged(seekBar: SettingsSlider, progress: Int, fromUser: Boolean) {
                selectedFrameCount = progress + MIN_RAW_ZSL_FRAMES
                refreshBurst()
            }
            override fun onStartTrackingTouch(seekBar: SettingsSlider) = Unit
            override fun onStopTrackingTouch(seekBar: SettingsSlider) = commitBurst()
        })
        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(4),0,dp(4),0)
            addView(less,LinearLayout.LayoutParams(dp(48),dp(48)))
            addView(countSlider,LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f))
            addView(more,LinearLayout.LayoutParams(dp(48),dp(48)))
        })
        content.addView(summary)
        content.addView(sectionTitle("ZSL capture"))
        var hybridTopup = lensPreferences().getBoolean(KEY_ZSL_HYBRID_TOPUP, true)
        content.addView(settingsCheck("Top up with fresh frames", hybridTopup).apply {
            setOnCheckedChangeListener { _, enabled ->
                hybridTopup = enabled
                lensPreferences().edit().putBoolean(KEY_ZSL_HYBRID_TOPUP, hybridTopup).apply()
                controller.setZslHybridTopup(hybridTopup)
                setStatus(if (hybridTopup) "ZSL TOP-UP ON" else "ZSL TOP-UP OFF")
            }
        })
        content.addView(sectionDesc("In ZSL Mode, top-up adds fresh frames when the buffer has too few."))
        var latencyMs = lensPreferences().getInt(KEY_ZSL_REACTION_LATENCY_MS, 0)
            .coerceIn(0, ZslPolicy.MAX_REACTION_LATENCY_MS)
        fun latencyText() = "Reaction latency compensation: " + if (latencyMs == 0) "off" else "$latencyMs ms"
        val latencyLabel = TextView(this).apply {
            text = latencyText()
            setTextColor(getColor(R.color.text_primary))
            textSize = 14f
            setPadding(dp(12), dp(8), dp(12), 0)
        }
        content.addView(latencyLabel)
        content.addView(SettingsSlider(this).apply {
            max = ZslPolicy.MAX_REACTION_LATENCY_MS / LATENCY_STEP_MS
            progress = latencyMs / LATENCY_STEP_MS
            setOnSettingsSliderChangeListener(object : SettingsSlider.OnSettingsSliderChangeListener {
                override fun onProgressChanged(seekBar: SettingsSlider, progress: Int, fromUser: Boolean) {
                    latencyMs = progress * LATENCY_STEP_MS
                    latencyLabel.text = latencyText()
                }

                override fun onStartTrackingTouch(seekBar: SettingsSlider) = Unit

                override fun onStopTrackingTouch(seekBar: SettingsSlider) {
                    lensPreferences().edit().putInt(KEY_ZSL_REACTION_LATENCY_MS, latencyMs).apply()
                    controller.setZslReactionLatencyMs(latencyMs)
                    setStatus(if (latencyMs == 0) "REACTION LATENCY OFF" else "REACTION LATENCY -$latencyMs MS")
                }
            })
        })
        content.addView(sectionDesc(
            "ZSL uses frames from this long before the shutter press, to make up for your reaction time. " +
                "Each 100 ms keeps about 3 more RAW frames in memory. Saved _BURST.craw takes still hold the whole buffer."
        ))
        rawZslSettingsStatus = TextView(this).apply {
            text = rawZslSettingsText(rawZslStatus)
            setTextColor(getColor(R.color.text_secondary))
            textSize = 12f
            setPadding(dp(12), 0, dp(12), dp(16))
        }.also(content::addView)
        content.addView(sectionTitle("Separate DNG brackets"))
        content.addView(sectionDesc("The Brackets quick control saves three individual DNGs at 0 and ±2 EV. Wide bracket uses ±4 EV. For a merged photo, use Auto Highlight or a manual preset in Exposure controls."))
        val wide = SettingsSwitch(this).apply {
            text = "Wide bracket (±4 EV)"
            setTextColor(getColor(R.color.text_primary))
            isChecked = hdrBracketStops() == 4
            isEnabled = !lkrHdrDebugBracket()
            setOnCheckedChangeListener { _, enabled ->
                val stops = if (enabled) 4 else 2
                lensPreferences().edit().putInt(KEY_HDR_BRACKET_STOPS, stops).apply()
                setStatus("BRACKETS ±${stops} EV")
                updateQuickControls()
            }
        }
        content.addView(wide)
        content.addView(SettingsSwitch(this).apply {
            text = "LK-R test bracket"
            setTextColor(getColor(R.color.text_primary))
            isChecked = lkrHdrDebugBracket()
            setOnCheckedChangeListener { _, enabled ->
                wide.isEnabled = !enabled
                lensPreferences().edit().putBoolean(KEY_LKR_HDR_DEBUG, enabled).apply()
                setStatus(if (enabled) "HDR DEBUG" else "BRACKETS ±${hdrBracketStops()} EV")
                updateQuickControls()
            }
        })
        content.addView(sectionDesc("The LK-R test bracket overrides Wide bracket. It saves up to eight separate DNGs for offline HDR tests, including a long exposure up to 1/8 s. Neither option changes LK-R merges."))
        content.addView(sectionTitle("Burst gyro sidecars"))
        sidecarSettingsStatus = TextView(this).apply {
            text = sidecarFolderText()
            setTextColor(getColor(R.color.text_secondary))
            textSize = 12f
        }.also(content::addView)
        content.addView(Button(this).apply {
            text = "Choose photo folder"
            setOnClickListener { pickSidecarFolder() }
        })
        content.addView(TextView(this).apply {
            tag = "settings-description"
            text = "Save burst.json and gyro data beside separate DNG frames for offline motion analysis. Choose the photo folder to grant access. This setting does not stabilise the viewfinder or change JPEG sharpness."
            setTextColor(getColor(R.color.text_secondary))
            textSize = 11f
            setPadding(0, 0, 0, dp(16))
        })
        markActive(burstTab)
        polish()
        p.kit.collapseSection("Separate DNG brackets", "Separate DNG brackets", "Individual DNGs for offline tests")
        p.kit.collapseSection("Burst gyro sidecars", "Burst gyro sidecars", "Gyro data saved beside bursts")
}
