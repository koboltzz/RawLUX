// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import kotlin.math.min
import kotlin.math.roundToInt

/** All five centres are offsets from one axis. Sizes refer to the visible rim,
 * not the wider touch box around the mode dial. Keep both gaps independent. */
internal data class CaptureSpacing(
    val ring: Int, val inner: Int, val dial: Int, val face: Int,
    val near: Float, val far: Float
) {
    val shutterClearance: Float get() = near - .5f*(ring+inner)
    fun offset(index: Int): Float = when(index) {
        0 -> -far
        1 -> -near
        2 -> 0f
        3 -> near
        else -> far
    }
    companion object {
        fun fit(span: Int, density: Float, ringPx: Int, innerPx: Int, preferredDial: Int,
                innerGap: Int, outerGap: Int): CaptureSpacing {
            val width = span.coerceAtLeast(0)
            val ring = min(ringPx, width / 3)
            val side = (width - ring) / 2f
            val inner = min(innerPx, (side * .55f).toInt())
            val gap = min(innerGap.toFloat(), (side - inner) * .30f)
            val slot = (side - inner - gap).toInt().coerceAtLeast(0)
            val dial = min(preferredDial, slot)
            val face = CaptureFace.diameter(dial, density)
            val edgeGap = min(outerGap.toFloat(), (slot - face) * .5f)
            val near = (ring + inner) * .5f + gap
            return CaptureSpacing(ring, inner, dial, face, near, near + (inner + face)*.5f + edgeGap)
        }
    }
}

/** XML order is thumbnail, video, shutter ring, resolution, dial. An invisible
 * resolution button keeps its slot. Preserve the same axis in narrow windows. */
class CaptureRow(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private lateinit var spacing: CaptureSpacing
    val shutterClearance: Float get() = spacing.shutterClearance
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val compact = (getChildAt(0) as CaptureThumbnail).compact
        fun px(id: Int) = resources.getDimensionPixelSize(id)
        spacing = CaptureSpacing.fit(w, resources.displayMetrics.density, px(R.dimen.shutter_ring_size),
            px(R.dimen.capture_inner_button),
            px(if (compact) R.dimen.mode_dial_compact_size else R.dimen.mode_dial_size),
            px(R.dimen.capture_inner_gap), px(R.dimen.capture_outer_gap))
        var tall = 0
        for (i in 0 until childCount) {
            val size = when(i) { 0,4 -> spacing.dial; 2 -> spacing.ring; else -> spacing.inner }
            val exact = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)
            getChildAt(i).measure(exact,exact)
            tall = maxOf(tall,getChildAt(i).measuredHeight)
        }
        setMeasuredDimension(w,resolveSize(maxOf(suggestedMinimumHeight,tall+paddingTop+paddingBottom),heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val cy = (bottom - top + paddingTop - paddingBottom) * .5f
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val x = (right - left - child.measuredWidth) * .5f + spacing.offset(i)
            val y = cy - child.measuredHeight * .5f
            val l = x.roundToInt()
            val t = y.roundToInt()
            child.layout(l,t,l + child.measuredWidth,t + child.measuredHeight)
            // Fractional offsets keep opposite rims mirrored for odd pixel widths.
            child.translationX = x - l
            child.translationY = y - t
        }
    }
}
