// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.min
import kotlin.math.roundToInt

/** Coordinates of the safe rectangle stay physical. Android maps touches
 * through the rotated child matrix, including nested sliders and scroll views. */
internal object LuxMenuGeometry {
    data class Bounds(val left: Int, val top: Int, val width: Int, val height: Int)
    data class Space(val w: Int, val h: Int, val quarter: Boolean)
    fun space(width: Int, height: Int, degrees: Int): Space =
        if (degrees % 180 != 0) Space(height,width,true) else Space(width,height,false)

    fun center(x: Int,y: Int,w: Int,h: Int,cw: Int,ch: Int) =
        Bounds(x+(w-cw)/2,y+(h-ch)/2,cw,ch)

    /** The lower edge in the photographer's frame. Leave room at the
     * two ends of the viewfinder for the scope, crop and diagnostic chips. */
    fun notice(width:Int, top:Int, bottom:Int, labelW:Int, labelH:Int, degrees:Int, gap:Int): Bounds {
        val x = if ((degrees%360+360)%360==90) width-gap-labelH/2 else gap+labelH/2
        return Bounds(x-labelW/2,(top+bottom-labelH)/2,labelW,labelH)
    }
}

/** MainActivity keeps its sensor surface in portrait. Only its menus
 * subscribe to the camera's existing orientation listener. No polling.
 * A standalone tool already follows the Android display orientation. */
internal class LuxMenuLayout(
    private val dialog: Dialog, context: Context, body: View,
    private val widthDp: Int, private val cancelOutside: Boolean,
    private val fixedHeight: Boolean
) : FrameLayout(context) {
    private val camera = generateSequence(context) {
        (it as? android.content.ContextWrapper)?.baseContext?.takeUnless { parent -> parent === it }
    }.filterIsInstance<MainActivity>().firstOrNull()
    private val page = widthDp == 0
    private val sheet = FrameLayout(context)
    private var degrees = 0
    private fun dp(value:Int) = (value * resources.displayMetrics.density).roundToInt()

    init {
        clipChildren = false
        sheet.addView(body, LayoutParams(-1, if (page || fixedHeight) -1 else -2))
        addView(sheet, LayoutParams(-1,-1,Gravity.CENTER))
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        camera?.let { it.luxMenus.add(this); turn(it.controlRotationDegrees.toInt()) }
        ViewCompat.requestApplyInsets(this)
    }

    override fun onDetachedFromWindow() {
        camera?.luxMenus?.remove(this)
        super.onDetachedFromWindow()
    }

    fun turn(rotation: Int) {
        val angle = (rotation%360+360)%360
        if (degrees == angle) return
        degrees = angle
        sheet.rotation = angle.toFloat()
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w,h)
        val s = LuxMenuGeometry.space((w-paddingLeft-paddingRight).coerceAtLeast(1),
            (h-paddingTop-paddingBottom).coerceAtLeast(1),degrees)
        val margin = if (page) 0 else dp(if (s.h < dp(400)) 10 else 16)
        val width = if (page) s.w else min(dp(widthDp),s.w-2*margin)
        val height = if (page) s.h else s.h-2*margin
        sheet.measure(MeasureSpec.makeMeasureSpec(width.coerceAtLeast(1),MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height.coerceAtLeast(1),
                if (page || fixedHeight) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST))
    }

    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int) {
        val bounds = LuxMenuGeometry.center(paddingLeft,paddingTop,
            width-paddingLeft-paddingRight,height-paddingTop-paddingBottom,
            sheet.measuredWidth,sheet.measuredHeight)
        sheet.layout(bounds.left,bounds.top,bounds.left+bounds.width,bounds.top+bounds.height)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (page) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN && cancelOutside) {
            val rect = android.graphics.Rect()
            sheet.getHitRect(rect)
            if (!rect.contains(event.x.toInt(),event.y.toInt())) dialog.cancel()
        }
        return true
    }

    companion object {
        fun showIn(dialog:Dialog,host:Context,body:View,widthDp:Int=0,
                   cancelOutside:Boolean=true,fixedHeight:Boolean=false,card:Boolean=false) {
            val window=dialog.window ?: return
            if (card) body.setBackgroundResource(R.drawable.quick_panel)
            val layout = LuxMenuLayout(dialog,host,body,widthDp,cancelOutside,fixedHeight)
            dialog.setContentView(layout)
            window.setBackgroundDrawable(ColorDrawable(if(widthDp==0)host.getColor(R.color.surface) else Color.TRANSPARENT))
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (android.os.Build.VERSION.SDK_INT >= 30)
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT)
            @Suppress("DEPRECATION")
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            ImmersiveMode.apply(window)
        }
    }
}

/** Non-interactive. Read the actual occupied controls after the preview has
 * laid out. A moving or newly visible label never displaces the shutter. */
class LuxNoticeLayout(context:Context,attrs:android.util.AttributeSet?) : FrameLayout(context,attrs) {
    private var degrees = 0
    private fun dp(value:Int) = (value*resources.displayMetrics.density).roundToInt()
    fun turn(angle:Int) {
        if (degrees == angle) return
        degrees=angle
        val label=getChildAt(0) ?: return
        label.rotation=-angle.toFloat()
        if (angle%180!=0) {
            label.background=android.graphics.drawable.GradientDrawable().apply {
                cornerRadius=dp(16).toFloat()
                setColor(0xe6101216.toInt())
            }
            label.setPadding(dp(13),dp(6),dp(13),dp(6))
        } else {
            label.background=null
            label.setPadding(0,0,0,0)
        }
        requestLayout()
    }

    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int) {
        val label=getChildAt(0) ?: return
        if (label.visibility!=View.VISIBLE) return
        val root = parent as? ViewGroup ?: return
        fun rect(view:View): android.graphics.Rect {
            val rect=android.graphics.Rect(0,0,view.width,view.height)
            root.offsetDescendantRectToMyCoords(view,rect)
            rect.offset(-left,-top)
            return rect
        }
        val controls=root.findViewById<View>(R.id.controlPanel) ?: return
        val topBar=root.findViewById<View>(R.id.topBar) ?: return
        val start=if (topBar.visibility==View.VISIBLE) rect(topBar).bottom else dp(10)
        val end=if (controls.visibility==View.VISIBLE) rect(controls).top else height-dp(10)
        val side=degrees%180!=0
        val inset=dp(12)
        // Leave extra space when a scope or RAW Crop chip is on this side.
        val limit=if (side) end-start-2*min(dp(60),((end-start)/6).coerceAtLeast(0))
            else width-2*inset
        label.measure(MeasureSpec.makeMeasureSpec(limit.coerceAtLeast(1),MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED))
        val lw=label.measuredWidth
        val lh=label.measuredHeight
        val pos=if (side) LuxMenuGeometry.notice(width,start,end,lw,lh,degrees,inset) else {
            val strip=root.findViewById<View>(R.id.exposureControls)
            val ring=root.findViewById<View>(R.id.shutter)?.parent as? View
            val lower=ring?.let { rect(it).top } ?: 0
            val upper=strip?.let { rect(it).bottom } ?: lower
            val y=if (lower-upper>=lh && strip?.isShown==true && ring?.isShown==true)
                (lower+upper-lh)/2 else (end-inset-lh).coerceAtLeast(start)
            LuxMenuGeometry.Bounds((width-lw)/2,y,lw,lh)
        }
        label.layout(pos.left,pos.top,pos.left+lw,pos.top+lh)
    }
}
