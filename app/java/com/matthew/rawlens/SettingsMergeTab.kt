// SPDX-FileCopyrightText: 2026 RawLens contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.matthew.rawlens

import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import com.matthew.rawlens.MainActivity.Companion.DEFAULT_RAW_ZSL_FRAME_COUNT
import com.matthew.rawlens.MainActivity.Companion.KEY_RAW_ZSL_FRAME_COUNT

/**
 * Settings -> Merge: every burst-merge engine in one place (MFSR, LK-R,
 * HDR+). MFSR / HDR+ sections moved verbatim from Settings -> Burst, which
 * keeps the capture side (offline merges, ZSL ring, sidecars).
 */
internal fun MainActivity.showMergeSettings(p: SettingsPage) {
    val content = p.content
    fun sectionTitle(text: String): TextView = p.kit.sectionTitle(text)
    fun sectionDesc(text: String): TextView = p.kit.sectionDesc(text)
    fun settingsButton(label: String, active: Boolean = false): Button = p.kit.settingsButton(label, active)
    fun settingsCheck(label: String, checked: Boolean): SettingsSwitch = p.kit.settingsCheck(label, checked)
    val mergeTab = p.tabs[5]
        content.removeAllViews()
        content.addView(sectionTitle("RawLUX · Last LK-R merge"))
        val status = getSharedPreferences(X9uBurst.RECEIPT_STORE, android.content.Context.MODE_PRIVATE)
        content.addView(sectionDesc(
            status.getString("last", null) ?: "Take an LK-R photo to check the actual exposure steps."
        ))
        content.addView(sectionDesc("RAW frames used / received. Input span runs from the first retained exposure start to the last end. Exposure sum adds shutter times. Neither includes processing."))
        status.getString("summary", null)?.let { summary ->
            content.addView(TextView(this).apply {
                text = summary
                setTextColor(getColor(R.color.text_primary))
            })
        }
        content.addView(sectionTitle("RawLUX · LK-R"))
        val labPrefs = LkrTuning.prefs(this)
        content.addView(p.kit.luxSwitch("Auto Highlights only",
            "At ISO ${LuxAutoBracket.ISO} or higher, use short and normal exposures to reduce motion blur. " +
                "Your selected bracket returns in brighter light. Off stays off.",
            labPrefs.getBoolean(LuxAutoBracket.KEY, false)) { checked ->
            labPrefs.edit().putBoolean(LuxAutoBracket.KEY, checked).apply()
        })
        content.addView(p.kit.luxSwitch("Battery saver", LuxMergeTiming.read(this),
            labPrefs.getBoolean(X9uPolicy.SAVER, false)) { checked ->
            labPrefs.edit().putBoolean(X9uPolicy.SAVER, checked).apply()
        })
        content.addView(sectionDesc("Off uses up to three workers. On uses one with 3 ms pauses between tiles. " +
            "JPEG filters use up to four CPU threads when off and one when on. " +
            "Changes apply to the next merge. After at least three comparable single shots with each setting, " +
            "the example switches to median merge times for the latest setup. The assumed 25% power drop " +
            "is illustrative. Actual battery use can go up or down."))
        content.addView(p.kit.luxSwitch("Less ghosting in S mode",
            "Shutter priority (S) uses up to 3 frames to reduce motion artifacts. Fewer frames can mean more noise.",
            labPrefs.getBoolean(Lucid.SHORT_S, true)) { checked ->
            labPrefs.edit().putBoolean(Lucid.SHORT_S, checked).apply()
        })
        content.addView(sectionDesc("Shutter priority (S) keeps a separate resolution and zoom. " +
            "All frames in S use the selected shutter speed without HDR bracketing."))
        content.addView(sectionDesc("Queue up to eight LK-R photos and 48 frames total, including two bursts of 24. " +
            "Wait until the shutter lights up after each burst. Requires free memory and storage with Keep source burst off."))
        content.addView(sectionTitle("MFSR"))
        content.addView(sectionDesc(
            "Auto, Program and Manual capture a fresh burst; ZSL merges buffered frames. " +
                "Wronski supplement S.3 high-frequency artefact rejection for the " +
                "sharp merge (live tile and offline merges). S.3 off gives 1:1 " +
                "parity with the IPOL reference, which has no S.3."
        ))
        content.addView(settingsCheck("S.3 artefact rejection", mfsrSettings.s3).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.s3) {
                    if (applyMfsrSettings(mfsrSettings.copy(s3 = checked))) {
                        setStatus(if (checked) "MFSR S.3 • ON" else "MFSR S.3 • OFF")
                    } else {
                        isChecked = mfsrSettings.s3
                    }
                }
            }
        })
        content.addView(settingsCheck("Zipper artefact correction", mfsrSettings.zipperFix).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.zipperFix) {
                    if (applyMfsrSettings(mfsrSettings.copy(zipperFix = checked))) {
                        setStatus(if (checked) "MFSR ZIPPER FIX • ON" else "MFSR ZIPPER FIX • OFF")
                    } else {
                        isChecked = mfsrSettings.zipperFix
                    }
                }
            }
        })
        content.addView(settingsCheck("Rexturation detail at 1×", mfsrSettings.rexturation).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.rexturation) {
                    if (applyMfsrSettings(mfsrSettings.copy(rexturation = checked))) {
                        setStatus(if (checked) "MFSR REXTURATION • ON" else "MFSR REXTURATION • OFF")
                    } else {
                        isChecked = mfsrSettings.rexturation
                    }
                }
            }
        })
        content.addView(settingsCheck("Green fit at 1×", mfsrSettings.greenFit).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.greenFit) {
                    if (applyMfsrSettings(mfsrSettings.copy(greenFit = checked))) {
                        setStatus(if (checked) "MFSR GREEN FIT • ON" else "MFSR GREEN FIT • OFF")
                    } else {
                        isChecked = mfsrSettings.greenFit
                    }
                }
            }
        })
        content.addView(settingsCheck("Green fit at 2×", mfsrSettings.greenFit2x).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.greenFit2x) {
                    if (applyMfsrSettings(mfsrSettings.copy(greenFit2x = checked))) {
                        setStatus(if (checked) "MFSR 2× GREEN FIT • ON" else "MFSR 2× GREEN FIT • OFF")
                    } else {
                        isChecked = mfsrSettings.greenFit2x
                    }
                }
            }
        })
        content.addView(sectionDesc("Uses the colour-difference merge at 1× (and at 2× when enabled; sharper fine detail, slower and more memory) with two-band reconstruction off."))
        content.addView(settingsCheck("Learned merge kernels", mfsrSettings.kernelNet).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.kernelNet) {
                    if (applyMfsrSettings(mfsrSettings.copy(kernelNet = checked))) {
                        setStatus(if (checked) "MFSR LEARNED KERNELS • ON" else "MFSR LEARNED KERNELS • OFF")
                    } else {
                        isChecked = mfsrSettings.kernelNet
                    }
                }
            }
        })
        content.addView(sectionDesc("A small network picks each pixel's merge kernel (KernelNet) instead of the hand-made Wronski rule."))
        content.addView(settingsCheck("Fast alignment (Halide CPU)", mfsrSettings.halideAlign).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.halideAlign) {
                    if (applyMfsrSettings(mfsrSettings.copy(halideAlign = checked))) {
                        setStatus(if (checked) "MFSR FAST ALIGNMENT • ON" else "MFSR FAST ALIGNMENT • OFF")
                    } else {
                        isChecked = mfsrSettings.halideAlign
                    }
                }
            }
        })
        content.addView(sectionDesc("Aligns frames on the CPU with the Halide aligner while the GPU merges. Faster on many phones, slightly softer edges on moving or hard scenes. 64-bit ARM only; other phones keep GPU alignment."))
        content.addView(settingsCheck("RT capture sharpening", mfsrSettings.rtSharpen).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.rtSharpen) {
                    if (applyMfsrSettings(mfsrSettings.copy(rtSharpen = checked))) {
                        setStatus(if (checked) "MFSR RT SHARPENING • ON" else "MFSR RT SHARPENING • OFF")
                    } else {
                        isChecked = mfsrSettings.rtSharpen
                    }
                }
            }
        })
        content.addView(settingsCheck("Experimental two-band reconstruction", mfsrSettings.twoBand).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.twoBand) {
                    if (applyMfsrSettings(mfsrSettings.copy(twoBand = checked))) {
                        setStatus(if (checked) "MFSR TWO-BAND • ON" else "MFSR TWO-BAND • OFF")
                    } else {
                        isChecked = mfsrSettings.twoBand
                    }
                }
            }
        })
        content.addView(settingsCheck("Learned noise model", mfsrSettings.learnedNoise).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.learnedNoise) {
                    if (applyMfsrSettings(mfsrSettings.copy(learnedNoise = checked))) {
                        setStatus(if (checked) "MFSR LEARNED NOISE • ON" else "MFSR LEARNED NOISE • OFF")
                    } else {
                        isChecked = mfsrSettings.learnedNoise
                    }
                }
            }
        })
        // One 2x switch for both engines, the same flag as the round MP button in the viewfinder.
        content.addView(settingsCheck("2× super-resolution", mfsrSettings.superResolution2x).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.superResolution2x) {
                    if (applyMfsrSettings(mfsrSettings.withSuperResolution2x(checked))) {
                        setStatus(if (checked) "2× SUPER-RESOLUTION • ON" else "2× SUPER-RESOLUTION • OFF")
                        updateLkrZoomChip()
                    } else {
                        isChecked = mfsrSettings.superResolution2x
                    }
                }
            }
        })
        content.addView(sectionDesc(
            "Off: sensor size. On (RawLUX default): 2× super-resolution " +
                "(a 12.5 MP sensor gives 50 MP). Same as the round MP button in the viewfinder."
        ))
        val mfsrLabPrefs = MfsrTuning.prefs(this)
        val mfsrLabBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(settingsCheck("Show MFSR Lab",
            mfsrLabPrefs.getBoolean(MfsrTuning.KEY_SHOW_LAB, false)).apply {
            setOnCheckedChangeListener { _, checked ->
                mfsrLabPrefs.edit().putBoolean(MfsrTuning.KEY_SHOW_LAB, checked).apply()
                mfsrLabBox.visibility = if (checked) View.VISIBLE else View.GONE
            }
        })
        mfsrLabBox.visibility = if (mfsrLabPrefs.getBoolean(MfsrTuning.KEY_SHOW_LAB, false)) View.VISIBLE else View.GONE
        content.addView(mfsrLabBox)
        buildMfsrLab(p, mfsrLabBox)
        content.addView(sectionTitle("LK-R"))
        content.addView(sectionDesc(
            "RawLens adaptation of Lucas–Kanade Reloaded (Lecouat et al., 2021). " +
                "RawLens improvements: DSLR look, motion and water rejection, local motion, " +
                "shadow cleanup. Own quick tile; same shutter, ZSL and save path as MFSR.\n\n" +
                "Learned components include the AI denoiser inside the merge, learned " +
                "motion rejection and learned alignment. They run on the NPU when the phone has one " +
                "(Snapdragon after a one-time Wi-Fi download), otherwise on the GPU."
        ))
        val labBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(settingsCheck("Adaptive denoise for 2× SR",
            labPrefs.getBoolean(X9uBurst.KEY_ADAPTIVE, true)).apply {
            setOnCheckedChangeListener { _, checked ->
                labPrefs.edit().putBoolean(X9uBurst.KEY_ADAPTIVE, checked).apply()
            }
        })
        content.addView(sectionDesc("At 2× reconstruction (including 50 MP), the boost tapers as more frames are used. " +
            "At 24 frames the base strength remains and extra flat-area smoothing stops. JPEG Chroma denoise follows ISO independently."))
        content.addView(p.kit.lucidSlider(LucidDenoise.BASE,
            LucidDenoise.step(mfsrSettings.lkrDenoiseStrength)) { position ->
            val strength = LucidDenoise.strength(position)
            if (strength != mfsrSettings.lkrDenoiseStrength)
                applyMfsrSettings(mfsrSettings.copy(lkrDenoiseStrength = strength))
            LucidDenoise.step(mfsrSettings.lkrDenoiseStrength)
        })
        content.addView(sectionDesc("LK-R base denoise controls noise reduction during the merge. " +
            "Adaptive denoise can raise it for short 2× bursts. Double-tap to restore 0.6."))
        content.addView(settingsCheck("Rebuild blown highlights", mfsrSettings.lkrHighlightRecovery).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.lkrHighlightRecovery &&
                    !applyMfsrSettings(mfsrSettings.copy(lkrHighlightRecovery = checked))) {
                    isChecked = mfsrSettings.lkrHighlightRecovery
                }
            }
        })
        content.addView(sectionDesc("Rebuilds blown lamps, bulbs and sky from the neighbouring unclipped colour. Off keeps the old neutral white."))
        content.addView(settingsButton("Highlight protection (EV)").apply {
            fun count() = mfsrSettings.copy(engine = MfsrEngine.LKR).activeFrameCount(
                lensPreferences().getInt(KEY_RAW_ZSL_FRAME_COUNT, DEFAULT_RAW_ZSL_FRAME_COUNT))
            fun refresh() {
                val label = LucidHdrText.of(mfsrSettings.lkrHdr, count())
                text = "Highlight protection (EV): " + label.full
            }
            refresh()
            setOnClickListener {
                this@showMergeSettings.chooseLucidHdr(mfsrSettings.lkrHdr, count()) { picked ->
                    if (applyMfsrSettings(mfsrSettings.copy(lkrHdr = picked))) refresh()
                }
            }
        })
        content.addView(sectionDesc(
            "Balanced (±2 EV) groups the bright and dark frames first in P and A. Six frames use +2, -2 and four normal exposures. " +
                "At 24 frames, four are bright and four are dark. Strong replaces half the dark frames " +
                "(rounded up) with -3 EV to retain more highlight detail, subject to sensor limits. " +
                "Hold steady throughout. The merge report lists reference frames first.\n\n" +
                "Maximum uses -3 and -6 EV for very bright lights, plus +1.5 EV when it fits. " +
                "Auto checks for clipping in ZSL only. Off keeps the same exposure throughout the merge. " +
                "Use P or A for a fresh bracket, or ZSL for a buffered bracket. " +
                "Use at least four frames for both sides. Flash and single-frame RAW modes are excluded."
        ))
        content.addView(settingsCheck("Burst around shutter press", mfsrSettings.lkrMiddleReference).apply {
            setOnCheckedChangeListener { _, checked ->
                if (checked != mfsrSettings.lkrMiddleReference &&
                    !applyMfsrSettings(mfsrSettings.copy(lkrMiddleReference = checked))) {
                    isChecked = mfsrSettings.lkrMiddleReference
                }
            }
        })
        content.addView(sectionDesc(
            "On (default): the burst is taken around the shutter press (half before, half " +
                "after, up to 0.3 s after) and the sharpest of the three middle frames is the " +
                "reference, so moving subjects keep more frames. Off: frames before the press " +
                "only, reference = sharpest of the newest three."
        ))
        content.addView(settingsCheck("Show expert tuning (LK-R Lab)",
            labPrefs.getBoolean(LkrTuning.KEY_SHOW_LAB, false)).apply {
            setOnCheckedChangeListener { _, checked ->
                labPrefs.edit().putBoolean(LkrTuning.KEY_SHOW_LAB, checked).apply()
                labBox.visibility = if (checked) View.VISIBLE else View.GONE
            }
        })
        labBox.visibility = if (labPrefs.getBoolean(LkrTuning.KEY_SHOW_LAB, false)) View.VISIBLE else View.GONE
        content.addView(labBox)
        buildLkrLab(p, labBox)
        content.addView(sectionTitle("HDR+ merge"))
        content.addView(sectionDesc(
            "HDR+ takes a burst of RAW frames on one shutter press and merges them into a " +
                "single photo. Combining the aligned frames lowers noise, so shadows are " +
                "cleaner and more of the scene's dynamic range is usable than in one frame.\n\n" +
                "Strength (${HdrPlusSettings.MIN_STRENGTH.toInt()}–${HdrPlusSettings.MAX_STRENGTH.toInt()}) " +
                "sets how hard the frames are merged: higher is cleaner on still scenes but " +
                "can ghost on motion. Auto strength picks it from the measured noise and " +
                "motion and ignores the slider.\n\n" +
                "Auto, Program and Manual capture a fresh burst; ZSL merges the frames " +
                "already buffered."
        ))
        fun strengthRowText(value: Float): String =
            HdrPlusSettings.strengthSliderText(value) +
                if (hdrPlusSettings.autoStrength) " • AUTO" else ""
        var selectedStrength = hdrPlusSettings.strength
        val strengthLabel = TextView(this).apply {
            text = strengthRowText(selectedStrength)
            setTextColor(getColor(R.color.text_primary))
            textSize = 14f
            setPadding(dp(12), dp(8), dp(12), 0)
        }
        content.addView(settingsCheck("Auto strength", hdrPlusSettings.autoStrength).apply {
            setOnCheckedChangeListener { _, checked ->
                val applied = applyHdrPlusSettings(
                    hdrPlusSettings.copy(autoStrength = checked)
                )
                if (applied) {
                    strengthLabel.text = strengthRowText(selectedStrength)
                    setStatus(if (checked) "HDR+ STRENGTH • AUTO" else "HDR+ STRENGTH • MANUAL")
                } else {
                    isChecked = hdrPlusSettings.autoStrength
                }
            }
        })
        content.addView(strengthLabel)
        content.addView(SettingsSlider(this).apply {
            max = HdrPlusSettings.STRENGTH_SLIDER_STEPS
            progress = HdrPlusSettings.strengthToProgress(selectedStrength)
            setOnSettingsSliderChangeListener(object : SettingsSlider.OnSettingsSliderChangeListener {
                override fun onProgressChanged(
                    seekBar: SettingsSlider,
                    progress: Int,
                    fromUser: Boolean
                ) {
                    selectedStrength = HdrPlusSettings.progressToStrength(progress)
                    strengthLabel.text = strengthRowText(selectedStrength)
                }

                override fun onStartTrackingTouch(seekBar: SettingsSlider) = Unit

                override fun onStopTrackingTouch(seekBar: SettingsSlider) {
                    val applied = applyHdrPlusSettings(
                        hdrPlusSettings.copy(autoStrength = false, strength = selectedStrength)
                    )
                    if (applied) {
                        strengthLabel.text = strengthRowText(selectedStrength)
                        setStatus(
                            String.format(Locale.US, "HDR+ STRENGTH • %.1f", selectedStrength)
                        )
                    } else {
                        selectedStrength = hdrPlusSettings.strength
                        seekBar.progress =
                            HdrPlusSettings.strengthToProgress(selectedStrength)
                        strengthLabel.text = strengthRowText(selectedStrength)
                    }
                }
            })
        })
        p.markActive(mergeTab)
        p.kit.polish()
        p.kit.collapseSection("MFSR", "MFSR", "Multi-frame super-resolution and Lab controls")
        p.kit.collapseSection("LK-R", "LK-R", "Lucas–Kanade merge, denoising and Lab controls")
        p.kit.collapseSection("HDR+ merge", "HDR+ merge", "Automatic or manual merge strength")
}

