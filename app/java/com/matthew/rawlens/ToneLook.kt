// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.SharedPreferences
import kotlin.math.ln
import kotlin.math.pow

/**
 * Per-mapper look controls for Sigmoid and ACES 2.0. The defaults are neutral:
 * Sigmoid reproduces darktable's sigmoid defaults, and ACES is left unchanged.
 */
data class ToneLookSettings(
    /** darktable sigmoid "contrast" (middle_grey_contrast). */
    val sigmoidContrast: Float = 1.5f,
    /** darktable sigmoid "skew" (contrast_skewness), -1..1. */
    val sigmoidSkew: Float = 0f,
    /** darktable "target white" as a display-linear fraction (1 = 100 %). */
    val sigmoidWhite: Float = 1f,
    /** darktable "target black" as a display-linear fraction (0.000152 = 0.0152 %). */
    val sigmoidBlack: Float = 0.000152f,
    /** darktable "preserve hue", 0..1 (RGB ratio processing). */
    val sigmoidHue: Float = 1f,
    /** Display-linear chroma scale after sigmoid (colour balance rgb's role in darktable). */
    val sigmoidColorfulness: Float = 1f,
    val acesExposureEv: Float = 0f,
    val acesContrast: Float = 1f,
    val acesSaturation: Float = 1f,
    /** Full OpenDRT v1.1.0 parameter set (used when the tone mapper is OpenDRT). */
    val openDrt: OpenDrtSettings = OpenDrtSettings(),
    val ntrlExposureEv: Float = 0f,
    val ntrlContrast: Float = 1f,
    val ntrlSaturation: Float = 1f,
    val ntrlHighlights: Float = 0f,
    val ntrlShadows: Float = 0f,
    val ntrlMidtones: Float = 0f,
    val ntrlVibrance: Float = 0f,
    val ntrlWhites: Float = 0f,
    val ntrlBlacks: Float = 0f
) {
    fun resetLegacy() = ToneLookSettings(openDrt = openDrt, ntrlExposureEv = ntrlExposureEv,
        ntrlContrast = ntrlContrast, ntrlSaturation = ntrlSaturation,
        ntrlHighlights = ntrlHighlights,
        ntrlShadows = ntrlShadows,
        ntrlMidtones = ntrlMidtones,
        ntrlVibrance = ntrlVibrance,
        ntrlWhites = ntrlWhites,
        ntrlBlacks = ntrlBlacks)

    fun bounded(): ToneLookSettings {
        fun b(v: Float, lo: Float, hi: Float, d: Float) = v.takeIf(Float::isFinite)?.coerceIn(lo, hi) ?: d
        return ToneLookSettings(
            b(sigmoidContrast, 0.5f, 4f, 1.5f), b(sigmoidSkew, -1f, 1f, 0f),
            b(sigmoidWhite, 0.5f, 1f, 1f), b(sigmoidBlack, 0f, 0.02f, 0.000152f),
            b(sigmoidHue, 0f, 1f, 1f), b(sigmoidColorfulness, 0f, 2f, 1f),
            b(acesExposureEv, -2f, 2f, 0f), b(acesContrast, 0.5f, 1.5f, 1f), b(acesSaturation, 0f, 2f, 1f),
            openDrt.bounded(),
            b(ntrlExposureEv, -2f, 2f, 0f), b(ntrlContrast, 0.5f, 1.5f, 1f), b(ntrlSaturation, 0f, 2f, 1f),
            b(ntrlHighlights,-1f,1f,0f),
            b(ntrlShadows,-1f,1f,0f),
            b(ntrlMidtones,-1f,1f,0f),
            b(ntrlVibrance,-1f,1f,0f),
            b(ntrlWhites,-1f,1f,0f),
            b(ntrlBlacks,-1f,1f,0f)
        )
    }

    fun save(editor: SharedPreferences.Editor): SharedPreferences.Editor = bounded().let {
        editor.putFloat(K_SC, it.sigmoidContrast).putFloat(K_SS, it.sigmoidSkew)
            .putFloat(K_SW, it.sigmoidWhite).putFloat(K_SB, it.sigmoidBlack)
            .putFloat(K_SH, it.sigmoidHue).putFloat(K_SCF, it.sigmoidColorfulness)
            .putFloat(K_AE, it.acesExposureEv).putFloat(K_AC, it.acesContrast).putFloat(K_AS, it.acesSaturation)
            .putFloat("tone_ntrl_ev", it.ntrlExposureEv).putFloat("tone_ntrl_contrast", it.ntrlContrast)
            .putFloat("tone_ntrl_saturation", it.ntrlSaturation)
            .putFloat("tone_ntrl_highlights",it.ntrlHighlights)
            .putFloat("tone_ntrl_shadows",it.ntrlShadows)
            .putFloat("tone_ntrl_midtones",it.ntrlMidtones)
            .putFloat("tone_ntrl_vibrance",it.ntrlVibrance)
            .putFloat("tone_ntrl_whites",it.ntrlWhites)
            .putFloat("tone_ntrl_blacks",it.ntrlBlacks)
            .also { e -> it.openDrt.save(e) }
    }

    companion object {
        private const val K_SC = "tone_sigmoid_contrast"
        private const val K_SS = "tone_sigmoid_skew"
        private const val K_SW = "tone_sigmoid_white"
        private const val K_SB = "tone_sigmoid_black"
        private const val K_SH = "tone_sigmoid_hue"
        private const val K_SCF = "tone_sigmoid_colorfulness"
        private const val K_AE = "tone_aces_exposure"
        private const val K_AC = "tone_aces_contrast"
        private const val K_AS = "tone_aces_saturation"

        fun load(p: SharedPreferences): ToneLookSettings {
            val d = ToneLookSettings()
            return ToneLookSettings(
                p.getFloat(K_SC, d.sigmoidContrast), p.getFloat(K_SS, d.sigmoidSkew),
                p.getFloat(K_SW, d.sigmoidWhite), p.getFloat(K_SB, d.sigmoidBlack),
                p.getFloat(K_SH, d.sigmoidHue), p.getFloat(K_SCF, d.sigmoidColorfulness),
                p.getFloat(K_AE, d.acesExposureEv), p.getFloat(K_AC, d.acesContrast), p.getFloat(K_AS, d.acesSaturation),
                OpenDrtSettings.load(p), p.getFloat("tone_ntrl_ev", 0f),
                p.getFloat("tone_ntrl_contrast", 1f), p.getFloat("tone_ntrl_saturation", 1f),
                p.getFloat("tone_ntrl_highlights",0f),
                p.getFloat("tone_ntrl_shadows",0f),
                p.getFloat("tone_ntrl_midtones",0f),
                p.getFloat("tone_ntrl_vibrance",0f),
                p.getFloat("tone_ntrl_whites",0f),
                p.getFloat("tone_ntrl_blacks",0f)
            ).bounded()
        }
    }
}

