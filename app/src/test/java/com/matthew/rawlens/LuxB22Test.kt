// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import org.junit.Assert.*
import org.junit.Test

class LuxB22Test {
    private val bins = Array(4) { IntArray(256).apply { this[100] = 10000 } }
    private val base = SensorExposure(100, 8_000_000L)
    private fun sample(t: Long, prior: LuxAutoHighlight.Meter? = null, camera: String = "7",
                       x: Float = .4f, sigma: Float = .08f) =
        LuxAutoHighlight.meter(bins, 5, camera, t, 100, base.exposureNanos, sigma,
            EttrBrightArea(3300,x,.47f), prior)!!
    private fun schedule(m: LuxAutoHighlight.Meter, n: Int=30, still: Boolean=true, min: Long=1L) =
        LuxAutoHighlight.plan(n,base,m,min..120_000_000L,50..16000,still)

    @Test fun greenSamplesMustBeNeighboursInMoreThanOneRow() {
        val isolated=LuxBrightRuns()
        for (y in 0..31) for (x in 0..100 step 20) isolated.add(x,y,5)
        assertNull(isolated.area(128,128,1000))
        val line=LuxBrightRuns()
        for (x in 0..300 step 10) line.add(x,4,5)
        assertNull(line.area(400,200,1000))
        val area=LuxBrightRuns()
        for (y in 10..40 step 10) for (x in 20..50 step 10) area.add(x,y,5)
        assertEquals(EttrBrightArea(4000,.35f,.25f),area.area(100,100,4000))
        assertNull(area.area(100,100,20000))
    }

    @Test fun onlyARepeatedSteadyHighlightCanSpendOneNormalSlot() {
        val m=sample(100)
        val pair=sample(160,m)
        val plan=schedule(pair)
        assertEquals("Bright area",plan.reason)
        assertEquals(30,plan.stops.size)
        assertEquals(-3f,plan.stops.first(),0f)
        assertTrue(plan.stops.drop(1).all { it==0f })
        assertEquals(-3f,schedule(pair,10).stops.first(),0f)
        assertTrue(LuxAutoHighlight.decision(plan,pair,5).contains("nearPpm=3300"))
        for(p in listOf(schedule(m),schedule(sample(160,m,"8")),schedule(sample(160,m,x=.6f)),
                schedule(sample(660,m)),schedule(sample(100,m)),schedule(sample(160,m,sigma=.15f)),
                schedule(pair,9),schedule(pair,30,false),schedule(pair,min=2_000_000L))) {
            assertTrue(p.stops.all { it==0f })
        }
    }

    @Test fun rawProfileAndQueueVersionsRemainSeparate() {
        val jpeg=LuxJpeg(directionalChroma=true,adaptiveRaw=true)
        assertEquals(6,jpeg.outputFlags(4000,true))
        val classic=jpeg.copy(adaptiveRaw=false,burstGuided=false)
        assertEquals(14,classic.outputFlags(4000,true))
        assertEquals(2,classic.outputFlags(800,false))
        assertEquals(0,classic.copy(directionalChroma=false).outputFlags(4000,true))
        assertEquals("CRAW-Live v1", CrawWriter.codecName(LuxDiskQueue.codec(true)))
        assertEquals("CRAW-Live v2", CrawWriter.codecName(LuxDiskQueue.codec(false)))
    }

    @Test fun jpegWorkerLimitHonorsAvailableResources() {
        fun threads(mb:Int, temp:Int?=0, cores:Int=6, saver:Boolean=false, mp:Int=50) =
            X9uPolicy.jpegThreads(saver,temp,cores,mb*X9uPolicy.MIB,mp*1_000_000L)
        assertEquals(2,threads(384))
        assertEquals(1,threads(383))
        assertEquals(1,threads(440,mp=100))
        assertEquals(1,threads(440,temp=2))
        assertEquals(1,threads(480,cores=4))
        assertEquals(1,threads(480,temp=null))
        assertEquals(1,threads(480,saver=true))
        assertEquals(1,threads(2000,temp=3))
    }

    @Test fun separateChannelRequiresFileAndRestoresExplicitChoices() {
        val old="app.rawlux.r1_1.beta"
        assertEquals(LuxMigration.Source(old,false),LuxMigration.parallelSource(old+"2"))
        assertNull(LuxMigration.parallelSource("fake.beta2"))
        assertFalse(LuxMigration.older(old,old+"2"))
        val main=SettingsBackup.STORE_MAIN
        val previous = mapOf(main to mapOf(LuxDiskQueue.LIVE to false))
        val current = mapOf(main to mapOf(LuxDiskQueue.FAST_PACK to false))
        val oldPlan = LuxMigration.plan(previous,current)
        assertTrue(oldPlan.review.any { it.contains("Faster CRAW packing") })
        assertEquals(false,(current.getValue(main)+oldPlan.values.getValue(main))[LuxDiskQueue.FAST_PACK])
        assertEquals(false,oldPlan.values.getValue(main)[LuxDiskQueue.LIVE])
        val p=mapOf(main to mapOf(LuxDiskQueue.LIVE to true,LuxDiskQueue.FAST_PACK to false))
        val v=LuxMigration.plan(p,emptyMap())
        assertEquals(false,v.values.getValue(main)[LuxDiskQueue.FAST_PACK])
    }

    @Test fun differentShotsNeverReuseMetrics() {
        val one=LuxStages().apply { jpegThreads=3; selectMs=40; coreMs=9200 }
        val two=LuxStages()
        assertTrue(one.measurement().contains("selectMs=40"))
        assertTrue(one.measurement().contains("coreMs=9200"))
        assertTrue(two.measurement().contains("jpegThreads=0"))
        assertFalse(two.summary().contains("9200"))
    }
}