/**
 * LK-R Lab rows: one slider (or switch) per [LkrTuning.Entry]. Values start at
 * the native code defaults; a changed value is stored and applies to the next
 * LK-R merge (live and offline). "Reset" forgets every override.
 */
/** MFSR Lab: Wronski 2019 / IPOL tuning values ([MfsrTuning]); same layout as the LK-R Lab. */
private fun MainActivity.buildMfsrLab(p: SettingsPage, box: LinearLayout) {
    val prefs = MfsrTuning.prefs(this)
    box.addView(p.kit.sectionDesc(
        "Paper / reference tuning of MFSR. Defaults are the tuned values in code; values marked × " +
            "multiply the automatic per-burst (light level) value. Changes apply to the next MFSR merge."
    ))
    val refreshers = ArrayList<() -> Unit>()
    for (e in MfsrTuning.Entry.entries) {
        fun labelText(v: Float): String {
            val mark = if (MfsrTuning.isOverridden(prefs, e))
                " • changed (default ${MfsrTuning.format(e, e.defaultValue())})" else ""
            return "${e.label}: ${MfsrTuning.format(e, v)}$mark"
        }
        when (e.kind) {
            MfsrTuning.Kind.SWITCH -> {
                val sw = p.kit.settingsCheck(e.label, MfsrTuning.value(prefs, e) >= .5f)
                sw.setOnCheckedChangeListener { _, checked -> MfsrTuning.set(prefs, e, if (checked) 1f else 0f) }
                box.addView(sw)
                refreshers += { sw.isChecked = MfsrTuning.value(prefs, e) >= .5f }
            }
            else -> {
                val steps = Math.round((e.max - e.min) / e.step)
                fun toProgress(v: Float) = Math.round((v.coerceIn(e.min, e.max) - e.min) / e.step)
                fun fromProgress(pr: Int) = e.min + pr * e.step
                var current = MfsrTuning.value(prefs, e)
                val label = TextView(this).apply {
                    text = labelText(current)
                    setTextColor(getColor(R.color.text_primary))
                    textSize = 14f
                    setPadding(dp(12), dp(8), dp(12), 0)
                }
                box.addView(label)
                val slider = SettingsSlider(this).apply {
                    max = steps
                    progress = toProgress(current)
                    setOnSettingsSliderChangeListener(object : SettingsSlider.OnSettingsSliderChangeListener {
                        override fun onProgressChanged(seekBar: SettingsSlider, progress: Int, fromUser: Boolean) {
                            current = fromProgress(progress)
                            label.text = labelText(current)
                        }
                        override fun onStartTrackingTouch(seekBar: SettingsSlider) = Unit
                        override fun onStopTrackingTouch(seekBar: SettingsSlider) {
                            MfsrTuning.set(prefs, e, current)
                            label.text = labelText(current)
                        }
                    })
                }
                box.addView(slider)
                refreshers += {
                    current = MfsrTuning.value(prefs, e)
                    slider.progress = toProgress(current)
                    label.text = labelText(current)
                }
            }
        }
        box.addView(TextView(this).apply {
            text = e.help
            setTextColor(getColor(R.color.text_secondary))
            textSize = 11f
            setPadding(dp(12), 0, dp(12), dp(6))
        })
    }
    box.addView(p.kit.settingsButton("Reset MFSR Lab to defaults").apply {
        setOnClickListener {
            MfsrTuning.resetAll(prefs)
            refreshers.forEach { it() }
            setStatus("MFSR LAB • DEFAULTS")
        }
    })
}

