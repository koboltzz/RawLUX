// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** One job, one reference. Never retain sensor buffers across the merge. */
internal class LuxMotion(private val stats: LuxStages?) {
    data class Sample(val stamp: Long, val duration: Long, val iso: Int)
    data class Guide(val index: Int, val dt: Float, val signal: Float)
    data class Pairing(val a: Int, val b: Int, val t1: Float, val t2: Float)

    companion object {
        const val KEY = "lux_motion_deblur"
        // The registered Auto Highlight frame is first in sensor time but last in LK-R order.
        // Never borrow a long exposure, an estimated timestamp or an unrelated exposure.
        fun guide(samples: List<Sample?>, verifiedSearch: Boolean = false): Guide? {
            val r = samples.firstOrNull() ?: return null
            if (r.stamp <= 0L || r.duration !in 1..1_000_000_000L || r.iso <= 0) return null
            val index = samples.lastIndex
            if (index < 3) return null
            val f = samples[index] ?: return null
            if (f.stamp <= 0 || f.stamp >= r.stamp || f.duration !in 1..r.duration) return null
            val fraction = f.duration.toDouble() / r.duration
            val ratio = f.iso.toDouble() / r.iso
            if (fraction !in 0.014..0.136 || ratio !in 0.8..1.15) return null
            for (i in 0 until index) {
                val s = samples[i] ?: return null
                if (s.stamp <= f.stamp || abs(s.duration.toDouble()/r.duration - 1) > .10 ||
                    abs(s.iso.toDouble()/r.iso - 1) > .15) return null
            }
            val dt = ((f.stamp - r.stamp) + .5 * (f.duration - r.duration)) / r.duration
            val earliest=if(verifiedSearch && samples.size>=7) -20.0 else -3.30
            if (dt !in earliest..-0.48) return null
            return Guide(index,dt.toFloat(),(fraction * ratio).toFloat())
        }

        // LK-R uses the ordered reference, not the first image acquired.
        // Match shutter times AND gain, not only exposure products. No bracket mixing.
        fun pick(samples: List<Sample?>): Pairing? {
            val ref = samples.firstOrNull() ?: return null
            if (ref.stamp <= 0L || ref.duration !in 1..1_000_000_000L || ref.iso <= 0) return null
            val candidates = samples.mapIndexedNotNull { i, frame ->
                if (frame == null || i == 0 || frame.stamp <= 0 || frame.duration <= 0 ||
                    abs(frame.duration.toDouble() / ref.duration - 1) > .10 ||
                    abs(frame.iso.toDouble() / ref.iso - 1) > .15) return@mapIndexedNotNull null
                val dt = ((frame.stamp - ref.stamp) + .5 * (frame.duration - ref.duration)) / ref.duration
                if (abs(dt) in .75..3.3) i to dt.toFloat() else null
            }.sortedBy { abs(it.second) }
            val a = candidates.firstOrNull() ?: return null
            val b = candidates.firstOrNull { it.second * a.second < 0 } ?:
                candidates.firstOrNull { abs(it.second - a.second) >= .65f } ?: return null
            return Pairing(a.first,b.first,a.second,b.second)
        }
    }

    private var guide: Guide? = null
    private var support: ByteBuffer? = null
    private var detail: ByteBuffer? = null
    private var pairing: Pairing? = null
    private var field: ByteBuffer? = null
    private var rw = 0
    private var rh = 0

    fun select(frames: List<MfsrMerge.MfsrFrame>, bracket: Boolean) {
        val samples = frames.map { f ->
            val frame = f.frame
            val approximate = when (frame) {
                is BufferedRawFrame -> frame.metadataApproximate
                is LuxStoredFrame -> frame.info.approximate
                else -> true
            }
            if (approximate) null else Sample(frame.timestampNanos, f.metadata.exposureTimeNanos ?: 0L,
                f.metadata.sensitivityIso ?: 0)
        }
        field = null
        support = null
        detail = null
        pairing = pick(samples)
        guide = if (bracket && pairing != null) guide(samples,verifiedSearch=true) else null
        stats?.motionShortCells = if (guide == null) -1 else 0
        stats?.motionCells = 0
        stats?.motionReason = if(pairing==null) "No_pair" else "Unsupported"
    }

