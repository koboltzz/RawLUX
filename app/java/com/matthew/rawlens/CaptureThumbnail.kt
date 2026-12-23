// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.Context
import android.util.AttributeSet
import android.widget.ImageView
import kotlin.math.min
import kotlin.math.roundToInt

/** The dial includes 6 dp of touch space per side, plus its centered outline. */
internal object CaptureFace {
    fun radius(size: Int, density: Float) = (size / 2f - 6f * density).coerceAtLeast(0f)
    fun diameter(size: Int, density: Float): Int {
        val r = radius(size, density)
        // The dial draws its rim with a stroke of radius / 28.
        return (2f * r + r / 28f).roundToInt().coerceIn(0, size)
    }
}

/** Measure in the same available square as the mode dial, even on narrow screens. */
class CaptureThumbnail(context: Context, attrs: AttributeSet) : ImageView(context, attrs) {
    var compact = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val preferred = resources.getDimensionPixelSize(
            if (compact) R.dimen.mode_dial_compact_size else R.dimen.mode_dial_size
        )
        val size = min(resolveSize(preferred, widthMeasureSpec), resolveSize(preferred, heightMeasureSpec))
        val face = CaptureFace.diameter(size, resources.displayMetrics.density)
        val spec = MeasureSpec.makeMeasureSpec(face, MeasureSpec.EXACTLY)
        super.onMeasure(spec, spec)
    }
}
