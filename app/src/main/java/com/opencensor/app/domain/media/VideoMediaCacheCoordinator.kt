package com.opencensor.app.domain.media

import android.content.Context
import android.net.Uri
import com.opencensor.app.core.DecoderPriority
import com.opencensor.app.core.DefaultDispatcherProvider
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.core.HardwareDecoderCoordinator
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates background scrub-thumbnail generation and ±5-frame paused playhead caching for
 * the active editor video, sharing a process-wide [HardwareDecoderCoordinator] lock so decoder
 * pipelines never contend and using a monotonic [mediaSessionId] to drop stale callbacks cleanly.
 */
internal class VideoMediaCacheCoordinator(
    context: Context,
    private val scope: CoroutineScope,
    private val readSnapshot: () -> ActiveMediaSnapshot,
    private val onPlayheadPositionChanged: (Long) -> Unit,
    private val decoderCoordinator: HardwareDecoderCoordinator,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider
) {
    private val appContext = context.applicationContext

    data class ActiveMediaSnapshot(
        val videoUri: Uri?,
        val isImage: Boolean,
        val videoWidth: Int,
        val videoHeight: Int,
        val durationMs: Long,
        val frameRate: Float,
        val currentPositionMs: Long,
        val isPlaying: Boolean,
        val isAnalyzing: Boolean,
        val isExporting: Boolean
    )

    private val _scrubThumbnails = MutableStateFlow<List<ScrubThumbnail>>(emptyList())
    val scrubThumbnails: StateFlow<List<ScrubThumbnail>> = _scrubThumbnails.asStateFlow()

    private val playheadFrameBuffer = PlayheadFrameBuffer()
    private val _activePlayheadFrame = MutableStateFlow<PlayheadFrame?>(null)
    val activePlayheadFrame: StateFlow<PlayheadFrame?> = _activePlayheadFrame.asStateFlow()

    private var thumbnailJob: Job? = null
    private var playheadJob: Job? = null
    private var prewarmJob: Job? = null
    private var resumeThumbnailAfterStepJob: Job? = null
    private var pendingStepDelta: Int = 0
    private val activeDecodeCursorMs = AtomicLong(-1L)
    private val mediaSessionId = AtomicLong(0L)

    @Volatile
    private var allThumbnailsCompletedForSession: Boolean = false

    fun clearActivePlayheadFrame() {
        _activePlayheadFrame.value = null
    }

    fun clearPlayheadCache(): Job? {
        resumeThumbnailAfterStepJob?.cancel()
        resumeThumbnailAfterStepJob = null
        val cancelledPrewarm = prewarmJob
        cancelledPrewarm?.cancel()
        prewarmJob = null
        val cancelled = playheadJob
        cancelled?.cancel()
        playheadJob = null
        pendingStepDelta = 0
        playheadFrameBuffer.clear()
        _activePlayheadFrame.value = null
        return cancelled ?: cancelledPrewarm
    }

    fun cancelBackgroundDecoders(clearThumbnails: Boolean): List<Job> {
        if (clearThumbnails) {
            mediaSessionId.incrementAndGet()
            activeDecodeCursorMs.set(-1L)
            allThumbnailsCompletedForSession = false
            _scrubThumbnails.value = emptyList()
        }
        val cancelledThumb = thumbnailJob
        cancelledThumb?.cancel()
        thumbnailJob = null
        val cancelledPrewarm = prewarmJob
        val cancelledPlayhead = clearPlayheadCache()
        return listOfNotNull(cancelledThumb, cancelledPlayhead, cancelledPrewarm).distinct()
    }

    fun onPlaybackStateChanged(playing: Boolean) {
        if (playing) {
            clearPlayheadCache()
            prioritizeThumbnailsAt(readSnapshot().currentPositionMs)
        } else {
            schedulePlayheadPrewarm()
        }
    }

    fun startInitialThumbnails(
        uri: Uri,
        durationMs: Long,
        width: Int,
        height: Int
    ) {
        val session = mediaSessionId.incrementAndGet()
        allThumbnailsCompletedForSession = false
        launchThumbnailGeneration(
            session = session,
            uri = uri,
            durationMs = durationMs,
            width = width,
            height = height,
            startTimestampMs = 0L
        )
    }

    fun prioritizeThumbnailsAt(timestampMs: Long) {
        if (allThumbnailsCompletedForSession) return
        val snapshot = readSnapshot()
        val uri = snapshot.videoUri ?: return
        if (snapshot.isImage || snapshot.durationMs <= 0L || snapshot.isAnalyzing || snapshot.isExporting) {
            return
        }

        val priorityStartMs = resolvePriorityStartTimestampMs(
            thumbnails = _scrubThumbnails.value,
            targetMs = timestampMs,
            durationMs = snapshot.durationMs
        ) ?: return

        val stepMs = computeThumbnailStepMs(snapshot.durationMs)
        val currentCursorMs = activeDecodeCursorMs.get()
        if (thumbnailJob?.isActive == true &&
            currentCursorMs >= 0L &&
            currentCursorMs in (priorityStartMs - stepMs * 4L)..(priorityStartMs + stepMs * 4L)
        ) {
            return
        }

        launchThumbnailGeneration(
            session = mediaSessionId.get(),
            uri = uri,
            durationMs = snapshot.durationMs,
            width = snapshot.videoWidth,
            height = snapshot.videoHeight,
            startTimestampMs = priorityStartMs
        )
    }

    fun schedulePlayheadPrewarm(delayMs: Long = 280L) {
        val snapshot = readSnapshot()
        val uri = snapshot.videoUri ?: return
        if (snapshot.isImage ||
            snapshot.durationMs <= 0L ||
            snapshot.isPlaying ||
            snapshot.isAnalyzing ||
            snapshot.isExporting ||
            playheadJob?.isActive == true
        ) {
            return
        }
        prewarmJob?.cancel()
        val session = mediaSessionId.get()
        prewarmJob = scope.launch {
            delay(delayMs)
            val current = readSnapshot()
            if (!isActive ||
                mediaSessionId.get() != session ||
                current.videoUri != uri ||
                current.isPlaying ||
                current.isAnalyzing ||
                current.isExporting ||
                playheadJob?.isActive == true
            ) {
                return@launch
            }
            val frameDurationMs = estimateFrameDurationMs(current.frameRate)
            val anchorMs = current.currentPositionMs.coerceIn(0L, current.durationMs)
            if (playheadFrameBuffer.hasCoverageAround(anchorMs, frameDurationMs, current.durationMs)) {
                return@launch
            }
            val spanMs = (PLAYHEAD_FRAME_RADIUS + 1) * frameDurationMs
            val winStart = (anchorMs - spanMs).coerceAtLeast(0L)
            val winEnd = (anchorMs + spanMs).coerceAtMost(current.durationMs)
            val decoded = decoderCoordinator.withLock(DecoderPriority.HIGH) {
                PlayheadFrameWindowDecoder.decodeWindow(
                    context = appContext,
                    uri = uri,
                    videoWidth = current.videoWidth,
                    videoHeight = current.videoHeight,
                    durationMs = current.durationMs,
                    windowStartMs = winStart,
                    windowEndMs = winEnd,
                    dispatchers = dispatchers
                )
            }
            if (isActive && mediaSessionId.get() == session && readSnapshot().videoUri == uri) {
                playheadFrameBuffer.merge(decoded, anchorMs)
            }
        }
    }

    fun stepFrame(direction: Int) {
        val snapshot = readSnapshot()
        val uri = snapshot.videoUri ?: return
        if (snapshot.isImage || snapshot.durationMs <= 0L || snapshot.isAnalyzing || snapshot.isExporting) {
            return
        }

        val stepDir = if (direction >= 0) 1 else -1
        val frameDurationMs = estimateFrameDurationMs(snapshot.frameRate)
        resumeThumbnailAfterStepJob?.cancel()

        when (val lookup = playheadFrameBuffer.findStepTarget(
            currentMs = snapshot.currentPositionMs,
            direction = stepDir,
            frameDurationMs = frameDurationMs,
            durationMs = snapshot.durationMs
        )) {
            is PlayheadStepLookup.Hit -> {
                pendingStepDelta = 0
                _activePlayheadFrame.value = lookup.frame
                onPlayheadPositionChanged(lookup.frame.timestampMs)

                val needForwardRefill = stepDir > 0 &&
                    lookup.remainingForward <= PLAYHEAD_REFILL_THRESHOLD &&
                    lookup.latestMs < snapshot.durationMs - frameDurationMs
                val needBackwardRefill = stepDir < 0 &&
                    lookup.remainingBackward <= PLAYHEAD_REFILL_THRESHOLD &&
                    lookup.earliestMs > 0L

                if ((needForwardRefill || needBackwardRefill) && playheadJob?.isActive != true) {
                    val refillSpanMs = (PLAYHEAD_FRAME_RADIUS + 2) * frameDurationMs
                    val winStart = if (needForwardRefill) {
                        (lookup.latestMs + 1L).coerceAtMost(snapshot.durationMs)
                    } else {
                        (lookup.earliestMs - refillSpanMs).coerceAtLeast(0L)
                    }
                    val winEnd = if (needForwardRefill) {
                        (lookup.latestMs + refillSpanMs).coerceAtMost(snapshot.durationMs)
                    } else {
                        (lookup.earliestMs - 1L).coerceAtLeast(0L)
                    }
                    launchPlayheadWindowDecode(
                        session = mediaSessionId.get(),
                        uri = uri,
                        snapshot = snapshot,
                        anchorMs = lookup.frame.timestampMs,
                        windowStartMs = winStart,
                        windowEndMs = winEnd,
                        frameDurationMs = frameDurationMs
                    )
                }
            }

            PlayheadStepLookup.CacheMiss -> {
                pendingStepDelta += stepDir
                if (playheadJob?.isActive == true) return

                val anchorMs = snapshot.currentPositionMs.coerceIn(0L, snapshot.durationMs)
                val spanMs = (PLAYHEAD_FRAME_RADIUS + 1) * frameDurationMs
                launchPlayheadWindowDecode(
                    session = mediaSessionId.get(),
                    uri = uri,
                    snapshot = snapshot,
                    anchorMs = anchorMs,
                    windowStartMs = (anchorMs - spanMs).coerceAtLeast(0L),
                    windowEndMs = (anchorMs + spanMs).coerceAtMost(snapshot.durationMs),
                    frameDurationMs = frameDurationMs
                )
            }
        }
    }

    private fun launchThumbnailGeneration(
        session: Long,
        uri: Uri,
        durationMs: Long,
        width: Int,
        height: Int,
        startTimestampMs: Long
    ) {
        val previousJob = thumbnailJob
        previousJob?.cancel()
        val activePlayheadJob = playheadJob
        allThumbnailsCompletedForSession = false
        activeDecodeCursorMs.set(startTimestampMs)

        thumbnailJob = scope.launch {
            previousJob?.join()
            activePlayheadJob?.join()
            if (!isActive || mediaSessionId.get() != session || readSnapshot().videoUri != uri) return@launch

            val producedAny = decoderCoordinator.withLock(DecoderPriority.LOW) {
                if (!isActive || mediaSessionId.get() != session || readSnapshot().videoUri != uri) {
                    return@withLock false
                }
                ScrubThumbnailGenerator.generateThumbnails(
                    context = appContext,
                    uri = uri,
                    durationMs = durationMs,
                    videoWidth = width,
                    videoHeight = height,
                    startTimestampMs = startTimestampMs,
                    existingThumbnails = _scrubThumbnails.value,
                    dispatchers = dispatchers,
                    onDecodeCursorMs = { decodedMs ->
                        if (mediaSessionId.get() == session) {
                            activeDecodeCursorMs.set(decodedMs)
                        }
                    },
                    onBatchReady = { batch ->
                        if (mediaSessionId.get() == session) {
                            _scrubThumbnails.value = batch
                        }
                    }
                )
            }
            val current = readSnapshot()
            if (isActive && mediaSessionId.get() == session && current.videoUri == uri && producedAny) {
                allThumbnailsCompletedForSession = true
                if (!current.isPlaying) {
                    schedulePlayheadPrewarm(delayMs = 150L)
                }
            }
        }
    }

    private fun launchPlayheadWindowDecode(
        session: Long,
        uri: Uri,
        snapshot: ActiveMediaSnapshot,
        anchorMs: Long,
        windowStartMs: Long,
        windowEndMs: Long,
        frameDurationMs: Long
    ) {
        prewarmJob?.cancel()
        prewarmJob = null
        val shouldResumeThumbnails = (thumbnailJob?.isActive == true || !allThumbnailsCompletedForSession)
        val pausedThumbJob = thumbnailJob?.also {
            it.cancel()
            thumbnailJob = null
        }
        val previousPlayheadJob = playheadJob

        playheadJob = scope.launch {
            previousPlayheadJob?.join()
            pausedThumbJob?.join()
            if (!isActive || mediaSessionId.get() != session || readSnapshot().videoUri != uri) return@launch

            var curAnchorMs = anchorMs
            var curStartMs = windowStartMs
            var curEndMs = windowEndMs
            var passes = 0
            while (isActive && passes < 4) {
                passes++
                val decoded = decoderCoordinator.withLock(DecoderPriority.HIGH) {
                    if (!isActive || mediaSessionId.get() != session || readSnapshot().videoUri != uri) {
                        return@withLock emptyList()
                    }
                    PlayheadFrameWindowDecoder.decodeWindow(
                        context = appContext,
                        uri = uri,
                        videoWidth = snapshot.videoWidth,
                        videoHeight = snapshot.videoHeight,
                        durationMs = snapshot.durationMs,
                        windowStartMs = curStartMs,
                        windowEndMs = curEndMs,
                        dispatchers = dispatchers
                    )
                }
                if (!isActive || mediaSessionId.get() != session || readSnapshot().videoUri != uri) return@launch

                playheadFrameBuffer.merge(decoded, curAnchorMs)
                val remainingSteps = drainPendingPlayheadSteps(
                    session = session,
                    uri = uri,
                    frameDurationMs = frameDurationMs
                )
                if (remainingSteps == 0 || decoded.isEmpty()) break

                val latest = readSnapshot()
                curAnchorMs = latest.currentPositionMs.coerceIn(0L, latest.durationMs)
                val spanMs = (PLAYHEAD_FRAME_RADIUS + 1) * frameDurationMs
                curStartMs = (curAnchorMs - spanMs).coerceAtLeast(0L)
                curEndMs = (curAnchorMs + spanMs).coerceAtMost(latest.durationMs)
            }

            if (shouldResumeThumbnails && !allThumbnailsCompletedForSession) {
                scheduleThumbnailResumeAfterStep(session = session, uri = uri)
            }
        }
    }

    private fun drainPendingPlayheadSteps(session: Long, uri: Uri, frameDurationMs: Long): Int {
        if (pendingStepDelta == 0) return 0
        val current = readSnapshot()
        if (mediaSessionId.get() != session || current.videoUri != uri || current.durationMs <= 0L) {
            pendingStepDelta = 0
            return 0
        }
        var remaining = pendingStepDelta
        pendingStepDelta = 0
        var pos = current.currentPositionMs
        var lastHit: PlayheadFrame? = null
        while (remaining != 0) {
            val dir = if (remaining > 0) 1 else -1
            when (val lookup = playheadFrameBuffer.findStepTarget(pos, dir, frameDurationMs, current.durationMs)) {
                is PlayheadStepLookup.Hit -> {
                    if (lookup.frame.timestampMs == pos && lastHit != null) break
                    lastHit = lookup.frame
                    pos = lookup.frame.timestampMs
                    remaining -= dir
                }

                PlayheadStepLookup.CacheMiss -> break
            }
        }
        if (lastHit != null) {
            _activePlayheadFrame.value = lastHit
            onPlayheadPositionChanged(lastHit.timestampMs)
        }
        pendingStepDelta = remaining
        return remaining
    }

    private fun scheduleThumbnailResumeAfterStep(session: Long, uri: Uri) {
        resumeThumbnailAfterStepJob?.cancel()
        resumeThumbnailAfterStepJob = scope.launch {
            delay(1200L)
            val current = readSnapshot()
            if (isActive &&
                mediaSessionId.get() == session &&
                current.videoUri == uri &&
                !allThumbnailsCompletedForSession &&
                !current.isAnalyzing &&
                !current.isExporting &&
                playheadJob?.isActive != true
            ) {
                prioritizeThumbnailsAt(current.currentPositionMs)
            }
        }
    }
}
