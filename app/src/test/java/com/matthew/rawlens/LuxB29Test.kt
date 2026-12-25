// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class LuxB29Test {
    private val sharp=List(12){1.0}
    private val order=listOf(5)+(0..11).filter{ it!=5 }
    private val initial=BurstSharpness.Plan(order,emptyList())
    private val time=List(12){10_000_000L+it*50_000_000L}
    private val walk=List<Float?>(12){if(it==1) .002f else .004f}
    private val room=FloatArray(8){.32f}
    private val blurred=FloatArray(8){.19f}
    private fun choose(scores:FloatArray=room,rates:List<Float?> = walk,
                       edge:List<Double> = sharp, stamp:List<Long> = time,
                       times: LuxStages?=null, anchor:FloatArray=blurred) =
        LuxGyro.background(initial,edge,rates,stamp,times){ if(it==1) scores else anchor }
    @Test fun steadyBackgroundCanBreakTieWhileWalking() {
        val log=LuxStages()
        val p=choose(times=log)
        assertEquals(1,p.order.first())
        assertEquals(initial.order.sorted(),p.order.sorted())
        assertTrue(p.rejected.isEmpty())
        assertEquals(1,log.gyroCompared)
        assertTrue(log.gyroBackground)
        assertEquals(p,choose())
    }
    @Test fun changingOneObjectOrLosingSynchronizationDoesNotMoveReference() {
        assertEquals(initial,choose(blurred))
        assertEquals(initial,choose(FloatArray(8){if(it<2).48f else .19f}))
        assertEquals(initial,choose(FloatArray(8)))
        assertEquals(initial,choose(FloatArray(8){Float.NaN}))
        assertEquals(initial,choose(anchor=FloatArray(8)))
        assertEquals(initial,choose(rates=List(12){null}))
        assertEquals(initial,choose(rates=List(12){.005f}))
        assertEquals(initial,choose(rates=List(12){if(it==1).0001f else .0002f}))
        assertEquals(initial,choose(rates=walk.mapIndexed{i,v->if(i>=8)null else v}))
        assertEquals(initial,choose(stamp=time.map{it*2}))
        assertEquals(initial,choose(edge=sharp.mapIndexed{i,s->if(i==1).96 else s}))
    }
    @Test fun peripheralScoreIsBoundedAndChecksRowStride() {
        org.junit.Assume.assumeTrue(System.getProperty("rawLuxNativeScoringTest")=="1")
        val n=256
        val b=ByteBuffer.allocateDirect(n*n*2).order(ByteOrder.nativeOrder())
        val a=RawImageView(n,n,android.graphics.ImageFormat.RAW_SENSOR,1L,null,b,2*n,2,1)
        assertTrue(requireNotNull(X9uResidual.background(a,1)).all{it==0f})
        for(y in 0 until n) for(x in 0 until n)
            b.putShort((y*n+x)*2, (if(x%20<10) 839 else 19).toShort())
        assertTrue(requireNotNull(X9uResidual.background(a,1)).all{it>0f})
        assertNull(X9uResidual.background(a.copy(rowStride=n),1))
        assertNull(X9uResidual.background(a.copy(pixelStride=4),1))
        assertNull(X9uResidual.background(a,2))
        b.limit(b.capacity()-1)
        assertNull(X9uResidual.background(a,1))
    }
    @Test fun burstInfoRemainsVisibleAcrossModes() {
        val lkr=MfsrSettings(enabled=true,engine=MfsrEngine.LKR,lkrFullRes=true)
        val mode=CaptureExposureMode.PROGRAM
        for (n in 1..59) for(s in listOf(lkr,lkr.copy(enabled=false),lkr.copy(engine=MfsrEngine.MFSR)))
            for (off in listOf(false,true)) {
                val plan=LuxBurstInfo.label(n,s,mode,true,off,true)
                val details=LuxBurstInfo.details(n,s,mode,true,off,plan)
                assertTrue(details.isNotBlank())
                if (n in 29..30 && !off && s==lkr)assertTrue(details.contains("$n frames"))
                if (n>30 && !off && s==lkr)assertTrue(details.contains("30 frames"))
            }
    }
    @Test fun diagnosticsTellUncertainMotionFromDisabledDeblur() {
        org.junit.Assume.assumeTrue(System.getProperty("rawLuxNativeScoringTest")=="1")
        val flat=ByteBuffer.allocateDirect(256*256*2)
        val grid=ByteBuffer.allocateDirect(8*8*12)
        val reason=intArrayOf(-1)
        assertEquals(0,LuxMotionNative.track(flat,flat,flat,256,256,512,0,0,0,256,256,-1f,1f,grid,reason))
        assertEquals(2,reason[0])
        assertTrue(LuxStages().measurement().contains("motionReason=Off"))
    }
    @Test fun vibrationSearchRecognizesOldAndNewLabels() {
        for(term in listOf("shutter button","photo vibration"))
            assertTrue(LuxSettingsSearch.find(term,emptyList()).any{it.title=="Shutter button vibration"})
    }
}
