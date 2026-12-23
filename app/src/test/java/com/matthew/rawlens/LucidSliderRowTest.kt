// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.app.Activity
import android.content.res.Resources
import android.util.DisplayMetrics
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.*

/** Run the actual row builder and SettingsKit pass with stand-ins for Android views.
 * This catches a layout bug in which the current amount was sent to the help popup. */
class LucidSliderRowTest {
    @Test fun bothReadoutsStayInTheRowAndTrackSavedAndRejectedChanges() {
        val a = mock(Activity::class.java)
        val res = mock(Resources::class.java)
        `when`(a.resources).thenReturn(res)
        `when`(res.displayMetrics).thenReturn(DisplayMetrics().apply { density = 2f })
        val page = mock(LinearLayout::class.java)
        val kit = SettingsKit(a,page) { _,_ -> }
        for (kind in LucidDenoise.entries) {
            var progress = 0
            var saved = kind.home
            var reject = false
            mockConstruction(LinearLayout::class.java).use {
                mockConstruction(TextView::class.java).use { texts ->
                    mockConstruction(SettingsSlider::class.java) { view, _ ->
                        doAnswer { progress = it.getArgument<Int>(0); null }.`when`(view).progress = anyInt()
                        doAnswer { progress }.`when`(view).progress
                    }.use { sliders ->
                        val control = kit.lucidSlider(kind, saved) {
                            if (!reject) saved = it
                            saved
                        }
                        val slider = sliders.constructed().single()
                        val title = texts.constructed().first()
                        val readout = texts.constructed().last()
                        `when`(page.childCount).thenReturn(1)
                        `when`(page.getChildAt(0)).thenReturn(control)
                        val children = mockingDetails(control).invocations.filter { it.method.name == "addView" }
                            .map { it.arguments[0] as View }
                        assertEquals(slider, children.last())
                        `when`(control.orientation).thenReturn(LinearLayout.VERTICAL)
                        `when`(control.childCount).thenReturn(children.size)
                        children.forEachIndexed { index, child ->
                            `when`(control.getChildAt(index)).thenReturn(child)
                        }
                        kit.polish()
                        verify(title).text = kind.title
                        verify(readout).text = kind.valueText(saved)
                        verify(readout,never()).visibility = View.GONE
                        verify(control,never()).visibility = View.GONE
                        val listener = mockingDetails(slider).invocations.single {
                            it.method.name == "setOnSettingsSliderChangeListener"
                        }.arguments.single() as SettingsSlider.OnSettingsSliderChangeListener
                        // The chroma default is also its maximum. Count drag events separately.
                        clearInvocations(readout)
                        progress = kind.lastStep
                        listener.onProgressChanged(slider, progress, true)
                        verify(readout).text = kind.valueText(progress)
                        listener.onStopTrackingTouch(slider)
                        assertEquals(kind.lastStep, saved)
                        reject = true
                        progress = 0
                        listener.onProgressChanged(slider, progress, true)
                        listener.onStopTrackingTouch(slider)
                        assertEquals(kind.lastStep, progress)
                        verify(readout,times(3)).text = kind.valueText(kind.lastStep)
                    }
                }
            }
        }
    }
    @Test fun switchHintRemainsVisibleAndTheWholeRowCanToggle() {
        val a = mock(Activity::class.java)
        val res = mock(Resources::class.java)
        `when`(a.resources).thenReturn(res)
        `when`(res.displayMetrics).thenReturn(DisplayMetrics().apply { density = 2f })
        val page = mock(LinearLayout::class.java)
        val kit = SettingsKit(a,page) { _,_ -> }
        for (initial in listOf(false, true)) {
            val label = if (initial) "Less ghosting in S mode" else "Battery saver"
            val hint = if (initial) "Shutter priority (S)" else LuxMergeTiming.EXAMPLE
            var saved = initial
            mockConstruction(LinearLayout::class.java).use {
                mockConstruction(TextView::class.java).use { texts ->
                    mockConstruction(SettingsSwitch::class.java).use { switches ->
                        val row = kit.luxSwitch(label,hint,initial) { saved = it }
                        val control = switches.constructed().single()
                        `when`(page.childCount).thenReturn(1)
                        `when`(page.getChildAt(0)).thenReturn(row)
                        `when`(row.orientation).thenReturn(LinearLayout.HORIZONTAL)
                        `when`(row.isClickable).thenReturn(true)
                        kit.polish()
                        verify(texts.constructed().first()).text = label
                        verify(texts.constructed().last()).text = hint
                        verify(texts.constructed().last(), never()).visibility = View.GONE
                        verify(control).isChecked = initial
                        verify(control).contentDescription = "$label. $hint"
                        val tap = mockingDetails(row).invocations.single {
                            it.method.name == "setOnClickListener"
                        }.arguments.single() as View.OnClickListener
                        tap.onClick(row)
                        verify(control).performClick()
                        val changed = mockingDetails(control).invocations.single {
                            it.method.name == "setOnCheckedChangeListener"
                        }.arguments.single() as android.widget.CompoundButton.OnCheckedChangeListener
                        changed.onCheckedChanged(control,!initial)
                        assertEquals(!initial,saved)
                    }
                }
            }
        }
    }
}
