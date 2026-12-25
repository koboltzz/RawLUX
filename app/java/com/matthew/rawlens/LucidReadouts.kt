// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.util.Locale
import kotlin.math.roundToInt

/** Names and display units for Merge and JPEG options. */
internal enum class LucidDenoise(
    val title: String, val hint: String, val lastStep: Int, val home: Int
) {
    CHROMA("Chroma denoise", "Color noise before JPEG encoding. Above 75%, LK-R targets extra color specks at high ISO.", 100, Lucid.DEFAULT_COLOR),
    LUMA("Luma denoise", "Above ISO 1600. High values can soften fine textures.", 100, LuxJpeg.DEFAULT_LUMA),
    SHARP("Edge sharpening", "Sharpens contours and narrow strokes such as small lettering. Start at 15% for everyday use. Set to 0% to turn off.", 100, LuxJpeg.FRESH_SHARP),
    QUALITY("JPEG quality", "Higher quality makes larger files", 99, 98),
    BASE("LK-R base denoise", "During RAW merge · Range 0.1 to 3.0", 29, 5);

    fun valueText(step: Int): String {
        val position = step.coerceIn(0, lastStep)
        return when (this) {
            QUALITY -> "${position + 1}%"
            CHROMA, LUMA, SHARP -> if (position == 0) "0% · Off" else "$position%"
            BASE -> String.format(Locale.US, "%.1f", strength(position))
        }
    }

    companion object {
        fun strength(step: Int) = (step.coerceIn(0, 29) + 1) / 10f
        fun step(strength: Float) = ((strength * 10f).roundToInt() - 1).coerceIn(0, 29)
    }
}

/** Requested offsets for the current burst length. Actual values are reported after capture. */
internal data class LucidHdrText(val line: String, val note: String, val tile: String) {
    val full: String get() = if (note.isBlank()) line else line + "\n" + note

    companion object {
        /** Keep the EV labels and explanation tied to the same effective burst size. */
        fun choice(mode: LkrHdrMode, frames: Int): String {
            val label = of(mode,frames)
            val summary = when {
                mode == LkrHdrMode.OFF -> "Same exposure for every frame. Bright areas may clip."
                frames < 3 -> "Needs at least 3 frames."
                mode == LkrHdrMode.AUTO -> "The camera chooses exposures for the scene."
                mode == LkrHdrMode.HIGHLIGHTS -> {
                    val count = Lucid.shortCount(frames)
                    "${frames - count} standard exposures and " +
                        (if (count == 1) "one short frame." else "$count short frames.") +
                        " No long exposure. Less motion blur, potentially grainier shadows."
                }
                frames == 3 && mode == LkrHdrMode.X9U ->
                    "One short exposure. Very bright areas may still clip."
                frames == 3 -> "One short exposure. Use 4 or more frames for additional exposures."
                mode == LkrHdrMode.X9U -> "One long exposure for shadows. Very bright windows may still clip."
                mode == LkrHdrMode.WINDOW -> "${frames - Lucid.shortCount(frames) - 1} standard exposures. One long exposure for shadows and an extra stop for bright windows."
                frames == 4 -> "Extreme highlights. No long exposure for shadows at 4 frames."
                else -> "Extreme highlights. Fewer normal frames can increase noise. Adds +1.5 EV up to 125 ms, which can blur moving subjects."
            }
            return label.line + "\n" + summary
        }

        private fun ev(v: Float) = (if (v > 0) "+" else "") + v.toString().removeSuffix(".0")

        fun of(mode: LkrHdrMode, frames: Int): LucidHdrText {
            if (mode == LkrHdrMode.OFF) return LucidHdrText("Off · 0 EV", "", "EV BRACKET\nOFF")
            val title = mode.label
            if (frames < 3) return LucidHdrText("$title · 0 EV", "Needs at least 3 frames", "EV BRACKET\n0 EV")
            if (mode == LkrHdrMode.AUTO) {
                val choices = (LkrHdrDecision.SHORT_EVS.take(frames - 2) + LkrHdrDecision.LONG_EV)
                    .joinToString(" / ") { ev(it) }
                return LucidHdrText("Auto · ZSL Mode only", "$choices EV as needed", "EV BRACKET\nAUTO ZSL")
            }
            // The same planner drives capture and the labels. Maximum's long frame is conditional.
            fun stops(longFits: Boolean) = LkrHdrDecision.decide(mode, null, 0.0, longFits, frames).evs
            val fixed = stops(false)
            val canAddLong = mode == LkrHdrMode.ON && stops(true).size > fixed.size
            val note = when {
                mode == LkrHdrMode.HIGHLIGHTS -> "${frames - fixed.size} × 0 EV · ${fixed.size} × -3 EV · No long exposure"
                canAddLong -> ev(LkrHdrDecision.LONG_EV) + " EV if shutter time allows"
                else -> ""
            }
            val steps = if (mode.grouped) Lucid.capture(fixed) else fixed
            val offsets = if (mode == LkrHdrMode.X9U && steps.size >= 2) "±2"
                else steps.distinct().joinToString(" / ") { ev(it) }
            val shortTitle = if (mode == LkrHdrMode.HIGHLIGHTS) "${fixed.size} SHORT" else title.uppercase(Locale.ROOT)
            val tileOffsets = offsets.replace(" ", "")
            return LucidHdrText("$title · $offsets EV", note, "$shortTitle\n$tileOffsets EV")
        }
    }
}
