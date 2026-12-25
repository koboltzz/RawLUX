// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.io.DataInputStream
import java.io.DataOutputStream

/** Version 8 optionally freezes synchronized angular travel per base frame. Version 7 freezes motion deblur and the independent JPEG choices. Version 6 selects B19 joint JPEG processing. Version 5 stores the adaptive RAW choice separately from B17 color checking. Version 4 freezes the new 0 EV protection choice. Version 3 records contour and directional processing when either is in use. Version 2
 * appends the optional metering note. B8 v1 has no trailer.
 * Only primitive values and explicitly named types, never Java object deserialization. */
internal object LuxJobCodec {
    private const val B8 = 0x4c585101
    private const val B9 = B8 + 1
    private const val B13 = B8 + 2
    private const val B17 = B8 + 3
    private const val B18 = B8 + 4
    private const val B19 = B8 + 5
    private const val B25 = B8 + 6
    private const val B28 = B8 + 7
    fun write(stream: DataOutputStream, job: LuxArchive) = with(stream) {
        val jpeg = job.recipe.options.luxJpeg
        val experimental = jpeg.contours || jpeg.directionalChroma || jpeg.colorCheck
        writeInt(if (jpeg.gyro) B28 else if (jpeg.motion) B25 else if (jpeg.adaptiveRaw && jpeg.burstGuided) B19 else if (jpeg.adaptiveRaw) B18 else if (jpeg.colorCheck) B17 else if (experimental) B13 else B9)
        putLuxArchive(job)
        optional(job.recipe.options.meterNote) { writeUTF(it) }
        if (jpeg.gyro || jpeg.motion) {
            writeBoolean(jpeg.contours)
            writeBoolean(jpeg.directionalChroma)
            writeBoolean(jpeg.colorCheck)
            writeBoolean(jpeg.adaptiveRaw)
            writeBoolean(jpeg.burstGuided)
            if (jpeg.gyro) {
                writeBoolean(jpeg.motion)
                job.frames.forEach { f -> optional(f.gyroTravel) { writeFloat(it) } }
            }
        } else if (experimental || jpeg.adaptiveRaw) {
            writeBoolean(jpeg.contours)
            writeBoolean(jpeg.directionalChroma)
            if (jpeg.adaptiveRaw) writeBoolean(jpeg.colorCheck)
        }
    }
    fun read(stream: DataInputStream): LuxArchive = with(stream) {
        val version = readInt()
        require(version in B8..B28) { "Unsupported RawLUX queue version" }
        val job = getLuxArchive()
        val note = if (version == B8) null else optional { readUTF() }
        val options = job.recipe.options
        val jpeg = if (version >= B25)
            options.luxJpeg.copy(contours = readBoolean(), directionalChroma = readBoolean(),
                colorCheck = readBoolean(), adaptiveRaw = readBoolean(), burstGuided = readBoolean(), motion = version == B25 || readBoolean(), gyro = version == B28)
            else if (version >= B13)
            options.luxJpeg.copy(contours = readBoolean(), directionalChroma = readBoolean(), colorCheck = if (version >= B18) readBoolean() else version == B17,
                adaptiveRaw = version >= B18, burstGuided = version == B19)
            else options.luxJpeg
        val frames = if (!jpeg.gyro) job.frames else job.frames.map { f ->
            f.copy(gyroTravel = optional { readFloat().also { require(it.isFinite() && it >= 0f) } })
        }
        job.copy(recipe = job.recipe.copy(options = options.copy(meterNote = note, luxJpeg = jpeg)), frames = frames)
    }
    private fun DataInputStream.count(max:Int) = readInt().also { require(it in 0..max) }
    private fun DataInputStream.floats() = FloatArray(count(1_000_000)) { readFloat() }
    private fun DataOutputStream.floats(values:FloatArray) {
        require(values.size <= 1_000_000)
        writeInt(values.size)
        values.forEach(::writeFloat)
    }
    private inline fun <T> DataOutputStream.optional(value:T?, send:(T)->Unit) {
        writeBoolean(value != null)
        if (value != null) send(value)
    }
    private inline fun <T> DataInputStream.optional(get:()->T):T? = if(readBoolean()) get() else null
    private fun DataOutputStream.putRawBufferGeometry(v:RawBufferGeometry) {
        when (v) {
            is RawBufferGeometry.Supported -> {
                writeBoolean(true)
                writeInt(v.sensorOriginX)
                writeInt(v.sensorOriginY)
                putRawCrop(v.processingCrop)
                writeUTF(v.provenance)
            }
            is RawBufferGeometry.Unsupported -> { writeBoolean(false); writeUTF(v.reason) }
        }
    }
    private fun DataInputStream.getRawBufferGeometry():RawBufferGeometry =
        if (readBoolean()) RawBufferGeometry.Supported(readInt(),readInt(),getRawCrop(),readUTF())
        else RawBufferGeometry.Unsupported(readUTF())

