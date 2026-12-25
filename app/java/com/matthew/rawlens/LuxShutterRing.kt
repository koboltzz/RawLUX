// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** A single non-interactive ring. Only paired RAW images advance the stroke.
 * No estimates from elapsed time or the merge queue enter the progress value. */
internal class LuxShutterRing(private val root: View) {
    companion object {
        const val FINISH_MS = 1050L
        fun strokeDp(s:Float, light:Float, fade:Float) =
            1.35f + 4f*s + .65f*light - 1.35f*fade
        fun outerRadius(radius: Float, density: Float, gap: Float, s: Float, light: Float, fade: Float): Int {
            val desired = radius + density * (strokeDp(s,light,fade) + .55f + 1.15f*s + 6f*fade)
            // Preserve a small free rim even in a narrow split-screen window.
            val safe = (radius + (gap - density - .5f).coerceAtLeast(0f)).toInt()
            return min(desired.roundToInt(), safe)
        }
        fun level(received: Int, total: Int): Float {
            if (total <= 0) return 0f
            val f = (received.toFloat() / total).coerceIn(0f,1f)
            return .09f + .76f * f * f
        }
        private fun ease(x: Float): Float = x*x*(3f-2f*x)
    }

    private val point = IntArray(2)
    private val origin = IntArray(2)
    private val density = root.resources.displayMetrics.density
    private val gold = Color.rgb(244,213,155)
    private val highlight = Color.rgb(255,239,192)
    private var clearance = 14f*density
    private val stroke = LuxGoldStroke(density)
    private var attached = false
    private var x = 0
    private var y = 0
    private var radius = 0f
    private var strength = 0f
    private var animator: ValueAnimator? = null

    private fun anchor(shutter: View): Boolean {
        val slot = shutter.parent as? View ?: return false
        if (!shutter.isShown || slot.width <= 0 || slot.height <= 0) return false
        slot.getLocationInWindow(point)
        root.getLocationInWindow(origin)
        x = point[0] - origin[0] + slot.width / 2
        y = point[1] - origin[1] + slot.height / 2
        radius = min(slot.width,slot.height) * .5f
        clearance = (slot.parent as? CaptureRow)?.shutterClearance ?: 14f*density
        if (!attached) {
            root.overlay.add(stroke)
            attached = true
        }
        return true
    }

    private fun draw(s: Float, light: Float = 0f, fade: Float = 0f,
                     halo: Float = ((s - .05f) / .77f).coerceIn(0f, .96f)) {
        strength = s
        val r = outerRadius(radius,density,clearance,s,light,fade)
        val width = min(density * strokeDp(s,light,fade), (r - radius).coerceAtLeast(0f))
        if (width < 1f) { stroke.alpha = 0; return }
        fun tint(a:Int,b:Int) = (a+(b-a)*light).roundToInt()
        val color = Color.rgb(tint(Color.red(gold),Color.red(highlight)),
            tint(Color.green(gold),Color.green(highlight)),tint(Color.blue(gold),Color.blue(highlight)))
        // The extra paint is outside the stroke. It never expands the tap target.
        val energy = halo.coerceIn(0f, 1f).pow(1.55f)
        val room = (radius + clearance - r - .5f).coerceAtLeast(0f)
        val extra = if (energy > 0f) min(room, density * (3.8f + 3f * energy)) else 0f
        val extent = r + kotlin.math.ceil(extra).toInt()
        stroke.setBounds(x-extent,y-extent,x+extent,y+extent)
        stroke.configure(width, color, r.toFloat(), extra, energy, fade)
        stroke.alpha = ((53f+202f*s)*(1f-fade)).roundToInt().coerceIn(0,255)
    }

    private fun stopAnimation() {
        val old = animator
        animator = null
        old?.cancel()
    }

    fun clear() {
        stopAnimation()
        if (attached) root.overlay.remove(stroke)
        attached = false
        strength = 0f
    }

