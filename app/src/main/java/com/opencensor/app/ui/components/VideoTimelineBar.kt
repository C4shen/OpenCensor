package com.opencensor.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opencensor.app.R
import com.opencensor.app.domain.media.estimateFrameDurationMs
import com.opencensor.app.ui.theme.OpenCensorTheme
import java.util.Locale

/**
 * Compact Media Controls & Timeline Bar positioned directly below the embedded preview player:
 * - Centered `[FastRewind | Play/Pause | FastForward]` cluster flanked by equal `weight(1f)` wings
 *   holding the outlined compact time pill (`0:02 / 0:10`) on the left and `Fullscreen` on the right.
 * - Collapsible connected keyframe pill capsule (`<◆ | Set / Delete keyframe | ◆>`) shown only
 *   when editing a selected face on the Detection page.
 * - Optionally renders its own [TimelineScrubberTrack] when used standalone ([showEmbeddedScrubber] = true),
 *   or defers to the seam-straddling track rendered by [EditorViewportWithTimeline].
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun VideoTimelineBar(
    currentPositionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    onSeekTo: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isReadyToPlay: Boolean = true,
    isSeeking: Boolean = false,
    frameRate: Float = 30f,
    isAnalyzing: Boolean = false,
    analysisProgress: Float = 0f,
    keyframeTimestampsMs: List<Long> = emptyList(),
    onScrubPositionSettled: (Long) -> Unit = {},
    onScrubStateChanged: (isScrubbing: Boolean, scrubPositionMs: Long) -> Unit = { _, _ -> },
    onStepBackward: (() -> Unit)? = null,
    onStepForward: (() -> Unit)? = null,
    showKeyframeNav: Boolean = false,
    prevKeyframeMs: Long? = null,
    nextKeyframeMs: Long? = null,
    hasKeyframeHere: Boolean = false,
    onSeekToKeyframe: (Long) -> Unit = {},
    onToggleKeyframeAtCurrentTime: () -> Unit = {},
    onEnterFullscreen: (() -> Unit)? = null,
    showEmbeddedScrubber: Boolean = true,
    displayPositionOverrideMs: Long? = null
) {
    var localScrubbing by remember { mutableStateOf(false) }
    var localScrubPositionMs by remember { mutableLongStateOf(0L) }
    val playButtonScale = rememberPlayButtonLoadingScale(
        isScrubbing = localScrubbing || displayPositionOverrideMs != null,
        isReadyToPlay = isReadyToPlay,
        isSeeking = isSeeking
    )

    val activeDotPositionMs = displayPositionOverrideMs
        ?: if (localScrubbing) localScrubPositionMs else currentPositionMs
    val frameDurationMs = estimateFrameDurationMs(frameRate)
    val stepButtonSize = 34.dp
    val stepIconSize = 18.dp
    val playButtonSize = 42.dp

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = if (showEmbeddedScrubber) 0.dp else 6.dp, bottom = 8.dp)
        ) {
            if (showEmbeddedScrubber) {
                TimelineScrubberTrack(
                    currentPositionMs = currentPositionMs,
                    durationMs = durationMs,
                    enabled = enabled,
                    isAnalyzing = isAnalyzing,
                    analysisProgress = analysisProgress,
                    keyframeTimestampsMs = keyframeTimestampsMs,
                    onScrubPositionSettled = onScrubPositionSettled,
                    onScrubStateChanged = { scrubbing, posMs ->
                        localScrubbing = scrubbing
                        localScrubPositionMs = posMs
                        onScrubStateChanged(scrubbing, posMs)
                    },
                    onSeekTo = onSeekTo,
                    flushEdgeToEdge = true,
                    trackHeight = 20.dp,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Equal weight(1f) wings keep `[ << | ▶ | >> ]` centered at exact 50% horizontal center
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 12.dp)
            ) {
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Transparent,
                        border = BorderStroke(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant
                        ),
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.45f }
                    ) {
                        Text(
                            text = "${formatCompactTimelineTimecode(activeDotPositionMs)} / ${formatCompactTimelineTimecode(durationMs)}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontFeatureSettings = "tnum",
                                fontSize = 11.sp
                            ),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilledTonalIconButton(
                        onClick = {
                            if (onStepBackward != null) {
                                onStepBackward()
                            } else {
                                onSeekTo((currentPositionMs - frameDurationMs).coerceAtLeast(0L))
                            }
                        },
                        enabled = enabled,
                        shape = CircleShape,
                        modifier = Modifier.size(stepButtonSize)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FastRewind,
                            contentDescription = stringResource(R.string.seek_backward_1s),
                            modifier = Modifier.size(stepIconSize)
                        )
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(playButtonSize)
                    ) {
                        FilledIconButton(
                            onClick = onTogglePlayPause,
                            enabled = enabled,
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .size(playButtonSize)
                                .graphicsLayer {
                                    scaleX = playButtonScale
                                    scaleY = playButtonScale
                                }
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = stringResource(
                                    if (isPlaying) R.string.pause_video else R.string.play_video
                                ),
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    FilledTonalIconButton(
                        onClick = {
                            if (onStepForward != null) {
                                onStepForward()
                            } else {
                                onSeekTo((currentPositionMs + frameDurationMs).coerceAtMost(durationMs))
                            }
                        },
                        enabled = enabled,
                        shape = CircleShape,
                        modifier = Modifier.size(stepButtonSize)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FastForward,
                            contentDescription = stringResource(R.string.seek_forward_1s),
                            modifier = Modifier.size(stepIconSize)
                        )
                    }
                }

                Box(
                    contentAlignment = Alignment.CenterEnd,
                    modifier = Modifier.weight(1f)
                ) {
                    if (onEnterFullscreen != null) {
                        FilledTonalIconButton(
                            onClick = onEnterFullscreen,
                            enabled = enabled,
                            shape = CircleShape,
                            modifier = Modifier.size(stepButtonSize)
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenInFull,
                                contentDescription = stringResource(R.string.fullscreen_enter),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else {
                        FilledTonalIconButton(
                            onClick = {},
                            enabled = false,
                            shape = CircleShape,
                            modifier = Modifier.size(stepButtonSize)
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenInFull,
                                contentDescription = stringResource(R.string.fullscreen_enter),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // Collapsible connected keyframe capsule (0.dp dead space when hidden)
            AnimatedVisibility(
                visible = showKeyframeNav,
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, start = 12.dp, end = 12.dp)
                ) {
                    KeyframeConnectedPillRow(
                        enabled = enabled,
                        prevKeyframeMs = prevKeyframeMs,
                        nextKeyframeMs = nextKeyframeMs,
                        hasKeyframeHere = hasKeyframeHere,
                        onSeekToKeyframe = onSeekToKeyframe,
                        onToggleKeyframeAtCurrentTime = onToggleKeyframeAtCurrentTime
                    )
                }
            }
        }
    }
}

@Composable
private fun KeyframeConnectedPillRow(
    enabled: Boolean,
    prevKeyframeMs: Long?,
    nextKeyframeMs: Long?,
    hasKeyframeHere: Boolean,
    onSeekToKeyframe: (Long) -> Unit,
    onToggleKeyframeAtCurrentTime: () -> Unit
) {
    val leftShape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp, topEnd = 6.dp, bottomEnd = 6.dp)
    val midShape = RoundedCornerShape(6.dp)
    val rightShape = RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 18.dp, bottomEnd = 18.dp)

    val navContainer = MaterialTheme.colorScheme.surfaceContainerHigh
    val navContent = MaterialTheme.colorScheme.onSurface
    val disabledNavContainer = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
    val disabledNavContent = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)

    val actionContainer = if (!enabled) {
        disabledNavContainer
    } else if (hasKeyframeHere) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val actionContent = if (!enabled) {
        disabledNavContent
    } else if (hasKeyframeHere) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

    val prevEnabled = enabled && prevKeyframeMs != null
    val nextEnabled = enabled && nextKeyframeMs != null

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Surface(
            onClick = { prevKeyframeMs?.let(onSeekToKeyframe) },
            enabled = prevEnabled,
            shape = leftShape,
            color = if (prevEnabled) navContainer else disabledNavContainer,
            contentColor = if (prevEnabled) navContent else disabledNavContent,
            modifier = Modifier.height(32.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = 10.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_keyframe_prev),
                    contentDescription = stringResource(R.string.keyframe_prev),
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Surface(
            onClick = onToggleKeyframeAtCurrentTime,
            enabled = enabled,
            shape = midShape,
            color = actionContainer,
            contentColor = actionContent,
            modifier = Modifier.height(32.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp)
            ) {
                Icon(
                    imageVector = if (hasKeyframeHere) {
                        Icons.Default.DeleteOutline
                    } else {
                        Icons.Default.AddCircleOutline
                    },
                    contentDescription = null,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (hasKeyframeHere) {
                        stringResource(R.string.keyframe_delete)
                    } else {
                        stringResource(R.string.keyframe_set)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Surface(
            onClick = { nextKeyframeMs?.let(onSeekToKeyframe) },
            enabled = nextEnabled,
            shape = rightShape,
            color = if (nextEnabled) navContainer else disabledNavContainer,
            contentColor = if (nextEnabled) navContent else disabledNavContent,
            modifier = Modifier.height(32.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = 10.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_keyframe_next),
                    contentDescription = stringResource(R.string.keyframe_next),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * Slim bar below an image preview giving access to Fullscreen without placing an overlay icon
 * on top of faces in small preview mode.
 */