    private fun DataOutputStream.putLuxArchive(v: LuxArchive) {
        putLuxRecipe(v.recipe)
        writeBoolean(v.live)
        writeInt(v.frames.size); v.frames.forEach { putLuxPlaneInfo(it) }
    }
    private fun DataInputStream.getLuxArchive(): LuxArchive = LuxArchive(
        recipe = getLuxRecipe(),
        live = readBoolean(),
        frames = List(count(59)) { getLuxPlaneInfo() },
    )

    private fun DataOutputStream.putLuxRecipe(v: LuxRecipe) {
        putMfsrSettings(v.settings)
        writeUTF(v.format.name)
        putJpegOutputSettings(v.look)
        putDenoiseSettings(v.denoise)
        writeLong(v.shutter)
        optional(v.gps) { putGpsLocation(it) }
        putZslMergeSaveSettings(v.options)
        writeInt(v.hdrTail)
        optional(v.tuning) { floats(it) }
        writeBoolean(v.shortDenoise)
        writeBoolean(v.localNoise)
        writeUTF(v.hotKey)
        writeInt(v.hotPeriod)
        writeBoolean(v.handheld)
        writeBoolean(v.fixHot)
    }
    private fun DataInputStream.getLuxRecipe(): LuxRecipe = LuxRecipe(
        settings = getMfsrSettings(),
        format = enumValueOf<CaptureFormat>(readUTF()),
        look = getJpegOutputSettings(),
        denoise = getDenoiseSettings(),
        shutter = readLong(),
        gps = optional { getGpsLocation() },
        options = getZslMergeSaveSettings(),
        hdrTail = readInt(),
        tuning = optional { floats() },
        shortDenoise = readBoolean(),
        localNoise = readBoolean(),
        hotKey = readUTF(),
        hotPeriod = readInt(),
        handheld = readBoolean(),
        fixHot = readBoolean(),
    )

    private fun DataOutputStream.putLuxPlaneInfo(v: LuxPlaneInfo) {
        putRawFrameMetadata(v.meta)
        writeLong(v.timestamp)
        writeFloat(v.motion)
        writeBoolean(v.approximate)
        writeInt(v.format)
        writeInt(v.stride)
        writeInt(v.pixelStride)
        writeInt(v.bytes)
        writeLong(v.crc)
    }
    private fun DataInputStream.getLuxPlaneInfo(): LuxPlaneInfo = LuxPlaneInfo(
        meta = getRawFrameMetadata(),
        timestamp = readLong(),
        motion = readFloat(),
        approximate = readBoolean(),
        format = readInt(),
        stride = readInt(),
        pixelStride = readInt(),
        bytes = readInt(),
        crc = readLong(),
    )

    private fun DataOutputStream.putMfsrSettings(v: MfsrSettings) {
        writeBoolean(v.enabled)
        writeBoolean(v.keepSourceBurst)
        writeBoolean(v.s3)
        writeBoolean(v.learnedNoise)
        writeBoolean(v.zipperFix)
        writeBoolean(v.greenFit)
        writeBoolean(v.greenFit2x)
        writeBoolean(v.kernelNet)
        writeBoolean(v.halideAlign)
        writeBoolean(v.rexturation)
        writeBoolean(v.rtSharpen)
        writeBoolean(v.twoBand)
        writeUTF(v.engine.name)
        writeBoolean(v.lkrDctPrior)
        writeBoolean(v.lkrNetwork)
        writeBoolean(v.lkrNpuDenoise)
        writeBoolean(v.lkrNoPrior)
        writeBoolean(v.lkrHighlightRecovery)
        writeFloat(v.lkrDenoiseStrength)
        writeBoolean(v.lkrMiddleReference)
        writeUTF(v.lkrZoom.name)
        writeBoolean(v.lkrFullRes)
        writeBoolean(v.mfsrFullRes)
        writeUTF(v.lkrHdr.name)
    }
    private fun DataInputStream.getMfsrSettings(): MfsrSettings = MfsrSettings(
        enabled = readBoolean(),
        keepSourceBurst = readBoolean(),
        s3 = readBoolean(),
        learnedNoise = readBoolean(),
        zipperFix = readBoolean(),
        greenFit = readBoolean(),
        greenFit2x = readBoolean(),
        kernelNet = readBoolean(),
        halideAlign = readBoolean(),
        rexturation = readBoolean(),
        rtSharpen = readBoolean(),
        twoBand = readBoolean(),
        engine = enumValueOf<MfsrEngine>(readUTF()),
        lkrDctPrior = readBoolean(),
        lkrNetwork = readBoolean(),
        lkrNpuDenoise = readBoolean(),
        lkrNoPrior = readBoolean(),
        lkrHighlightRecovery = readBoolean(),
        lkrDenoiseStrength = readFloat(),
        lkrMiddleReference = readBoolean(),
        lkrZoom = enumValueOf<LkrZoom>(readUTF()),
        lkrFullRes = readBoolean(),
        mfsrFullRes = readBoolean(),
        lkrHdr = enumValueOf<LkrHdrMode>(readUTF()),
    )

