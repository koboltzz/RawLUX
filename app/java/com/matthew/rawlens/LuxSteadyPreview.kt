// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.nio.ByteBuffer
import java.util.Arrays
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/** Sampling centre in sensor coordinates. Only the displayed image uses this transform. */
internal data class LuxWindow(val dx: Float = 0f, val dy: Float = 0f, val scale: Float = 1f) {
    companion object { val FULL = LuxWindow() }

    fun view(rotation: Int, mirrored: Boolean): LuxWindow {
        if (this == FULL) return FULL
        val centre = RawPreviewGeometry.viewPoint(.5f + dx,.5f + dy,rotation,mirrored)
        return LuxWindow(centre.first - .5f,centre.second - .5f,scale)
    }
}

/**
 * Photo display only. Estimate the translation of the scene from gradients in
 * twelve small patches of the existing RGGB preview. Coarse and fine grids
 * of the last preview, no queued images and no GL readback. Only used on the render thread.
 */
internal class LuxSteadyPreview {
    companion object {
        const val KEY = "rawlux_steady_preview"
        fun tele(equivalent: Float) = equivalent.isFinite() && equivalent in 55f..1600f
        fun scale(equivalent: Float) = if (tele(equivalent)) 1.05f else 1.03f
        fun shakeRisk(equivalent: Float, nanos: Long, speed: Float): Boolean =
            LuxShakeNotice.risk(equivalent,nanos,speed)
        private const val SIDE = 23
        private const val AREA = SIDE * SIDE
        private const val TILES = 12
        private const val RANGE = 5
        private const val SPAN = RANGE * 2 + 1
        // Horizontal full-frame equivalent. A camera ID is not a focal length.
        fun equivalent(focalMm: Float?, widthMm: Float?): Float {
            if (focalMm == null || widthMm == null || focalMm <= 0f || widthMm <= 0f) return 0f
            val eq = 36f * focalMm / widthMm
            return if (eq.isFinite() && eq in 1f..1600f) eq else 0f
        }
    }
    private val raw = IntArray(AREA)
    private var prev = FloatArray(2 * AREA * TILES)
    private var next = FloatArray(prev.size)
    private var finePrev = FloatArray(prev.size)
    private var fineNext = FloatArray(prev.size)
    private var shiftX = 0f
    private var shiftY = 0f
    private val scores = FloatArray(SPAN * SPAN)
    private val xs = FloatArray(TILES)
    private val ys = FloatArray(TILES)
    private val scratch = FloatArray(TILES)
    private var lastTime = -1L
    private var lastEpoch = -1L
    private var lastW = 0
    private var lastH = 0
    private var lastZoom = 0f
    private var lastInput = -1
    private var offsetX = 0f
    private var offsetY = 0f

    fun reset() { lastTime = -1L }

    // The ordered positive half-float bits give a cheap, approximately
    // logarithmic green signal. Clamp the floor before measuring gradients.
    private fun green(buf: ByteBuffer, i: Int): Int {
        val a = buf.getShort(i + 2).toInt().coerceIn(0x1800,0x3c00)
        val b = buf.getShort(i + 4).toInt().coerceIn(0x1800,0x3c00)
        return a + b
    }

    private inline fun sample(w: Int, h: Int, tile: Int, pitch: Int, next: FloatArray, greenAt: (Int, Int) -> Int) {
        val left = (tile % 4 * 2 + 1) * w / 8 - SIDE / 2 * pitch
        val top = (tile / 4 * 2 + 1) * h / 6 - SIDE / 2 * pitch
        val second = pitch / 2
        for (y in 0 until SIDE) {
            val v = top + pitch * y
            for (x in 0 until SIDE) {
                val u = left + pitch * x
                val first = greenAt(u,v)
                raw[y * SIDE + x] = if (second == 0) first shr 4 else (first + greenAt(u + second,v + second)) shr 5
            }
        }
        val start = tile * AREA * 2
        for (y in 1 until SIDE-1) for (x in 1 until SIDE-1) {
            val i = y * SIDE + x
            val j = start + i * 2
            val diag = raw[i+SIDE+1] - raw[i-SIDE-1]
            val other = raw[i-SIDE+1] - raw[i+SIDE-1]
            next[j] = (diag + other + 2 * (raw[i+1] - raw[i-1])).toFloat()
            next[j+1] = (diag - other + 2 * (raw[i+SIDE] - raw[i-SIDE])).toFloat()
        }
    }

