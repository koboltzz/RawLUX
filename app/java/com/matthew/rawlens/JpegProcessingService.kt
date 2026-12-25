// SPDX-FileCopyrightText: 2026 RawLens contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.matthew.rawlens

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Keeps queued photo saves and merges active when their Activity goes into the background. */
class JpegProcessingService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var previous: LuxQueue.State? = null
    private var previousSaver = false
    private val prompt = LuxDiscardPrompt(RawLuxProgress.queue)
    private val instance = java.util.UUID.randomUUID().toString()
    private var previousActions: LuxDiscardPrompt.Ui? = null
    private fun actions() = prompt.ui(android.os.SystemClock.elapsedRealtime())
    private fun command(label: String, kind: String, state: LuxDiscardPrompt.Ui): Notification.Action {
        val destination = Intent(this,JpegProcessingService::class.java).apply {
            action = kind
            data = android.net.Uri.parse("rawlux://queue/$instance/${state.through}/${state.confirmation}")
        }
        val tap = PendingIntent.getService(this,0,destination,PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,R.drawable.ic_tune),label,tap)
            .apply {
                if (Build.VERSION.SDK_INT >= 31 && kind == LuxDiscardPrompt.DISCARD)
                    setAuthenticationRequired(true)
            }.build()
    }

    private fun handle(intent: Intent) {
        val parts = intent.data?.pathSegments ?: return
        if (parts.size != 3 || parts[0] != instance) return
        val id = parts[1].toLongOrNull() ?: return
        val token = parts[2].toLongOrNull() ?: return
        prompt.action(intent.action,id,token,android.os.SystemClock.elapsedRealtime())?.let {
            RawLuxProgress.requestDiscard(it)
        }
    }
    private fun mergeSaver(state: LuxQueue.State?) = state != null &&
        (state.saver ?: LkrTuning.prefs(this).getBoolean(X9uPolicy.SAVER, false))

    private val refresh = object : Runnable {
        override fun run() {
            val next = RawLuxProgress.read()
            val saver = mergeSaver(next)
            val controls = actions()
            if (next != previous || saver != previousSaver || controls != previousActions) {
                try {
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(next, saver, controls))
                    previousActions = controls
                    previous = next
                    previousSaver = saver
                } catch (failure: RuntimeException) {
                    Log.w(TAG, "Cannot refresh LK-R progress", failure)
                }
            }
            handler.postDelayed(this, 900L)
        }
    }
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        // The foreground-service timeout (~10 s from startForegroundService) kills the process
        // when it fires, so this acknowledgement is the first and only main-thread work here.
        // A rejected promotion (background start, service-type enforcement) stops the service
        // instead of crashing: development still finishes at background priority.
        if (!acknowledgeForeground()) return
        handler.postDelayed(refresh, 800L)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:jpeg-processing")
            // Bounded so a missed stop (background-start rejection races) can
            // never hold the device awake indefinitely; development of one
            // burst finishes far inside this.
            .apply { acquire(WAKELOCK_TIMEOUT_MS) }
        sampleDiagnosticsAsync("jpeg-service-created")
        DeviceImpactProbe.serviceStarted("jpeg")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every foreground start must be acknowledged, including a new start delivered
        // to an existing instance. A fast failed job can queue STOP before onCreate runs.
        if (intent?.data != null) handle(intent)
        acknowledgeForeground()
        if ((intent?.action == ACTION_STOP || intent?.data != null) && !ProcessingWork.active())
            stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        DeviceImpactProbe.serviceStopped("jpeg")
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        sampleDiagnosticsAsync("jpeg-service-destroyed")
        super.onDestroy()
    }

    /**
     * True once this start counts as foreground. Never throws: a rejected promotion stops the
     * service (cancelling the pending timeout) so a backgrounded save degrades instead of dying.
     */
    private fun acknowledgeForeground(): Boolean {
        return try {
            val controls = actions()
            val note = notification(controls = controls)
            previousActions = controls
            if (Build.VERSION.SDK_INT >= 35) {
                startForeground(NOTIFICATION_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    note,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, note)
            }
            true
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Foreground promotion rejected; developing without it", failure)
            stopSelf()
            false
        }
    }

    private fun sampleDiagnosticsAsync(label: String) {
        if (!MemoryLeakDiagnostics.collecting) return
        Thread({ MemoryLeakDiagnostics.sample(label) }, "jpeg-service-diag").apply {
            isDaemon = true
            start()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Merging and saving",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shown while RawLUX merges, develops and saves photos"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(
        state: LuxQueue.State? = RawLuxProgress.read(),
        saver: Boolean = mergeSaver(state),
        controls: LuxDiscardPrompt.Ui = actions()
    ): Notification {
        val activityIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            activityIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL_ID)
            .apply {
                if (Build.VERSION.SDK_INT >= 31)
                    setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            .setSmallIcon(R.drawable.ic_tune)
            .setContentTitle(controls.title ?: LuxMergeNotice.title(state, saver))
            .setContentText(controls.text ?: LuxMergeNotice.detail(state, saver))
            .apply {
                if (controls.asking) {
                    addAction(command("Keep merging",LuxDiscardPrompt.KEEP,controls))
                    addAction(command("Discard ${controls.count}",LuxDiscardPrompt.DISCARD,controls))
                } else {
                    if (state != null) setProgress(100, state.queue, controls.stopping > 0)
                    if (controls.count > 0) addAction(command("Cancel queue",LuxDiscardPrompt.ASK,controls))
                }
            }
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .build()
    }

    companion object {
        private const val TAG = "JpegProcessingService"
        private const val CHANNEL_ID = "jpeg_processing"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.matthew.rawlens.STOP_JPEG_PROCESSING"
        /** Bounded by the Android media-processing foreground-service budget. */
        private const val WAKELOCK_TIMEOUT_MS = 6L * 60L * 60L * 1000L

        fun start(context: Context) {
            context.startForegroundService(Intent(context, JpegProcessingService::class.java))
        }

        fun stop(context: Context) {
            // Deliver shutdown after startup on the service main thread. stopService()
            // here can cancel a pending foreground start before it is acknowledged.
            try {
                context.startService(Intent(context, JpegProcessingService::class.java).apply {
                    action = ACTION_STOP
                })
            } catch (failure: RuntimeException) {
                // Ordered delivery is rejected once backgrounded (background-service start
                // limits), which is exactly when this service matters. Release directly
                // instead of leaking a foreground service; when the matching start was
                // also rejected this is a no-op against a service that never ran.
                Log.i(TAG, "Ordered stop rejected; stopping JPEG service directly", failure)
                runCatching {
                    context.stopService(Intent(context, JpegProcessingService::class.java))
                }
            }
        }
    }
}