    private fun DataOutputStream.putJpegOutputSettings(v: JpegOutputSettings) {
        writeUTF(if (v.toneMapper == PhotoToneMapper.NTRL) "NTRL28" else v.toneMapper.name)
        writeBoolean(v.ultraHdr)
        writeUTF(v.activeDLighting.name)
        writeBoolean(v.displayP3)
        writeInt(v.jpegQuality)
        writeUTF(v.chromaSubsampling.name)
        writeFloat(v.agxPurityBoost)
        writeUTF(v.agxLook.name)
        writeFloat(v.agxContrast)
        writeFloat(v.agxSaturation)
        writeFloat(v.agxHuePreservation)
        writeFloat(v.agxShadowEv)
        writeFloat(v.agxHighlightEv)
        writeFloat(v.agxGamutCompression)
        writeBoolean(v.adaptiveExposureAuto)
        writeFloat(v.adaptiveExposureProgramStrength)
        writeFloat(v.highlightHeadroom)
        writeFloat(v.highlightSoftHeadroom)
        writeBoolean(v.localHighlightCompression)
        writeBoolean(v.clippingProtection)
        writeFloat(v.highlightShoulder)
        writeFloat(v.shadowLift)
        writeFloat(v.highlightRecovery)
        writeFloat(v.centerWeight)
        writeUTF(v.demosaic.name)
        putChromaCleanup(v.chromaCleanup)
        writeInt(v.gainmapQuality)
        writeFloat(v.hdrExposure)
        writeFloat(v.gainMapMinLog2)
        writeFloat(v.gainMapMaxLog2)
        writeFloat(v.gainmapGamma)
        writeFloat(v.gainmapOffsetSdr)
        writeFloat(v.gainmapOffsetHdr)
        writeFloat(v.satProtect)
        writeBoolean(v.multiChannelMap)
        writeFloat(v.gainMapFitMargin)
        writeFloat(v.gainMapFitStep)
        writeFloat(v.gainMapFitFloor)
        writeFloat(v.gainMapDisplayCap)
        writeFloat(v.shoulderWidth)
        writeFloat(v.shoulderKneeBelowMax)
        writeFloat(v.baseShare)
        writeFloat(v.baseExponent)
        writeFloat(v.chromaKnee)
        writeBoolean(v.hlReconstruction)
        putMonoSettings(v.mono)
        putPortraitSettings(v.portrait)
        putToneLookSettings(v.toneLook)
        // The mapper name identifies this extension. All older job layouts stay byte-compatible.
        if (v.toneMapper == PhotoToneMapper.NTRL) {
            writeFloat(v.toneLook.ntrlExposureEv)
            writeFloat(v.toneLook.ntrlContrast)
            writeFloat(v.toneLook.ntrlSaturation)
            writeFloat(v.toneLook.ntrlHighlights)
            writeFloat(v.toneLook.ntrlShadows)
            writeFloat(v.toneLook.ntrlMidtones)
            writeFloat(v.toneLook.ntrlVibrance)
            writeFloat(v.toneLook.ntrlWhites)
            writeFloat(v.toneLook.ntrlBlacks)
        }
        optional(v.photoLut) { putPhotoLutLook(it) }
        writeBoolean(v.adaptiveHighlights)
        writeFloat(v.luxHighlightStrength)
    }
    private fun DataInputStream.getJpegOutputSettings(): JpegOutputSettings {
        val label = readUTF()
        val mapper = if (label == "NTRL28") PhotoToneMapper.NTRL else enumValueOf<PhotoToneMapper>(label)
        return JpegOutputSettings(
            toneMapper = mapper,
            ultraHdr = readBoolean(),
            activeDLighting = enumValueOf<ActiveDLighting>(readUTF()),
            displayP3 = readBoolean(),
            jpegQuality = readInt(),
            chromaSubsampling = enumValueOf<JpegChromaSubsampling>(readUTF()),
            agxPurityBoost = readFloat(),
            agxLook = enumValueOf<AgxLook>(readUTF()),
            agxContrast = readFloat(),
            agxSaturation = readFloat(),
            agxHuePreservation = readFloat(),
            agxShadowEv = readFloat(),
            agxHighlightEv = readFloat(),
            agxGamutCompression = readFloat(),
            adaptiveExposureAuto = readBoolean(),
            adaptiveExposureProgramStrength = readFloat(),
            highlightHeadroom = readFloat(),
            highlightSoftHeadroom = readFloat(),
            localHighlightCompression = readBoolean(),
            clippingProtection = readBoolean(),
            highlightShoulder = readFloat(),
            shadowLift = readFloat(),
            highlightRecovery = readFloat(),
            centerWeight = readFloat(),
            demosaic = enumValueOf<JpegDemosaic>(readUTF()),
            chromaCleanup = getChromaCleanup(),
            gainmapQuality = readInt(),
            hdrExposure = readFloat(),
            gainMapMinLog2 = readFloat(),
            gainMapMaxLog2 = readFloat(),
            gainmapGamma = readFloat(),
            gainmapOffsetSdr = readFloat(),
            gainmapOffsetHdr = readFloat(),
            satProtect = readFloat(),
            multiChannelMap = readBoolean(),
            gainMapFitMargin = readFloat(),
            gainMapFitStep = readFloat(),
            gainMapFitFloor = readFloat(),
            gainMapDisplayCap = readFloat(),
            shoulderWidth = readFloat(),
            shoulderKneeBelowMax = readFloat(),
            baseShare = readFloat(),
            baseExponent = readFloat(),
            chromaKnee = readFloat(),
            hlReconstruction = readBoolean(),
            mono = getMonoSettings(),
            portrait = getPortraitSettings(),
            toneLook = getToneLookSettings().let {
                if (mapper == PhotoToneMapper.NTRL) it.copy(
                    ntrlExposureEv = readFloat(), ntrlContrast = readFloat(), ntrlSaturation = readFloat(),
                    ntrlHighlights = if (label=="NTRL28") readFloat() else 0f,
                    ntrlShadows = if (label=="NTRL28") readFloat() else 0f,
                    ntrlMidtones = if (label=="NTRL28") readFloat() else 0f,
                    ntrlVibrance = if (label=="NTRL28") readFloat() else 0f,
                    ntrlWhites = if (label=="NTRL28") readFloat() else 0f,
                    ntrlBlacks = if (label=="NTRL28") readFloat() else 0f
                ) else it
            },
            photoLut = optional { getPhotoLutLook() },
            adaptiveHighlights = readBoolean(),
            luxHighlightStrength = readFloat(),
        )
    }

