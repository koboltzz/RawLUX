// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Keep a slider, its name and its live value in a single card row. The header is
 * ordinary UI, independent of SettingsKit's collapsible section descriptions.
 * [commit] returns the actual position, so a busy camera can reject a change.
 */
internal fun SettingsKit.lucidSlider(
    kind: LucidDenoise, initial: Int, commit: (Int) -> Int
): LinearLayout {
    val parent = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val header = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.TOP
        setPadding(dp(16), dp(12), dp(16), 0)
    }
    val labels = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    labels.addView(TextView(activity).apply {
        text = kind.title
        textSize = 15f
        setTextColor(activity.getColor(R.color.text_primary))
    })
    labels.addView(TextView(activity).apply {
        text = kind.hint
        textSize = 13f
        setTextColor(activity.getColor(R.color.text_secondary))
        setPadding(0, dp(3), 0, 0)
    })
    header.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    val readout = TextView(activity).apply {
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(activity.getColor(R.color.accent))
        gravity = Gravity.END
        setPaddingRelative(dp(8), 0, 0, 0)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    header.addView(readout, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    parent.addView(header)
    val slider = SettingsSlider(activity).apply {
        max = kind.lastStep
        defaultProgress = kind.home
        progress = initial
        contentDescription = kind.title + ". " + kind.hint
        setLabelFormatter { kind.valueText(it.roundToInt()) }
    }
    fun display(position: Int) {
        val formatted = kind.valueText(position)
        readout.text = formatted
        if (android.os.Build.VERSION.SDK_INT >= 30) slider.stateDescription = formatted
    }
    display(slider.progress)
    slider.setOnSettingsSliderChangeListener(object : SettingsSlider.OnSettingsSliderChangeListener {
        override fun onProgressChanged(seekBar: SettingsSlider, progress: Int, fromUser: Boolean) =
            display(progress)
        override fun onStartTrackingTouch(seekBar: SettingsSlider) = Unit
        override fun onStopTrackingTouch(seekBar: SettingsSlider) {
            val saved = commit(seekBar.progress)
            if (saved != seekBar.progress) seekBar.progress = saved
            display(seekBar.progress)
        }
    })
    parent.addView(slider)
    return parent
}

/** The label and switch share a tap target. Keep hints outside collapsible help. */
internal fun SettingsKit.luxSwitch(
    title: String, hint: String, checked: Boolean, commit: (Boolean) -> Unit
): LinearLayout = LuxSwitchRow(this, title, hint, checked, commit).view

/** Call disabledBecause when a prerequisite changes. Show the effective state
 * while keeping the user's own choice intact, including an implicit default. */
internal class LuxSwitchRow(
    kit: SettingsKit, private val title: String, private val descriptionText: String,
    checked: Boolean, commit: (Boolean) -> Unit
) {
    private val label = TextView(kit.activity).apply {
        text = title
        textSize = 15f
        setTextColor(kit.activity.getColor(R.color.text_primary))
    }
    private val explanation = TextView(kit.activity).apply {
        text = descriptionText
        textSize = 13f
        setTextColor(kit.activity.getColor(R.color.text_secondary))
        setPadding(0, kit.dp(3), 0, 0)
    }
    private var choice = checked
    private var binding = false
    private var locked = false
    private val control = kit.settingsCheck("", checked).apply {
        contentDescription = "$title. $descriptionText"
        minHeight = kit.dp(48)
        setOnCheckedChangeListener { button, value ->
            if (binding) return@setOnCheckedChangeListener
            if (locked) {
                button.isChecked = false
                return@setOnCheckedChangeListener
            }
            choice = value
            commit(value)
        }
    }
    val view = LinearLayout(kit.activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(kit.dp(16), kit.dp(12), kit.dp(14), kit.dp(12))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(LinearLayout(kit.activity).apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setPaddingRelative(0, 0, kit.dp(12), 0)
            addView(label)
            addView(explanation)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(control, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setOnClickListener { if (!locked) control.performClick() }
        isFocusable = false
    }

    /** Keep the reason readable even with help collapsed or after a search. */
    fun disabledBecause(reason: String?) {
        locked = reason != null
        view.isEnabled = !locked
        view.isClickable = !locked
        label.isEnabled = !locked
        label.alpha = if (locked) .45f else 1f
        explanation.text = reason ?: descriptionText
        control.isEnabled = !locked
        control.isClickable = !locked
        control.alpha = label.alpha
        control.contentDescription = "$title. ${reason ?: descriptionText}"
        binding = true
        try {
            control.isChecked = !locked && choice
        } finally {
            binding = false
        }
    }
}
