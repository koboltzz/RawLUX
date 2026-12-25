// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.sqrt

/** P-mode scheduling. The existing RAW meter provides the observations, at no
 * extra frame or readback. A clipped pixel does not measure how far over white
 * the scene is. The -6 EV choice is a conservative heuristic, not a radiometer. */
internal object LuxAutoHighlight {
    const val ADAPTIVE = "lux_agx_adaptive"
    data class Meter(val generation: Int, val camera: String?, val elapsedMs: Long,
        val iso: Int, val nanos: Long, val clip: Float, val shadow: Float, val noise: Float,
        val near: EttrBrightArea? = null, val repeated: Boolean = false,
        val grid: FloatArray? = null, val subject: Boolean = false) {
        fun matches(g: Int, id: String?, now: Long, base: SensorExposure) =
            g == generation && id == camera && now - elapsedMs in 0L..900L &&
                iso > 0 && nanos > 0 && base.iso > 0 && base.exposureNanos > 0 &&
                abs(log2(base.iso.toDouble() * base.exposureNanos / (iso.toDouble() * nanos))) <= .5 &&
                base.iso.toDouble() / iso in .70..1.42
    }

    /** Relative standard deviation in a 3% patch. Prefer the actual sensor's
     * green channels. A conservative ISO estimate covers missing HAL metadata. */
    fun noise(iso: Int, minIso: Int, profile: DoubleArray?): Float {
        if (profile != null && profile.size >= 2) {
            var n = 0
            var v = 0.0
            for (p in (if (profile.size >= 8) 1..2 else 0..0)) {
                val s = profile[2*p]
                val o = profile[2*p+1]
                if (s.isFinite() && o.isFinite() && s > 0.0 && o >= 0.0) {
                    v += s*.03 + o
                    n++
                }
            }
            if (n > 0) return (sqrt(v/n)/.03).toFloat()
        }
        if (iso <= 0) return 1f
        return .046f * sqrt(iso.toFloat()/minIso.coerceIn(50,150))
    }

    /** Fraction of the half-strength shoulder, 0 in very low light. */
    fun strength(noise: Float): Float = when {
        !noise.isFinite() || noise >= .20f -> 0f
        noise <= .06f -> 1f
        else -> ((.20f - noise) / .14f).coerceIn(0f,1f)
    }

    fun meter(bins: Array<IntArray>, generation: Int, camera: String?, now: Long,
              iso: Int, nanos: Long, noise: Float,
              near: EttrBrightArea? = null, previous: Meter? = null, grid: FloatArray? = null): Meter? {
        if (bins.size < 4) return null
        var clip = 0f
        var shadow = 0f
        for (c in 0..3) {
            val b = bins[c]
            if (b.size != 256) return null
            val n = b.sum()
            if (n < 128) return null
            val high = b[253] + b[254] + b[255]
            if (high >= 4) clip = maxOf(clip, high.toFloat()/n)
            if (c == 1 || c == 2) shadow += .5f * (b[0]+b[1]+b[2]).toFloat()/n
        }
        val repeated = near != null && previous?.near != null &&
            previous.generation == generation && previous.camera == camera &&
            now - previous.elapsedMs in 1L..500L && previous.iso > 0 && previous.nanos > 0 &&
            iso.toDouble() / previous.iso in .80..1.25 &&
            (iso.toDouble() * nanos) / (previous.iso.toDouble() * previous.nanos) in .80..1.25 &&
            near.matches(previous.near)
        val local = previous != null && previous.camera == camera && previous.generation == generation &&
            now - previous.elapsedMs in 1L..500L && previous.nanos>0 && previous.iso>0 &&
            iso.toDouble()/previous.iso in .8..1.25 &&
            LuxSubject.changed(previous.grid,grid,(iso.toDouble()*nanos/(previous.iso.toDouble()*previous.nanos)).toFloat(),noise)
        return Meter(generation,camera,now,iso,nanos,clip,shadow,noise,near,repeated,grid,local)
    }

    fun active(on: Boolean, settings: MfsrSettings, dial: CaptureExposureMode) =
        on && settings.isOn(MfsrEngine.LKR) && dial == CaptureExposureMode.PROGRAM &&
            settings.lkrHdr != LkrHdrMode.OFF

    data class Plan(val stops: FloatArray, val reason: String) {
        val message: String get() {
            val normal = stops.count { it == 0f }
            val extras = stops.filter { it != 0f }.groupingBy { it }.eachCount().map { (ev,n) ->
                val label = (if (ev > 0) "+" else "") + ev.toString().removeSuffix(".0")
                (if (n > 1) "$n× " else "") + label
            }
            val label = if (reason == "Subject motion") "Motion deblur" else "Auto Highlight"
            return "$label · " + if (extras.isEmpty()) "$reason · ${normal}× 0 EV"
                else "${normal}× 0 / " + extras.joinToString(" / ") + " EV"
        }
    }

    fun decision(plan: Plan, sample: Meter?, age: Long?): String {
        val cause = plan.reason.ifBlank { "Bracket" }.replace(' ', '_')
        val ppm = sample?.let { Math.round(it.clip * 1_000_000) }
        val runs = sample?.near?.ppm ?: 0
        return "reason=$cause clipPpm=${ppm ?: -1} nearPpm=$runs ageMs=${age ?: -1} ev=" +
            plan.stops.filter { it != 0f }.joinToString(",").ifBlank { "0" }
    }

