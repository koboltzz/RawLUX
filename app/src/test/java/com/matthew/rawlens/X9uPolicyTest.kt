// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentLinkedQueue
import org.junit.Assert.*
import org.junit.Test

class X9uPolicyTest {
    @Test fun isoAndFrameRamp() {
        for (i in listOf(null, 0, 100, 800)) assertEquals(0f, X9uPolicy.chroma(i,6,true),0f)
        assertEquals(0f, X9uPolicy.chroma(12700,6,false),0f)
        assertEquals(.26f, X9uPolicy.chroma(1600,6,true),.0001f)
        assertEquals(.52f, X9uPolicy.chroma(3200,6,true),.0001f)
        assertEquals(.78f, X9uPolicy.chroma(6400,6,true),.0001f)
        assertEquals(.78f, X9uPolicy.chroma(12700,6,true),.0001f)
        assertEquals(.39f, X9uPolicy.chroma(12700,24,true),.0001f)
    }
    @Test fun automaticWorkerPolicy() {
        val high = 4096 * X9uPolicy.MIB
        assertEquals(3,X9uPolicy.workers(false,0,8,high,2,6))
        assertEquals(2,X9uPolicy.workers(false,0,8,high,2,24))
        assertEquals(3,X9uPolicy.workers(false,0,6,high,2,6))
        assertEquals(2,X9uPolicy.workers(false,0,5,high,2,6))
        assertEquals(2,X9uPolicy.workers(false,2,8,high,2,6))
        assertEquals(2,X9uPolicy.workers(false,1,8,null,2,6))
        assertEquals(2,X9uPolicy.workers(false,1,8,high/2,2,6))
        assertEquals(1,X9uPolicy.workers(false,3,8,high,2,6))
        assertEquals(1,X9uPolicy.workers(true,0,8,high,2,6))
    }
    @Test fun admissionAndReaderBackpressure() {
        val input = MergeMemoryBudget.stagedBurstBytes(4096L*3072,6)
        val ram = 1100L * X9uPolicy.MIB
        val disk = 2500L * X9uPolicy.MIB
        val limit = X9uPolicy.limit(1,ram,disk,input)
        assertEquals(8,limit)
        assertEquals(1,X9uPolicy.limit(1,ram/2,disk,input))
        assertEquals(2,X9uPolicy.limit(2,ram,input,input))
        assertEquals(8,X9uPolicy.limit(30,ram,input,input))
        assertEquals(3,X9uPolicy.limit(3,null,disk,input))
        for (n in 0..7) assertTrue(CaptureQueueCapacity.acceptsMerge(n,0,6,10,4,limit))
        assertFalse(CaptureQueueCapacity.acceptsMerge(8,0,6,10,4,limit))
        assertFalse(CaptureQueueCapacity.acceptsMerge(3,1,6,10,4,limit))
    }
    @Test fun eightSixFrameJobsDrainInOrderAfterShutdown() {
        val dir=Files.createTempDirectory("x9u").toFile()
        val writer=PhotoDevelopmentExecutor(8)
        val release=CountDownLatch(1)
        val outputs=ConcurrentLinkedQueue<Int>()
        val errors=ConcurrentLinkedQueue<Throwable>()
        try {
            for (photo in 1..8) {
                val planes=(0..5).map { k ->
                    ByteBuffer.allocateDirect(4096).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putInt(0,photo*100+k)
                        put(4000,(k+photo).toByte())
                        limit(4001)
                        position(17)
                    }
                }
                val copies=X9uSpool.stage(dir,planes)
                assertTrue(dir.listFiles()!!.isEmpty())
                planes.forEach { assertEquals(17,it.position()); it.putInt(0,0) }
                writer.execute {
                    try {
                        check(release.await(15,TimeUnit.SECONDS))
                        copies.forEachIndexed { k,v ->
                            assertTrue(v.isDirect)
                            assertEquals(4001,v.remaining())
                            assertEquals(photo*100+k,v.getInt(0))
                            assertEquals((k+photo).toByte(),v.get(4000))
                            v.putInt(0,-1)
                        }
                        outputs.add(photo)
                    } catch (e:Throwable) { errors.add(e) }
                }
            }
            writer.shutdown()
            release.countDown()
            assertTrue(writer.awaitTermination(15,TimeUnit.SECONDS))
            assertTrue(errors.toString(),errors.isEmpty())
            assertEquals((1..8).toList(),outputs.toList())
        } finally {
            release.countDown()
            writer.shutdownNow()
            dir.deleteRecursively()
        }
    }
    @Test fun brokenInputRetainsOriginal() {
        val dir=Files.createTempDirectory("x9u").toFile()
        try {
            val src=ByteBuffer.allocate(16).apply { position(5) }
            val result=runCatching { X9uSpool.stage(dir,listOf(src,ByteBuffer.allocate(0))) }
            assertTrue(result.isFailure)
            assertEquals(5,src.position())
            assertTrue(dir.listFiles()!!.isEmpty())
        } finally { dir.deleteRecursively() }
    }
}