    private fun DataOutputStream.putDenoiseSettings(v: DenoiseSettings) {
        putRawDenoiseSettings(v.rawDenoise)
        putCaptureSharpeningSettings(v.captureSharpening)
    }
    private fun DataInputStream.getDenoiseSettings(): DenoiseSettings = DenoiseSettings(
        rawDenoise = getRawDenoiseSettings(),
        captureSharpening = getCaptureSharpeningSettings(),
    )

    private fun DataOutputStream.putGpsLocation(v: GpsLocation) {
        writeDouble(v.latitude)
        writeDouble(v.longitude)
        optional(v.altitudeMeters) { writeDouble(it) }
        writeLong(v.timeMillis)
        writeUTF(v.processingMethod)
        optional(v.accuracyMeters) { writeFloat(it) }
    }
    private fun DataInputStream.getGpsLocation(): GpsLocation = GpsLocation(
        latitude = readDouble(),
        longitude = readDouble(),
        altitudeMeters = optional { readDouble() },
        timeMillis = readLong(),
        processingMethod = readUTF(),
        accuracyMeters = optional { readFloat() },
    )

    private fun DataOutputStream.putZslMergeSaveSettings(v: ZslMergeSaveSettings) {
        writeUTF(v.dngBackend.name)
        putDngMetadataOverrides(v.dngOverrides)
        writeUTF(v.dngCompression.name)
        writeUTF(v.developedFormat.name)
        putJxlOutputSettings(v.jxl)
        writeUTF(v.exposureMode.name)
        optional(v.focusView) { writeFloat(it.first); writeFloat(it.second) }
        optional(v.boundPhysicalId) { writeUTF(it) }
        putLuxJpeg(v.luxJpeg)
        optional(v.requestedBurst) { writeInt(it) }
        optional(v.autoFrom) { writeUTF(it.name) }
    }
    private fun DataInputStream.getZslMergeSaveSettings(): ZslMergeSaveSettings = ZslMergeSaveSettings(
        dngBackend = enumValueOf<DngWriterBackend>(readUTF()),
        dngOverrides = getDngMetadataOverrides(),
        dngCompression = enumValueOf<DngCompression>(readUTF()),
        developedFormat = enumValueOf<DevelopedFormat>(readUTF()),
        jxl = getJxlOutputSettings(),
        exposureMode = enumValueOf<CaptureExposureMode>(readUTF()),
        focusView = optional { readFloat() to readFloat() },
        boundPhysicalId = optional { readUTF() },
        luxJpeg = getLuxJpeg(),
        requestedBurst = optional { readInt() },
        autoFrom = optional { enumValueOf<LkrHdrMode>(readUTF()) },
    )