/** Packs [ToneLookSettings] into `uniform vec4 u_tone_look[3]`, shared by stills and viewfinders. */
internal object ToneLook {
    const val UNIFORM = "u_tone_look"

    /**
     * [0] sigmoid magnitude, paper exposure, film fog, film power
     * [1] sigmoid paper power, hue preservation, colorfulness, highlight white level (log2)
     * [2] pre-map exposure gain, contrast, saturation (ACES 2.0; neutral otherwise), unused
     * [3..23] OpenDRT ([OpenDrt.pack])
     */
    fun values(settings: JpegOutputSettings): FloatArray {
        val r = settings.resolvedForPlatform()
        val t = r.toneLook.bounded()
        val p = SigmoidDisplayTransform.Params.of(t)
        val ntrl = r.toneMapper == PhotoToneMapper.NTRL
        val aces = r.toneMapper == PhotoToneMapper.ACES_2
        return floatArrayOf(
            // The six sigmoid lanes are unused by NTRL. Preserve lanes 7-10
            // for shared headroom and the existing B27 three-control transform.
            if (ntrl) t.ntrlHighlights else p.magnitude, if (ntrl) t.ntrlShadows else p.paperExposure,
            if (ntrl) t.ntrlMidtones else p.filmFog, if (ntrl) t.ntrlVibrance else p.filmPower,
            if (ntrl) t.ntrlWhites else p.paperPower, if (ntrl) t.ntrlBlacks else t.sigmoidHue,
            t.sigmoidColorfulness,
            (ln(r.highlightHeadroom.toDouble()) / ln(2.0)).toFloat(),
            if (ntrl) 2f.pow(t.ntrlExposureEv) else if (aces) 2f.pow(t.acesExposureEv) else 1f,
            if (ntrl) t.ntrlContrast else if (aces) t.acesContrast else 1f,
            if (ntrl) t.ntrlSaturation else if (aces) t.acesSaturation else 1f,
            0f
        ) + OpenDrt.pack(t.openDrt)
    }

    const val VEC4_COUNT = 3 + OpenDrt.VEC4_COUNT

    /** CPU twin of tl_pre (scopes, meters, tests). */
    fun pre(rgb: FloatArray, settings: JpegOutputSettings): FloatArray =
        pre(rgb, values(settings), settings.toneMapper == PhotoToneMapper.ACES_2 || settings.toneMapper == PhotoToneMapper.NTRL)

    /** [pre] with [values] already packed (hot loops such as the VF LUT bake). */
    fun pre(rgb: FloatArray, v: FloatArray, aces: Boolean): FloatArray {
        val lum = if (aces) ACES_LUM else REC2020_LUM
        val x = FloatArray(3) { rgb[it].coerceAtLeast(0f) * v[8] }
        val y = x[0] * lum[0] + x[1] * lum[1] + x[2] * lum[2]
        if (y <= 1e-7f) return x
        val yc = (.18 * (y / .18).pow(v[9].toDouble())).toFloat()
        return FloatArray(3) { (yc + (x[it] * yc / y - yc) * v[10]).coerceAtLeast(0f) }
    }

    private val ACES_LUM = floatArrayOf(.2722287f, .6740818f, .0536895f)
    private val REC2020_LUM = floatArrayOf(.2627f, .6780f, .0593f)

    val DEFAULT: FloatArray by lazy { values(JpegOutputSettings()) }

    /** Contrast in log2 around 0.18 and saturation around luminance, in the given space. */
    val glsl = """
uniform highp vec4 u_tone_look[24];
vec3 tl_pre(vec3 rgb, vec3 lum) {
    rgb = max(rgb, vec3(0.0)) * u_tone_look[2].x;
    float y = max(dot(rgb, lum), 0.0);
    if (y <= 1e-7) return rgb;
    float yc = 0.18 * pow(y / 0.18, u_tone_look[2].y);
    rgb *= yc / y;
    return max(vec3(yc) + (rgb - vec3(yc)) * u_tone_look[2].z, vec3(0.0));
}
vec3 tl_aces_pre(vec3 ap1) { return tl_pre(ap1, vec3(0.2722287, 0.6740818, 0.0536895)); }
""".trimIndent() + "\n" + OpenDrt.glsl
}
