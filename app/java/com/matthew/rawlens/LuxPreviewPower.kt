// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** The settings window can be the only visible window and can pause the camera.
 * Keep preflight errors there and mount the progress UI on the camera activity
 * before dismissing Settings. Only the final report uses a dialog. */
internal class LuxPreviewPower(private val host: MainActivity) {
    private val battery by lazy { host.getSystemService(BatteryManager::class.java) }
    private val power by lazy { host.getSystemService(PowerManager::class.java) }
    private val prefs by lazy { host.getSharedPreferences("rawlux_local_power_test",0) }
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var screen: FrameLayout? = null
    private lateinit var heading: TextView
    private lateinit var detail: TextView
    private lateinit var bar: ProgressBar
    private var previousBrightness = -1f
    private var cameraId: String? = null
    private var started = 0L
    private var focusLostAt = 0L
    private var tick = 0
    private var samples = LuxPowerSamples()
    private var normalSize = ""
    private var saverSize = ""
    private var inputFps = 0f
    private var activeFormat = ""
    private var pendingMessage: String? = null
    val running get() = screen != null

    fun addControls(page: SettingsPage) {
        val kit = page.kit
        val content = page.content
        content.addView(kit.sectionTitle("Viewfinder test"))
        val help = kit.inlineHint("One tap starts a 100 s test at 40% screen brightness. Unplug the phone and keep the camera still. No photos are taken.")
        content.addView(help)
        val go = kit.settingsButton("Compare preview power", true).apply {
            isSingleLine = false
            minimumHeight = kit.dp(54)
            setOnClickListener {
                if (running) return@setOnClickListener
                val blocker = problem()
                if (blocker != null) {
                    // Feedback stays in the tapped row even if it is at the bottom of a short screen.
                    text = "Can’t start\n$blocker\nTap to retry"
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                    return@setOnClickListener
                }
                text = "Opening viewfinder…"
                start(page)
            }
        }
        // Keep the action distinct from the ordinary text rows formatted by SettingsKit.polish().
        content.addView(FrameLayout(host).apply {
            val pad = kit.dp(12)
            setPadding(pad,kit.dp(6),pad,pad)
            addView(go,FrameLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT))
        })
        prefs.getString("interrupted",null)?.let { content.addView(kit.inlineHint(it)) }
        prefs.getString("last",null)?.let {
            content.addView(kit.sectionTitle("Last comparison"))
            content.addView(kit.inlineHint(it).apply { setTextColor(host.getColor(R.color.text_primary)) })
        }
    }

    private fun plugged(): Boolean {
        val manager = battery
        if (runCatching { manager?.isCharging }.getOrNull() == true) return true
        // Some devices do not implement BATTERY_PROPERTY_STATUS. A missing value
        // must not prevent a comparison or be mistaken for a charging battery.
        return runCatching {
            val status = host.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            (status?.getIntExtra(BatteryManager.EXTRA_PLUGGED,0) ?: 0) > 0 ||
                manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS) == BatteryManager.BATTERY_STATUS_CHARGING
        }.getOrDefault(false)
    }

    private fun current(): Int? = runCatching {
        battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)?.takeIf { LuxPowerSamples.validCurrent(it) }
    }.getOrNull()

    private fun problem(): String? = when {
        !host.activityResumed -> "Return to RawLUX to start."
        host.vfResolution != VfResolution.MAX && !LkrTuning.prefs(host).getBoolean(X9uPolicy.SAVER,false) ->
            "Choose High under General → Viewfinder → Preview resolution."
        host.isVideoMode || host.videoRecording -> "Switch to Photo mode first."
        host.ispPreviewAlways() -> "Turn off Always use ISP preview in General."
        power?.isPowerSaveMode == true -> "Turn off Android power saving for the comparison."
        (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE -> "Let the phone cool down first."
        MergeGpuQuiet.active || MergeGpuQuiet.light || RawLuxProgress.read() != null -> "Wait for all merges to finish."
        plugged() -> "Unplug the phone to measure discharge current."
        else -> null
    }

    private fun display() {
        val cover = FrameLayout(host).apply {
            isClickable = true
            keepScreenOn = true
        }
        fun dp(n: Int) = (n * host.resources.displayMetrics.density).roundToInt()
        fun line(size: Float, color: Int) = TextView(host).apply {
            gravity = Gravity.CENTER
            textSize = size
            setTextColor(host.getColor(color))
            setPadding(0,dp(6),0,dp(6))
        }
        val panel = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.quick_panel)
            setPadding(dp(16),dp(10),dp(16),dp(16))
            heading = line(18f,R.color.accent)
            addView(heading)
            bar = ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal).apply {
                max = LuxPowerSamples.SECONDS
                isIndeterminate = true
            }
            addView(bar,LinearLayout.LayoutParams(MATCH_PARENT,dp(12)))
            detail = line(15f,R.color.text_primary)
            addView(detail)
            addView(Button(host).apply {
                RawLensUi.styleButton(this,false)
                text = "Stop comparison"
                setOnClickListener { stop() }
            })
        }
        val width = (host.window.decorView.width.takeIf { it > 0 } ?: host.resources.displayMetrics.widthPixels)
        cover.addView(panel,FrameLayout.LayoutParams(minOf(dp(390),maxOf(dp(220),width-dp(32))),WRAP_CONTENT,Gravity.CENTER))
        screen = cover
        host.addContentView(cover,FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT))
        heading.text = "Starting preview comparison"
        detail.text = "Waiting for the camera…\nHigh and Saver · 100 s"
    }

    private fun start(page: SettingsPage) {
        display()
        previousBrightness = host.window.attributes.screenBrightness
        host.window.attributes = host.window.attributes.apply { screenBrightness=.4f }
        tick = 0
        cameraId = null
        focusLostAt = 0L
        inputFps = 0f
        normalSize = ""
        saverSize = ""
        pendingMessage = null
        samples = LuxPowerSamples()
        prefs.edit().putString("interrupted","The previous comparison did not finish. Tap above to retry.").apply()
        host.applyLuxSaver(false)
        started = SystemClock.elapsedRealtime()
        // The existing dismissal callback restarts the camera, including the
        // common case where Pause camera in settings is enabled.
        page.dialog.dismiss()
        handler.postDelayed(check,250L)
    }

    fun stop() = finish("Comparison stopped. Your brightness and preview settings have been restored.")
    fun pause() = finish("Comparison interrupted when RawLUX left the foreground.")

    private fun finish(text: String, completed: Boolean = false) {
        val cover = screen ?: return
        screen = null
        handler.removeCallbacks(check)
        (cover.parent as? android.view.ViewGroup)?.removeView(cover)
        host.window.attributes = host.window.attributes.apply { screenBrightness = previousBrightness }
        host.applyLuxSaver()
        val whenRun = DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date())
        if (completed) {
            prefs.edit().remove("interrupted").putString("last","$whenRun\n$text").apply()
        } else {
            prefs.edit().putString("interrupted","$whenRun · $text").apply()
        }
        pendingMessage = text
        onFocus()
    }

    /** Do not stack a report behind another window. Keep it until we regain focus. */
    fun onFocus(): Boolean {
        if (running) return true
        val text = pendingMessage ?: return false
        if (host.activityResumed && !host.isDestroyed && !host.isFinishing &&
            host.settingsDialog == null && host.hasWindowFocus()) {
            pendingMessage = null
            LuxPanel(host,"Preview comparison").body(text).action("Done").show()
        }
        return true
    }

    private fun report(): String {
        val rates = samples.rates() ?: return "Too few preview frames for a comparison."
        val values = samples.result()
        fun row(label: String, size: String, fps: Double, ma: Double?) =
            "$label · $size\n" + String.format(Locale.US,"%.1f FPS",fps) +
                if (ma != null) " · ${ma.roundToInt()} mA" else ""
        val note = when {
            values == null -> "Current unavailable or too few varying readings. Only FPS could be compared."
            !values.consistent -> "The two passes show no clear difference in current."
            else -> String.format(Locale.US,"Saver changed total phone current by %+.1f%%.",values.difference)
        }
        return row("High",normalSize,rates.high,values?.high) + "\n\n" +
            row("Saver",saverSize,rates.saver,values?.saver) + "\n\n" + note +
            if (values == null) "" else " Includes the screen and background apps."
    }

    private val check: Runnable = object: Runnable {
        override fun run() {
            if (!running) return
            if (!host.activityResumed) return pause()
            val now = SystemClock.elapsedRealtime()
            val warming = cameraId == null
            val focused = host.settingsDialog == null && host.hasWindowFocus()
            if (!focused && !warming) {
                if (focusLostAt == 0L) focusLostAt = now
                if (now-focusLostAt >= 3000L) return finish("Comparison interrupted. Keep RawLUX visible for the full test.")
                detail.text = "Waiting for RawLUX to regain focus…"
                handler.postDelayed(this,250L)
                return
            }
            focusLostAt = 0L
            problem()?.let { return finish(it) }
            val vf = if (focused) host.controller.vfSnapshot() else null
            val id = host.controller.activeCameraId()
            if (vf == null || vf.starved || !vf.glActive || id == null ||
                !vf.inputFps.isFinite() || vf.inputFps<=0f || !vf.fps.isFinite() || vf.fps<=0f) {
                if (warming && now-started < 20000L) {
                    detail.text = "Waiting for live RAW frames…\n${(now-started)/1000} / 20 s"
                    handler.postDelayed(this,250L)
                    return
                }
                return finish("No stable RAW preview. Check the lens and camera permissions. Turn off Always use ISP preview in General.")
            }
            val edge = maxOf(vf.vfWidth,vf.vfHeight)
            if (warming) {
                cameraId = id
                activeFormat = vf.sensorFormat
                bar.isIndeterminate = false
            }
            if (id!=cameraId || vf.sensorFormat!=activeFormat || maxOf(vf.rawWidth,vf.rawHeight) !in 3800..4320) {
                return finish("Use one lens with a 4K RAW stream for the whole test.")
            }
            val block = tick / LuxPowerSamples.BLOCK
            val saver = LuxPowerSamples.saving(block)
            val index = tick % LuxPowerSamples.BLOCK
            if (index == 0) host.applyLuxSaver(saver)
            val size = "${vf.vfWidth} × ${vf.vfHeight}"
            val value = current()
            if (index >= LuxPowerSamples.SETTLE) {
                if (if (saver) edge !in 920..1080 else edge !in 1800..2160) {
                    return finish("Unexpected preview size $size. Check High and let the phone cool before retrying.")
                }
                if (saver) saverSize = size else normalSize = size
                // Ignore the camera's initial rate while auto-exposure settles.
                if (inputFps <= 0f) inputFps = vf.inputFps
                if (abs(vf.inputFps-inputFps) > inputFps*.25f)
                    return finish("The input frame rate changed too much. Keep the scene and light steady.")
                if (!samples.sample(block,value,vf.fps)) return finish("Unable to record a valid preview sample.")
            }
            val label = if(saver) "Saver" else "High"
            val ma = if(value==null) "Current unavailable" else "${(-value/1000f).roundToInt()} mA"
            heading.text = "$label · ${block+1}/4 · ${LuxPowerSamples.SECONDS-tick} s left"
            bar.progress = tick
            detail.text = "$size · " + String.format(Locale.US,"%.1f FPS",vf.fps) + "\n$ma"
            tick++
            if (tick >= LuxPowerSamples.SECONDS) finish(report(),completed=true)
            else handler.postDelayed(this,1000L)
        }
    }
}