private fun MainActivity.buildLkrLab(p: SettingsPage, box: LinearLayout) {
    val prefs = LkrTuning.prefs(this)
    box.addView(p.kit.sectionDesc(
        "Defaults are the tuned values in code. Changes apply to the next LK-R merge; " +
            "a value set back to its default follows future code updates again."
    ))
    val defaults = LkrTuning.defaults()
    if (defaults == null) {
        box.addView(p.kit.sectionDesc("LK-R library unavailable on this build."))
        return
    }
    val refreshers = ArrayList<() -> Unit>()
    for (e in LkrTuning.Entry.entries) {
        fun labelText(v: Float): String {
            val d = defaults[e.index]
            val mark = if (LkrTuning.isOverridden(prefs, e)) " • changed (default ${LkrTuning.format(e, d)})" else ""
            return "${e.label}: ${LkrTuning.format(e, v)}$mark"
        }
        when (e.kind) {
            LkrTuning.Kind.SWITCH -> {
                val sw = p.kit.settingsCheck(e.label, (LkrTuning.value(prefs, e) ?: 0f) >= .5f)
                sw.setOnCheckedChangeListener { _, checked -> LkrTuning.set(prefs, e, if (checked) 1f else 0f) }
                box.addView(sw)
                refreshers += { sw.isChecked = (LkrTuning.value(prefs, e) ?: 0f) >= .5f }
            }
            else -> {
                val steps = Math.round((e.max - e.min) / e.step)
                fun toProgress(v: Float) = Math.round((v.coerceIn(e.min, e.max) - e.min) / e.step)
                fun fromProgress(pr: Int) = e.min + pr * e.step
                var current = LkrTuning.value(prefs, e) ?: e.min
                val label = TextView(this).apply {
                    text = labelText(current)
                    setTextColor(getColor(R.color.text_primary))
                    textSize = 14f
                    setPadding(dp(12), dp(8), dp(12), 0)
                }
                box.addView(label)
                val slider = SettingsSlider(this).apply {
                    max = steps
                    progress = toProgress(current)
                    setOnSettingsSliderChangeListener(object : SettingsSlider.OnSettingsSliderChangeListener {
                        override fun onProgressChanged(seekBar: SettingsSlider, progress: Int, fromUser: Boolean) {
                            current = fromProgress(progress)
                            label.text = labelText(current)
                        }
                        override fun onStartTrackingTouch(seekBar: SettingsSlider) = Unit
                        override fun onStopTrackingTouch(seekBar: SettingsSlider) {
                            LkrTuning.set(prefs, e, current)
                            label.text = labelText(current)
                        }
                    })
                }
                box.addView(slider)
                refreshers += {
                    current = LkrTuning.value(prefs, e) ?: e.min
                    slider.progress = toProgress(current)
                    label.text = labelText(current)
                }
            }
        }
        box.addView(TextView(this).apply {
            text = e.help
            setTextColor(getColor(R.color.text_secondary))
            textSize = 11f
            setPadding(dp(12), 0, dp(12), dp(6))
        })
    }
    box.addView(p.kit.settingsButton("Reset LK-R Lab to defaults").apply {
        setOnClickListener {
            LkrTuning.resetAll(prefs)
            refreshers.forEach { it() }
            setStatus("LK-R LAB • DEFAULTS")
        }
    })
}
