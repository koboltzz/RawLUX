// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.graphics.ImageFormat
import java.io.*
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import org.junit.Test
import org.junit.Assert.*

class LuxDiskQueueTest {
    @Test fun b28QueueFreezesGyroAndGradeInMixedShots() {
        val base=recipe(3)
        val tone=ToneLookSettings(ntrlExposureEv=.3f,ntrlContrast=1.3f,ntrlSaturation=.92f,
            ntrlHighlights=.17f,ntrlShadows=.8f,ntrlMidtones=.2f,ntrlVibrance=.65f,ntrlWhites=-.12f,ntrlBlacks=.15f)
        for (deblur in listOf(false,true)) {
            val shot=base.copy(look=base.look.copy(toneMapper=PhotoToneMapper.NTRL,toneLook=tone),
                options=base.options.copy(luxJpeg=LuxJpeg(gyro=true,motion=deblur,adaptiveRaw=true)))
            val planes=List(3) { LuxPlaneInfo(offlineMetadata(it,null),1000L+it,.1f,false,
                ImageFormat.RAW_SENSOR,32,2,512,0L,if(it==1)null else .004f) }
            val stream=ByteArrayOutputStream()
            for(r in listOf(base,shot,base)) LuxJobCodec.write(DataOutputStream(stream),
                LuxArchive(r,false,if(r===shot)planes else emptyList()))
            val input=DataInputStream(ByteArrayInputStream(stream.toByteArray()))
            assertFalse(LuxJobCodec.read(input).recipe.options.luxJpeg.gyro)
            val read=LuxJobCodec.read(input)
            assertEquals(shot.options.luxJpeg,read.recipe.options.luxJpeg)
            assertEquals(tone,read.recipe.look.toneLook)
            assertEquals(planes.map{it.gyroTravel},read.frames.map{it.gyroTravel})
            assertFalse(LuxJobCodec.read(input).recipe.options.luxJpeg.gyro)
            assertEquals(0,input.available())
        }
    }
    @Test fun b25QueueFreezesMotionAndIndependentChoices() {
        for (on in listOf(false,true)) for (adaptive in listOf(false,true)) {
            val r = recipe(6)
            val chosen = LuxJpeg(90,11,30,true,true,on,!on,adaptive,adaptive,true)
            val data = ByteArrayOutputStream().also {
                LuxJobCodec.write(DataOutputStream(it),LuxArchive(
                    r.copy(options=r.options.copy(luxJpeg=chosen)),false,emptyList()))
            }.toByteArray()
            assertEquals(7,data[3].toInt())
            assertEquals(chosen,LuxJobCodec.read(DataInputStream(ByteArrayInputStream(data))).recipe.options.luxJpeg)
            assertThrows(EOFException::class.java) {
                LuxJobCodec.read(DataInputStream(ByteArrayInputStream(data.copyOf(data.size-1))))
            }
        }
    }

    // Opt in using validation/R1.1-B25/storage.gradle. No timing assertion.
    @Test fun b25Storage() = folder { dir ->
        if (System.getProperty("rawLuxStorage") != "1") return@folder
        w = 1536
        h = 1152
        val rand = java.util.Random(3791L)
        rawCodes = List(30) {
            java.nio.ShortBuffer.wrap(ShortArray(w*h) { i ->
                (115 + (i%w)/6 + (i/w)/5 + rand.nextInt(16) - rand.nextInt(16)).toShort()
            })
        }
        for (pair in -1..4) for (live in if (pair%2==0) listOf(false,true) else listOf(true,false)) {
            val job = commit(dir,30,live,fast=false,diagnostics=true)
            try {
                val began=System.nanoTime()
                LuxDiskQueue.load(job,nativeBuffers=false).use { stored ->
                    val loaded=System.nanoTime()
                    assertEquals(live,stored.archive.live)
                    val stats=LuxStages()
                    fun meta(f:MergeFrame) = (f as LuxStoredFrame).info.meta
                    val order=checkNotNull(MfsrMerge.prepare(stored.frames,true,true,stats,metadataOf=::meta))
                    assertEquals(0,stats.kotlinScores)
                    val scored=System.nanoTime()
                    val frames=stored.frames.map { f ->
                        val view=f.view()
                        val b=checkNotNull(view.buffer)
                        if(live)b else ByteBuffer.allocateDirect(w*h*2).also {
                            RawPackedUnpacker.unpackNativeCodes(b,w,h,stride,checkNotNull(PackedRawFormat.ofInt(view.format)),it)
                        }
                    }
                    val end=System.nanoTime()
                    assertEquals(30,order.size)
                    frames.forEachIndexed { index, b ->
                        val native = b.duplicate().order(java.nio.ByteOrder.nativeOrder())
                        for(i in 0 until w*h step 997)
                            assertEquals(sample(index,i%w,i/w),native.getShort(2*i).toInt())
                    }
                    println("STORAGE,"+listOf(pair,live,job.storeMs,(loaded-began)/1e6,
                        (scored-loaded)/1e6,(end-scored)/1e6,dir.walk().filter { it.isFile }.sumOf { it.length() }).joinToString(","))
                }
            } finally { job.finish() }
            System.gc()
        }
    }

