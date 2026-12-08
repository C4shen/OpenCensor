package com.opencensor.app.ui.player

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.domain.render.CensorGlEffect
import com.opencensor.app.domain.render.CustomCensorBitmapCache
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive

/**
 * Lock-free bridge read on ExoPlayer's VideoFrameProcessor GL thread to keep [CensorGlEffect]
 * synchronized across Compose updates, REPEAT_MODE_ONE timeline loops, and pause/resume cycles.
 */
internal class PlaybackGlEffectBridge {
    @Volatile var tracks: List<PersonTrack> = emptyList()
    @Volatile var applyEffects: Boolean = false
    @Volatile var isPipette: Boolean = false
    @Volatile var isPlaying: Boolean = false
    @Volatile var mediaDurationMs: Long = 0L
    @Volatile var periodOffsetMs: Long = 0L
    @Volatile var lastRawPtsMs: Long = -1L

    fun resolveTrackTimestampMs(presentationTimeUs: Long): Long {
        val rawMs = (presentationTimeUs / 1000L).coerceAtLeast(0L)
        lastRawPtsMs = rawMs
        val dur = mediaDurationMs
        val shifted = rawMs - periodOffsetMs
        if (dur > 0L && (shifted < -50L || shifted > dur + 50L)) {
            return (rawMs % dur).coerceIn(0L, dur)
        }
        return shifted.coerceAtLeast(0L)
    }

    fun syncDuration(exoDurationMs: Long, stateDurationMs: Long) {
        val resolved = when {
            exoDurationMs > 0L && exoDurationMs != C.TIME_UNSET -> exoDurationMs
            stateDurationMs > 0L -> stateDurationMs
            else -> 0L
        }
        if (resolved > 0L) {
            mediaDurationMs = resolved
        }
    }

    fun recalibrateOffsetIfNeeded(playerPosMs: Long) {
        val rawMs = lastRawPtsMs
        if (rawMs < 0L || playerPosMs < 0L) return
        val candidateOffset = (rawMs - playerPosMs).coerceAtLeast(0L)
        if (abs(candidateOffset - periodOffsetMs) > 120L) {
            periodOffsetMs = candidateOffset
        }
    }

    fun resetForNewMedia() {
        periodOffsetMs = 0L
        lastRawPtsMs = -1L
    }
}

