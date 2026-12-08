package com.opencensor.app.ui.player

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Coordinates scrub drag state and pending [ExoPlayer] seek bridge state between
 * timeline controls and the video viewport so cached scrub thumbnails remain visible until
 * ExoPlayer commits the seeked high-resolution frame to the viewport.
 *
 * Cross-thread tracking atomics are armed synchronously inside [seekTo] before invoking
 * `exoPlayer.seekTo(...)` so ultra-fast seeks (< 1 Compose frame) are never missed.
 */
@Stable
class ScrubSeekBridgeState(
    private val exoPlayer: ExoPlayer,
    private val durationMs: () -> Long,
    private val onUpdatePosition: (Long) -> Unit,
    private val onPrioritizeThumbnails: (Long) -> Unit
) {
    var isScrubbing by mutableStateOf(false)
        private set
    var scrubPositionMs by mutableLongStateOf(0L)
        private set
    var pendingSeekTargetMs by mutableStateOf<Long?>(null)
        private set
    var pendingSeekVersion by mutableIntStateOf(0)
        private set

    // Synchronously armed before exoPlayer.seekTo(...) and updated by ExoPlayer / TextureView callbacks.
    private val lastRenderedPtsMs = AtomicLong(-1L)
    private val seekStartPtsMs = AtomicLong(-1L)
    private val activeSeekTargetMs = AtomicLong(-1L)
    private val seekFrameCommitted = AtomicBoolean(false)
    private val textureSwappedAfterCommit = AtomicBoolean(false)
    private val hasEnteredBuffering = AtomicBoolean(false)

    fun onScrubStateChanged(scrubbing: Boolean, positionMs: Long) {
        if (scrubbing && exoPlayer.isPlaying) {
            exoPlayer.pause()
        }
        isScrubbing = scrubbing
        scrubPositionMs = positionMs
    }

    fun seekTo(targetMs: Long) {
        val clamped = targetMs.coerceIn(0L, durationMs().coerceAtLeast(1L))
        isScrubbing = false

        val startPts = lastRenderedPtsMs.get()
        if (startPts >= 0L &&
            abs(startPts - clamped) <= 40L &&
            exoPlayer.playbackState == Player.STATE_READY
        ) {
            activeSeekTargetMs.set(-1L)
            pendingSeekTargetMs = null
            exoPlayer.seekTo(clamped)
            onUpdatePosition(clamped)
            onPrioritizeThumbnails(clamped)
            return
        }

        val nextVersion = pendingSeekVersion + 1
        seekStartPtsMs.set(startPts)
        seekFrameCommitted.set(false)
        textureSwappedAfterCommit.set(false)
        hasEnteredBuffering.set(false)
        activeSeekTargetMs.set(clamped)

        pendingSeekTargetMs = clamped
        pendingSeekVersion = nextVersion

        exoPlayer.seekTo(clamped)
        if (exoPlayer.playbackState == Player.STATE_BUFFERING) {
            hasEnteredBuffering.set(true)
        }
        onUpdatePosition(clamped)
        onPrioritizeThumbnails(clamped)
    }

    fun clearPendingSeek() {
        activeSeekTargetMs.set(-1L)
        seekFrameCommitted.set(false)
        textureSwappedAfterCommit.set(false)
        hasEnteredBuffering.set(false)
        pendingSeekTargetMs = null
    }

    fun markEnteredBuffering() {
        hasEnteredBuffering.set(true)
    }

    /**
     * Records a decoded frame PTS from [androidx.media3.exoplayer.video.VideoFrameMetadataListener].
     * Returns `true` if this frame satisfies the active seek target and commits the seek.
     */
    fun onFrameMetadataRendered(frameMs: Long, isPlayerReady: Boolean): Boolean {
        lastRenderedPtsMs.set(frameMs)
        val target = activeSeekTargetMs.get()
        if (target < 0L || seekFrameCommitted.get()) return false

        val startPts = seekStartPtsMs.get()
        val seekDistance = if (startPts >= 0L) abs(target - startPts) else Long.MAX_VALUE
        val targetTolerance = (seekDistance / 2L).coerceIn(100L, 1200L)
        val matchesTarget = abs(frameMs - target) <= targetTolerance
        val settledAfterBuffering = hasEnteredBuffering.get() && isPlayerReady && frameMs != startPts
        if (matchesTarget || settledAfterBuffering) {
            seekFrameCommitted.set(true)
            return true
        }
        return false
    }

    /**
     * Records that the [android.view.TextureView] surface or first video frame was updated.
     * Returns `true` if a committed seek is active and this swap completes the visual handoff.
     */
    fun onTextureOrFirstFrameRendered(): Boolean {
        if (activeSeekTargetMs.get() >= 0L && seekFrameCommitted.get()) {
            textureSwappedAfterCommit.set(true)
            return true
        }
        return false
    }

    /**
     * Updates internal buffering/commit tracking on ExoPlayer playback state changes.
     */
    fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_BUFFERING && activeSeekTargetMs.get() >= 0L) {
            hasEnteredBuffering.set(true)
        } else if (playbackState == Player.STATE_READY &&
            activeSeekTargetMs.get() >= 0L &&
            hasEnteredBuffering.get() &&
            lastRenderedPtsMs.get() >= 0L &&
            lastRenderedPtsMs.get() != seekStartPtsMs.get()
        ) {
            seekFrameCommitted.set(true)
        }
    }

    /**
     * Clears pending seek bridge state once both frame commit and surface swap have occurred.
     */
    fun trySettleIfCommitted(): Boolean {
        if (activeSeekTargetMs.get() >= 0L &&
            seekFrameCommitted.get() &&
            textureSwappedAfterCommit.get()
        ) {
            clearPendingSeek()
            return true
        }
        return false
    }
}

@Composable
fun rememberScrubSeekBridgeState(
    videoUri: Uri?,
    exoPlayer: ExoPlayer,
    durationMs: Long,
    onUpdatePosition: (Long) -> Unit,
    onPrioritizeThumbnails: (Long) -> Unit
): ScrubSeekBridgeState {
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnUpdatePosition by rememberUpdatedState(onUpdatePosition)
    val latestOnPrioritizeThumbnails by rememberUpdatedState(onPrioritizeThumbnails)

    return remember(videoUri, exoPlayer) {
        ScrubSeekBridgeState(
            exoPlayer = exoPlayer,
            durationMs = { latestDurationMs },
            onUpdatePosition = { latestOnUpdatePosition(it) },
            onPrioritizeThumbnails = { latestOnPrioritizeThumbnails(it) }
        )
    }
}
