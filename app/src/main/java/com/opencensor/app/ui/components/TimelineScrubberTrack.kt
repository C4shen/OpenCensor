package com.opencensor.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.opencensor.app.data.model.PersonTrack
import kotlin.math.abs
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce

/**
 * Shared scrubbable timeline bar rendering keyframe markers, analysis buffer progress,
 * and touch-to-seek/drag scrubbing.
 */
@OptIn(FlowPreview::class)
@Composable
internal fun TimelineScrubberTrack(
    currentPositionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isAnalyzing: Boolean = false,
    analysisProgress: Float = 0f,
    keyframeTimestampsMs: List<Long> = emptyList(),
    onScrubPositionSettled: (Long) -> Unit = {},
    onScrubStateChanged: (isScrubbing: Boolean, scrubPositionMs: Long) -> Unit = { _, _ -> },
    playedColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    bufferColor: Color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
    keyframeColor: Color = MaterialTheme.colorScheme.tertiary,
    onPrimaryColor: Color = MaterialTheme.colorScheme.onPrimary,
    flushEdgeToEdge: Boolean = false,
    trackHeight: Dp = 34.dp
) {
    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }

    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnSeekTo by rememberUpdatedState(onSeekTo)
    val latestOnScrubPositionSettled by rememberUpdatedState(onScrubPositionSettled)
    val latestOnScrubStateChanged by rememberUpdatedState(onScrubStateChanged)

    LaunchedEffect(enabled) {
        if (!enabled && isScrubbing) {
            isScrubbing = false
            latestOnScrubStateChanged(false, scrubPositionMs)
        }
    }

    LaunchedEffect(isScrubbing) {
        if (!isScrubbing) return@LaunchedEffect
        snapshotFlow { scrubPositionMs }
            .debounce(150L)
            .collect { settledMs ->
                if (latestDurationMs > 0L) {
                    latestOnScrubPositionSettled(settledMs)
                }
            }
    }

    val safeDuration = durationMs.coerceAtLeast(1L).toFloat()
    val activeDotPositionMs = if (isScrubbing) scrubPositionMs else currentPositionMs
    val activeFraction = (activeDotPositionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    val safeAnalysisProgress by animateFloatAsState(
        targetValue = if (isAnalyzing) analysisProgress.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = if (isAnalyzing) 110 else 0, easing = LinearEasing),
        label = "scrubberAnalysisProgressSmooth"
    )

    val density = LocalDensity.current
    val diamondPath = remember { Path() }
    val haloStroke = remember(density) { Stroke(width = with(density) { 2.0.dp.toPx() }) }
    val innerRimStroke = remember(density) { Stroke(width = with(density) { 0.9.dp.toPx() }) }

    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = modifier
            .fillMaxWidth()
            .height(trackHeight)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = activeDotPositionMs.toFloat(),
                    range = 0f..safeDuration
                )
                if (enabled && durationMs > 0L) {
                    setProgress { targetValue ->
                        val clamped = targetValue.toLong().coerceIn(0L, durationMs)
                        latestOnSeekTo(clamped)
                        true
                    }
                }
            }
            .graphicsLayer { alpha = if (enabled) 1f else 0.42f }
            .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (latestDurationMs <= 0L) return@awaitEachGesture
                    down.consume()

                    fun positionForX(x: Float): Long {
                        val dur = latestDurationMs.coerceAtLeast(1L)
                        val frac = (x / trackWidthPx).coerceIn(0f, 1f)
                        return (frac * dur).toLong()
                    }

                    isScrubbing = true
                    val initialPos = positionForX(down.position.x)
                    scrubPositionMs = initialPos
                    latestOnScrubStateChanged(true, initialPos)

                    try {
                        do {
                            val event = awaitPointerEvent()
                            val activeChange = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                            if (activeChange != null && activeChange.pressed) {
                                val nextPos = positionForX(activeChange.position.x)
                                scrubPositionMs = nextPos
                                latestOnScrubStateChanged(true, nextPos)
                                if (activeChange.positionChanged()) {
                                    activeChange.consume()
                                }
                            }
                        } while (event.changes.any { it.pressed })

                        val releasePos = scrubPositionMs
                        isScrubbing = false
                        latestOnScrubStateChanged(false, releasePos)
                        latestOnSeekTo(releasePos)
                    } finally {
                        if (isScrubbing) {
                            isScrubbing = false
                            latestOnScrubStateChanged(false, scrubPositionMs)
                        }
                    }
                }
            }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
        ) {
            val centerY = size.height * 0.5f
            val trackThickness = 3.5.dp.toPx()
            val cornerRadius = if (flushEdgeToEdge) {
                CornerRadius.Zero
            } else {
                CornerRadius(trackThickness * 0.5f, trackThickness * 0.5f)
            }
            val playedWidth = (activeFraction * size.width).coerceIn(0f, size.width)

            drawRoundRect(
                color = trackColor,
                topLeft = Offset(0f, centerY - trackThickness * 0.5f),
                size = Size(size.width, trackThickness),
                cornerRadius = cornerRadius
            )

            if (isAnalyzing && safeAnalysisProgress > 0f) {
                val analyzedWidth = (safeAnalysisProgress * size.width).coerceIn(0f, size.width)
                drawRoundRect(
                    color = bufferColor,
                    topLeft = Offset(0f, centerY - trackThickness * 0.5f),
                    size = Size(analyzedWidth, trackThickness),
                    cornerRadius = cornerRadius
                )
            }

            if (playedWidth > 0f) {
                drawRoundRect(
                    color = playedColor,
                    topLeft = Offset(0f, centerY - trackThickness * 0.5f),
                    size = Size(playedWidth, trackThickness),
                    cornerRadius = cornerRadius
                )
            }

            if (durationMs > 0L) {
                val baseRadius = 4.6.dp.toPx()
                val activeRadius = 5.4.dp.toPx()
                for (kfMs in keyframeTimestampsMs) {
                    val isNearPlayhead = abs(kfMs - activeDotPositionMs) <= PersonTrack.KEYFRAME_TOLERANCE_MS
                    val diamondRadius = if (isNearPlayhead) activeRadius else baseRadius
                    val rawX = ((kfMs.toFloat() / safeDuration).coerceIn(0f, 1f)) * size.width
                    val x = if (flushEdgeToEdge) {
                        rawX.coerceIn(diamondRadius, (size.width - diamondRadius).coerceAtLeast(diamondRadius))
                    } else {
                        rawX
                    }
                    diamondPath.reset()
                    diamondPath.moveTo(x, centerY - diamondRadius)
                    diamondPath.lineTo(x + diamondRadius, centerY)
                    diamondPath.lineTo(x, centerY + diamondRadius)
                    diamondPath.lineTo(x - diamondRadius, centerY)
                    diamondPath.close()

                    drawPath(
                        path = diamondPath,
                        color = Color.Black.copy(alpha = 0.80f),
                        style = haloStroke
                    )
                    drawPath(path = diamondPath, color = keyframeColor)
                    drawPath(
                        path = diamondPath,
                        color = onPrimaryColor.copy(alpha = 0.90f),
                        style = innerRimStroke
                    )
                }
            }

            val thumbRadius = if (isScrubbing) 7.5.dp.toPx() else 5.5.dp.toPx()
            val clampedThumbX = if (flushEdgeToEdge) {
                playedWidth.coerceIn(thumbRadius, (size.width - thumbRadius).coerceAtLeast(thumbRadius))
            } else {
                playedWidth
            }
            drawCircle(
                color = onPrimaryColor.copy(alpha = 0.92f),
                radius = thumbRadius + 1.3.dp.toPx(),
                center = Offset(clampedThumbX, centerY)
            )
            drawCircle(
                color = playedColor,
                radius = thumbRadius,
                center = Offset(clampedThumbX, centerY)
            )
        }
    }
}