    private fun DataOutputStream.putJxlOutputSettings(v: JxlOutputSettings) {
        writeUTF(v.bitDepth.name)
        writeUTF(v.pixelType.name)
        writeInt(v.quality)
        writeInt(v.effort)
        writeInt(v.decodingSpeed)
        writeBoolean(v.displayP3)
        writeUTF(v.hdrTransfer.name)
    }
    private fun DataInputStream.getJxlOutputSettings(): JxlOutputSettings = JxlOutputSettings(
        bitDepth = enumValueOf<JxlBitDepth>(readUTF()),
        pixelType = enumValueOf<JxlPixelType>(readUTF()),
        quality = readInt(),
        effort = readInt(),
        decodingSpeed = readInt(),
        displayP3 = readBoolean(),
        hdrTransfer = enumValueOf<JxlHdrTransfer>(readUTF()),
    )

    private fun DataOutputStream.putDngMetadataOverrides(v: DngMetadataOverrides) {
        optional(v.blackLevels) { writeInt(it.size); it.forEach { writeDouble(it) } }
        optional(v.whiteLevel) { writeDouble(it) }
        optional(v.colorMatrix1) { writeInt(it.size); it.forEach { writeDouble(it) } }
        optional(v.colorMatrix2) { writeInt(it.size); it.forEach { writeDouble(it) } }
        optional(v.cameraCalibration1) { writeInt(it.size); it.forEach { writeDouble(it) } }
        optional(v.cameraCalibration2) { writeInt(it.size); it.forEach { writeDouble(it) } }
        optional(v.forwardMatrix1) { writeInt(it.size); it.forEach { writeDouble(it) } }
        optional(v.forwardMatrix2) { writeInt(it.size); it.forEach { writeDouble(it) } }
        optional(v.noiseProfile) { writeInt(it.size); it.forEach { writeDouble(it) } }
    }
    private fun DataInputStream.getDngMetadataOverrides(): DngMetadataOverrides = DngMetadataOverrides(
        blackLevels = optional { List(count(100000)) { readDouble() } },
        whiteLevel = optional { readDouble() },
        colorMatrix1 = optional { List(count(100000)) { readDouble() } },
        colorMatrix2 = optional { List(count(100000)) { readDouble() } },
        cameraCalibration1 = optional { List(count(100000)) { readDouble() } },
        cameraCalibration2 = optional { List(count(100000)) { readDouble() } },
        forwardMatrix1 = optional { List(count(100000)) { readDouble() } },
        forwardMatrix2 = optional { List(count(100000)) { readDouble() } },
        noiseProfile = optional { List(count(100000)) { readDouble() } },
    )

    private fun DataOutputStream.putLuxJpeg(v: LuxJpeg) {
        writeInt(v.chroma)
        writeInt(v.luma)
        writeInt(v.sharp)
        writeBoolean(v.edgeCleanup)
    }
    private fun DataInputStream.getLuxJpeg(): LuxJpeg = LuxJpeg(
        chroma = readInt(),
        luma = readInt(),
        sharp = readInt(),
        edgeCleanup = readBoolean(),
        // Pre-B13 jobs, and B13-B15 jobs without a trailer, used the original filter.
        // Explicit flags in the v3 trailer override this value.
        contours = false,
    )

