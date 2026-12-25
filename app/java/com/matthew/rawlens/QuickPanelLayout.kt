// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/** Align a whole panel to the viewfinder, including scroll direction and
 * touch coordinates. Its physical bottom edge stays above the capture row. */
internal object QuickPanelLayout {
    fun place(panel: View, rotation: Float, manual:Boolean=false) {
        val params = panel.layoutParams as? FrameLayout.LayoutParams ?: return
        val root = panel.parent as? ViewGroup ?: return
        if (root.width<=0 || root.height<=0) return
        fun dp(n:Int)=(n*panel.resources.displayMetrics.density+.5f).toInt()
        val quarter=rotation.toInt()%180!=0
        val available=root.height-params.bottomMargin-params.topMargin-root.paddingTop-root.paddingBottom
        val w=if (quarter) minOf(dp(500),available.coerceAtLeast(1)) else ViewGroup.LayoutParams.MATCH_PARENT
        val h=if (quarter && !manual) minOf(dp(300),(root.width-dp(32)).coerceAtLeast(1))
            else ViewGroup.LayoutParams.WRAP_CONTENT
        val gravity=Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        if (params.width!=w || params.height!=h || params.gravity!=gravity) {
            params.width=w
            params.height=h
            params.gravity=gravity
            panel.layoutParams=params
        }
        panel.rotation=rotation
        panel.translationY=if(quarter) (panel.height-w)/2f else 0f
        val right=(rotation.toInt()%360+360)%360==270
        val side=((root.width-panel.height)/2-dp(60)).coerceAtLeast(0)
        panel.translationX=if (manual && quarter) (if(right) side else -side).toFloat() else 0f
    }
}