    fun plan(count: Int, base: SensorExposure, sample: Meter?, time: LongRange,
             sensitivity: IntRange, steady: Boolean): Plan {
        val stops = FloatArray(count)
        fun normal(why: String) = Plan(stops,why)
        if (count < 6) return normal("Noise Protection")
        val m = sample ?: return normal("Meter unavailable")
        if (!m.noise.isFinite() || m.noise >= .20f || (m.noise > .13f && count < 12))
            return normal("Noise Protection")
        // Do not reduce the per-channel hot-pixel floor. A longer, clean
        // burst can budget one short frame for a smaller clipped source.
        val threshold = if (count >= 10 && m.noise <= .10f) .00065f else .001f
        if (m.clip < threshold) {
            // Reserve exactly one short frame only on a stable, repeated
            // near-white patch. Ordinary bright sources keep the old plan.
            if (count < 10 || !steady || !m.repeated || m.noise > .14f)
                return normal("Low clipping")
            val short = X9uBurst.sensor(base,-3f,time,sensitivity)
            if (short.exposureNanos >= base.exposureNanos ||
                short.exposureNanos.toDouble() / base.exposureNanos > 1.08 / 8)
                return normal("Shutter limit")
            stops[0] = -3f
            return Plan(stops,"Bright area")
        }
        val bright = m.noise <= .06f
        val extreme = bright && count >= 24 && m.clip >= .03f
        var ev = when {
            m.noise > .13f -> -3
            extreme -> -6
            bright || count >= 19 -> -5
            else -> -4
        }
        // Do not request a short exposure the sensor cannot deliver. Reducing
        // analogue gain alone cannot recover photodiode saturation.
        while (ev <= -3) {
            val short = X9uBurst.sensor(base,ev.toFloat(),time,sensitivity)
            if (short.exposureNanos < base.exposureNanos &&
                short.exposureNanos.toDouble() / base.exposureNanos <= 1.08 / (1 shl -ev)) break
            ev++
        }
        if (ev > -3) return normal("Shutter limit")
        // Preserve the rest of the zero-EV stack, even in strong backlight.
        // Never introduce a long exposure or a mid-burst preview flash.
        stops[0] = ev.toFloat()
        return Plan(stops,"")
    }
}

/** The live hint can budget a short exposure. Only the RAW tracker can
 * authorise a JPEG correction. No additional readback or camera request. */
internal object LuxSubject {
    private const val W=24
    private const val H=18
    class Grid(val width:Int,val height:Int) {
        private val sums=FloatArray(W*H)
        private val count=IntArray(W*H)
        fun add(x:Int,y:Int,v:Float) {
            val i=(y*H/height)*W+x*W/width
            sums[i]+=v
            count[i]++
        }
        fun finish():FloatArray {
            for(i in sums.indices) sums[i]=if(count[i]>=4) sums[i]/count[i] else -1f
            return sums
        }
    }

    fun changed(a:FloatArray?,b:FloatArray?,gain:Float,noise:Float):Boolean {
        if(a==null || b==null || a.size!=W*H || b.size!=W*H ||
            gain !in .8f..1.25f || noise !in 0f..MAX_NOISE) return false
        val changed=BooleanArray(W*H)
        var supported=0
        var total=0
        for(i in b.indices) {
            val prev=a[i]*gain
            val v=b[i]
            if(prev !in .002f.. .87f || v !in .002f.. .87f)continue
            supported++
            if(abs(v-prev)>.004f+.12f*maxOf(v,prev)+noise*.04f) {
                changed[i]=true
                total++
            }
        }
        if(supported<W*H/3 || total<3 || total*5>supported)return false
        // Require a connected cluster, not a few bright or noisy samples.
        for(y in 1 until H-1)for(x in 1 until W-1) {
            val i=y*W+x
            if(!changed[i])continue
            var neighbors=0
            for(v in -1..1)for(u in -1..1)if(changed[i+v*W+u]) neighbors++
            if(neighbors>=3)return true
        }
        return false
    }

    private const val MAX_NOISE=.115f
    fun plan(original:LuxAutoHighlight.Plan,enabled:Boolean,base:SensorExposure,
             meter:LuxAutoHighlight.Meter?,ageMs:Long,steady:Boolean,
             time:LongRange,iso:IntRange):LuxAutoHighlight.Plan {
        if(!enabled || original.stops.size<7 || original.stops.any { it!=0f } ||
            original.reason!="Low clipping" || meter==null || !meter.subject || !steady ||
            ageMs !in 0..400L || meter.noise !in 0f..MAX_NOISE || meter.shadow !in 0f.. .45f ||
            base.exposureNanos !in 8_000_000L..80_000_000L) return original
        val short=X9uBurst.sensor(base,-3f,time,iso)
        if(short.exposureNanos.toDouble()/base.exposureNanos !in .117.. .134 ||
            short.iso.toDouble()/base.iso !in .93..1.07) return original
        return LuxAutoHighlight.Plan(FloatArray(original.stops.size).also { it[0]=-3f },"Subject motion")
    }
}