    @Test fun b19ControlsAreIndependentOfTheShadowSwitch() {
        for (on in listOf(false,true)) for (iso in listOf(100,16000)) {
            val r=LuxColorReference(LuxJpeg(chroma=0,sharp=if(on)20 else 0,adaptiveRaw=true))
            r.prepare(4096,3072,6){40_000_000L to iso}
            val b=requireNotNull(r.request())
            assertEquals(LuxColorReference.REQUEST19,b.getInt(0))
            assertEquals(9044096,b.capacity())
            assertEquals(0,b.getInt(48))
            assertEquals(if(on)1 else 0,b.getInt(52))
            assertNull(r.forShadows(8192,6144))
        }
    }
    @Test fun b19UsesAllMatchingFramesAndSkipsBrackets() {
        val r=LuxColorReference(LuxJpeg(sharp=40,directionalChroma=true,colorCheck=true,adaptiveRaw=true))
        r.prepare(4080,3064,34){(if(it==1)5_000_000L else 40_000_000L) to 6400}
        val b=requireNotNull(r.request())
        assertEquals(-3,b.getInt(16))
        assertEquals(3,b.getInt(20))
        assertEquals(1,b.getInt(48))
        assertEquals(3,b.getInt(52))
        r.prepare(4096,3072,2){40_000_000L to 6400}
        assertNull(r.request())
        assertEquals(0,LuxColorReference.size(8192,6144,true,true))
    }
    @Test fun b19QueueSwitchKeepsEarlierModesAndExactSettings() {
        for(on in listOf(true,false))for(color in listOf(true,false))for(sharp in listOf(0,20,100)) {
            val start=recipe(6)
            val chosen=LuxJpeg(directionalChroma=true,colorCheck=color,sharp=sharp,adaptiveRaw=on)
            val r=start.copy(options=start.options.copy(luxJpeg=chosen))
            val data=ByteArrayOutputStream().also {
                LuxJobCodec.write(DataOutputStream(it),LuxArchive(r,false,emptyList()))
            }.toByteArray()
            assertEquals(if(on)6 else if(color)4 else 3,data[3].toInt())
            assertEquals(chosen,LuxJobCodec.read(DataInputStream(ByteArrayInputStream(data))).recipe.options.luxJpeg)
            if (on) assertThrows(EOFException::class.java){
                LuxJobCodec.read(DataInputStream(ByteArrayInputStream(data.copyOf(data.size-1))))
            }
        }
    }