@Composable
internal fun ImageFullscreenBar(
    onEnterFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            FilledTonalIconButton(
                onClick = onEnterFullscreen,
                enabled = enabled,
                shape = CircleShape,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.OpenInFull,
                    contentDescription = stringResource(R.string.fullscreen_enter),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

internal fun formatTimelineTimecode(ms: Long): String {
    val totalTenths = (ms.coerceAtLeast(0L)) / 100L
    val tenths = totalTenths % 10L
    val totalSeconds = totalTenths / 10L
    val seconds = totalSeconds % 60L
    val minutes = totalSeconds / 60L
    return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
}

internal fun formatCompactTimelineTimecode(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L)) / 1000L
    val seconds = totalSeconds % 60L
    val totalMinutes = totalSeconds / 60L
    val minutes = totalMinutes % 60L
    val hours = totalMinutes / 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

/**
 * Computes the play/pause button scale that shrinks on active scrub/seek and pulses slowly
 * while ExoPlayer is preparing or seeking to a target frame.
 */
@Composable
internal fun rememberPlayButtonLoadingScale(
    isScrubbing: Boolean,
    isReadyToPlay: Boolean,
    isSeeking: Boolean
): Float {
    val isLoadingMedia = !isReadyToPlay || (isSeeking && !isScrubbing)
    val isCompactPlayButton = isScrubbing || isLoadingMedia
    val baseScale by animateFloatAsState(
        targetValue = if (isCompactPlayButton) 0.78f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "playButtonBaseScale"
    )
    val pulseOffset = remember { Animatable(0f) }

    LaunchedEffect(isLoadingMedia) {
        if (isLoadingMedia) {
            pulseOffset.animateTo(
                targetValue = -0.08f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                )
            )
        } else {
            pulseOffset.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)
            )
        }
    }
    return (baseScale + pulseOffset.value).coerceIn(0.62f, 1.0f)
}

@Preview(showBackground = true, backgroundColor = 0xFF16131D)
@Composable
private fun VideoTimelineBarPreview() {
    OpenCensorTheme(darkTheme = true) {
        VideoTimelineBar(
            currentPositionMs = 3500L,
            durationMs = 15000L,
            isPlaying = false,
            isAnalyzing = false,
            analysisProgress = 0f,
            showKeyframeNav = true,
            onEnterFullscreen = {},
            onSeekTo = {},
            onTogglePlayPause = {}
        )
    }
}
