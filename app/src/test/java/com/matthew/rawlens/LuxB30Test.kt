// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class LuxB30Test {
    private val base = SensorExposure(400,40_000_000L)
    private val moving = LuxAutoHighlight.Meter(2,"2",80L,400,40_000_000L,0f,.05f,.08f,subject=true)
    private fun schedule(n:Int=7,m:LuxAutoHighlight.Meter?=moving,on:Boolean=true,age:Long=42L,
                         steady:Boolean=true,lower:Long=1L,exp:SensorExposure=base):LuxAutoHighlight.Plan {
        val time=lower..100_000_000L
        val iso=50..16000
        val original=LuxAutoHighlight.plan(n,exp,m,time,iso,steady)
        return LuxSubject.plan(original,on,exp,m,age,steady,time,iso)
    }
    @Test fun reserveOnlyOneInsideTheChosenCount() {
        for(n in 2..59) {
            val p=schedule(n)
            assertEquals(n,p.stops.size)
            assertEquals(if(n<7)0 else 1,p.stops.count {it!=0f})
            if(n>=7) {
                assertEquals(-3f,p.stops[0],0f)
                assertTrue(p.message.startsWith("Motion deblur"))
                assertEquals(5_000_000L,X9uBurst.sensor(base,p.stops[0],1L..80_000_000L,50..16000).exposureNanos)
            }
        }
    }

    @Test fun budgetIsConservative() {
        for(p in listOf(schedule(on=false),schedule(age=401),schedule(age=-1),schedule(steady=false),
            schedule(m=null),schedule(m=moving.copy(noise=.116f)),schedule(m=moving.copy(noise=Float.NaN)),
            schedule(m=moving.copy(subject=false)),schedule(m=moving.copy(shadow=.5f)),schedule(lower=6_000_000L),
            schedule(exp=base.copy(exposureNanos=4_000_000L)),
            schedule(m=moving.copy(noise=LuxAutoHighlight.noise(16000,50,doubleArrayOf(.005710884,.000418829)))))){
            assertTrue(p.stops.all{it==0f})
        }
    }

    @Test fun neverStackASecondShortOntoHighlights() {
        for(n in 6..30) {
            val m=moving.copy(clip=.02f)
            val a=schedule(n,m,false)
            val b=schedule(n,m,true)
            assertEquals(a.reason,b.reason)
            assertEquals(1,b.stops.count { it<0 })
            assertArrayEquals(a.stops,b.stops,0f)
        }
    }

    @Test fun meterNeedsAClusterAndSteadyBackground() {
        val a=FloatArray(432){.1f}
        val b=a.copyOf()
        for(i in 0..1)b[27+i]=.2f
        assertFalse(LuxSubject.changed(a,b,1f,.07f))
        b[50]=.22f
        assertTrue(LuxSubject.changed(a,b,1f,.07f))
        assertFalse(LuxSubject.changed(a,b,1.31f,.07f))
        assertFalse(LuxSubject.changed(a,FloatArray(432){.3f},1f,.07f))
        assertFalse(LuxSubject.changed(a,FloatArray(432){.12f},1.2f,.07f))
        assertFalse(LuxSubject.changed(null,b,1f,.07f))
        assertFalse(LuxSubject.changed(a,b,1f,.41f))
    }

    @Test fun hintCannotFollowALensChange() {
        val a=FloatArray(432){.1f}
        val b=a.copyOf().apply{for(i in 55..59)this[i]=.2f}
        val prior=moving.copy(grid=a)
        val bins=Array(4){IntArray(256).apply { this[30]=512 }}
        fun hint(g:Int,id:String,t:Long)=requireNotNull(LuxAutoHighlight.meter(
            bins,g,id,t,400,40_000_000L,.09f,null,prior,b)).subject
        assertTrue(hint(2,"2",200))
        assertFalse(hint(3,"2",200))
        assertFalse(hint(2,"3",200))
        assertFalse(hint(2,"2",650))
    }

    @Test fun extendedGuideNeedsEnoughNormalFramesAndMeasuredTimes() {
        val ref=LuxMotion.Sample(500_000_000L,40_000_000L,400)
        val normals=List(6){ref.copy(stamp=ref.stamp+it*ref.duration)}
        val short=ref.copy(stamp=300_000_000L,duration=5_000_000L)
        assertNull(LuxMotion.guide(normals+short))
        assertNotNull(LuxMotion.guide(normals+short,true))
        assertNull(LuxMotion.guide(normals.take(5)+short,true))
        assertNull(LuxMotion.guide(normals+short.copy(iso=75),true))
        assertNull(LuxMotion.guide(normals+listOf(null,short),true))
    }

    @Test fun sceneStatisticsAreAppended() {
        assertEquals(21,LkrBridge.STAT_SCENE_CELLS)
        assertEquals(22,LkrBridge.STAT_SCENE_SEAMS)
        assertEquals(23,LkrBridge.STAT_SCENE_PIXELS)
        assertEquals(24,LkrBridge.STAT_SCENE_BIAS)
        assertEquals(25,LkrBridge.STATS_SIZE)
        assertTrue(LuxStages().measurement().contains("sceneCells=0 sceneSeams=0 scenePixels=0"))
    }

    @Test fun nativeBridgeChecksDetailSizeAndFlatScenes() {
        org.junit.Assume.assumeTrue(System.getProperty("rawLuxNativeScoringTest")=="1")
        val b=ByteBuffer.allocateDirect(256*256*2)
        val field=ByteBuffer.allocateDirect(8*8*12)
        val mask=ByteBuffer.allocateDirect(64)
        val why=intArrayOf(-1,-1)
        assertEquals(0,LuxMotionNative.track(b,b,b,256,256,512,0,0,0,256,256,-1f,1f,field,why))
        assertArrayEquals(intArrayOf(2,0),why)
        fun check(n:Int)=LuxMotionNative.support(b,b,256,256,512,0,0,0,256,256,
            -12f,.125f,64f,1023f,field,mask,ByteBuffer.allocateDirect(n))
        assertEquals(-1,check(128*128-1))
        assertEquals(0,check(128*128))
        val rgb=ByteBuffer.allocateDirect(256*256*12)
        assertEquals(-1,LuxMotionNative.restore(rgb,256,256,field,256,256,mask,ByteBuffer.allocateDirect(1)))
    }
}
