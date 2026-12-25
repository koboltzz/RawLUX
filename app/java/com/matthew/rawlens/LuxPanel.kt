// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.min
import kotlin.math.roundToInt

/** Measure the actions first. Only the text scrolls on a normal phone.
 * For very tall choosers or split screens the actions get their own overflow. */
internal class LuxPanel(private val activity: Activity, private val title: String) {
    private val sections = mutableListOf<Pair<String, String>>()
    private val actions = mutableListOf<Pair<String, () -> Unit>>()
    private var selectedAction: Int? = null
    fun selectAction(index: Int) = apply { selectedAction = index }

    fun body(text: String) = section("",text)
    fun section(label: String, text: String) = apply { sections += label to text }
    fun action(label: String, callback: () -> Unit = {}) = apply { actions += label to callback }

    fun show(cancelable: Boolean = true, onCancel: () -> Unit = {}): Dialog {
        val windowDialog = Dialog(activity, R.style.ThemeOverlay_RawLens_Dialog)
        windowDialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val dm = activity.resources.displayMetrics
        fun dp(n:Int) = (n*dm.density).roundToInt()
        val margin = dp(16)
        val parent = activity.window.decorView
        val availableW = parent.width.takeIf { it > 0 } ?: dm.widthPixels
        val availableH = parent.height.takeIf { it > 0 } ?: dm.heightPixels
        val dialogWidth = min(dp(480), (availableW - 2*margin).coerceAtLeast(1))
        val maxHeight = min((availableH - 2*margin).coerceAtLeast(1), (availableH*.9f).roundToInt())
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20),dp(18),dp(20),dp(14))
        }
        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20),dp(12),dp(20),dp(16))
        }
        fun row(view: View, space: Int, group: LinearLayout = content) {
            group.addView(view, LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT).apply {
                topMargin = dp(space)
            })
        }
        fun paragraph(text: String, size: Float, colorRes: Int, heading: Boolean) =
            TextView(activity).apply {
                this.text = text
                textSize = size
                if (heading) typeface = Typeface.create("sans-serif-medium",Typeface.NORMAL)
                setTextColor(activity.getColor(colorRes))
                setLineSpacing(0f,1.08f)
                isAccessibilityHeading = heading
            }
        row(paragraph(title,22f,R.color.text_primary,true),0)
        for ((label,text) in sections) {
            if (label.isNotBlank()) row(paragraph(label,16f,R.color.accent,true),15)
            if (text.isNotBlank()) row(paragraph(text,16f,R.color.text_primary,false),if (label.isBlank()) 12 else 4)
        }
        actions.forEachIndexed { index, (label, callback) ->
            val highlighted = index == (selectedAction ?: 0)
            row(Button(activity).apply {
                isSelected = index == selectedAction
                text = label
                isAllCaps = false
                isSingleLine = false
                maxLines = Int.MAX_VALUE
                ellipsize = null
                textSize = 16f
                setBackgroundResource(if (highlighted) R.drawable.quick_control_active else R.drawable.quick_control)
                setTextColor(activity.getColor(if (highlighted) R.color.accent_dark else R.color.text_primary))
                setPadding(dp(12),dp(12),dp(12),dp(12))
                minHeight = dp(52)
                minimumHeight = dp(52)
                gravity = Gravity.CENTER
                setOnClickListener {
                    windowDialog.dismiss()
                    if (!activity.isFinishing && !activity.isDestroyed) callback()
                }
            },if (index==0) 0 else 8,footer)
        }
        fun scroll(view: View) = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = true
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(view,android.widget.FrameLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT))
        }
        val story = scroll(content)
        val bar = scroll(footer)
        val divider = View(activity).apply { setBackgroundColor(0x24ffffff) }
        val panel = object : android.widget.FrameLayout(activity) {
            private var split = false
            private val rule = if (actions.isEmpty()) 0 else maxOf(1,dp(1))
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
                val width = resolveSize(dialogWidth,widthMeasureSpec)
                val limit = if (MeasureSpec.getMode(heightMeasureSpec)==MeasureSpec.UNSPECIFIED)
                    maxHeight else min(maxHeight,MeasureSpec.getSize(heightMeasureSpec))
                val across = MeasureSpec.makeMeasureSpec(width,MeasureSpec.EXACTLY)
                fun upTo(h: Int) = MeasureSpec.makeMeasureSpec(h.coerceAtLeast(0),MeasureSpec.AT_MOST)
                split = actions.isNotEmpty() && width >= dp(510) && limit < dp(500)
                if (split) {
                    fun exact(n:Int)=MeasureSpec.makeMeasureSpec(n,MeasureSpec.EXACTLY)
                    val side=width*2/5
                    bar.measure(exact(side),upTo(limit))
                    story.measure(exact(width-side-rule),upTo(limit))
                    val h=maxOf(story.measuredHeight,bar.measuredHeight)
                    divider.measure(exact(rule),exact(h))
                    setMeasuredDimension(width,h)
                    return
                }
                // Never let a long changelog push an action off screen. Keep a
                // readable part of the text even on a short, wide display.
                val minBody = min(dp(80),limit/3)
                bar.measure(across,upTo(if (actions.isEmpty()) 0 else limit-rule-minBody))
                divider.measure(across,MeasureSpec.makeMeasureSpec(rule,MeasureSpec.EXACTLY))
                story.measure(across,upTo(limit-rule-bar.measuredHeight))
                setMeasuredDimension(width,story.measuredHeight+rule+bar.measuredHeight)
            }
            override fun onLayout(changed:Boolean,left:Int,top:Int,right:Int,bottom:Int) {
                val y = story.measuredHeight
                val width = right-left
                if (split) {
                    val x=story.measuredWidth
                    val by=(height-bar.measuredHeight)/2
                    story.layout(0,0,x,y)
                    divider.layout(x,0,x+rule,height)
                    bar.layout(x+rule,by,width,by+bar.measuredHeight)
                    return
                }
                story.layout(0,0,width,y)
                divider.layout(0,y,width,y+rule)
                bar.layout(0,y+rule,width,bottom-top)
            }
        }.apply {
            setBackgroundResource(R.drawable.quick_panel)
            setPadding(0,0,0,0)
            addView(story)
            addView(divider)
            addView(bar)
        }
        LuxMenuLayout.showIn(windowDialog,activity,panel,560,cancelable)
        windowDialog.setCancelable(cancelable)
        windowDialog.setCanceledOnTouchOutside(cancelable)
        windowDialog.setOnCancelListener { onCancel() }
        windowDialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.CENTER)
            setDimAmount(.55f)
        }
        windowDialog.show()
        return windowDialog
    }
}