    @Test fun b18MixedExposuresAndLowIso() {
        val r=LuxColorReference(LuxJpeg(adaptiveRaw=true,burstGuided=false))
        val data=listOf(40_000_000L to 353,5_000_000L to 353,40_000_000L to 353,
            40_000_000L to 353,80_000_000L to 353,40_000_000L to 353)
        r.prepare(4096,3072,data.size){data[it]}
        val b=requireNotNull(r.request())
        assertEquals(LuxColorReference.REQUEST18,b.getInt(0))
        assertEquals(3,b.getInt(8))
        assertEquals(5,b.getInt(12))
        assertEquals(45,b.getInt(16))
        assertEquals(0,b.getInt(48))
        assertEquals(7471232,b.capacity())
        b.putInt(0,LuxColorReference.READY).putInt(32,8192).putInt(36,6144)
        assertNull(r.forShadows(8192,6144))
        r.prepare(4096,3072,3) { data[it] }
        assertNull(r.request())
    }
    @Test fun b18LongBurstMaskAndLegacyFallback() {
        val r=LuxColorReference(LuxJpeg(directionalChroma=true,colorCheck=true,adaptiveRaw=true,burstGuided=false))
        r.prepare(4080,3060,34) { 60_000_000L to 16000 }
        val b=requireNotNull(r.request())
        assertEquals(-1,b.getInt(16))
        assertEquals(3,b.getInt(20))
        assertEquals(1,b.getInt(48))
        r.prepare(8192,6144,6) { 60_000_000L to 16000 }
        assertEquals(LuxColorReference.REQUEST,requireNotNull(r.request()).getInt(0))
        r.prepare(4096,3072,6) { null to null }
        assertNull(r.request())
    }
    @Test fun b18QueueFreezesBothSwitchesEvenWithJpegFiltersOff() {
        for(d in listOf(false,true))for(c in listOf(false,true)){
            val start=recipe(6)
            val chosen=LuxJpeg(directionalChroma=d,colorCheck=c,adaptiveRaw=true,burstGuided=false)
            val r=start.copy(options=start.options.copy(luxJpeg=chosen))
            val data=ByteArrayOutputStream().also {
                LuxJobCodec.write(DataOutputStream(it),LuxArchive(r,false,emptyList()))
            }.toByteArray()
            assertEquals(5,data[3].toInt())
            assertEquals(chosen,LuxJobCodec.read(DataInputStream(ByteArrayInputStream(data))).recipe.options.luxJpeg)
            assertThrows(EOFException::class.java){
                LuxJobCodec.read(DataInputStream(ByteArrayInputStream(data.copyOf(data.size-1))))
            }
        }
    }

    @Test fun b17ReferenceSelectionSkipsEvAndMissingData() {
        val frame=60_000_000L to 16000
        assertNull(LuxColorReference.indices(2) { frame })
        assertNull(LuxColorReference.indices(8) { 50_000_000L to 3199 })
        assertNull(LuxColorReference.indices(6) { if (it==0) frame else null to null })
        val series=listOf(frame,1_875_000L to 16000,59_999_981L to 16000,
            120_000_000L to 8000,60_000_000L to 8000,frame,null to null,frame)
        assertArrayEquals(intArrayOf(0,5,7),LuxColorReference.indices(series.size) { series[it] })
        assertArrayEquals(intArrayOf(0,1,2),LuxColorReference.indices(3) { 50_000_000L to 3200 })
        assertNull(LuxColorReference.indices(4) { if (it<2) frame else 66_000_000L to 17600 })
    }
    @Test fun b17EachJpegOwnsOnlyItsGuide() {
        val j=LuxJpeg(directionalChroma=true,colorCheck=true)
        val a=LuxColorReference(j)
        val b=LuxColorReference(j)
        for(g in listOf(a,b))g.prepare(4096,3072,6) { 60_000_000L to 16000 }
        val raw=requireNotNull(a.request())
        assertNotSame(raw,b.request())
        assertEquals(3539008,raw.capacity())
        assertEquals(LuxColorReference.REQUEST,raw.getInt(0))
        assertEquals(3,raw.getInt(8))
        assertEquals(5,raw.getInt(12))
        assertNull(a.ready(8192,6144))
        raw.putInt(0,LuxColorReference.READY).putInt(32,8192).putInt(36,6144)
        assertNull(a.ready(6144,8192))
        assertSame(raw,a.ready(8192,6144))
        a.counters()[0]=19
        a.finish()
        assertTrue(a.measurement().contains("ref0ev=3 refCells=19"))
        assertNull(a.request())
        assertNotNull(b.request())
        assertEquals(0,LuxColorReference.size(32768,32768))
        assertEquals(0,LuxColorReference.size(-1,3072))
    }
    @Test fun b17NoGuideForOffOrLowIso() {
        for(j in listOf(LuxJpeg(),LuxJpeg(directionalChroma=true),LuxJpeg(colorCheck=true))) {
            val r=LuxColorReference(j)
            r.prepare(4096,3072,6) { 30_000_000L to 6400 }
            assertNull(r.request())
        }
        val r=LuxColorReference(LuxJpeg(directionalChroma=true,colorCheck=true))
        r.prepare(4096,3072,6) { 30_000_000L to 1600 }
        assertNull(r.request())
    }
    @Test fun b17QueueKeepsOldAndNewChoicesSeparate() {
        for(on in listOf(true,false)) {
            val job=recipe(6)
            val chosen=LuxJpeg(directionalChroma=true,sharp=20,colorCheck=on)
            val r=job.copy(options=job.options.copy(luxJpeg=chosen))
            val data=ByteArrayOutputStream().also {
                LuxJobCodec.write(DataOutputStream(it), LuxArchive(r,false,emptyList()))
            }.toByteArray()
            assertEquals(if(on)4 else 3,data[3].toInt())
            val read=LuxJobCodec.read(DataInputStream(ByteArrayInputStream(data))).recipe
            assertEquals(chosen,read.options.luxJpeg)
        }
    }

