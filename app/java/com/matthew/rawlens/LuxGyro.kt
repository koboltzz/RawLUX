// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import kotlin.math.*

/** An angular path is a risk estimate. It is not a displacement after OIS.
 * Use motion only relative to the same burst, and only alongside optical evidence. */
internal object LuxGyro {
    const val KEY = "lux_gyro_sharpness"

    // Integrate speed over the exposure of the middle sensor row. Bound the
    // extrapolation on either side. An A-B-A jolt must not cancel to zero.
    fun travel(samples: List<GyroSample>, start: Long, duration: Long): Float? {
        if (duration !in 5_000_000L..1_000_000_000L || start <= 0 ||
            samples.size < 2 || start > Long.MAX_VALUE-duration) return null
        val end = start+duration
        if (samples.none { it.timestampNanos in start..end }) return null
        val tolerance = min(12_000_000L, duration/3)
        if (samples.first().timestampNanos > start+tolerance ||
            samples.last().timestampNanos < end-tolerance) return null
        var distance = 0.0
        var covered = 0L
        for (i in samples.indices) {
            val a = samples[i]
            val t = a.timestampNanos
            val l = if (i == 0) start else {
                val dt = t-samples[i-1].timestampNanos
                if (dt !in 1..25_000_000L) return null
                t-dt/2
            }
            val r = if (i == samples.lastIndex) end else {
                val other = samples[i+1].timestampNanos
                other-(other-t)/2
            }
            val weight = min(end,r) - max(start,l)
            if (weight <= 0) continue
            val x=a.xRadiansPerSecond
            val y=a.yRadiansPerSecond
            val z=a.zRadiansPerSecond
            val speed=sqrt(x*x + y*y + .16f*z*z)
            if (!speed.isFinite() || speed > 40f) return null
            distance += speed.toDouble()*weight
            covered += weight
        }
        return if (covered==duration) (distance*1e-9).toFloat() else null
    }

    // A long spell of hand movement is not necessarily a statistical outlier.
    // Look for a quieter nearby moment supported by several peripheral regions.
    // The added comparison can only move the anchor. It never removes frames.
    fun background(base: BurstSharpness.Plan, sharp: List<Double>, radians: List<Float?>,
                   timestamps: List<Long>, times: LuxStages? = null,
                   measure: (Int) -> FloatArray?): BurstSharpness.Plan {
        val ids=base.order
        if (ids.size < 4 || timestamps.size != sharp.size || radians.size != sharp.size) return base
        val ref=ids.first()
        val travel=radians[ref] ?: return base
        if (travel < .0012f || !travel.isFinite() || timestamps[ref]<=0) return base
        val valid=ids.filter { i -> radians[i]?.let { it.isFinite() && it>=0 } == true && timestamps[i]>0 }
        if (valid.size*4 < ids.size*3 || valid.size<4) return base
        val candidates=valid.filter { i ->
            i!=ref && abs(i-ref)<=6 && abs(timestamps[i]-timestamps[ref]) in 1..320_000_000L &&
                radians[i]!! <= travel*.8f && sharp[i].isFinite() && sharp[i]>=sharp[ref]*.98
        }.sortedBy { radians[it]!! + .00008f*abs(it-ref) }.take(4)
        if (candidates.isEmpty()) return base
        val before=measure(ref)?.takeIf { it.size==8 } ?: return base
        var best=ref
        var merit=0.0
        for (i in candidates) {
            val after=measure(i)?.takeIf { it.size==8 } ?: continue
            if (times != null) times.gyroCompared++
            val ratios=before.indices.mapNotNull { j ->
                val a=before[j]
                val b=after[j]
                if(a.isFinite() && b.isFinite() && a>=.04f && b>=.04f) b/a else null
            }.sorted()
            val n=ratios.size
            if (n<4 || ratios.count { it>1.06f }*3<n*2 || ratios.count { it<.82f }>1) continue
            val gain=ratios[(n-1)/2]
            if(gain<1.10f) continue
            val score=min(gain,1.6f).toDouble() + .10*(1.0-radians[i]!!/travel) -
                .045*abs(timestamps[i]-timestamps[ref])/320_000_000.0
            if (score>merit) { best=i; merit=score }
        }
        if (best==ref) return base
        times?.gyroBackground=true
        return BurstSharpness.Plan(listOf(best)+ids.filter { it!=best },base.rejected)
    }

    /** Called only on base exposures after the normal image-only blur test.
     * Keep all frames of a two or three frame burst. Absent data never counts
     * as evidence of a steady phone. Do not privilege the noisiest gyro sample. */
    fun refine(base: BurstSharpness.Plan, sharp: List<Double>, radians: List<Float?>,
               minimum: Int, times: LuxStages? = null): BurstSharpness.Plan {
        val ids = base.order
        if (radians.size != sharp.size || ids.size < 3) return base
        val measured = ids.filter { i -> radians[i]?.let { it.isFinite() && it >= 0f } == true }
        times?.gyroMeasured = measured.size
        if (measured.size < 3 || measured.size*4 < ids.size*3 || ids.any { !sharp[it].isFinite() || sharp[it] <= 0 }) return base
        val typical = measured.map { radians[it]!! }.sorted()[(measured.size-1)/2]
        val spike = max(.00065f,typical * 2.4f + .00015f)
        fun shaky(i: Int) = (radians[i] ?: 0f) > spike
        val median = measured.map { sharp[it] }.sorted()[measured.size/2]
        val ref = ids.first()
        // Prefer a nearby, optically equal or sharper base exposure when the
        // current anchor shook. Do not move the time of the photo across a pan.
        val next = if (shaky(ref)) measured.filter {
            abs(it-ref) <= 3 && !shaky(it) && sharp[it] >= sharp[ref]*.99 && sharp[it] >= median*.98
        }.maxByOrNull { sharp[it] } ?: ref else ref
        val budget = min(ids.size-max(minimum,3),max(1,ids.size/6)).coerceAtLeast(0)
        val skip = measured.filter { i -> i != next && shaky(i) &&
            sharp[i] < median*.955 && sharp[i] < sharp[next]*.97 }
            .sortedBy { sharp[it] }.take(budget)
        if (next == ref && skip.isEmpty()) return base
        times?.gyroRefChanged = next != ref
        times?.gyroRejected = skip.size
        return BurstSharpness.Plan(listOf(next)+ids.filter { it != next && it !in skip }, base.rejected+skip)
    }
}
