// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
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

/** Use wrapping choice rows so each mode's explanation stays readable on narrow screens. */
internal fun MainActivity.chooseLucidHdr(current: LkrHdrMode, frames: Int, onPick: (LkrHdrMode) -> Unit) {
    val activity = this
    val modes = listOf(LkrHdrMode.X9U, LkrHdrMode.WINDOW, LkrHdrMode.ON,
        LkrHdrMode.HIGHLIGHTS, LkrHdrMode.AUTO, LkrHdrMode.OFF)
    val choices = modes.map { LucidHdrText.choice(it, frames) }
    val builder = RawLensDialogBuilder(activity)
    val adapter = object : ArrayAdapter<String>(builder.context, android.R.layout.select_dialog_singlechoice, choices) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = super.getView(position, convertView, parent) as TextView
            row.isSingleLine = false
            row.ellipsize = null
            row.maxLines = Int.MAX_VALUE
            row.textSize = 14f
            val choice = choices[position]
            val split = choice.indexOf('\n')
            row.text = android.text.SpannableString(choice).apply {
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD),0,split,33)
                setSpan(android.text.style.RelativeSizeSpan(1.13f),0,split,33)
                setSpan(android.text.style.ForegroundColorSpan(activity.getColor(R.color.text_secondary)),
                    split+1, length, 33)
            }
            row.setTextColor(activity.getColor(R.color.text_primary))
            row.setPaddingRelative(row.paddingStart, dp(12), dp(12), dp(12))
            row.minHeight = dp(52)
            return row
        }
    }
    builder.setTitle("Highlight protection · $frames frames")
        .setSingleChoiceItems(adapter, modes.indexOf(current)) { dialog, index ->
            dialog.dismiss()
            if (modes[index] != current) onPick(modes[index])
        }
        .setNegativeButton("Cancel", null)
        .show()
}

/** The title and hint are one tap target. Keep the hint outside collapsible help. */
internal fun SettingsKit.luxSwitch(
    title: String, hint: String, checked: Boolean, commit: (Boolean) -> Unit
): LinearLayout {
    val control = settingsCheck("", checked).apply {
        contentDescription = "$title. $hint"
        minHeight = dp(48)
        setOnCheckedChangeListener { _, value -> commit(value) }
    }
    val labels = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setPaddingRelative(0, 0, dp(12), 0)
        addView(TextView(activity).apply {
            text = title
            textSize = 15f
            setTextColor(activity.getColor(R.color.text_primary))
        })
        addView(TextView(activity).apply {
            text = hint
            textSize = 13f
            setTextColor(activity.getColor(R.color.text_secondary))
            setPadding(0, dp(3), 0, 0)
        })
    }
    return LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(dp(16), dp(12), dp(14), dp(12))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(control, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setOnClickListener { control.performClick() }
        isFocusable = false
    }
}
