package com.opencensor.app.ui.components.viewport

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import com.opencensor.app.ui.components.TimelineScrubberTrack
import com.opencensor.app.ui.components.formatTimelineTimecode
import com.opencensor.app.ui.components.rememberPlayButtonLoadingScale

/**
 * Hovering media HUD displayed over [VideoPreviewViewport] in both embedded and fullscreen mode.
 */
@Composable
internal fun FullscreenMediaOverlay(
    visible: Boolean,
    isImage: Boolean,
    currentPositionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    isReadyToPlay: Boolean,
    isSeeking: Boolean,
    isAnalyzing: Boolean,
    analysisProgress: Float,
    keyframeTimestampsMs: List<Long>,
    onTogglePlayPause: () -> Unit,
    onStepBackward: () -> Unit,
    onStepForward: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onScrubPositionSettled: (Long) -> Unit,
    onScrubStateChanged: (isScrubbing: Boolean, scrubPositionMs: Long) -> Unit,
    onInteraction: () -> Unit,
    onExitFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
    isFullscreen: Boolean = true,
    showKeyframeNav: Boolean = false,
    prevKeyframeMs: Long? = null,
    nextKeyframeMs: Long? = null,
    onSeekToKeyframe: (Long) -> Unit = {}
) {
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    val playButtonScale = rememberPlayButtonLoadingScale(
        isScrubbing = isScrubbing,
        isReadyToPlay = isReadyToPlay,
        isSeeking = isSeeking
    )
    val displayPosMs = if (isScrubbing) scrubPositionMs else currentPositionMs
    val safeInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)

    Box(modifier = modifier.fillMaxSize()) {
        if (!isImage) {
            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center)
            ) {
                OverlayTransportControls(
                    isFullscreen = isFullscreen,
                    isPlaying = isPlaying,
                    playButtonScale = playButtonScale,
                    showKeyframeNav = showKeyframeNav,
                    prevKeyframeMs = prevKeyframeMs,
                    nextKeyframeMs = nextKeyframeMs,
                    onSeekToKeyframe = { targetMs ->
                        onInteraction()
                        onSeekToKeyframe(targetMs)
                    },
                    onStepBackward = {
                        onInteraction()
                        onStepBackward()
                    },
                    onTogglePlayPause = {
                        onInteraction()
                        onTogglePlayPause()
                    },
                    onStepForward = {
                        onInteraction()
                        onStepForward()
                    }
                )
            }
        }

        AnimatedVisibility(
            visible = visible,
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            if (isImage) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (isFullscreen) Modifier.windowInsetsPadding(safeInsets) else Modifier)
                        .padding(
                            horizontal = if (isFullscreen) 16.dp else 8.dp,
                            vertical = if (isFullscreen) 12.dp else 8.dp
                        )
                ) {
                    OverlayFullscreenButton(
                        isFullscreen = isFullscreen,
                        onClick = onExitFullscreen,
                        modifier = Modifier.align(Alignment.BottomEnd)
                    )
                }
            } else {
                OverlayBottomVideoBar(
                    isFullscreen = isFullscreen,
                    safeInsets = safeInsets,
                    displayPosMs = displayPosMs,
                    currentPositionMs = currentPositionMs,
                    durationMs = durationMs,
                    isPlaying = isPlaying,
                    isAnalyzing = isAnalyzing,
                    analysisProgress = analysisProgress,
                    keyframeTimestampsMs = keyframeTimestampsMs,
                    onScrubPositionSettled = { settledMs ->
                        onInteraction()
                        onScrubPositionSettled(settledMs)
                    },
                    onScrubStateChanged = { scrubbing, posMs ->
                        isScrubbing = scrubbing
                        scrubPositionMs = posMs
                        onInteraction()
                        onScrubStateChanged(scrubbing, posMs)
                    },
                    onSeekTo = { targetMs ->
                        onInteraction()
                        onSeekTo(targetMs)
                    },
                    onExitFullscreen = onExitFullscreen
                )
            }
        }
    }
}