    @Test fun b8ArchivesStillDecodeAndB9IncludesDecision() {
        val old = recipe(6)
        fun encode(r: LuxRecipe) = ByteArrayOutputStream().also {
            LuxJobCodec.write(DataOutputStream(it), LuxArchive(r,false,emptyList()))
        }.toByteArray()
        fun read(bytes: ByteArray) = LuxJobCodec.read(DataInputStream(ByteArrayInputStream(bytes))).recipe
        val oldBytes = encode(old).dropLast(1).toByteArray().apply { this[3]=1 }
        val decoded = read(oldBytes)
        assertNull(decoded.options.meterNote)
        assertEquals(old.settings, decoded.settings)
        val note = "reason=Bracket clipPpm=4400 ageMs=75 ev=-5.0"
        assertEquals(note,read(encode(old.copy(options=old.options.copy(meterNote=note)))).options.meterNote)
    }
    @Test fun b13JpegFlagsAreFrozenAtCaptureAndIndependent() {
        val old = recipe(6)
        for (f in 0..3) {
            val j = LuxJpeg(chroma=0,sharp=65,contours=f and 1 != 0,directionalChroma=f and 2 != 0)
            val shot = old.copy(options=old.options.copy(luxJpeg=j,meterNote="Held"))
            val bytes = ByteArrayOutputStream().also {
                LuxJobCodec.write(DataOutputStream(it),LuxArchive(shot,false,emptyList()))
            }.toByteArray()
            assertEquals(if (f==0) 2 else 3,bytes[3].toInt())
            val read = LuxJobCodec.read(DataInputStream(ByteArrayInputStream(bytes))).recipe.options
            assertEquals(j,read.luxJpeg)
            assertEquals(f,read.luxJpeg.experimentFlags())
            assertEquals(f and 2,j.copy(sharp=0).experimentFlags())
            assertEquals("Held",read.meterNote)
            if (f!=0) {
                val truncated=DataInputStream(ByteArrayInputStream(bytes,0,bytes.size-1))
                assertThrows(EOFException::class.java) { LuxJobCodec.read(truncated) }
            }
        }
        assertEquals(0,LuxJpeg().experimentFlags())
        assertEquals(1,LuxJpeg(sharp=100).experimentFlags())
    }

