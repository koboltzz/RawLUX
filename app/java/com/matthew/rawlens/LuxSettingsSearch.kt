// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.util.Locale

/** Static labels, never invoke a page builder or a setting listener while typing.
 * Resolve the live control (including dynamic suffixes) only when selected. */
internal object LuxSettingsSearch {
    data class Hit(val page:Int,val title:String,val section:Boolean=false) {
        val key=normalize(title)
    }
    fun normalize(s:String)=s.lowercase(Locale.ROOT).replace("×","x").filter { it.isLetterOrDigit() }
    private val rows=buildList {
        fun addRows(page:Int,names:String) = names.split('|').forEach { add(Hit(page,it)) }
        addRows(0,"Battery saver|CRAW Live v2|Pause camera while in Settings|Shutter sound|Vibration strength|Shutter button vibration|RAW capture|DNG sensor calibration|Vendor keys|DNG writer backend|DNG compression|Lossless compression for linear DNGs|Viewfinder|Preview resolution|Steady viewfinder|Camera shake warning|RAW camera streams|Physical camera compatibility|Always use ISP preview|Exposure overlay|RAW meter|Gestures|Swipe on the viewfinder opens panels|Focus peaking|Focus magnifier|Peaking color|Save GPS location|Backup & restore|Import from previous RawLUX|Export settings to JSON|Import settings from JSON")
        addRows(1,"Photo LUT|Tone mapper|NTRL render exposure|NTRL highlights|NTRL shadows|NTRL midtones|NTRL contrast|NTRL saturation|NTRL vibrance|NTRL whites|NTRL blacks|Adaptive Highlights|AgX look|AgX purity boost|AgX contrast|AgX saturation|Adaptive development exposure|AgX profile|Black & white|Portrait background blur|Portrait aperture|Cat's-eye bokeh|Active D-Lighting|Highlight reconstruction|Demosaic|False-color suppression|Purple defringe|Reset shadow and highlight adjustments|50 MP RAW|Quad Resolution RAW|Full-resolution RAW|RAW ImageReader usage|Develop DNGs|Binning|Remove hot pixels in merges|Clear hot-pixel maps")
        addRows(2,"Recording monitor|RAW video crop|Record encoded video|Encoded Video crop|Output profile|Frame rate|Resolution|Codec|HEVC bit depth|HEVC 10-bit bitrate|APV quality|Demosaic|Monitoring & LUTs|Choose S-Log3 LUT|Import LUT|Selected LUT intensity|Remove imported LUT|Bake LUT into S-Log3 recordings|Video sound|RAW frame rate|Compression|Binning|DCT denoise|Save Gyroflow file|Lock exposure on record|Lock white balance on record|Lock focus on record|Stabilization|Stabilized output|Choose recording folder|Recover older RAW recordings")
        addRows(3,"Auto Highlight|Manual EV brackets|Extended shutter range|White balance trim|Auto white balance taste|Program AE|RAW-driven Program AE|ETTR|RAW-measured single exposure|Highlight headroom|ISO ceiling|RAW HDR|Two-exposure capture|Face-priority AF/AE|AF-C with focus point")
        addRows(4,"Burst length|Separate DNG brackets|Wide bracket|LK-R test bracket|Offline burst merges|Save bursts for later merging|RAW buffering in ZSL Mode|Top up with fresh frames|Burst gyro sidecars|Choose photo folder")
        addRows(5,"Local noise reduction|RawLUX · Last LK-R merge|Less ghosting in Shutter Mode|MFSR|S.3 artefact rejection|Zipper artefact correction|Rexturation detail|Green fit at 1×|Green fit at 2×|Learned merge kernels|Fast alignment|RT capture sharpening|Experimental two-band reconstruction|Learned noise model|2× super-resolution|Show MFSR Lab|LK-R base denoise|Adaptive denoise for 2× SR|Rebuild blown highlights|Burst around shutter press|Show expert tuning (LK-R Lab)|HDR+ merge|Auto strength")
        addRows(6,"Enable RAW denoise|Denoiser|Enable capture sharpening|Sharpening strength")
        addRows(8,"Performance diagnostics|Copy lens measurements|Camera2 debug overlay|RAW viewfinder debug overlay|Compare preview power|Gyro-assisted sharpness|Motion deblur|Adaptive RAW protection|0 EV color check|Save app logs|Share latest log")
        addRows(9,"What’s new|App information|Licenses|Open-source notices")
        addRows(10,"File format|JPEG quality|JPEG chroma subsampling|Chroma denoise|Directional chroma denoise|Luma denoise|Edge sharpening|Edge color cleanup|Ultra HDR JPEG|Local highlight compression|Clipping protection|Display P3 JPEG|JPEG XL")
        addRows(11,"Lens to configure|Program exposure|Show brightness targets|Scene brightness|Reset brightness targets|Metering")
    }
    fun find(text:String,pages:List<String>):List<Hit> {
        val q = normalize(text)
        if(q.isEmpty()) return emptyList()
        return (pages.mapIndexed { i,s -> Hit(i,s,true) } + rows)
            .filter { it.key.contains(q) ||
                (it.title == "AgX profile" && ("rawluxcalibratedoppox9u".contains(q) ||
                    "agxbase".contains(q) || "restoreagx".contains(q))) ||
                (it.title == "Shutter button vibration" && "photovibration".contains(q)) ||
                (it.title == "CRAW Live v2" && "originalrawqueue".contains(q)) ||
                (it.title == "Performance diagnostics" && "collectlensmeasurements".contains(q)) || (it.title == "Edge sharpening" && "contoursharpening".contains(q)) }
            .sortedBy { when { it.key==q -> 0; it.key.startsWith(q) -> 1; else -> 2 } }
    }
    fun locate(root: View,hit:Hit):View? {
        if(root.visibility!=View.VISIBLE) return null
        if(root is TextView && root.tag!="settings-description" && normalize(root.text.toString()).startsWith(hit.key)) return root
        if(root is ViewGroup) for(i in 0 until root.childCount)
            locate(root.getChildAt(i),hit)?.let { return it }
        return null
    }
}
