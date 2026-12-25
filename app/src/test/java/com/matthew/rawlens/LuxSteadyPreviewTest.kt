// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class LuxSteadyPreviewTest {
    private val w = 680
    private val h = 510

    // At 680 pixels the tracking grid samples every two pixels. Generate a
    // reproducible texture with positive half-float values in both green lanes.
    private fun image(xShift: Int, yShift: Int, flat: Boolean = false): ByteBuffer {
        val buf = ByteBuffer.allocate(w*h*8).order(ByteOrder.nativeOrder())
        val rng = java.util.Random(51L)
        for (y in 0 until h) for (x in 0 until w) {
            val v = (0x2200 + if (flat) 0 else rng.nextInt(0x1800)).toShort()
            val i = (((y + yShift + h) % h) * w + (x + xShift + w) % w) * 8
            buf.putShort(i+2,v)
            buf.putShort(i+4,v)
        }
        return buf
    }

    @Test fun focalLengthAndWidthDetermineTheScaleAcrossDevices() {
        for ((mm,width,zoom) in listOf(Triple(2.63f,6.8f,1.03f), Triple(7.73f,11.8f,1.03f),
            Triple(20.1f,10.3f,1.05f),Triple(34.8f,5.45f,1.05f),
            Triple(9f,5f,1.05f), Triple(9f,10f,1.03f))) {
            val eq = LuxSteadyPreview.equivalent(mm,width)
            assertEquals(zoom, LuxSteadyPreview.scale(eq),0f)
        }
        for (v in listOf(null,0f,-1f,Float.NaN,Float.POSITIVE_INFINITY)) {
            assertEquals(0f,LuxSteadyPreview.equivalent(v,7f),0f)
            assertEquals(0f,LuxSteadyPreview.equivalent(9f,v),0f)
        }
        assertEquals(1.05f,LuxSteadyPreview.scale(55f),0f)
        assertEquals(1.03f,LuxSteadyPreview.scale(54.99f),0f)
    }

    @Test fun gpuMotionUsesPaddedGreenSitesAtEveryBayerOrder() {
        val width=340
        val height=254
        val left=8
        val top=4
        val prefix=8
        val black=floatArrayOf(21f,33f,45f,64f)
        for (step in listOf(2,4)) for (cfa in 0..3) {
            val sites=RawPreviewGeometry.channels(cfa)
            val stride=2*(left+width*step+12)
            val length=prefix+(top+(height-1)*step+1)*stride+2*(left+(width-1)*step+2)
            val buf=ByteBuffer.allocate(length).order(ByteOrder.nativeOrder())
            buf.position(prefix)
            val tracker=LuxSteadyPreview()
            fun next(t:Long) = tracker.updatePlane(buf,stride,left,top,step,sites,black,
                4095f,width,height,t,1L,1f,72f)
            for (shift in 0..1) {
                val rng=java.util.Random(81)
                for (y in 0 until height) for(x in 0 until width) {
                    val pos=prefix+(top+(y+shift)%height*step)*stride+2*(left+(x+2*shift)%width*step)
                    val value=120+rng.nextInt(3700)
                    for (s in 1..2) {
                        val site=sites[s]
                        buf.putShort(pos+site/2*stride+2*(site%2),(black[site].toInt()+value).toShort())
                    }
                }
                val original=buf.array().copyOf()
                val out=next(50L+shift*50L)
                assertEquals(1.05f,out.scale,0f)
                if (shift==1) {
                    assertTrue(out.dx*width in 1f..2.2f)
                    assertTrue(out.dy*height in .4f..1.2f)
                }
                assertArrayEquals(original,buf.array())
                assertEquals(prefix,buf.position())
            }
            buf.limit(length-1)
            assertEquals(LuxWindow.FULL,next(150L))
            buf.limit(length)
            assertEquals(0f,next(200L).dx,0f)
        }
    }

    @Test fun unsafePlaneDataNeverBlocksAFullFrame() {
        val tracker=LuxSteadyPreview()
        val src=ByteBuffer.allocate(2048*1024)
        fun check(buf:ByteBuffer?=src, pitch:Int=1536, x:Int=0, step:Int=2, white:Float=1023f) =
            tracker.updatePlane(buf,pitch,x,0,step,intArrayOf(0,1,2,3),FloatArray(4),
                white,320,240,1L,1L,1f,23f)
        assertEquals(1.03f,check().scale,0f)
        for(bad in listOf(check(null),check(pitch=101),check(x=1),check(x=Int.MAX_VALUE-1),
            check(white=Float.NaN),check(white=0f),check(step=Int.MAX_VALUE)))
            assertEquals(LuxWindow.FULL,bad)
    }

    @Test fun correctsTranslationWithoutChangingSourceOrWaitingForAnotherFrame() {
        val tracker = LuxSteadyPreview()
        val first = image(0,0)
        val shifted = image(4,-2)
        val bytes = shifted.array().copyOf()
        val centre = tracker.update(first,w,h,100L,1L,1f)
        assertEquals(0f,centre.dx,0f)
        val adjusted = tracker.update(shifted,w,h,162L,1L,1f)
        assertTrue(adjusted.dx * w in 2f..4.5f)
        assertTrue(adjusted.dy * h in -2.5f..-1f)
        assertArrayEquals(bytes,shifted.array())
        assertEquals(0,shifted.position())
        assertEquals(centre,tracker.update(first,w,h,225L,2L,1f))
        assertEquals(centre,tracker.update(shifted,w,h,620L,2L,1f))
        assertEquals(centre,tracker.update(first,w,h,680L,2L,2f))
        tracker.reset()
        assertEquals(centre,tracker.update(shifted,w,h,742L,2L,2f))
    }

    @Test fun flatImageAndStationarySceneDoNotDrift() {
        for (flat in listOf(false,true)) {
            val tracker = LuxSteadyPreview()
            val input = image(0,0,flat)
            repeat(8) { i ->
                val crop = tracker.update(input,w,h,60L*i,1L,1f)
                assertEquals(0f,crop.dx,0.00001f)
                assertEquals(0f,crop.dy,0.00001f)
            }
        }
    }

    @Test fun tapAndDisplayUseTheSameCorrectionForEveryRotation() {
        for (q in listOf(0,90,180,270)) for (mirror in listOf(false,true)) {
            for (zoom in listOf(1f,1.5f,2f)) {
                val c = LuxWindow(.01f / zoom,-.008f / zoom,1.03f)
                val ui = c.view(q,mirror)
                for (u in listOf(0f,.3f,1f)) for (v in listOf(0f,.7f,1f)) {
                    val s = RawPreviewGeometry.sensorPoint(u,v,q,mirror)
                    val tx = LuxPreviewDetail.sample(s.first,zoom*c.scale) + c.dx
                    val ty = LuxPreviewDetail.sample(s.second,zoom*c.scale) + c.dy
                    val range = (.5f-.5f/zoom)..(.5f+.5f/zoom)
                    assertTrue(tx in range && ty in range)
                    val back = RawPreviewGeometry.viewPoint(tx,ty,q,mirror)
                    assertEquals(back.first,LuxPreviewDetail.sample(u,zoom*ui.scale)+ui.dx,1e-6f)
                    assertEquals(back.second,LuxPreviewDetail.sample(v,zoom*ui.scale)+ui.dy,1e-6f)
                }
            }
        }
    }
}
