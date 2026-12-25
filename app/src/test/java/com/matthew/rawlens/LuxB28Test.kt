// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class LuxB28Test {
    private val t=1_000_000_000L
    private fun sample(i:Int,speed:Float=.02f) = GyroSample(t+i*5_000_000L,speed,0f,0f)
    @Test fun integrationCountsReversalsButNotGapsOrStaleMotion() {
        val samples=(0..12).map { sample(it,if(it<6) .02f else -.02f) }
        assertEquals(.0012f,LuxGyro.travel(samples,t,60_000_000)!!,1e-7f)
        assertNull(LuxGyro.travel(samples.take(5),t,60_000_000))
        assertNull(LuxGyro.travel(samples.take(2)+samples.takeLast(3),t,60_000_000))
        assertNull(LuxGyro.travel(samples.reversed(),t,60_000_000))
        assertNull(LuxGyro.travel(listOf(sample(0,Float.NaN))+samples.drop(1),t,60_000_000))
        assertNull(LuxGyro.travel(samples,t,1_000_000))
    }
    private fun base(s:List<Double>)=BurstSharpness.plan(s,2,longLkr=true)
    @Test fun gyroOnlyAndMissingSamplesKeepTheOriginalPlan() {
        for(n in 2..59) {
            val sharp=List(n) {1.0}
            val p=base(sharp)
            val arc=List(n){ if(it==0) .04f else .0001f }
            assertEquals(p,LuxGyro.refine(p,sharp,arc,2))
            assertEquals(p,LuxGyro.refine(p,sharp,List(n){null},2))
            assertEquals(p,LuxGyro.refine(p,sharp,List(n){.012f},2))
        }
    }
    @Test fun corroboratedShakeDropsTheSoftFrameAndHonoursFloor() {
        for(n in 2..59) {
            val sharp=List(n) {if(it==0) .93 else 1.0}
            val before=base(sharp)
            val after=LuxGyro.refine(before,sharp,List(n){ if(it==0) .04f else .0001f },2)
            assertEquals(if(n<4) n else n-1,after.order.size)
            assertEquals((0 until n).toList(),(after.order+after.rejected).sorted())
            if(n>=4) assertEquals(listOf(0),after.rejected)
        }
    }
    @Test fun movesShakenAnchorOnlyToNearbyComparableImage() {
        val s=listOf(1.0,1.0,1.0,.994,.995,1.0)
        val p=base(s)
        val q=LuxGyro.refine(p,s,List(6){if(it==5) .006f else .0004f},2)
        assertEquals(5,p.order.first())
        assertEquals(2,q.order.first())
        assertEquals(6,q.order.size)
        assertTrue(q.rejected.isEmpty())
        val s2=listOf(1.0,1.0,1.0,.87,.91,1.0,.89)
        assertEquals(5,LuxGyro.refine(base(s2),s2,List(7){if(it==5||it==2) .006f else .0004f},2).order.first())
    }
    @Test fun allThreeSwitchesRequiredForNewColorCheck() {
        for (i in 0..7) assertEquals(i==7,LuxJpeg.allowColorCheck(i and 1>0,i and 2>0,i and 4>0))
        assertFalse(LuxJpeg().gyro)
        assertEquals(15,LucidDenoise.SHARP.home)
    }
    @Test fun gradeAndOutputAreIsolatedAndFinite() {
        val base=JpegOutputSettings(toneMapper=PhotoToneMapper.NTRL)
        val neutral=ToneLookSettings()
        val cases=listOf(neutral.copy(ntrlHighlights=1f),neutral.copy(ntrlShadows=.8f),
            neutral.copy(ntrlMidtones=.2f),neutral.copy(ntrlVibrance=.65f),
            neutral.copy(ntrlWhites=.8f),neutral.copy(ntrlBlacks=.6f))
        val agx=ToneLook.values(JpegOutputSettings())
        for ((i,setting) in cases.withIndex()) {
            val values=ToneLook.values(base.copy(toneLook=setting))
            assertTrue(values[i]>0)
            assertArrayEquals(agx,ToneLook.values(JpegOutputSettings(toneLook=setting)),0f)
            var biggest=0f
            for (j in 0..224) {
                val c=j*j*j/150000f
                val rgb=floatArrayOf(.9f*c,c,.75f*c)
                val out=LuxNtrl.map(rgb,false,values)
                val old=LuxNtrl.map(rgb,false)
                assertTrue(out.all {it in 0f..1.001f})
                for(k in 0..2) biggest=maxOf(biggest,abs(out[k]-old[k]))
            }
            assertTrue("control $i, max $biggest",biggest>1e-4f)
        }
        assertEquals(1f,neutral.copy(ntrlMidtones=3f).bounded().ntrlMidtones,0f)
        assertEquals(0f,neutral.copy(ntrlBlacks=Float.NaN).bounded().ntrlBlacks,0f)
    }
}