    private fun DataOutputStream.putRawFrameMetadata(v: RawFrameMetadata) {
        writeUTF(v.cameraId)
        writeLong(v.timestampNanos)
        writeLong(v.frameNumber)
        writeInt(v.imageWidth)
        writeInt(v.imageHeight)
        putIntRectSnapshot(v.imageCrop)
        writeInt(v.rawPlaneCount)
        optional(v.rawPlaneRowStride) { writeInt(it) }
        optional(v.rawPlanePixelStride) { writeInt(it) }
        writeInt(v.exifOrientation)
        writeInt(v.sensorOrientationDegrees)
        optional(v.sensitivityIso) { writeInt(it) }
        optional(v.exposureTimeNanos) { writeLong(it) }
        optional(v.frameDurationNanos) { writeLong(it) }
        optional(v.rollingShutterSkewNanos) { writeLong(it) }
        optional(v.cfaPattern) { writeUTF(it.name) }
        optional(v.rawDevelopmentUnsupportedReason) { writeUTF(it) }
        optional(v.blackLevels) { floats(it.toFloatArray()) }
        writeUTF(v.blackLevelSource.name)
        optional(v.whiteLevel) { writeFloat(it) }
        writeUTF(v.whiteLevelSource.name)
        optional(v.pixelArraySize) { writeInt(it.first); writeInt(it.second) }
        optional(v.activeArray) { putIntRectSnapshot(it) }
        optional(v.preCorrectionActiveArray) { putIntRectSnapshot(it) }
        optional(v.rawCropRegion) { putIntRectSnapshot(it) }
        putRawBufferGeometry(v.bufferGeometry)
        writeBoolean(v.lensShadingAlreadyApplied)
        optional(v.lensShadingMap) { putLensShadingSnapshot(it) }
        writeInt(v.hotPixels.size); v.hotPixels.forEach { putIntPointSnapshot(it) }
        optional(v.wbGains) { floats(it.toFloatArray()) }
        optional(v.neutralColorPoint) { it.toDoubleArray().also { a -> writeInt(a.size); a.forEach(::writeDouble) } }
        optional(v.colorCorrectionTransform) { it.toDoubleArray().also { a -> writeInt(a.size); a.forEach(::writeDouble) } }
        optional(v.colorMatrix1) { it.toDoubleArray().also { a -> writeInt(a.size); a.forEach(::writeDouble) } }
        optional(v.colorMatrix2) { it.toDoubleArray().also { a -> writeInt(a.size); a.forEach(::writeDouble) } }
        optional(v.cameraCalibration1) { it.toDoubleArray().also { a -> writeInt(a.size); a.forEach(::writeDouble) } }
        optional(v.cameraCalibration2) { it.toDoubleArray().also { a -> writeInt(a.size); a.forEach(::writeDouble) } }
        optional(v.forwardMatrix1) { it.toDoubleArray().also { a -> writeInt(a.size); a.forEach(::writeDouble) } }
        optional(v.forwardMatrix2) { it.toDoubleArray().also { a -> writeInt(a.size); a.forEach(::writeDouble) } }
        optional(v.referenceIlluminant1) { writeInt(it) }
        optional(v.referenceIlluminant2) { writeInt(it) }
        optional(v.noiseProfile) { it.toDoubleArray().also { a -> writeInt(a.size); a.forEach(::writeDouble) } }
        optional(v.sensorPixelMode) { writeInt(it) }
        optional(v.rawBinningFactorUsed) { writeBoolean(it) }
        optional(v.activePhysicalCameraId) { writeUTF(it) }
        optional(v.afState) { writeInt(it) }
        optional(v.aeState) { writeInt(it) }
        optional(v.lensState) { writeInt(it) }
        writeBoolean(v.quadBayer)
        optional(v.aperture) { writeFloat(it) }
        optional(v.focalLengthMm) { writeFloat(it) }
        optional(v.focusDistanceM) { writeFloat(it) }
        optional(v.flashFired) { writeBoolean(it) }
        writeInt(v.rawImageFormat)
        optional(v.aeMode) { writeInt(it) }
        optional(v.awbMode) { writeInt(it) }
        optional(v.exposureCompensationEv) { writeDouble(it) }
        optional(v.digitalZoomRatio) { writeFloat(it) }
        optional(v.lensModel) { writeUTF(it) }
        optional(v.lensMake) { writeUTF(it) }
        optional(v.lensSpecification) { it.toDoubleArray().also { a -> writeInt(a.size); a.forEach(::writeDouble) } }
        optional(v.compositeSourceCount) { writeInt(it) }
        optional(v.compositeUsedCount) { writeInt(it) }
        writeBoolean(v.whiteBalanceFallback)
        optional(v.maxAnalogSensitivityIso) { writeInt(it) }
        writeFloat(v.digitalGain)
        optional(v.sensorReadoutProfile) { writeUTF(it) }
        optional(v.lensIntrinsics) { floats(it.toFloatArray()) }
        optional(v.lensDistortion) { floats(it.toFloatArray()) }
    }
    private fun DataInputStream.getRawFrameMetadata(): RawFrameMetadata = RawFrameMetadata(
        cameraId = readUTF(),
        timestampNanos = readLong(),
        frameNumber = readLong(),
        imageWidth = readInt(),
        imageHeight = readInt(),
        imageCrop = getIntRectSnapshot(),
        rawPlaneCount = readInt(),
        rawPlaneRowStride = optional { readInt() },
        rawPlanePixelStride = optional { readInt() },
        exifOrientation = readInt(),
        sensorOrientationDegrees = readInt(),
        sensitivityIso = optional { readInt() },
        exposureTimeNanos = optional { readLong() },
        frameDurationNanos = optional { readLong() },
        rollingShutterSkewNanos = optional { readLong() },
        cfaPattern = optional { enumValueOf<BayerPattern>(readUTF()) },
        rawDevelopmentUnsupportedReason = optional { readUTF() },
        blackLevels = optional { ImmutableFloatValues(floats()) },
        blackLevelSource = enumValueOf<BlackLevelSource>(readUTF()),
        whiteLevel = optional { readFloat() },
        whiteLevelSource = enumValueOf<WhiteLevelSource>(readUTF()),
        pixelArraySize = optional { readInt() to readInt() },
        activeArray = optional { getIntRectSnapshot() },
        preCorrectionActiveArray = optional { getIntRectSnapshot() },
        rawCropRegion = optional { getIntRectSnapshot() },
        bufferGeometry = getRawBufferGeometry(),
        lensShadingAlreadyApplied = readBoolean(),
        lensShadingMap = optional { getLensShadingSnapshot() },
        hotPixels = List(count(100000)) { getIntPointSnapshot() },
        wbGains = optional { ImmutableFloatValues(floats()) },
        neutralColorPoint = optional { ImmutableDoubleValues(DoubleArray(count(4096)) { readDouble() }) },
        colorCorrectionTransform = optional { ImmutableDoubleValues(DoubleArray(count(4096)) { readDouble() }) },
        colorMatrix1 = optional { ImmutableDoubleValues(DoubleArray(count(4096)) { readDouble() }) },
        colorMatrix2 = optional { ImmutableDoubleValues(DoubleArray(count(4096)) { readDouble() }) },
        cameraCalibration1 = optional { ImmutableDoubleValues(DoubleArray(count(4096)) { readDouble() }) },
        cameraCalibration2 = optional { ImmutableDoubleValues(DoubleArray(count(4096)) { readDouble() }) },
        forwardMatrix1 = optional { ImmutableDoubleValues(DoubleArray(count(4096)) { readDouble() }) },
        forwardMatrix2 = optional { ImmutableDoubleValues(DoubleArray(count(4096)) { readDouble() }) },
        referenceIlluminant1 = optional { readInt() },
        referenceIlluminant2 = optional { readInt() },
        noiseProfile = optional { ImmutableDoubleValues(DoubleArray(count(4096)) { readDouble() }) },
        sensorPixelMode = optional { readInt() },
        rawBinningFactorUsed = optional { readBoolean() },
        activePhysicalCameraId = optional { readUTF() },
        afState = optional { readInt() },
        aeState = optional { readInt() },
        lensState = optional { readInt() },
        quadBayer = readBoolean(),
        aperture = optional { readFloat() },
        focalLengthMm = optional { readFloat() },
        focusDistanceM = optional { readFloat() },
        flashFired = optional { readBoolean() },
        rawImageFormat = readInt(),
        aeMode = optional { readInt() },
        awbMode = optional { readInt() },
        exposureCompensationEv = optional { readDouble() },
        digitalZoomRatio = optional { readFloat() },
        lensModel = optional { readUTF() },
        lensMake = optional { readUTF() },
        lensSpecification = optional { ImmutableDoubleValues(DoubleArray(count(4096)) { readDouble() }) },
        compositeSourceCount = optional { readInt() },
        compositeUsedCount = optional { readInt() },
        whiteBalanceFallback = readBoolean(),
        maxAnalogSensitivityIso = optional { readInt() },
        digitalGain = readFloat(),
        sensorReadoutProfile = optional { readUTF() },
        lensIntrinsics = optional { ImmutableFloatValues(floats()) },
        lensDistortion = optional { ImmutableFloatValues(floats()) },
    )