    private fun refine(p: Int, step: Int): Float {
        val a = scores[p-step]
        val b = scores[p+step]
        return (.5f * (b-a) / max(1e-6f,2*scores[p]-a-b)).coerceIn(-.5f,.5f)
    }

    /** Cross-correlate a 6 by 6 set of gradients. Reject a flat, repeating
     * or unreliable match rather than attaching the view to the first edge. */
    private fun match(tile: Int, out: Int, prev: FloatArray, next: FloatArray): Boolean {
        val start = tile * AREA * 2 + 2 * (SIDE + 1) * (RANGE + 1)
        var energy = 0f
        for (y in 0..10 step 2) for (x in 0..10 step 2) {
            val i = start + 2 * (y * SIDE + x)
            energy += prev[i]*prev[i] + prev[i+1]*prev[i+1]
        }
        if (energy < 36f * 24f * 24f) return false
        var best = -1
        var peak = .5f
        var p = 0
        for (y in -RANGE..RANGE) for (x in -RANGE..RANGE) {
            val offset = (y * SIDE + x) * 2
            var dot = 0f
            var other = 0f
            for (v in 0..10 step 2) {
                var i = start + 2 * v * SIDE
                repeat(6) {
                    val a = next[i+offset]
                    val b = next[i+offset+1]
                    dot += a*prev[i] + b*prev[i+1]
                    other += a*a + b*b
                    i += 4
                }
            }
            val score = if (dot > 0f && other > 0f) dot * dot / (energy * other) else 0f
            scores[p] = score
            if (score > peak) { peak = score; best = p }
            ++p
        }
        if (best < 0) return false
        val x = best % SPAN
        val y = best / SPAN
        if (x == 0 || y == 0 || x == SPAN-1 || y == SPAN-1) return false
        for (k in scores.indices) {
            if ((abs(k%SPAN-x) > 1 || abs(k/SPAN-y) > 1) && scores[k] > peak * .91f) return false
        }
        xs[out] = x-RANGE + refine(best,1)
        ys[out] = y-RANGE + refine(best,SPAN)
        return true
    }

    private fun median(values: FloatArray, n: Int): Float {
        values.copyInto(scratch,0,0,n)
        Arrays.sort(scratch,0,n)
        return .5f * (scratch[n/2] + scratch[(n-1)/2])
    }

    fun update(buf: ByteBuffer, w: Int, h: Int, timeMs: Long, epoch: Long, zoom: Float, equivalent: Float = 0f): LuxWindow {
        if (w.toLong() * h > buf.limit() / 8) return unavailable()
        return track(w,h,timeMs,epoch,zoom,equivalent,0) { u,v -> green(buf,(v*w+u)*8) }
    }

    private fun unavailable(): LuxWindow {
        reset()
        return LuxWindow.FULL
    }

    // The top bits of positive floats have the same ordering as the half floats
    // above. Subtract the exponent bias difference after truncating the mantissa.
    private fun site(buf: ByteBuffer, pos: Int, black: Float, gain: Float): Int {
        val x = ((buf.getShort(pos).toInt() and 65535) - black) * gain
        return (x.coerceIn(1f / 512f, 1f).toRawBits() ushr 13) - (112 shl 10)
    }

    /** Read only the tracking patches of a leased RAW_SENSOR plane. The GPU
     * still draws the original frame. No mapped plane survives this call. */
    fun updatePlane(buf: ByteBuffer?, stride: Int, left: Int, top: Int, step: Int,
                    channels: IntArray, black: FloatArray, white: Float,
                    w: Int, h: Int, timeMs: Long, epoch: Long, zoom: Float, equivalent: Float): LuxWindow {
        if (buf == null || stride <= 0 || stride % 2 != 0 || left < 0 || top < 0 ||
            left % 2 != 0 || top % 2 != 0 || step !in 2..65536 || step % 2 != 0 ||
            w !in 320..65536 || h !in 240..65536 || channels.size != 4 ||
            black.size != 4 || !white.isFinite()) return unavailable()
        val endX = (left + (w - 1L) * step + 2L) * 2L
        val lastY = top + (h - 1L) * step + 1L
        if (endX > stride || lastY > buf.remaining()/stride ||
            lastY * stride + endX > buf.remaining()) return unavailable()
        val a = channels[1]
        val b = channels[2]
        if (a !in 0..3 || b !in 0..3 || a == b || !black[a].isFinite() ||
            !black[b].isFinite() || white <= black[a] || white <= black[b]) return unavailable()
        val g1 = 1f/(white - black[a])
        val g2 = 1f/(white - black[b])
        val base = buf.position() + top*stride + left*2
        val first = (a / 2)*stride + (a % 2)*2
        val second = (b / 2)*stride + (b % 2)*2
        return track(w,h,timeMs,epoch,zoom,equivalent,1) { u,v ->
            val start = base + v*step*stride + u*step*2
            site(buf,start+first,black[a],g1) + site(buf,start+second,black[b],g2)
        }
    }

