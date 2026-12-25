// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import kotlin.math.roundToInt

/**
 * PixelCopy addresses the unscaled buffer. View transforms scale the surface in
 * the window around its pivot. The window origin already includes this shift.
 * Buffer and screen edges must be mapped in *both* directions after rounding.
 */
internal class LuxPreviewAxis(val start: Float, val span: Float, private val pixels: Int) {
    val end get() = start + span
    fun toBuffer(point: Float) = ((point - start) * pixels / span).roundToInt().coerceIn(0, pixels)
    fun toScreen(edge: Int) = start + edge * span / pixels
    companion object {
        // Aspect fill is performed by the viewfinder before View.scaleX/Y.
        fun zoom(point: Float, box: Int, factor: Float) = box * .5f + (point - box * .5f) * factor
    }
}