    @Test fun b16SliderUsesContoursAndOldSwitchIsIgnored() {
        for (old in listOf(false, true)) {
            val prefs = mapOf(SettingsBackup.STORE_MAIN to mapOf("lux_jpeg_contours" to old,
                LuxJpeg.SHARP to 20, LuxJpeg.DIRECTIONAL to true, LuxShakeNotice.KEY to true))
            val restored = LuxMigration.plan(prefs,emptyMap()).values.getValue(SettingsBackup.STORE_MAIN)
            assertFalse("lux_jpeg_contours" in restored)
            assertEquals(20,restored[LuxJpeg.SHARP])
            assertEquals(true,restored[LuxJpeg.DIRECTIONAL])
        }
        for (n in 0..100) {
            val flag = if(n>0) 1 else 0
            val j = LuxJpeg(sharp=n)
            assertEquals(flag,j.finishingFlags(16000))
            for (iso in listOf(null, 100, 3199, 3200, 6400, 16000)) {
                val bits = if ((iso ?: 0)>=3200) 6 else 2
                assertEquals(flag or bits,j.copy(directionalChroma=true).finishingFlags(iso))
            }
        }
        assertEquals(listOf("Edge sharpening"),LuxSettingsSearch.find("contour",emptyList()).map { it.title })
        assertEquals(10,LuxSettingsSearch.find("Contour sharpening",emptyList()).single().page)
    }
    private fun offlineMetadata(index: Int, gains: FloatArray?): RawFrameMetadata {
        // 16x16 still (black 64, white 1023); a 1x1 map covers the frame
        // with one gain per channel.
        return RawFrameMetadata(
            cameraId = "0", timestampNanos = 1000L + index, frameNumber = index.toLong(),
            imageWidth = 16, imageHeight = 16,
            imageCrop = IntRectSnapshot(0, 0, 16, 16), rawPlaneCount = 1, rawPlaneRowStride = 32,
            rawPlanePixelStride = 2, exifOrientation = 1, sensorOrientationDegrees = 0,
            sensitivityIso = 100, exposureTimeNanos = 10_000_000, frameDurationNanos = null,
            rollingShutterSkewNanos = 0, cfaPattern = BayerPattern.RGGB,
            rawDevelopmentUnsupportedReason = null,
            blackLevels = ImmutableFloatValues(floatArrayOf(64f, 64f, 64f, 64f)),
            blackLevelSource = BlackLevelSource.STATIC, whiteLevel = 1023f,
            whiteLevelSource = WhiteLevelSource.STATIC, pixelArraySize = 16 to 16,
            activeArray = IntRectSnapshot(0, 0, 16, 16), preCorrectionActiveArray = null,
            rawCropRegion = null, bufferGeometry = RawBufferGeometry.Supported(0, 0, RawCrop(0, 0, 16, 16), "test"),
            lensShadingAlreadyApplied = false,
            lensShadingMap = gains?.let { LensShadingSnapshot(1, 1, ImmutableFloatValues(it)) },
            hotPixels = emptyList(), wbGains = null,
            neutralColorPoint = ImmutableDoubleValues(doubleArrayOf(1.0, 1.0, 1.0)),
            colorCorrectionTransform = null,
            colorMatrix1 = null, colorMatrix2 = null, cameraCalibration1 = null, cameraCalibration2 = null,
            forwardMatrix1 = null, forwardMatrix2 = null,
            referenceIlluminant1 = null, referenceIlluminant2 = null, noiseProfile = null,
            sensorPixelMode = null, rawBinningFactorUsed = false, activePhysicalCameraId = null,
            aperture = null, focalLengthMm = null, flashFired = false
        )
    }

    @Test fun pendingJobsKeepTheirOwnFormatAndToneSettings() {
        val stream = ByteArrayOutputStream()
        val out = DataOutputStream(stream)
        val shots = (CaptureFormat.entries + CaptureFormat.JPEG).mapIndexed { i, format ->
            val base=recipe(6)
            val look = if (i%2 == 0) base.look else base.look.copy(toneMapper=PhotoToneMapper.NTRL,
                toneLook=ToneLookSettings(ntrlExposureEv=i*.5f, ntrlSaturation=.5f, ntrlContrast=1.12f))
            base.copy(format=format,look=look)
        }
        for (shot in shots) LuxJobCodec.write(out,LuxArchive(shot,false,emptyList()))
        val input = DataInputStream(ByteArrayInputStream(stream.toByteArray()))
        for (shot in shots) {
            val saved = LuxJobCodec.read(input).recipe
            assertEquals(shot.format,saved.format)
            assertEquals(shot.look,saved.look)
        }
        assertEquals(0,input.available())
    }

    private var w = 128
    private var h = 96
    private val stride get() = if (w == 4080) 5120 else w*5/4+8
    private var rawCodes: List<java.nio.ShortBuffer>? = null
    private fun sample(i:Int,x:Int,y:Int) = rawCodes?.get(i)?.get(y*w+x)?.toInt()
        ?: ((72+i*3+x/8+y/6+(x+y+i)%4) and 1023)
    private fun recipe(n:Int) = LuxRecipe(MfsrSettings(enabled=true,engine=MfsrEngine.LKR,
        lkrFullRes=n<=30,lkrHdr=LkrHdrMode.HIGHLIGHTS),
        CaptureFormat.JPEG_DNG,JpegOutputSettings(toneMapper=PhotoToneMapper.AGX,adaptiveHighlights=true,
            agxSaturation=1.16f), DenoiseSettings(), 1800000000000L+n, GpsLocation(51.0,7.0,timeMillis=1800000000000L),
        ZslMergeSaveSettings(DngWriterBackend.TINY_DNG,DngMetadataOverrides(whiteLevel=1023.0),
            DngCompression.UNCOMPRESSED,DevelopedFormat.JPEG,JxlOutputSettings(),
            CaptureExposureMode.PROGRAM,0.2f to 0.6f,"2",LuxJpeg(80,5,21),n,LkrHdrMode.AUTO),
        if(n>2) 1 else 0,floatArrayOf(1f,Float.NaN,.2f),true,true,"main",2,true,false)