    // An unsupported layout, failed allocation or missing optional library must
    // leave the normal capture intact. Cancellation checkpoints stay in the caller.
    private inline fun attempt(block: () -> Unit) {
        val start = if (stats == null) 0L else System.nanoTime()
        try {
            block()
        } catch (_: LinkageError) {
            stats?.motionCells = -2
        } catch (_: OutOfMemoryError) {
            stats?.motionCells = -2
        } catch (_: IllegalArgumentException) {
            stats?.motionCells = -2
        } finally {
            if (stats?.motionCells == -2) stats.motionReason="Unavailable"
            if (stats != null) stats.motionUs += (System.nanoTime() - start) / 1000
        }
    }

    fun track(raw: List<ByteBuffer>, width: Int, height: Int, stride: Int, bits: Int, crop: IntArray?, black: Float, white: Float) {
        val p = pairing ?: return
        val x = crop?.get(0) ?: 0
        val y = crop?.get(1) ?: 0
        rw = crop?.get(2) ?: width
        rh = crop?.get(3) ?: height
        if (rw !in 256..16384 || rh !in 256..16384 || rw.toLong()*rh > 18_000_000L) return
        val row = when {
            bits > 0 -> (width * bits + 7) / 8
            bits == 0 -> width * 2
            else -> stride
        }
        attempt {
            val grid = ByteBuffer.allocateDirect((rw / 32) * (rh / 32) * 12).order(ByteOrder.nativeOrder())
            val why=if(stats==null) null else intArrayOf(1,0)
            val cells = LuxMotionNative.track(raw[0],raw[p.a],raw[p.b],width,height,row,
                bits.coerceAtLeast(0),x,y,rw,rh,p.t1,p.t2,grid,why)
            stats?.motionReason=when(why?.get(0)){
                0 -> "Tracked"
                2 -> "Too_few_matches"
                3 -> "Inconsistent_motion"
                4 -> "Camera_motion"
                5 -> "No_clear_subject"
                6 -> "Motion_too_widespread"
                else -> "Unsupported"
            }
            stats?.motionScale = why?.get(1) ?: 0
            stats?.motionCells = cells
            if (cells > 0) {
                field = grid
                guide?.let { g ->
                    val mask = ByteBuffer.allocateDirect((rw / 32) * (rh / 32))
                    val residual = ByteBuffer.allocateDirect((rw/2)*(rh/2))
                    val verified = LuxMotionNative.support(raw[0],raw[g.index],width,height,row,
                        bits.coerceAtLeast(0),x,y,rw,rh,g.dt,g.signal,black,white,grid,mask,residual)
                    stats?.motionShortCells = verified
                    if (verified > 0) { support = mask; detail = residual }
                }
            }
        }
    }

    fun applyTo(rgb: ByteBuffer, w: Int, h: Int) {
        val grid = field ?: return
        field = null
        val mask = support
        val residual = detail
        support = null
        detail = null
        attempt {
            val changed = LuxMotionNative.restore(rgb,w,h,grid,rw,rh,mask,residual)
            stats?.motionPixels = changed
            stats?.motionReason = when {
                changed>0 -> "Applied"
                changed==0 -> "No_supported_edges"
                else -> "Unsupported"
            }
        }
    }
}

internal object LuxMotionNative {
    init { System.loadLibrary("luxmotion") }
    @JvmStatic external fun track(a: ByteBuffer,b: ByteBuffer,c: ByteBuffer,w: Int,h: Int,stride: Int,bits: Int,
        x: Int,y: Int,rw: Int,rh: Int,t1: Float,t2: Float,grid: ByteBuffer,diagnostics: IntArray? = null): Int
    @JvmStatic external fun support(a: ByteBuffer,b: ByteBuffer,w: Int,h: Int,stride: Int,bits: Int,
        x: Int,y: Int,rw: Int,rh: Int,dt: Float,ratio: Float,black: Float,white: Float,grid: ByteBuffer,mask: ByteBuffer,detail: ByteBuffer? = null): Int
    @JvmStatic external fun restore(rgb: ByteBuffer,w: Int,h: Int,grid: ByteBuffer,rw: Int,rh: Int,mask: ByteBuffer? = null,detail: ByteBuffer? = null): Int
}