/**
 * Creates, owns, and tears down the editor's [ExoPlayer] instance and keeps playback state,
 * GPU preview [CensorGlEffect], configuration-change position restoration, lifecycle auto-pause,
 * audio volume, page transitions, ViewModel pause commands, and 33ms timeline polling synchronized.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun rememberEditorPlayerController(
    mediaUri: Uri?,
    isImage: Boolean,
    keepAudio: Boolean,
    isPlaying: Boolean,
    isExporting: Boolean,
    pageKey: Any,
    durationMs: Long = 0L,
    personTracks: List<PersonTrack> = emptyList(),
    applyCensorEffects: Boolean = false,
    isPipetteActive: Boolean = false,
    restorePositionMs: () -> Long = { 0L },
    pauseRequests: SharedFlow<Unit>? = null,
    onPlayingChanged: (Boolean) -> Unit,
    onPlaybackPositionUpdated: (Long) -> Unit,
    onPlayerError: (String?) -> Unit = {}
): ExoPlayer {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val currentOnPlayingChanged by rememberUpdatedState(onPlayingChanged)
    val currentOnPlaybackPositionUpdated by rememberUpdatedState(onPlaybackPositionUpdated)
    val currentRestorePositionMs by rememberUpdatedState(restorePositionMs)
    val currentOnPlayerError by rememberUpdatedState(onPlayerError)
    val currentDurationMs by rememberUpdatedState(durationMs)
    val effectBridge = remember { PlaybackGlEffectBridge() }

    SideEffect {
        effectBridge.tracks = personTracks
        effectBridge.applyEffects = applyCensorEffects
        effectBridge.isPipette = isPipetteActive
        effectBridge.isPlaying = isPlaying
        if (durationMs > 0L) {
            effectBridge.mediaDurationMs = durationMs
        }
    }

    LaunchedEffect(personTracks, applyCensorEffects) {
        if (applyCensorEffects && personTracks.any { it.config.isCensored && !it.config.customImageUri.isNullOrBlank() }) {
            CustomCensorBitmapCache.preloadForTracks(
                context = context,
                tracks = personTracks,
                targetWidth = 512,
                targetHeight = 512
            )
        }
    }

    val exoPlayer = remember {
        val previewEffect = CensorGlEffect(
            shouldApplyEffects = {
                effectBridge.isPlaying && effectBridge.applyEffects && !effectBridge.isPipette
            },
            resolveTimestampMs = effectBridge::resolveTrackTimestampMs,
            tracksProvider = { effectBridge.tracks }
        )
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            setVideoEffects(listOf(previewEffect))
        }
    }

    // Flush a clean passthrough frame to TextureView when pausing on Censoring so sliders/pipette stay crisp
    var wasPlayingOnCensor by remember { mutableStateOf(false) }
    LaunchedEffect(isPlaying, applyCensorEffects, isImage) {
        if (!isImage && applyCensorEffects) {
            if (isPlaying) {
                wasPlayingOnCensor = true
            } else if (wasPlayingOnCensor) {
                wasPlayingOnCensor = false
                exoPlayer.seekTo(exoPlayer.currentPosition)
            }
        } else {
            wasPlayingOnCensor = false
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isNowPlaying: Boolean) {
                effectBridge.isPlaying = isNowPlaying
                effectBridge.syncDuration(exoPlayer.duration, currentDurationMs)
                if (isNowPlaying) {
                    effectBridge.recalibrateOffsetIfNeeded(exoPlayer.currentPosition)
                }
                currentOnPlayingChanged(isNowPlaying)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    effectBridge.syncDuration(exoPlayer.duration, currentDurationMs)
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                effectBridge.syncDuration(exoPlayer.duration, currentDurationMs)
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    val periodDur = effectBridge.mediaDurationMs
                    if (periodDur > 0L) {
                        effectBridge.periodOffsetMs += periodDur
                    }
                } else {
                    effectBridge.recalibrateOffsetIfNeeded(newPosition.positionMs)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                currentOnPlayerError(error.localizedMessage ?: error.errorCodeName)
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                if (exoPlayer.isPlaying) {
                    exoPlayer.pause()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Pause playback when navigating between editor pages
    LaunchedEffect(pageKey) {
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
        }
    }

    // Pause ExoPlayer whenever ViewModel emits an explicit pause request (analysis, export, keyframe edit)
    LaunchedEffect(pauseRequests, exoPlayer) {
        pauseRequests?.collect {
            if (exoPlayer.isPlaying) {
                exoPlayer.pause()
            }
        }
    }

    // Load video URI into ExoPlayer and seek to restored position (fixing config-change reset to 0ms)
    LaunchedEffect(mediaUri, isImage) {
        val uri = mediaUri ?: return@LaunchedEffect
        effectBridge.resetForNewMedia()
        if (isImage) {
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
        } else {
            val targetResumeMs = currentRestorePositionMs().coerceAtLeast(0L)
            exoPlayer.setMediaItem(MediaItem.fromUri(uri))
            exoPlayer.prepare()
            exoPlayer.pause()
            exoPlayer.seekTo(targetResumeMs)
        }
    }

    // Sync audio volume with keepAudio setting
    LaunchedEffect(keepAudio) {
        exoPlayer.volume = if (keepAudio) 1f else 0f
    }

    // Pause ExoPlayer when export starts
    LaunchedEffect(isExporting) {
        if (isExporting && exoPlayer.isPlaying) {
            exoPlayer.pause()
        }
    }

    // Poll ExoPlayer playback position while playing and keep loop period offset calibrated
    LaunchedEffect(isPlaying) {
        while (isActive && isPlaying) {
            val posMs = exoPlayer.currentPosition
            effectBridge.syncDuration(exoPlayer.duration, currentDurationMs)
            effectBridge.recalibrateOffsetIfNeeded(posMs)
            currentOnPlaybackPositionUpdated(posMs)
            delay(33.milliseconds)
        }
    }

    return exoPlayer
}

/**
 * Tracks whether [exoPlayer] is currently ready to play [mediaUri] so UI controls can display a
 * loading indicator while a loaded video is preparing or buffering.
 */
@Composable
fun rememberExoPlayerIsReady(
    exoPlayer: ExoPlayer,
    mediaUri: Uri?,
    isImage: Boolean = false
): Boolean {
    if (mediaUri == null || isImage) return true

    var playbackState by remember(exoPlayer) { mutableIntStateOf(exoPlayer.playbackState) }
    var hasError by remember(exoPlayer) { mutableStateOf(exoPlayer.playerError != null) }

    DisposableEffect(exoPlayer) {
        playbackState = exoPlayer.playbackState
        hasError = exoPlayer.playerError != null
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                playbackState = state
                if (state == Player.STATE_READY || state == Player.STATE_BUFFERING) {
                    hasError = false
                }
            }

            override fun onPlayerErrorChanged(error: PlaybackException?) {
                hasError = error != null
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
        }
    }

    if (hasError) return false
    return playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED
}
