// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Extra conservative screen for whole-frame outliers after the upstream sharpness check.
 * Flat / black / clipped comparisons provide no evidence for discarding a frame. */
internal object LucidSelection {
    const val W = 20
    const val H = 14
    data class Sample(val levels: FloatArray, val exposure: Float, val sharp: Float)
    private fun sample(f: MfsrMerge.MfsrFrame): Sample? {
        val exposure = X9uBurst.energy(f.metadata.exposureTimeNanos, f.metadata.sensitivityIso) ?: return null
        val w = f.metadata.imageWidth
        val h = f.metadata.imageHeight
        if (w < 4*W || h < 4*H) return null
        val read = f.frame.view().sampleReader()
        val g = FloatArray(W*H)
        var detail = 0f
        var valid = 0
        for (i in g.indices) {
            val x = (((2*(i%W)+1)*w/(2*W))-2) and -2
            val y = (((2*(i/W)+1)*h/(2*H))-2) and -2
            var sum = 0f
            var dif = 0f
            for (dy in 0..3) for (dx in 0..3) {
                val black = f.norm.blackAt(x+dx,y+dy)
                val range = f.norm.whiteLevel - black
                val value = read(x+dx,y+dy)
                sum += (value - black) / range
                if (dx < 2) dif += abs(value - read(x+dx+2,y+dy))/range
            }
            g[i] = sum/16f
            if (g[i] in .015f..0.85f) {
                detail += min(.20f, dif/8f)
                valid++
            }
        }
        return Sample(g,exposure, if (valid>=60) detail/valid else 0f)
    }

    // Test nine integer shifts of the sparse grid. Large scale disagreements only.
    fun different(a: Sample, b: Sample): Boolean {
        val gain = b.exposure / a.exposure
        if (!gain.isFinite() || gain !in .024f..42f) return false
        for (dy in -1..1) for (dx in -1..1) {
            var tested = 0
            var bad = 0
            for (y in 1 until H-1) for (x in 1 until W-1) {
                val p = a.levels[y*W+x]
                val q = b.levels[(y+dy)*W+x+dx]
                if (p>=.91f || q>=.91f || p < .013f && q < .013f) continue
                val largest = max(p*gain,q)
                if (largest < .025f * max(gain,1f)) continue
                tested++
                if (abs(p*gain - q) > .53f*largest + .012f * max(gain,1f)) bad++
            }
            if (tested < 60 || bad*100 < tested*58) return false
        }
        return true
    }

    private fun peers(a: Sample,b: Sample) = a.exposure/b.exposure in .88f..1.14f
    fun choose(samples: List<Sample>): List<Int> {
        val all = samples.indices.toList()
        if (samples.size < 3) return all
        val votes = IntArray(samples.size)
        for(i in all) for(j in 0 until i) if (different(samples[i], samples[j])) {
            votes[i]++
            votes[j]++
        }
        val candidates = all.filter { votes[it] <= samples.size/2 }
        // Require an agreeing majority and a normal reference with correct exposure.
        if (candidates.size <= samples.size/2 || candidates.none { peers(samples[it],samples[0]) }) return all
        val kept = candidates.filter { i ->
            val s = samples[i]
            if (peers(s,samples[0]) || s.sharp <= 0f) true else {
                val same = candidates.filter { j -> i != j && peers(s,samples[j]) }
                    .map { samples[it].sharp }.filter { it>0f }.sorted()
                same.isEmpty() || s.sharp >= same[(same.size-1)/2] * .62f
            }
        }
        if (kept.size < 2) return all
        return kept.sortedBy { !peers(samples[it],samples[0]) }
    }

    fun prune(input: List<MfsrMerge.MfsrFrame>): List<MfsrMerge.MfsrFrame> {
        if (input.size < 3) return input
        return try {
            val samples = input.map { sample(it) ?: return input }
            choose(samples).map { input[it] }
        } catch (e: Exception) {
            Log.w("RawLensLucid", "Sparse comparison unavailable", e)
            input
        }
    }
}
