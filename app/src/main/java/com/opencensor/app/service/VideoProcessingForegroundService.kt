package com.opencensor.app.service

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
import android.util.Log
import androidx.core.app.NotificationCompat
import com.opencensor.app.MainActivity
import com.opencensor.app.R
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Foreground service that keeps the app process active and holds a partial CPU wake lock
 * while video face recognition or export is running, allowing processing to continue seamlessly
 * when the user switches to another app or returns to the home screen.
 */
class VideoProcessingForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var hasEnteredForeground = false

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        synchronized(stateLock) {
            activeInstance = this
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                val mustFulfillStartForeground: Boolean
                synchronized(stateLock) {
                    mustFulfillStartForeground = pendingForegroundStart && !hasEnteredForeground
                    pendingForegroundStart = false
                }
                if (mustFulfillStartForeground) {
                    enterForeground(0, ProcessingMode.ANALYSIS)
                }
                stopAndRelease()
                return START_NOT_STICKY
            }
            ACTION_START_OR_UPDATE, null -> {
                val progressPercent: Int
                val mode: ProcessingMode
                val shouldContinue: Boolean
                synchronized(stateLock) {
                    progressPercent = latestProgressPercent
                    mode = latestMode
                    shouldContinue = shouldRunForeground
                }
                val entered = enterForeground(progressPercent, mode)
                synchronized(stateLock) {
                    pendingForegroundStart = false
                }
                if (!entered || !shouldContinue) {
                    stopAndRelease()
                } else {
                    acquireWakeLockIfNeeded()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timeout reached for type=$fgsType; stopping cleanly")
        synchronized(stateLock) {
            shouldRunForeground = false
            pendingForegroundStart = false
        }
        _timeoutEvents.tryEmit(Unit)
        stopAndRelease()
    }

    override fun onDestroy() {
        synchronized(stateLock) {
            if (activeInstance === this) {
                activeInstance = null
            }
            hasEnteredForeground = false
            pendingForegroundStart = false
        }
        releaseWakeLock()
        super.onDestroy()
    }

    private fun enterForeground(progressPercent: Int, mode: ProcessingMode): Boolean {
        val notification = buildNotification(progressPercent, mode)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            synchronized(stateLock) {
                hasEnteredForeground = true
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to enter foreground mode", t)
            false
        }
    }

    private fun updateNotificationInPlace(progressPercent: Int, mode: ProcessingMode) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.notify(NOTIFICATION_ID, buildNotification(progressPercent, mode)) }
            .onFailure { Log.w(TAG, "Failed to update notification", it) }
    }

    private fun stopAndRelease() {
        releaseWakeLock()
        val wasForeground = synchronized(stateLock) {
            val prev = hasEnteredForeground
            hasEnteredForeground = false
            prev
        }
        if (wasForeground) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        }
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @Synchronized
    private fun acquireWakeLockIfNeeded() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            WAKE_LOCK_TAG
        ).apply {
            setReferenceCounted(false)
            runCatching { acquire(WAKE_LOCK_TIMEOUT_MS) }
                .onFailure { Log.w(TAG, "Failed to acquire wake lock", it) }
        }
    }

    @Synchronized
    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }.onFailure { Log.w(TAG, "Failed to release wake lock", it) }
        wakeLock = null
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.app_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_processing_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(progressPercent: Int, mode: ProcessingMode): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = when (mode) {
            ProcessingMode.ANALYSIS -> getString(R.string.analyzing_progress, progressPercent)
            ProcessingMode.EXPORT -> getString(R.string.exporting_progress, progressPercent)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_censoring)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setProgress(100, progressPercent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(pendingIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    enum class ProcessingMode {
        ANALYSIS,
        EXPORT
    }

    companion object {
        private const val TAG = "VideoProcessingFgs"
        private const val CHANNEL_ID = "video_analysis_channel"
        private const val NOTIFICATION_ID = 1001
        private const val WAKE_LOCK_TAG = "opencensor:VideoProcessingWakeLock"
        private const val WAKE_LOCK_TIMEOUT_MS = 30 * 60 * 1000L
        private const val ACTION_START_OR_UPDATE = "com.opencensor.app.action.START_OR_UPDATE_ANALYSIS"
        private const val ACTION_STOP = "com.opencensor.app.action.STOP_ANALYSIS"

        @Volatile
        private var activeInstance: VideoProcessingForegroundService? = null

        @Volatile
        private var shouldRunForeground: Boolean = false

        @Volatile
        private var pendingForegroundStart: Boolean = false
        private var latestProgressPercent: Int = 0
        private var latestMode: ProcessingMode = ProcessingMode.ANALYSIS

        private val _timeoutEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        val timeoutEvents: SharedFlow<Unit> = _timeoutEvents.asSharedFlow()

        private val stateLock = Any()

        internal fun isServiceActive(): Boolean = synchronized(stateLock) {
            activeInstance != null
        }

        fun startOrUpdate(
            context: Context,
            progressPercent: Int,
            mode: ProcessingMode = ProcessingMode.ANALYSIS
        ) {
            val appContext = context.applicationContext
            val clampedProgress = progressPercent.coerceIn(0, 100)
            var existingInstance: VideoProcessingForegroundService? = null
            var needStartIpc = false
            synchronized(stateLock) {
                shouldRunForeground = true
                latestProgressPercent = clampedProgress
                latestMode = mode
                val instance = activeInstance
                if (instance != null && instance.hasEnteredForeground) {
                    existingInstance = instance
                } else if (!pendingForegroundStart) {
                    pendingForegroundStart = true
                    needStartIpc = true
                }
            }
            existingInstance?.let { instance ->
                instance.updateNotificationInPlace(clampedProgress, mode)
                return
            }
            if (!needStartIpc) return

            runCatching {
                val intent = Intent(appContext, VideoProcessingForegroundService::class.java).apply {
                    action = ACTION_START_OR_UPDATE
                }
                appContext.startForegroundService(intent)
            }.onFailure { err ->
                Log.w(TAG, "Unable to start foreground service", err)
                synchronized(stateLock) {
                    pendingForegroundStart = false
                }
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            val dispatchStopCommand: Boolean
            synchronized(stateLock) {
                shouldRunForeground = false
                val instance = activeInstance
                // Always route stop sequentially via startService(ACTION_STOP) when attached so a fast
                // restart cannot be clobbered by an out-of-order stopService() IPC.
                dispatchStopCommand = instance != null && !pendingForegroundStart
            }
            if (!dispatchStopCommand) {
                return
            }
            runCatching {
                val intent = Intent(appContext, VideoProcessingForegroundService::class.java).apply {
                    action = ACTION_STOP
                }
                appContext.startService(intent)
            }.onFailure { err ->
                Log.w(TAG, "Unable to stop foreground service", err)
            }
        }
    }
}