    private fun DataOutputStream.putIntPointSnapshot(v: IntPointSnapshot) {
        writeInt(v.x)
        writeInt(v.y)
    }
    private fun DataInputStream.getIntPointSnapshot(): IntPointSnapshot = IntPointSnapshot(
        x = readInt(),
        y = readInt(),
    )

    private fun DataOutputStream.putIntRectSnapshot(v: IntRectSnapshot) {
        writeInt(v.left)
        writeInt(v.top)
        writeInt(v.right)
        writeInt(v.bottom)
    }
    private fun DataInputStream.getIntRectSnapshot(): IntRectSnapshot = IntRectSnapshot(
        left = readInt(),
        top = readInt(),
        right = readInt(),
        bottom = readInt(),
    )

    private fun DataOutputStream.putLensShadingSnapshot(v: LensShadingSnapshot) {
        writeInt(v.rows)
        writeInt(v.columns)
        floats(v.gains.toFloatArray())
    }
    private fun DataInputStream.getLensShadingSnapshot(): LensShadingSnapshot = LensShadingSnapshot(
        rows = readInt(),
        columns = readInt(),
        gains = ImmutableFloatValues(floats()),
    )

    private fun DataOutputStream.putRawCrop(v: RawCrop) {
        writeInt(v.left)
        writeInt(v.top)
        writeInt(v.width)
        writeInt(v.height)
    }
    private fun DataInputStream.getRawCrop(): RawCrop = RawCrop(
        left = readInt(),
        top = readInt(),
        width = readInt(),
        height = readInt(),
    )

    private fun DataOutputStream.putMonoSettings(v: MonoSettings) {
        writeUTF(v.mode.name)
        writeBoolean(v.keepColorDng)
    }
    private fun DataInputStream.getMonoSettings(): MonoSettings = MonoSettings(
        mode = enumValueOf<MonoMode>(readUTF()),
        keepColorDng = readBoolean(),
    )