    private fun consensus(n: Int,pitch: Int): Boolean {
        if (n < 4) return false
        val mx = median(xs,n)
        val my = median(ys,n)
        var sx = 0f
        var sy = 0f
        var votes = 0
        for (i in 0 until n) if (abs(xs[i]-mx) < .75f && abs(ys[i]-my) < .75f) {
            sx += xs[i]
            sy += ys[i]
            ++votes
        }
        if (votes < 4 || votes*2 <= n) return false
        // Ignore the fitting error of a motionless scene.
        shiftX = if (abs(sx) < .07f*votes) 0f else sx*pitch/votes
        shiftY = if (abs(sy) < .07f*votes) 0f else sy*pitch/votes
        return true
    }

    private inline fun track(w: Int, h: Int, timeMs: Long, epoch: Long, zoom: Float,
                             equivalent: Float, input: Int, greenAt: (Int, Int) -> Int): LuxWindow {
        if (w !in 320..65536 || h !in 240..65536 || w > h*2 ||
            !zoom.isFinite() || zoom < 1f) return unavailable()
        if (input != lastInput) reset()
        lastInput = input
        val pitch = max(1,(w / 340f).roundToInt())
        val dt = timeMs-lastTime
        val track = lastTime >= 0 && dt in 1L..190L && epoch == lastEpoch &&
            lastW == w && lastH == h && lastZoom == zoom
        lastW = w
        lastH = h
        lastEpoch = epoch
        lastZoom = zoom
        lastTime = timeMs
        var n = 0
        for (tile in 0 until TILES) {
            sample(w,h,tile,pitch,next,greenAt)
            if (track && match(tile,n,prev,next)) ++n
        }
        val old = prev
        prev = next
        next = old
        if (!track) { offsetX = 0f; offsetY = 0f }
        var valid = consensus(n,pitch)
        var dx = if (valid) shiftX else 0f
        var dy = if (valid) shiftY else 0f
        // At 2048 px the coarse grid skips five pixels. A second grid at one
        // pixel per sample tracks tremor without waiting on another preview.
        if (pitch > 1) {
            val small = track && (!valid || max(abs(dx),abs(dy)) <= 4.5f)
            n = 0
            for (tile in 0 until TILES) {
                sample(w,h,tile,1,fineNext,greenAt)
                if (small && match(tile,n,finePrev,fineNext)) ++n
            }
            val swap = finePrev
            finePrev = fineNext
            fineNext = swap
            if (consensus(n,1) && (!valid ||
                    max(abs(dx-shiftX),abs(dy-shiftY)) <= .8f*pitch+.3f)) {
                dx = shiftX
                dy = shiftY
                valid = true
            }
        }
        dx /= w
        dy /= h
        val travel = max(abs(dx),abs(dy))
        val pan = if (valid) ((travel - .006f) / .008f).coerceIn(0f,1f) else 1f
        // Hold the window longer for small corrections. Keep the existing
        // large movement response and recentre rapidly if the estimates split.
        val micro = if (valid) ((.003f-travel)/.0015f).coerceIn(0f,1f) else 0f
        val decay = exp(-dt.coerceIn(1L,190L) / (280.0 + 720.0*micro - 208.0*pan)).toFloat()
        val scale = scale(equivalent)
        val bound = (.5f - .5f / scale) / zoom
        offsetX = ((offsetX + dx * (1f-pan)) * decay).coerceIn(-bound,bound)
        offsetY = ((offsetY + dy * (1f-pan)) * decay).coerceIn(-bound,bound)
        return LuxWindow(offsetX,offsetY,scale)
    }
}