    private fun commit(dir:File,n:Int,compress:Boolean,duplicate:Boolean=false,ticket:Long?=null,
                       fast:Boolean=true, diagnostics:Boolean=false):LuxFileJob {
        val infos = mutableListOf<LuxPlaneInfo>()
        val frames = (0 until n).map { i ->
            val bytes = ByteBuffer.allocateDirect(stride*h)
            for (y in 0 until h) {
                bytes.position(y*stride)
                for(x in 0 until w step 4) {
                    var pack = 0
                    repeat(4) { j ->
                        val v = sample(i,x+j,y)
                        bytes.put((v shr 2).toByte())
                        pack = pack or ((v and 3) shl (2*j))
                    }
                    bytes.put(pack.toByte())
                }
            }
            bytes.rewind()
            val ts = 4000000000000L + (if(duplicate) 0 else n-i)*1000000
            val meta=offlineMetadata(i,floatArrayOf(1f,1.1f,1.2f,1.3f)).copy(
                timestampNanos=ts,imageWidth=w,imageHeight=h,rawPlaneRowStride=stride,
                pixelArraySize=w to h,activeArray=IntRectSnapshot(0,0,w,h),imageCrop=IntRectSnapshot(0,0,w,h),
                bufferGeometry=RawBufferGeometry.Supported(0,0,RawCrop(0,0,w,h),"test"),
                cfaPattern=if(w==4080) BayerPattern.BGGR else BayerPattern.RGGB,
                rawImageFormat=ImageFormat.RAW10,rawPlanePixelStride=0,
                exposureTimeNanos=if(i==n-1 && n>2) 625000 else 10000000)
            infos+=LuxPlaneInfo(meta,ts,.05f,false,ImageFormat.RAW10,stride,0,0,0)
            RawImageView(w,h,ImageFormat.RAW10,ts,null,bytes,stride,0,1)
        }
        return LuxDiskQueue.commit(dir,recipe(n),frames,infos,800000,compress,ticket,fast,diagnostics)
    }

    private fun validate(job:LuxFileJob,live:Boolean) {
        LuxDiskQueue.load(job,nativeBuffers=false).use { loaded ->
            assertEquals(live,loaded.archive.live)
            val r = loaded.archive.recipe
            assertEquals(recipe(job.count).look,r.look)
            assertEquals(recipe(job.count).options,r.options)
            assertEquals(recipe(job.count).gps,r.gps)
            assertArrayEquals(recipe(job.count).tuning!!,r.tuning!!,0f)
            assertTrue(r.localNoise && r.shortDenoise)
            assertEquals(job.count,loaded.frames.size)
            loaded.frames.forEachIndexed { i,f ->
                val read=f.view().sampleReader()
                for(y in 0 until h) for(x in 0 until w)
                    if(sample(i,x,y)!=read(x,y)) fail("changed sensor value at $i / $x / $y")
                assertEquals(i.toLong(),f.info.meta.frameNumber)
                assertEquals(1.3f,f.info.meta.lensShadingMap!!.gains[3],0.0f)
            }
            val evs = LkrMerge.hdrExposures(loaded.frames.map { it.info.meta })
            if(job.count>2) assertEquals(.0625f,evs!!.last()/evs.first(),.00001f)
        }
    }
    private inline fun folder(test:(File)->Unit) {
        val dir=Files.createTempDirectory("rawlux_test").toFile()
        try { test(dir) } finally { dir.deleteRecursively() }
    }

    @Test fun stopSkipsStagingAndDecodeForBothQueueFormats() = folder { dir ->
        for (live in listOf(false,true)) {
            val job = commit(dir,6,live)
            val another = commit(dir,6,live)
            val id = RawLuxProgress.queue.admit(6)
            RawLuxProgress.begin(id,false)
            try {
                assertEquals(1,RawLuxProgress.requestDiscard(id))
                assertThrows(LuxDiscarded::class.java) { commit(dir,6,live,ticket=id) }
                assertThrows(LuxDiscarded::class.java) { LuxDiskQueue.load(job,nativeBuffers=false).close() }
                assertThrows(LuxDiscarded::class.java) { RawLuxProgress.stage(95) }
                job.finish()
                assertFalse(job.dir.exists())
            } finally { RawLuxProgress.finish(id) }
            assertEquals(1,dir.listFiles()!!.size)
            validate(another,another.craw.exists())
            another.finish()
        }
    }

