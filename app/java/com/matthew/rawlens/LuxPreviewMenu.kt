// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.graphics.Rect

/** Snapshot before opening full-screen settings. Use the same even-quad
 * geometry as the renderer, distinct from the final Surface buffer. */
internal class LuxPreviewMenu(
    val rawWidth: Int = 0, val rawHeight: Int = 0,
    val displayWidth: Int = 0, val displayHeight: Int = 0,
    val gpu: Boolean = false, val native: Boolean = true,
    val bgu: Boolean = false, val crop: Rect? = null,
    private val lastGrid: String? = null
) {
    companion object {
        fun capture(host: MainActivity): LuxPreviewMenu {
            val vf = host.controller.vfSnapshot() ?: return LuxPreviewMenu()
            val bgu = vf.engine == VfEngineMode.BGU || vf.engine == VfEngineMode.BGU_CPU
            val surface = host.findViewById<RawViewfinder>(R.id.rawViewfinder)
            val actual = if (vf.vfWidth > 0 && vf.vfHeight > 0) "${vf.vfWidth} × ${vf.vfHeight}" else null
            return LuxPreviewMenu(vf.rawWidth,vf.rawHeight,surface?.width ?: 0,surface?.height ?: 0,
                vf.gpu, surface?.nativePreviewAvailable ?: (maxOf(vf.vfWidth,vf.vfHeight) > VfResolution.CPU_MAX),
                bgu, surface?.previewCropForMenu, actual)
        }
    }

    /** Normal photo targets, before temporary recording, thermal and system caps. */
    fun grid(preset: Int, saver: Boolean = false): String? {
        if (rawWidth < 2 || rawHeight < 2) return null
        if (bgu && !saver) return null // BGU adjusts its guide at run time.
        val edge = LuxPreviewDetail.renderEdge(preset,saver,false)
        val linear = LuxPreviewDetail.linearEdge(rawWidth,rawHeight,edge,!saver)
        val g = RawPreviewGeometry.quadGeometry(rawWidth,rawHeight,crop,linear)
        val useFull = gpu || bgu || (native && edge == VfResolution.MAX &&
            (LuxPreviewDetail.nativeCells(g,true,2,true) || LuxPreviewDetail.appSaverCells(g,saver,2,true)))
        val out = if (useFull) g else RawPreviewGeometry.quadGeometry(
            rawWidth,rawHeight,crop,minOf(edge,VfResolution.CPU_MAX))
        return "${out.width} × ${out.height}"
    }

    fun display(preset: Int, saver: Boolean = false): String? {
        if (bgu || displayWidth <= 0 || displayHeight <= 0) return null
        val edge = LuxPreviewDetail.renderEdge(preset,saver,false)
        val size = VfPresentSize.forLayout(displayWidth,displayHeight,LuxPreviewDetail.presentEdge(edge,false,saver))
        return "${size.width} × ${size.height}"
    }

    fun label(preset: Int, saver: Boolean = false): String {
        val title = if (saver) "Battery saver" else LuxPreviewDetail.label(preset)
        val preview = grid(preset,saver)?.let { " · $it" } ?: if (bgu) " · Auto (BGU)" else ""
        val buffer = display(preset,saver)?.let { "\nDisplay $it" }.orEmpty()
        return title + preview + buffer
    }

    private fun saverSize() = grid(VfResolution.MAX,true)
    fun saverDescription(): String {
        val size = saverSize()?.let { " to $it" }.orEmpty()
        return "Lowers viewfinder resolution$size and limits peak CPU load during merging. Photo resolution stays the same. Uses Original RAW to skip CRAW compression. New bursts need more temporary storage."
    }

    fun hint(saver: Boolean): String = when {
        saver -> "Battery saver sets the RAW preview" + (saverSize()?.let { " to $it" } ?: " automatically") +
            ". Turn it off at the top of General to change this setting."
        bgu -> "BGU adjusts the preview automatically." + (lastGrid?.let { " Last preview · $it" } ?: "")
        rawWidth < 2 || rawHeight < 2 -> "Open Settings after the RAW preview starts to see sizes for this lens."
        else -> "RAW preview and display buffer for this lens. Power saving or a busy camera may reduce them. Photo size is unchanged."
    }

    fun choose(host: MainActivity, current: Int, select: (Int) -> Unit) {
        val choices = VfResolution.OPTIONS
        val panel = LuxPanel(host,"Preview resolution").selectAction(choices.indexOf(current))
        for (choice in choices) {
            panel.action(label(choice)) {
                if (choice != current) select(choice)
            }
        }
        panel.action("Cancel").show()
    }
}
