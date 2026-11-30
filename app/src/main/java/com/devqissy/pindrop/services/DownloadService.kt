package com.devqissy.pindrop.services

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
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.devqissy.pindrop.MainActivity
import com.devqissy.pindrop.R
import com.devqissy.pindrop.data.local.DownloadEntity
import com.devqissy.pindrop.data.local.DownloadState
import com.devqissy.pindrop.engine.DownloadEngine
import com.devqissy.pindrop.engine.DownloadEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground host for [DownloadEngine].
 *
 * The service owns nothing but the notification: all queue logic lives in the
 * engine, so the system can create/destroy this service at any time without
 * losing or corrupting a download.
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var engine: DownloadEngine
    private var notificationManager: NotificationManager? = null
    private var eventCollector: Job? = null
    private var idleWatcher: Job? = null
    private var lastNotifyAt = 0L
    private var idleTicks = 0

    override fun onCreate() {
        super.onCreate()
        engine = DownloadEngine.get(this)
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannel()

        eventCollector = scope.launch {
            engine.events.collect { event -> onEngineEvent(event) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!promoteToForeground()) return START_NOT_STICKY

        engine.resumeInterruptedWork()
        intent?.let { handleIntent(it) }
        startIdleWatcher()

        // Sticky: if the system kills us, we come back and resume from the store.
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Android 15+ puts a time limit on dataSync foreground services; not
     * handling this would let the system kill the app.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timed out, stopping")
        stopSelf()
    }

    override fun onDestroy() {
        eventCollector?.cancel()
        idleWatcher?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun promoteToForeground(): Boolean {
        return try {
            val notification = buildNotification(
                message = getString(R.string.notification_download_ready),
                progress = PROGRESS_NONE,
                activeCount = engine.activeCount
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Unable to enter foreground state", t)
            stopSelf()
            false
        }
    }

    private fun handleIntent(intent: Intent) {
        val url = intent.getStringExtra(EXTRA_URL) ?: return
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        if (!intent.getBooleanExtra(EXTRA_FROM_WORKER, false)) return

        engine.enqueue(
            DownloadEntity(
                id = taskId,
                url = url,
                pinUrl = url,
                state = DownloadState.QUEUED
            )
        )
    }

    private fun startIdleWatcher() {
        if (idleWatcher?.isActive == true) return
        idleWatcher = scope.launch {
            while (isActive) {
                delay(IDLE_TICK_MS)
                if (engine.hasWork()) {
                    idleTicks = 0
                } else {
                    idleTicks++
                    if (idleTicks >= IDLE_TICKS_TO_STOP) {
                        stopSelf()
                        return@launch
                    }
                }
            }
        }
    }

    private fun onEngineEvent(event: DownloadEvent) {
        when (event) {
            is DownloadEvent.Progress -> {
                if (SystemClock.elapsedRealtime() - lastNotifyAt < NOTIFY_THROTTLE_MS) return
                val progress = (event.progress * 100).toInt().coerceIn(0, 100)
                notify(
                    getString(
                        R.string.notification_downloading,
                        event.downloadedBytes.formatBytes(),
                        event.totalBytes.formatBytes()
                    ),
                    progress
                )
            }

            is DownloadEvent.Completed -> notify(
                getString(R.string.notification_download_completed_file, event.fileName),
                100
            )

            is DownloadEvent.Failed -> notify(
                getString(R.string.notification_download_error_msg, event.errorMessage),
                PROGRESS_NONE
            )

            is DownloadEvent.Paused -> notify(
                getString(R.string.notification_download_paused),
                PROGRESS_NONE
            )

            is DownloadEvent.Cancelled -> notify(
                getString(R.string.notification_download_cancelled),
                PROGRESS_NONE
            )

            is DownloadEvent.Queued -> notify(
                getString(R.string.notification_download_in_progress),
                PROGRESS_NONE
            )
        }
    }

    private fun notify(message: String, progress: Int) {
        lastNotifyAt = SystemClock.elapsedRealtime()
        val notification = buildNotification(message, progress, engine.activeCount)
        try {
            notificationManager?.notify(NOTIFICATION_ID, notification)
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to update notification", t)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        notificationManager?.createNotificationChannel(channel)
    }

    private fun buildNotification(message: String, progress: Int, activeCount: Int): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setOngoing(activeCount > 0)

        when {
            progress in 0..100 -> builder.setProgress(100, progress, false)
            progress == PROGRESS_INDETERMINATE -> builder.setProgress(0, 0, true)
            else -> builder.setProgress(0, 0, false)
        }

        return builder.build()
    }

    companion object {
        private const val TAG = "DownloadService"
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "pin_drop_download_channel"

        private const val EXTRA_URL = "url"
        private const val EXTRA_TASK_ID = "task_id"
        private const val EXTRA_FROM_WORKER = "from_worker"

        private const val PROGRESS_NONE = -2
        private const val PROGRESS_INDETERMINATE = -1

        private const val NOTIFY_THROTTLE_MS = 600L
        private const val IDLE_TICK_MS = 2_000L
        private const val IDLE_TICKS_TO_STOP = 4

        fun start(context: Context) {
            val intent = Intent(context, DownloadService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Unable to start the download service", t)
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, DownloadService::class.java))
            } catch (t: Throwable) {
                Log.w(TAG, "Unable to stop the download service", t)
            }
        }

        // Cheap and main-thread safe: reads in-memory state only, no DB access.
        fun hasActiveDownloads(context: Context): Boolean =
            DownloadEngine.peek()?.hasWork() == true
    }
}

private fun Long.formatBytes(): String = when {
    this < 0 -> "?"
    this < 1024 -> "${this}B"
    this < 1024 * 1024 -> String.format("%.1f KB", this / 1024.0)
    this < 1024 * 1024 * 1024 -> String.format("%.1f MB", this / (1024.0 * 1024))
    else -> String.format("%.1f GB", this / (1024.0 * 1024 * 1024))
}