@Composable
private fun OverlayTransportControls(
    isFullscreen: Boolean,
    isPlaying: Boolean,
    playButtonScale: Float,
    showKeyframeNav: Boolean,
    prevKeyframeMs: Long?,
    nextKeyframeMs: Long?,
    onSeekToKeyframe: (Long) -> Unit,
    onStepBackward: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onStepForward: () -> Unit
) {
    val playSize = if (isFullscreen) 68.dp else 48.dp
    val playIconSize = if (isFullscreen) 38.dp else 28.dp
    val stepSize = if (isFullscreen) 46.dp else 36.dp
    val stepIconSize = if (isFullscreen) 24.dp else 18.dp
    val centerSpacing = if (isFullscreen) 18.dp else 12.dp

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(centerSpacing)
    ) {
        if (showKeyframeNav) {
            OverlayCircleTransportButton(
                onClick = { prevKeyframeMs?.let(onSeekToKeyframe) },
                enabled = prevKeyframeMs != null,
                buttonSize = stepSize,
                iconSize = stepIconSize,
                painter = painterResource(R.drawable.ic_keyframe_prev),
                contentDescription = stringResource(R.string.keyframe_prev)
            )
        }

        OverlayCircleTransportButton(
            onClick = onStepBackward,
            enabled = true,
            buttonSize = stepSize,
            iconSize = stepIconSize,
            imageVector = Icons.Default.FastRewind,
            contentDescription = stringResource(R.string.seek_backward_1s)
        )

        FilledIconButton(
            onClick = onTogglePlayPause,
            shape = CircleShape,
            colors = overlayTransportButtonColors(),
            modifier = Modifier
                .size(playSize)
                .graphicsLayer {
                    scaleX = playButtonScale
                    scaleY = playButtonScale
                }
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = stringResource(if (isPlaying) R.string.pause_video else R.string.play_video),
                modifier = Modifier.size(playIconSize)
            )
        }

        OverlayCircleTransportButton(
            onClick = onStepForward,
            enabled = true,
            buttonSize = stepSize,
            iconSize = stepIconSize,
            imageVector = Icons.Default.FastForward,
            contentDescription = stringResource(R.string.seek_forward_1s)
        )

        if (showKeyframeNav) {
            OverlayCircleTransportButton(
                onClick = { nextKeyframeMs?.let(onSeekToKeyframe) },
                enabled = nextKeyframeMs != null,
                buttonSize = stepSize,
                iconSize = stepIconSize,
                painter = painterResource(R.drawable.ic_keyframe_next),
                contentDescription = stringResource(R.string.keyframe_next)
            )
        }
    }
}

@Composable
private fun OverlayCircleTransportButton(
    onClick: () -> Unit,
    enabled: Boolean,
    buttonSize: Dp,
    iconSize: Dp,
    contentDescription: String,
    imageVector: ImageVector? = null,
    painter: Painter? = null
) {
    FilledIconButton(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = overlayTransportButtonColors(),
        modifier = Modifier.size(buttonSize)
    ) {
        when {
            imageVector != null -> Icon(imageVector, contentDescription, modifier = Modifier.size(iconSize))
            painter != null -> Icon(painter, contentDescription, modifier = Modifier.size(iconSize))
        }
    }
}

@Composable
private fun overlayTransportButtonColors() = IconButtonDefaults.filledIconButtonColors(
    containerColor = Color.Black.copy(alpha = 0.58f),
    contentColor = Color.White,
    disabledContainerColor = Color.Black.copy(alpha = 0.30f),
    disabledContentColor = Color.White.copy(alpha = 0.35f)
)

@Composable
private fun OverlayBottomVideoBar(
    isFullscreen: Boolean,
    safeInsets: WindowInsets,
    displayPosMs: Long,
    currentPositionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    isAnalyzing: Boolean,
    analysisProgress: Float,
    keyframeTimestampsMs: List<Long>,
    onScrubPositionSettled: (Long) -> Unit,
    onScrubStateChanged: (Boolean, Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onExitFullscreen: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                )
            )
            .then(if (isFullscreen) Modifier.windowInsetsPadding(safeInsets) else Modifier)
            .padding(
                start = if (isFullscreen) 16.dp else 10.dp,
                end = if (isFullscreen) 16.dp else 10.dp,
                top = if (isFullscreen) 20.dp else 8.dp,
                bottom = if (isFullscreen) 6.dp else 2.dp
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.56f),
                contentColor = Color.White
            ) {
                Text(
                    text = "${formatTimelineTimecode(displayPosMs)} / ${formatTimelineTimecode(durationMs)}",
                    style = (if (isFullscreen) {
                        MaterialTheme.typography.labelMedium
                    } else {
                        MaterialTheme.typography.labelSmall
                    }).copy(fontFamily = FontFamily.Monospace),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.padding(
                        horizontal = if (isFullscreen) 10.dp else 8.dp,
                        vertical = 4.dp
                    )
                )
            }

            OverlayFullscreenButton(isFullscreen = isFullscreen, onClick = onExitFullscreen)
        }

        TimelineScrubberTrack(
            currentPositionMs = currentPositionMs,
            durationMs = durationMs,
            isAnalyzing = isAnalyzing,
            analysisProgress = analysisProgress,
            keyframeTimestampsMs = keyframeTimestampsMs,
            onScrubPositionSettled = onScrubPositionSettled,
            onScrubStateChanged = onScrubStateChanged,
            onSeekTo = onSeekTo,
            playedColor = MaterialTheme.colorScheme.primary,
            trackColor = Color.White.copy(alpha = 0.34f),
            bufferColor = Color.White.copy(alpha = 0.56f),
            trackHeight = if (isFullscreen) 32.dp else 24.dp
        )
    }
}

@Composable
private fun OverlayFullscreenButton(
    isFullscreen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val btnSize = if (isFullscreen) 40.dp else 32.dp
    val iconSize = if (isFullscreen) 22.dp else 18.dp
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = Color.Black.copy(alpha = 0.56f),
            contentColor = Color.White
        ),
        modifier = modifier.size(btnSize)
    ) {
        Icon(
            imageVector = if (isFullscreen) Icons.Default.CloseFullscreen else Icons.Default.OpenInFull,
            contentDescription = stringResource(if (isFullscreen) R.string.fullscreen_exit else R.string.fullscreen_enter),
            modifier = Modifier.size(iconSize)
        )
    }
}
