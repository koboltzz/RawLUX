// SPDX-FileCopyrightText: 2026 RawLens contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.matthew.rawlens

import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.TextView

internal fun MainActivity.redmiRootMode(): LapisRootProfile.Mode =
    if (controllerIfReady?.activeCameraId() == "0" && (!isVideoMode || LapisRootProfile.mode(this) in setOf(LapisRootProfile.Mode.DCG14,LapisRootProfile.Mode.CROP_2X_DSG,LapisRootProfile.Mode.VIDEO60))) LapisRootProfile.mode(this)
    else LapisRootProfile.Mode.NORMAL

/**
 * LK-R zoom chip (viewfinder bottom-right corner, opposite the scope;
 * independent of the lens count) and matching preview zoom. The chip shows only
 * while LK-R is the active sharp merge in photo mode; tapping cycles
 * 1x -> 1.5x -> 2x -> 1x. The preview is a centre scale of the viewfinder views
 * (no capture change: every frame is still full sensor), so what you frame
 * is the crop the merge solves at x2.
 *
 * Beside the exposure mode dial, the round resolution button toggles, independently of zoom,
 * the sensor-size output and the kept x2 solve, labelled in MP like the lens switcher.
 */
internal fun LkrZoom.cropLabel() = "RAW Crop $label"

internal fun MainActivity.showRawCropHelp() {
    val panel = LuxPanel(this,"RAW Crop")
        .body("Tap to cycle 1×, 1.5× and 2× on the same lens. At 1× LK-R uses the full frame. At 1.5× and 2× it merges the centre of the RAW frames.")
    if (captureRawPixels > 0) {
        val sizes = listOf(LkrZoom.X1,LkrZoom.X1_5,LkrZoom.X2).joinToString("\n") { zoom ->
            "${zoom.label}    ${lkrMegapixelLabel(true,zoom)}"
        }
        panel.section("Full resolution on this lens",sizes)
    }
    panel.section("MP button","Switch between full resolution and sensor size. At sensor size the output dimensions stay the same for all three crops.")
        .action("Done").show()
}

internal fun MainActivity.wireLkrZoomChip() {
    findViewById<TextView>(R.id.lkrZoomChip).setOnClickListener { chip ->
        val next = mfsrSettings.lkrZoom.nextZoom()
        if (applyMfsrSettings(mfsrSettings.copy(lkrZoom = next))) {
            chip.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            setStatus("RAW CROP ${next.label}")
            updateLkrZoomChip()
        }
    }
    findViewById<TextView>(R.id.lkrZoomChip).setOnLongClickListener {
        showRawCropHelp()
        true
    }
    findViewById<TextView>(R.id.lkrResChip).setOnClickListener { button ->
        // Same round button for both sharp-merge engines: LK-R keeps its x2
        // solve, MFSR merges at 2x (Wronski super-resolution).
        // One flag for both engines (Settings -> Merge -> 2× super-resolution shows the same).
        val next = !mfsrSettings.superResolution2x
        if (mfsrSettings.isOn(MfsrEngine.MFSR)) {
            if (applyMfsrSettings(mfsrSettings.withSuperResolution2x(next))) {
                button.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                setStatus("MFSR ${lkrMegapixelLabel(next, LkrZoom.X1)}")
                updateLkrZoomChip()
            }
            return@setOnClickListener
        }
        if (applyMfsrSettings(mfsrSettings.withSuperResolution2x(next))) {
            button.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            setStatus("LK-R ${lkrMegapixelLabel(next, mfsrSettings.lkrZoom)}")
            updateLkrZoomChip()
        }
    }
}

/**
 * Output size in MP from the live RAW size: sensor MP, or the x2 solve of the
 * framed crop (1x: 4x pixels, 1.5x: ~1.78x, 2x: sensor size). Falls back to "1×" / "2×".
 */
internal fun MainActivity.lkrMegapixelLabel(fullRes: Boolean, zoom: LkrZoom): String {
    val base = captureRawPixels
    if (base <= 0) return if (fullRes) "2×" else "1×"
    val mp = (if (fullRes) base * 4 / (zoom.factor * zoom.factor) else base.toFloat()) / 1e6
    val rounded = Math.round(mp * 10) / 10.0
    return if (rounded >= 20 || rounded % 1.0 == 0.0) "${Math.round(mp)} MP"
    else String.format(java.util.Locale.US, "%.1f MP", rounded)
}

internal fun MainActivity.updateLkrZoomChip() {
    val chip = findViewById<TextView>(R.id.lkrZoomChip) ?: return
    val res = findViewById<TextView>(R.id.lkrResChip)
    val shown = !isVideoMode && mfsrSettings.isOn(MfsrEngine.LKR)
    val kbShown = !isVideoMode && mfsrSettings.isOn(MfsrEngine.MFSR)
    chip.visibility = if (shown) View.VISIBLE else View.GONE
    val showResolution = shown || kbShown
    // Keep the paired slots aligned even when the resolution control is unavailable.
    res?.visibility = if (showResolution) View.VISIBLE else View.INVISIBLE
    findViewById<CaptureThumbnail>(R.id.galleryThumb).compact = showResolution
    modeButton.compact = showResolution
    refreshNightUi()
    (chip as? RotatingContent)?.contentRotation = controlRotationDegrees
    (res as? RotatingContent)?.contentRotation = controlRotationDegrees
    val zoom = if (shown) mfsrSettings.lkrZoom else LkrZoom.X1
    chip.text = zoom.cropLabel()
    chip.contentDescription = "${zoom.cropLabel()}. Tap to cycle 1×, 1.5× and 2×. Hold for output sizes."
    val zoomed = zoom != LkrZoom.X1
    chip.setBackgroundResource(if (zoomed) R.drawable.control_chip_active else R.drawable.control_chip)
    chip.setTextColor(getColor(if (zoomed) R.color.accent_dark else R.color.text_primary))
    if (res != null) {
        val fullRes = if (kbShown) mfsrSettings.mfsrFullRes else shown && mfsrSettings.lkrFullRes
        val label = lkrMegapixelLabel(fullRes, if (kbShown) LkrZoom.X1 else zoom)
        res.text = label.replace(" MP", "\nMP")
        res.contentDescription = "${if (kbShown) "MFSR" else "LK-R"} output resolution $label. Tap to switch sensor / 2× super-resolution."
        res.setBackgroundResource(if (fullRes) R.drawable.control_chip_round_active else R.drawable.control_chip_round)
        res.setTextColor(getColor(if (fullRes) R.color.accent_dark else R.color.text_primary))
    }
    if (shown || kbShown) seatScopeSlot()
    applyLkrPreviewZoom(zoom.factor)
}

/** RAW zoom is applied in the renderer. The system view also defines the tap/face mapping. */
private fun MainActivity.applyLkrPreviewZoom(factor: Float) {
    var changed = false
    findViewById<RawViewfinder>(R.id.rawViewfinder)?.setPreviewScale(factor)
    for (id in intArrayOf(R.id.viewfinder, R.id.bguViewfinder)) {
        findViewById<View>(id)?.let { v ->
            if (v.scaleX != factor || v.scaleY != factor) {
                v.scaleX = factor
                v.scaleY = factor
                changed = true
            }
        }
    }
    if (changed) onPreviewZoomChanged()
}
