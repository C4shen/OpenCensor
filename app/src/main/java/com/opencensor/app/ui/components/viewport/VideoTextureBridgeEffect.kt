package com.opencensor.app.ui.components.viewport

import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import com.opencensor.app.ui.player.ScrubSeekBridgeState
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay

/**
 * Attaches [exoPlayer] to [textureView], tracks scrub-seek frame commits through
 * [scrubSeekBridge], and drives per-frame or post-seek [TextureView] sampling via [onSampleTextureView].
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoTextureBridgeEffect(
    videoUri: Uri?,
    exoPlayer: ExoPlayer,
    textureView: TextureView?,
    isPlaying: Boolean,
    applyCensorEffects: Boolean,
    isPipetteActive: Boolean,
    scrubSeekBridge: ScrubSeekBridgeState?,
    onSampleTextureView: (TextureView) -> Unit
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    // CONFLATED channel lets rapid paused SurfaceTexture updates coalesce without cancelling in-flight waits
    val pausedSampleChannel = remember(videoUri) { Channel<Unit>(Channel.CONFLATED) }
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestBridge by rememberUpdatedState(scrubSeekBridge)
    val latestApplyCensorEffects by rememberUpdatedState(applyCensorEffects)
    val latestIsPipetteActive by rememberUpdatedState(isPipetteActive)
    val latestOnSampleTextureView by rememberUpdatedState(onSampleTextureView)
    val isPlayerReady = remember(videoUri) { AtomicBoolean(false) }

    val pendingTargetMs = scrubSeekBridge?.pendingSeekTargetMs
    val pendingVer = scrubSeekBridge?.pendingSeekVersion ?: 0

    // Note: Live playback censoring runs natively on the GPU inside ExoPlayer's CensorGlEffect.
    // TextureView.getBitmap() is strictly reserved for paused inspection & paused Color Pipette.
    LaunchedEffect(pendingTargetMs, pendingVer, scrubSeekBridge, exoPlayer) {
        val bridge = scrubSeekBridge ?: return@LaunchedEffect
        if (pendingTargetMs == null) return@LaunchedEffect

        var readyElapsedMs = 0L
        var totalElapsedMs = 0L
        while (bridge.pendingSeekTargetMs != null && bridge.pendingSeekVersion == pendingVer) {
            delay(60L)
            totalElapsedMs += 60L
            val playbackState = exoPlayer.playbackState
            if (playbackState == Player.STATE_BUFFERING) {
                bridge.markEnteredBuffering()
                readyElapsedMs = 0L
            } else if (playbackState == Player.STATE_READY) {
                readyElapsedMs += 60L
            }

            if (readyElapsedMs >= 180L || totalElapsedMs >= 6000L) {
                if (!latestIsPlaying && (latestApplyCensorEffects || latestIsPipetteActive)) {
                    textureView?.let(latestOnSampleTextureView)
                }
                bridge.clearPendingSeek()
                break
            }
        }
    }

    DisposableEffect(exoPlayer, textureView, pausedSampleChannel) {
        if (textureView != null) {
            exoPlayer.setVideoTextureView(textureView)
        }
        isPlayerReady.set(exoPlayer.playbackState == Player.STATE_READY)

        val previousSurfaceListener = textureView?.surfaceTextureListener
        if (textureView != null) {
            textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    previousSurfaceListener?.onSurfaceTextureAvailable(surface, width, height)
                    pausedSampleChannel.trySend(Unit)
                }

                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    previousSurfaceListener?.onSurfaceTextureSizeChanged(surface, width, height)
                    pausedSampleChannel.trySend(Unit)
                }

                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    return previousSurfaceListener?.onSurfaceTextureDestroyed(surface) ?: true
                }

                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                    previousSurfaceListener?.onSurfaceTextureUpdated(surface)
                    if (latestBridge?.onTextureOrFirstFrameRendered() == true || !latestIsPlaying) {
                        pausedSampleChannel.trySend(Unit)
                    }
                }
            }
        }

        val frameMetadataListener = VideoFrameMetadataListener { presentationTimeUs, _, _, _ ->
            val frameMs = (presentationTimeUs / 1000L).coerceAtLeast(0L)
            if (latestBridge?.onFrameMetadataRendered(frameMs, isPlayerReady.get()) == true) {
                mainHandler.post { pausedSampleChannel.trySend(Unit) }
            }
        }
        exoPlayer.setVideoFrameMetadataListener(frameMetadataListener)

        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                latestBridge?.onTextureOrFirstFrameRendered()
                pausedSampleChannel.trySend(Unit)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                latestBridge?.onPlaybackStateChanged(playbackState)
                val ready = playbackState == Player.STATE_READY
                isPlayerReady.set(ready)
                if (ready) {
                    pausedSampleChannel.trySend(Unit)
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                pausedSampleChannel.trySend(Unit)
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            mainHandler.removeCallbacksAndMessages(null)
            exoPlayer.removeListener(listener)
            exoPlayer.clearVideoFrameMetadataListener(frameMetadataListener)
            if (textureView != null) {
                textureView.surfaceTextureListener = previousSurfaceListener
                exoPlayer.clearVideoTextureView(textureView)
            }
        }
    }

    // Advance scrub-seek commit state without ever reading pixels back during playback
    LaunchedEffect(isPlaying, pendingTargetMs) {
        if (!isPlaying || pendingTargetMs == null) return@LaunchedEffect
        while (true) {
            withFrameNanos {
                latestBridge?.trySettleIfCommitted()
            }
        }
    }

    LaunchedEffect(isPlaying, textureView, pausedSampleChannel) {
        if (isPlaying) return@LaunchedEffect
        val tv = textureView ?: return@LaunchedEffect
        for (signal in pausedSampleChannel) {
            // Wait two vsyncs so RenderThread latches the new SurfaceTexture buffer before getBitmap()
            withFrameNanos { }
            withFrameNanos {
                if (!latestIsPlaying && (latestApplyCensorEffects || latestIsPipetteActive)) {
                    latestOnSampleTextureView(tv)
                }
                latestBridge?.trySettleIfCommitted()
            }
        }
    }

    LaunchedEffect(applyCensorEffects, isPipetteActive, textureView) {
        if ((applyCensorEffects || isPipetteActive) && !isPlaying) {
            textureView?.let(latestOnSampleTextureView)
        }
    }
}
