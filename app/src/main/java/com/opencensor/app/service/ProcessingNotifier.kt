package com.opencensor.app.service

import android.content.Context
import com.opencensor.app.service.VideoProcessingForegroundService.ProcessingMode
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/**
 * Decouples background pipelines (analysis, region tracking, and export) from Android [Service]
 * static APIs with tokenized session tracking so overlapping pipelines never tear down each
 * other's foreground notification prematurely.
 */
interface ProcessingNotifier {
    fun beginSession(mode: ProcessingMode): String = DEFAULT_TOKEN
    fun updateProgress(token: String, progressPercent: Int, mode: ProcessingMode) {
        updateProgress(progressPercent, mode)
    }
    fun endSession(token: String) {
        stop()
    }
    fun updateProgress(progressPercent: Int, mode: ProcessingMode)
    fun stop()
    val timeoutEvents: Flow<Unit> get() = emptyFlow()

    companion object {
        const val DEFAULT_TOKEN = "default"
    }
}

/**
 * No-op [ProcessingNotifier] suitable for unit/instrumentation tests that exercise pipelines
 * directly without starting Android foreground services.
 */
object NoOpProcessingNotifier : ProcessingNotifier {
    override fun updateProgress(progressPercent: Int, mode: ProcessingMode) = Unit
    override fun stop() = Unit
}

/**
 * Runs [block] inside a tokenized foreground processing session and cancels [block] cleanly if
 * the OS signals a foreground service timeout via [ProcessingNotifier.timeoutEvents].
 */
suspend fun <T> ProcessingNotifier.withSession(
    mode: ProcessingMode,
    block: suspend (token: String) -> T
): T = coroutineScope {
    val token = beginSession(mode)
    val workJob = coroutineContext[Job]
    val timeoutWatcher = launch {
        timeoutEvents.collect {
            workJob?.cancel(CancellationException("Foreground processing service timed out"))
        }
    }
    try {
        block(token)
    } finally {
        timeoutWatcher.cancel()
        endSession(token)
    }
}

/**
 * Delegates tokenized progress notifications and wake lock retention to [VideoProcessingForegroundService].
 */
class ForegroundProcessingNotifier(context: Context) : ProcessingNotifier {
    private val appContext = context.applicationContext
    private val sessionLock = Any()
    private val activeSessions = LinkedHashMap<String, Pair<ProcessingMode, Int>>()

    override val timeoutEvents: Flow<Unit>
        get() = VideoProcessingForegroundService.timeoutEvents

    override fun beginSession(mode: ProcessingMode): String {
        val token = UUID.randomUUID().toString()
        synchronized(sessionLock) {
            activeSessions[token] = mode to 0
        }
        VideoProcessingForegroundService.startOrUpdate(
            context = appContext,
            progressPercent = 0,
            mode = mode
        )
        return token
    }

    override fun updateProgress(token: String, progressPercent: Int, mode: ProcessingMode) {
        val clamped = progressPercent.coerceIn(0, 100)
        synchronized(sessionLock) {
            activeSessions[token] = mode to clamped
        }
        VideoProcessingForegroundService.startOrUpdate(
            context = appContext,
            progressPercent = clamped,
            mode = mode
        )
    }

    override fun endSession(token: String) {
        val nextSession: Pair<ProcessingMode, Int>?
        synchronized(sessionLock) {
            activeSessions.remove(token)
            nextSession = activeSessions.values.lastOrNull()
        }
        if (nextSession != null) {
            VideoProcessingForegroundService.startOrUpdate(
                context = appContext,
                progressPercent = nextSession.second,
                mode = nextSession.first
            )
        } else {
            VideoProcessingForegroundService.stop(appContext)
        }
    }

    override fun updateProgress(progressPercent: Int, mode: ProcessingMode) {
        updateProgress(ProcessingNotifier.DEFAULT_TOKEN, progressPercent, mode)
    }

    override fun stop() {
        val isEmptyAfterDefault: Boolean
        synchronized(sessionLock) {
            activeSessions.remove(ProcessingNotifier.DEFAULT_TOKEN)
            if (activeSessions.isEmpty()) {
                isEmptyAfterDefault = true
            } else {
                isEmptyAfterDefault = false
            }
        }
        if (isEmptyAfterDefault) {
            VideoProcessingForegroundService.stop(appContext)
        }
    }
}