    private fun animate(ms:Long, release:Boolean, frame:(Float)->Unit) {
        stopAnimation()
        val anim = ValueAnimator.ofFloat(0f,1f)
        animator = anim
        anim.duration = ms
        anim.interpolator = LinearInterpolator()
        anim.addUpdateListener { frame(it.animatedFraction) }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (animator !== animation) return
                animator = null
                if (release) clear()
            }
        })
        anim.start()
    }

    fun progress(shutter: View, received: Int, total: Int) {
        if (received == 0) clear()
        if (total < 2 || !anchor(shutter)) return clear()
        val initial = strength
        val target = level(received,total)
        animate(82L,false) { t -> draw(initial+(target-initial)*ease(t)) }
    }

    fun complete(shutter: View) {
        if (!anchor(shutter)) return clear()
        val initial = strength
        animate(FINISH_MS,true) { t ->
            val rise = ease((t/.20f).coerceIn(0f,1f))
            val fade = ease(((t-.27f)/.73f).coerceIn(0f,1f))
            val glow = rise*(1f-ease(((t-.20f)/.27f).coerceIn(0f,1f)))
            // Only complete() can reach the peak. Keep the existing 1050 ms finish.
            draw(initial+(1f-initial)*rise,glow,fade,1f-ease((t-.23f)/.67f))
        }
    }
}

/** Opaque gold until the last dp. The transparent interior never covers the shutter. */
internal class LuxGoldStroke(private val density: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val colors = intArrayOf(0,0,Color.BLACK)
    private val stops = floatArrayOf(0f,0f,1f)
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val haloColors = IntArray(6)
    private val haloPositions = FloatArray(6)
    private val falloff = floatArrayOf(1f, .86f, .53f, .23f, .056f, 0f)
    private val offsets = floatArrayOf(0f, .12f, .32f, .56f, .81f, 1f)
    private var rim = 0f
    private var haloRadius = 0f

    fun configure(width:Float, gold:Int, r:Float, extra:Float, energy:Float, fade:Float) {
        rim = r
        haloRadius = 0f
        if (extra >= .5f && energy > 0f && fade < 1f) {
            // #F4D59B to #FEDEA2, approximately 10% more linear light.
            fun component(a: Int, b: Int) = (a + (b - a) * energy).roundToInt()
            val red = component(244,254)
            val green = component(213,222)
            val blue = component(155,162)
            val opacity = (.038f + .33f * energy) * (1f - fade)
            val inner = r - min(.6f * density, width * .5f)
            val outer = r + extra
            for (i in haloColors.indices) {
                val a = (255f * opacity * falloff[i]).roundToInt().coerceIn(0,255)
                haloColors[i] = Color.argb(a,red,green,blue)
                haloPositions[i] = (inner + (outer-inner)*offsets[i]) / outer
            }
            haloPositions[haloPositions.lastIndex] = 1f
            haloPaint.strokeWidth = outer-inner
            haloPaint.shader = RadialGradient(bounds.exactCenterX(), bounds.exactCenterY(),
                outer, haloColors, haloPositions, Shader.TileMode.CLAMP)
            haloRadius = .5f*(inner+outer)
        }
        if (r <= 0f) return
        paint.strokeWidth = width.coerceIn(1f,r)
        colors[0] = gold
        colors[1] = gold
        stops[1] = 1f - min(density,paint.strokeWidth/3f)/r
        paint.shader = RadialGradient(bounds.exactCenterX(),bounds.exactCenterY(),r,
            colors,stops,Shader.TileMode.CLAMP)
        invalidateSelf()
    }
    override fun draw(canvas:Canvas) {
        if (paint.alpha == 0) return
        if (haloRadius > 0f) canvas.drawCircle(bounds.exactCenterX(),bounds.exactCenterY(),haloRadius,haloPaint)
        val r = rim - paint.strokeWidth/2f
        if (r > 0f) canvas.drawCircle(bounds.exactCenterX(),bounds.exactCenterY(),r,paint)
    }
    override fun getAlpha() = paint.alpha
    override fun setAlpha(alpha:Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter:ColorFilter?) {
        paint.colorFilter = filter
        haloPaint.colorFilter = filter
        invalidateSelf()
    }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
