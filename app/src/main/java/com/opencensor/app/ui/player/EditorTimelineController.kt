package com.opencensor.app.ui.player

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.media3.exoplayer.ExoPlayer
import com.opencensor.app.domain.media.PlayheadFrame
import kotlin.math.abs
import kotlinx.coroutines.delay

/**
 * Coordinates player/timeline interactions shared between the Detection and Censoring tabs
 * without depending directly on [com.opencensor.app.ui.EditorViewModel].
 */
@Stable
internal class EditorTimelineController(
    val scrubSeekBridge: ScrubSeekBridgeState,
    private val exoPlayer: ExoPlayer,
    private val latestCanPlay: () -> Boolean,
    private val latestPlayheadTimestampMs: () -> Long?,
    private val onPrioritizeThumbnails: (Long) -> Unit,
    private val onClearPlayheadCache: () -> Unit,
    private val onSchedulePlayheadPrewarm: (Long) -> Unit,
    private val onStepVideoFrame: (Int) -> Unit,
    private val onClearActivePlayheadFrame: () -> Unit
) {
    var isReadyToPlay by mutableStateOf(false)
        internal set

    fun onScrubPositionSettled(timestampMs: Long) {
        onPrioritizeThumbnails(timestampMs)
    }

    fun onScrubStateChanged(scrubbing: Boolean, positionMs: Long) {
        if (scrubbing) {
            onClearPlayheadCache()
        }
        scrubSeekBridge.onScrubStateChanged(scrubbing, positionMs)
    }

    fun seekToWithBridge(targetMs: Long, pauseFirst: Boolean = false) {
        if (pauseFirst && exoPlayer.isPlaying) {
            exoPlayer.pause()
        }
        onClearPlayheadCache()
        scrubSeekBridge.seekTo(targetMs)
        onSchedulePlayheadPrewarm(350L)
    }

    fun pauseIfPlaying() {
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
        }
    }

    fun stepFrame(direction: Int) {
        pauseIfPlaying()
        onStepVideoFrame(direction)
    }

    fun togglePlayPause() {
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
        } else if (latestCanPlay()) {
            val steppedMs = latestPlayheadTimestampMs()
            if (steppedMs != null && abs(exoPlayer.currentPosition - steppedMs) > 20L) {
                exoPlayer.seekTo(steppedMs)
            }
            onClearActivePlayheadFrame()
            exoPlayer.play()
        }
    }
}

@Composable
internal fun rememberEditorTimelineController(
    videoUri: Uri?,
    durationMs: Long,
    isImage: Boolean,
    canPlay: Boolean = true,
    activePlayheadFrame: PlayheadFrame?,
    exoPlayer: ExoPlayer,
    onUpdatePosition: (Long) -> Unit,
    onPrioritizeThumbnails: (Long) -> Unit,
    onClearPlayheadCache: () -> Unit,
    onSchedulePlayheadPrewarm: (Long) -> Unit,
    onStepVideoFrame: (Int) -> Unit,
    onClearActivePlayheadFrame: () -> Unit
): EditorTimelineController {
    val scrubSeekBridge = rememberScrubSeekBridgeState(
        videoUri = videoUri,
        exoPlayer = exoPlayer,
        durationMs = durationMs,
        onUpdatePosition = onUpdatePosition,
        onPrioritizeThumbnails = onPrioritizeThumbnails
    )
    val isReady = rememberExoPlayerIsReady(
        exoPlayer = exoPlayer,
        mediaUri = videoUri,
        isImage = isImage
    )
    val latestCanPlay by rememberUpdatedState(canPlay)
    val latestPlayheadTimestampMs by rememberUpdatedState(activePlayheadFrame?.timestampMs)
    val latestPrioritize by rememberUpdatedState(onPrioritizeThumbnails)
    val latestClearCache by rememberUpdatedState(onClearPlayheadCache)
    val latestSchedulePrewarm by rememberUpdatedState(onSchedulePlayheadPrewarm)
    val latestStepFrame by rememberUpdatedState(onStepVideoFrame)
    val latestClearActive by rememberUpdatedState(onClearActivePlayheadFrame)

    LaunchedEffect(activePlayheadFrame?.timestampMs) {
        val targetMs = activePlayheadFrame?.timestampMs ?: return@LaunchedEffect
        delay(300L)
        if (!exoPlayer.isPlaying && abs(exoPlayer.currentPosition - targetMs) > 20L) {
            exoPlayer.seekTo(targetMs)
        }
    }

    val controller = remember(scrubSeekBridge, exoPlayer) {
        EditorTimelineController(
            scrubSeekBridge = scrubSeekBridge,
            exoPlayer = exoPlayer,
            latestCanPlay = { latestCanPlay },
            latestPlayheadTimestampMs = { latestPlayheadTimestampMs },
            onPrioritizeThumbnails = { latestPrioritize(it) },
            onClearPlayheadCache = { latestClearCache() },
            onSchedulePlayheadPrewarm = { latestSchedulePrewarm(it) },
            onStepVideoFrame = { latestStepFrame(it) },
            onClearActivePlayheadFrame = { latestClearActive() }
        )
    }

    LaunchedEffect(controller, isReady) {
        controller.isReadyToPlay = isReady
    }
    return controller
}
