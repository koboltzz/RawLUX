// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

/** Owned by one merge job. No cross-shot mutable state or persisted image data.
 * Pre-merge queue I/O is outside processingMs. The original totals stay comparable. */
internal class LuxStages(val epoch: Long = 0L) {
    var stageStartNs = 0L
    var queueWaitMs = -1L
    var afterBurstMs = -1L
    var dngSaveMs = -1L
    var jxlSaveMs = -1L
    var packedScores = 0
    var raw16Scores = 0
    var kotlinScores = 0
    var rawWorkers = 0
    var localApplied = false
    var releasedMiB = 0L
    var hotPatchMs = -1L
    var hotLearnMs = -1L
    var hotNew = -1
    var queuedBytes = -1L
    var rawBytes = -1L
    var storeMs = -1L
    var readMs = -1L
    var hotMs = -1L
    var codec = "buffers"
    var selectMs = -1L
    var inputStart = -1L
    var inputAndLockMs = -1L
    var waitBeforeMs = -1L
    var coreMs = -1L
    var waitAfterMs = -1L
    var linearMs = -1L
    var shadingMs = -1L
    var jpegThreads = 0
    var jpegReason = "off"
    var jpegThermal = -1
    var jpegRamMiB = -1L
    var jpegCores = 0
    var directionalCpuMs = 0
    var directionalMaxMs = 0
    var shadowCpuMs = 0
    var finishMs = 0L
    var lightMs = 0L
    var movedWindows = 0
    var clippedWindows = 0
    var sceneCells = 0
    var sceneSeams = 0
    var scenePixels = 0
    var sceneBias = 0
    var tileRescues = 0
    var rangeRescues = 0
    var gyroCompared = 0
    var gyroBackground = false
    var gyroRefDeltaMs = 0L
    var gyroRefMicroRad = -1
    var gyroMeasured = 0
    var gyroRefChanged = false
    var gyroRejected = 0
    var motionScale = 0
    var motionReason = "Off"
    var motionUs = 0L
    var motionCells = -1
    var motionShortCells = -1
    var motionPixels = 0

    fun summary() = "Selection $selectMs ms · Input and lock $inputAndLockMs ms\n" +
        "Sharpness · packed $packedScores · RAW16 $raw16Scores · Kotlin $kotlinScores\n" +
        "Camera waits $waitBeforeMs + $waitAfterMs ms · Native merge $coreMs ms\n" +
        "Linear filters $linearMs ms · Lens shading $shadingMs ms" +
        (if (readMs >= 0) "\nQueue " + (if (storeMs >= 0) "write $storeMs ms · " else "") +
            "read $readMs ms · Hot pixels $hotMs ms" else "")

    fun measurement() = "codec=$codec storeMs=$storeMs readMs=$readMs hotMs=$hotMs " +
        "selectMs=$selectMs inputAndLockMs=$inputAndLockMs waitBeforeMs=$waitBeforeMs " +
        "coreMs=$coreMs waitAfterMs=$waitAfterMs linearMs=$linearMs shadingMs=$shadingMs " +
        "jpegThreads=$jpegThreads jpegReason=$jpegReason jpegCores=$jpegCores jpegThermal=$jpegThermal " +
        "jpegRamMiB=$jpegRamMiB jpegFinishMs=$finishMs lightMs=$lightMs " +
        "dirCpuMs=$directionalCpuMs dirMaxBandMs=$directionalMaxMs shadowCpuMs=$shadowCpuMs " +
        "scorePacked=$packedScores scoreRaw16=$raw16Scores scoreKotlin=$kotlinScores " +
        "hotPatchMs=$hotPatchMs hotLearnMs=$hotLearnMs hotNew=$hotNew " +
        "rgbReleasedMiB=$releasedMiB queueBytes=$queuedBytes sourceBytes=$rawBytes " +
        "sceneCells=$sceneCells sceneSeams=$sceneSeams scenePixels=$scenePixels sceneBias=$sceneBias " +
        "movedWindows=$movedWindows clippedWindows=$clippedWindows " +
        "tileRescues=$tileRescues rangeRescues=$rangeRescues " +
        "gyroMeasured=$gyroMeasured gyroRefChanged=$gyroRefChanged gyroRejected=$gyroRejected " +
        "gyroCompared=$gyroCompared gyroBackground=$gyroBackground gyroRefDeltaMs=$gyroRefDeltaMs gyroRefMicroRad=$gyroRefMicroRad " +
        "motionCells=$motionCells motionShortCells=$motionShortCells motionPixels=$motionPixels motionScale=$motionScale motionReason=$motionReason motionUs=$motionUs " +
        "queueWaitMs=$queueWaitMs afterBurstMs=$afterBurstMs dngSaveMs=$dngSaveMs jxlSaveMs=$jxlSaveMs"
}