    private fun DataOutputStream.putChromaCleanup(v: ChromaCleanup) {
        writeBoolean(v.falseColorSuppression)
        writeFloat(v.defringeStrength)
    }
    private fun DataInputStream.getChromaCleanup(): ChromaCleanup = ChromaCleanup(
        falseColorSuppression = readBoolean(),
        defringeStrength = readFloat(),
    )

    private fun DataOutputStream.putPortraitSettings(v: PortraitSettings) {
        writeBoolean(v.enabled)
        writeFloat(v.fNumber)
        writeFloat(v.catEye)
        writeFloat(v.grain)
    }
    private fun DataInputStream.getPortraitSettings(): PortraitSettings = PortraitSettings(
        enabled = readBoolean(),
        fNumber = readFloat(),
        catEye = readFloat(),
        grain = readFloat(),
    )

    private fun DataOutputStream.putToneLookSettings(v: ToneLookSettings) {
        writeFloat(v.sigmoidContrast)
        writeFloat(v.sigmoidSkew)
        writeFloat(v.sigmoidWhite)
        writeFloat(v.sigmoidBlack)
        writeFloat(v.sigmoidHue)
        writeFloat(v.sigmoidColorfulness)
        writeFloat(v.acesExposureEv)
        writeFloat(v.acesContrast)
        writeFloat(v.acesSaturation)
        putOpenDrtSettings(v.openDrt)
    }
    private fun DataInputStream.getToneLookSettings(): ToneLookSettings = ToneLookSettings(
        sigmoidContrast = readFloat(),
        sigmoidSkew = readFloat(),
        sigmoidWhite = readFloat(),
        sigmoidBlack = readFloat(),
        sigmoidHue = readFloat(),
        sigmoidColorfulness = readFloat(),
        acesExposureEv = readFloat(),
        acesContrast = readFloat(),
        acesSaturation = readFloat(),
        openDrt = getOpenDrtSettings(),
    )

    private fun DataOutputStream.putOpenDrtSettings(v: OpenDrtSettings) {
        writeInt(v.values.size); v.values.forEach { writeFloat(it) }
        writeInt(v.look)
    }
    private fun DataInputStream.getOpenDrtSettings(): OpenDrtSettings = OpenDrtSettings(
        values = List(count(100000)) { readFloat() },
        look = readInt(),
    )

    private fun DataOutputStream.putPhotoLutLook(v: PhotoLutLook) {
        writeUTF(v.cube.title); writeInt(v.cube.size); floats(v.cube.domainMin()); floats(v.cube.domainMax()); floats(v.cube.data())
        putPhotoLutAdjustments(v.adjustments)
        writeUTF(v.name)
    }
    private fun DataInputStream.getPhotoLutLook(): PhotoLutLook = PhotoLutLook(
        cube = CubeLut.restore(readUTF(),readInt(),floats(),floats(),floats()),
        adjustments = getPhotoLutAdjustments(),
        name = readUTF(),
    )

    private fun DataOutputStream.putPhotoLutAdjustments(v: PhotoLutAdjustments) {
        writeInt(v.saturation)
        writeInt(v.contrast)
        writeInt(v.shadows)
        writeInt(v.highlights)
        writeInt(v.warmth)
        writeInt(v.tint)
        writeInt(v.vibrance)
    }
    private fun DataInputStream.getPhotoLutAdjustments(): PhotoLutAdjustments = PhotoLutAdjustments(
        saturation = readInt(),
        contrast = readInt(),
        shadows = readInt(),
        highlights = readInt(),
        warmth = readInt(),
        tint = readInt(),
        vibrance = readInt(),
    )

    private fun DataOutputStream.putRawDenoiseSettings(v: RawDenoiseSettings) {
        writeBoolean(v.enabled)
        writeFloat(v.texture)
        writeFloat(v.luma)
        writeFloat(v.chroma)
        writeUTF(v.engine.name)
        writeFloat(v.networkStrength)
    }
    private fun DataInputStream.getRawDenoiseSettings(): RawDenoiseSettings = RawDenoiseSettings(
        enabled = readBoolean(),
        texture = readFloat(),
        luma = readFloat(),
        chroma = readFloat(),
        engine = enumValueOf<RawDenoiseSettings.Engine>(readUTF()),
        networkStrength = readFloat(),
    )

    private fun DataOutputStream.putCaptureSharpeningSettings(v: CaptureSharpeningSettings) {
        writeBoolean(v.enabled)
        writeUTF(v.level.name)
    }
    private fun DataInputStream.getCaptureSharpeningSettings(): CaptureSharpeningSettings = CaptureSharpeningSettings(
        enabled = readBoolean(),
        level = enumValueOf<CaptureSharpeningLevel>(readUTF()),
    )
}
