// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class RawLux33Test {
    private val high = 3072L * X9uPolicy.MIB

    @Test fun shortBurstPrefersThreeWorkersEvenOnASmallerCpuSet() {
        for (cores in 6..10) for (frames in 2..8) for (heat in 0..1) {
            val p = X9uPolicy.plan(false, heat, cores, high, 2, frames)
            assertEquals(3, p.requested)
            assertTrue(p.description(3, 3, 130).contains("3 workers"))
        }
        for (frames in 9..30)
            assertEquals(2, X9uPolicy.plan(false, 0, 8, high, 2, frames).requested)
    }

    @Test fun workerRestrictionsRemainInEffect() {
        fun plan(heat: Int? = 0, cores: Int = 8, ram: Long? = high) =
            X9uPolicy.plan(false, heat, cores, ram, 2, 6)
        assertEquals(2, plan(null).requested)
        assertEquals(2, plan(2).requested)
        assertEquals(2, plan(ram = high-1).requested)
        assertEquals(2, plan(ram = null).requested)
        assertEquals(2, plan(cores = 5).requested)
        assertEquals(1, plan(cores = 2).requested)
        for (heat in 3..6) assertEquals(1, plan(heat).requested)
        assertTrue(plan(2).reason.contains("thermal"))
        assertTrue(plan(ram = 1).reason.contains("memory"))
        assertTrue(X9uPolicy.plan(true, 0, 8, high, 2, 6)
            .description(1, 1, 130).contains("1 worker · Battery saver"))
    }

    @Test fun nativeDecisionExplainsExtraWorkerLimits() {
        val p = X9uPolicy.plan(false, 0, 8, high, 2, 6)
        assertTrue(p.description(2,2,130).contains("solver memory limit"))
        assertTrue(p.description(2,3,130).contains("GPU context limit"))
        assertTrue(p.description(2,2,2).contains("tile count"))
        assertTrue(p.description(1,2,130).contains("solver memory limit + GPU context limit"))
        assertFalse(p.description(3,3,130).contains("Auto"))
        assertEquals(17,LkrBridge.STAT_TILE_RESCUES)
        assertEquals(18,LkrBridge.STAT_RANGE_RESCUES)
        assertEquals(19,LkrBridge.STAT_MOVED_WINDOWS)
        assertEquals(20,LkrBridge.STAT_CLIPPED_WINDOWS)
        assertEquals(24,LkrBridge.STAT_SCENE_BIAS)
        assertEquals(25,LkrBridge.STATS_SIZE)
    }

    @Test fun timingRequiresAnIsolatedMerge() {
        val q = LuxQueue()
        assertNull(q.singleShot())
        val first = q.admit(6)
        assertNull(q.singleShot())
        q.start(first)
        assertEquals(first, q.singleShot())
        val second = q.admit(6)
        assertNull(q.singleShot())
        q.finish(second, rejected = true)
        assertNull(q.singleShot())
        q.finish(first)
        val third = q.admit(6)
        q.start(third)
        assertEquals(third, q.singleShot())
    }

    @Test fun timingDoesNotAssumeBatterySavings() {
        val fast = listOf(990L, 1000L, 6200L)
        val eco = listOf(1200L, 1210L, 1160L)
        val sample = LuxMergeTiming.hint(fast, eco, "6 frames, 50 MP")
        assertTrue(sample.contains("20% longer"))
        assertTrue(sample.contains("25% lower power"))
        assertTrue(sample.contains("10% less energy"))
        val higher = LuxMergeTiming.hint(fast, List(3){1600L}, "test")
        assertTrue(higher.contains("20% more energy"))
        assertTrue(LuxMergeTiming.hint(eco,fast,"test").contains("17% faster"))
        assertEquals(LuxMergeTiming.EXAMPLE, LuxMergeTiming.hint(fast,eco.take(2),"test"))
        assertEquals(LuxMergeTiming.EXAMPLE, LuxMergeTiming.hint(fast,listOf(0L,1L,2L),"test"))
    }

    @Test fun timingHistoryIsBoundedAndUsesMedian() {
        assertEquals(listOf(2L,3L,4L,5L,6L),LuxMergeTiming.history("1,2,3,4,5",6L))
        assertEquals(listOf(100L,200L),LuxMergeTiming.history("-5,100,no,0,200"))
        val out = LuxMergeTiming.hint(listOf(1L,9L,11L,42L), listOf(12L,12L,13L), "test")
        assertTrue(out.contains("20% longer"))
    }

    @Test fun lumaIsOffByDefaultAndUnlikeRawDenoiseIsIsoLimited() {
        assertEquals(0f,LuxJpeg().strengths(16000)[2],0f)
        for (iso in listOf(null, 50,800,1600)) assertEquals(0f, LuxJpeg(luma=100).strengths(iso)[2],0f)
        for (value in 0..100) {
            val a = LuxJpeg(chroma=75,luma=value).strengths(16000)
            val b = LuxJpeg(chroma=75,luma=0).strengths(16000)
            assertEquals(b[0],a[0],0f)
            assertEquals(b[1],a[1],0f)
            assertEquals(value/100f,a[2],.0001f)
            assertEquals(0f,a[3],0f)
        }
    }

    @Test fun jpegThreadsRespectBatteryAndTemperature() {
        val size = 8192L * 6144
        assertEquals(4, X9uPolicy.jpegThreads(false, 0, 8, high, size))
        assertEquals(3, X9uPolicy.jpegThreads(false, 0, 6, high, size))
        assertEquals(3, X9uPolicy.jpegThreads(false, 1, 8, high, size))
        assertEquals(2, X9uPolicy.jpegThreads(false, 2, 8, high, size))
        assertEquals(1, X9uPolicy.jpegThreads(false, 3, 8, high, size))
        assertEquals(1, X9uPolicy.jpegThreads(false, 0, 8, high, 12000))
        assertEquals(1, X9uPolicy.jpegThreads(false, 0, 8, null, size))
        assertEquals(1, X9uPolicy.jpegThreads(true, 0, 8, high, size))
    }

    @Test fun mappedShadingMatchesPerPixelGainsWithCropAndBinning() {
        val random = java.util.Random(975)
        val w = 137
        val h = 149
        for ((rows,columns) in listOf(1 to 1, 1 to 5, 5 to 1, 19 to 11, 6 to 10)) {
            val m = LensShadingModel(rows,columns, FloatArray(4*rows*columns){1f+random.nextFloat()},
                IntRectSnapshot(5,3,118,121))
            for (scale in listOf(0.5f, 0.75f,1f, 1.5f, 2f, 5f)) {
                val original = FloatArray(w*h*3){ random.nextFloat() }
                val result = original.copyOf()
                MfsrMerge.applyShadingMapped(java.nio.FloatBuffer.wrap(result),w,h,m,-7,8,scale,scale)
                for (y in 0 until h) for (x in 0 until w) {
                    val xx = (-7 + (x+0.5f)*scale).toInt()
                    val yy = (8 + (y+0.5f)*scale).toInt()
                    val i = (w*y+x)*3
                    original[i] *= m.gainAt(xx,yy,CfaColor.RED)
                    original[i+1] *= 0.5f*(m.gainAt(xx,yy,CfaColor.GREEN,0)+m.gainAt(xx,yy,CfaColor.GREEN,1))
                    original[i+2] *= m.gainAt(xx,yy,CfaColor.BLUE)
                }
                assertTrue(original.contentEquals(result))
            }
        }
    }

    @Test fun mappedShadingMaintainsHighlightReconstruction() {
        val random = java.util.Random(27)
        val model = LensShadingModel(11,7,FloatArray(308){1f + random.nextFloat()},IntRectSnapshot(0,0,96,72))
        for (white in listOf(1f,3.92f)) for (scale in listOf(1,2)) {
            val wb = floatArrayOf(2.44f,1f,1.59f)
            val h = 72 * scale
            val w = 96 * scale
            val ref = FloatArray(w*h*3){ random.nextFloat()*white }
            val fast = ref.copyOf()
            MfsrMerge.applyShadingAfterMerge(java.nio.FloatBuffer.wrap(ref),w,h,model,scale,wb,white)
            MfsrMerge.applyShadingMapped(java.nio.FloatBuffer.wrap(fast),w,h,model,0,0,1f/scale,1f/scale,wb,white)
            assertTrue(ref.contentEquals(fast))
        }
    }
}