    @Test fun queuedJobsReopenAndFinishOnce() = folder { dir ->
        val lengths=listOf(2,3,4,6,9,10,17,18,24,30,34,48,59)
        val native=System.getProperty("rawLuxCodecTest")=="1"
        if(native) assertTrue(CrawReader.available && CrawWriter.available)
        for(n in lengths) for(live in listOf(false,true)) commit(dir,n,live)
        val recovered=LuxDiskQueue.recover(dir)
        assertEquals(26,recovered.size)
        assertTrue(LuxDiskQueue.recover(dir).isEmpty())
        assertEquals(if(native) 13 else 0,recovered.count { it.craw.exists() })
        recovered.forEach {
            validate(it,it.craw.exists())
            it.finish()
        }
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun b23QueueTimersAndSelectionDoNotChangeTheBurst() = folder { dir ->
        val host = System.getProperty("rawLuxNativeScoringTest") == "1"
        var initial: List<Long>? = null
        val sizes = if (host) listOf(0,1,2) else listOf(0)
        for (codec in sizes) for (measuring in listOf(false,true)) {
            val job = commit(dir,30,codec!=0,fast=codec!=2,diagnostics=measuring)
            try {
                assertEquals(measuring,job.storeMs >= 0L)
                assertEquals(if (measuring) 30L*h*stride else -1L,job.originalBytes)
                if (codec!=0) assertEquals(LuxDiskQueue.codec(codec==1),job.liveCodec)
                LuxDiskQueue.load(job,nativeBuffers=false).use { stored ->
                    assertEquals(codec!=0,stored.archive.live)
                    val frames = stored.frames
                    assertEquals(30,frames.size)
                    frames.forEach { f ->
                        assertEquals(ImageFormat.RAW10,f.info.meta.rawImageFormat)
                        assertEquals(codec!=0,f.view().canScoreRaw16(w,h,f.info.meta.rawImageFormat,true))
                    }
                    val stats=if (measuring) LuxStages() else null
                    fun meta(f:MergeFrame) = (f as LuxStoredFrame).info.meta
                    val order=checkNotNull(MfsrMerge.prepare(frames,true,true,stats,metadataOf=::meta))
                    val ids=order.map { it.metadata.frameNumber }
                    if (initial==null) initial=ids else assertEquals(initial,ids)
                    if (host && stats!=null) {
                        assertEquals(0,stats.kotlinScores)
                        assertEquals(if(codec==0) 30 else 0,stats.packedScores)
                        assertEquals(if(codec==0) 0 else 30,stats.raw16Scores)
                        println("Codec $codec " + stats.measurement())
                    }
                }
            } finally { job.finish() }
        }
    }

    @Test fun b23FullSensorDecodedScoringComparison() = folder { dir ->
        if (System.getProperty("rawLuxNativeScoringTest") != "1") return@folder
        w=4080
        h=3064
        val job=commit(dir,30,true)
        try {
            LuxDiskQueue.load(job,nativeBuffers=false).use { stored ->
                assertTrue(stored.archive.live)
                // Force the old fallback without changing pixels, capture metadata or rejection mode.
                val old=stored.frames.map { it.copy(staged=it.staged.copy(fileBacked=true)) }
                var expected: List<Long?>?=null
                fun measure(path:Int, warm:Boolean=false) {
                    val frames=if(path==0) old else stored.frames
                    val times=if(path==2) null else LuxStages()
                    val start=System.nanoTime()
                    val plan=checkNotNull(MfsrMerge.prepare(frames,true,true,times) { (it as LuxStoredFrame).info.meta })
                    val us=(System.nanoTime()-start)/1000L
                    val ids=plan.map { it.metadata.frameNumber }
                    if(expected==null) expected=ids else assertEquals(expected,ids)
                    if(path==0) assertEquals(30,times!!.kotlinScores)
                    if(path==1) assertEquals(30,times!!.raw16Scores)
                    if(!warm) println("Decoded selection path=$path us=$us")
                }
                (0..2).forEach { measure(it,true) }
                for(i in 0..5) {
                    val order=if(i%2==0) listOf(0,1,2) else listOf(2,1,0)
                    for(j in order) measure((j+i/2)%3)
                }
            }
        } finally { job.finish() }
    }

    // With no external fixtures, exercise the full image dimensions using a generated ramp.
    @Test fun fullSensorWithRowPaddingPreservesEveryCode() = folder { dir ->
        if (System.getProperty("rawLuxCodecTest") != "1") return@folder
        w=4080
        h=3064
        System.getProperty("rawLuxSensorTest")?.let { path ->
            rawCodes = List(6) { i ->
                RandomAccessFile(File(path,"$i.bin"),"r").use { file ->
                    assertEquals(2L*w*h,file.length())
                    file.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY,0,file.length())
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                }
            }
        }
        var reference:List<Long>?=null
        for (live in listOf(false,true)) {
            val job=commit(dir,6,live)
            val bytes=if(live) job.craw.length() else job.raw.length()
            println("Full sensor, live=$live, files=${rawCodes != null}, payload=$bytes, samples=${6L*w*h}")
            validate(job,live)
            LuxDiskQueue.load(job,nativeBuffers=false).use { stored ->
                val base = stored.frames.dropLast(1)
                val tail = stored.frames.takeLast(1)
                fun meta(f:MergeFrame) = (f as LuxStoredFrame).info.meta
                val scores = LuxStages()
                val order = MfsrMerge.prepare(base, true, true, times = scores, metadataOf = ::meta)!!
                if (System.getProperty("rawLuxNativeScoringTest")=="1") {
                    assertEquals(0,scores.kotlinScores)
                    assertEquals(base.size,if (live) scores.raw16Scores else scores.packedScores)
                }
                val merged = LucidSelection.prune(order + MfsrMerge.describe(tail,::meta))
                val selected = merged.map { it.metadata.frameNumber }
                assertTrue(selected.size >= 2 && selected.first() != 5L)
                println("Selection $selected")
                if (reference == null) reference = selected else assertEquals(reference,selected)
            }
            job.finish()
        }
    }

    @Test fun truncatedCompressedPayloadIsRetained() = folder { dir ->
        if (System.getProperty("rawLuxCodecTest") != "1") return@folder
        val job=commit(dir,6,true)
        assertTrue(job.craw.exists())
        RandomAccessFile(job.craw,"rw").use { it.setLength(it.length()/2) }
        assertTrue(runCatching { LuxDiskQueue.load(job,nativeBuffers=false) }.isFailure)
        assertTrue(job.index.exists() && job.craw.exists())
    }

    @Test fun writablePixelsArePrivateAndNeverCorruptRetries() = folder { dir ->
        val job=commit(dir,6,false)
        LuxDiskQueue.load(job,nativeBuffers=false).use { it.frames.first().view().buffer!!.put(0,0) }
        validate(job,false)
        RandomAccessFile(job.raw,"rw").use { it.write(0) }
        assertTrue(runCatching { LuxDiskQueue.load(job,nativeBuffers=false) }.isFailure)
        assertTrue(job.dir.exists())
    }

    @Test fun incompleteAndCorruptJobsAreNotDeveloped() = folder { dir ->
        val job=commit(dir,17,false)
        val other=commit(dir,3,false)
        assertTrue(other.dir.renameTo(File(dir,other.dir.name.replace(".ready",".writing"))))
        assertEquals(listOf(job),LuxDiskQueue.recover(dir))
        RandomAccessFile(job.index,"rw").use { it.setLength(it.length()-5) }
        assertTrue(runCatching { LuxDiskQueue.readIndex(job) }.isFailure)
        assertTrue(job.dir.exists())
    }

    @Test fun duplicateTimestampsFallBackToOriginalRaw() = folder { dir ->
        val job=commit(dir,4,true,true)
        validate(job,false)
    }

    @Test fun slowDevelopmentDoesNotLimitFileTicketsToReaderSlots() {
        val hold=CountDownLatch(1)
        val writer=PhotoDevelopmentExecutor(2,diskJobs=true)
        val completed=mutableListOf<Int>()
        try {
            for(i in 0..127) writer.execute { hold.await(10,TimeUnit.SECONDS); completed.add(i) }
            writer.shutdown()
            hold.countDown()
            assertTrue(writer.awaitTermination(15,TimeUnit.SECONDS))
            assertEquals((0..127).toList(),completed)
        } finally { hold.countDown(); writer.shutdownNow() }
    }
}
