package com.opencensor.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opencensor.app.ui.EditorUiState
import com.opencensor.app.ui.player.EditorTimelineController
import kotlinx.coroutines.flow.StateFlow

/**
 * Hosts the embedded preview viewport together with its flush bottom timeline seam and controls bar,
 * identifying child slots explicitly via [layoutId] instead of fragile positional indices.
 */
@Composable
internal fun EditorViewportWithTimeline(
    state: EditorUiState,
    playbackPositionMsFlow: StateFlow<Long>,
    controller: EditorTimelineController,
    expandViewportToFillHeight: Boolean,
    viewportContent: @Composable () -> Unit,
    keyframeTimestampsMs: List<Long> = emptyList(),
    showKeyframeNav: Boolean = false,
    onSeekToKeyframe: (Long) -> Unit = {},
    onToggleKeyframeAtCurrentTime: () -> Unit = {},
    onEnterFullscreen: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val livePositionMs by playbackPositionMsFlow.collectAsStateWithLifecycle()
    val selectedTrack = state.selectedDetectionTrack
    val prevKeyframeMs = selectedTrack?.previousKeyframeTimestamp(livePositionMs)
    val nextKeyframeMs = selectedTrack?.nextKeyframeTimestamp(livePositionMs)
    val hasKeyframeHere = selectedTrack?.hasKeyframeAt(livePositionMs) == true
    val timelineEnabled = !state.isDrawingRegion && !state.isBusyProcessing

    Layout(
        modifier = modifier,
        content = {
            Box(modifier = Modifier.layoutId(SLOT_VIEWPORT)) {
                viewportContent()
            }

            if (state.isImage) {
                ImageFullscreenBar(
                    enabled = state.isFullscreenAllowed,
                    onEnterFullscreen = onEnterFullscreen,
                    modifier = Modifier.layoutId(SLOT_CONTROLS)
                )
            } else {
                TimelineScrubberTrack(
                    currentPositionMs = livePositionMs,
                    durationMs = state.durationMs,
                    enabled = timelineEnabled,
                    isAnalyzing = state.isAnalyzing,
                    analysisProgress = state.analysisProgress,
                    keyframeTimestampsMs = keyframeTimestampsMs,
                    onScrubPositionSettled = controller::onScrubPositionSettled,
                    onScrubStateChanged = { scrubbing, posMs ->
                        controller.onScrubStateChanged(scrubbing, posMs)
                    },
                    onSeekTo = { targetMs -> controller.seekToWithBridge(targetMs) },
                    playedColor = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    bufferColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                    flushEdgeToEdge = true,
                    trackHeight = 20.dp,
                    modifier = Modifier
                        .layoutId(SLOT_SCRUBBER)
                        .zIndex(2f)
                )

                val bridgeScrubMs = if (controller.scrubSeekBridge.isScrubbing) {
                    controller.scrubSeekBridge.scrubPositionMs
                } else {
                    null
                }
                VideoTimelineBar(
                    currentPositionMs = livePositionMs,
                    durationMs = state.durationMs,
                    isPlaying = state.isPlaying,
                    enabled = timelineEnabled,
                    isReadyToPlay = controller.isReadyToPlay,
                    isSeeking = controller.scrubSeekBridge.pendingSeekTargetMs != null,
                    frameRate = state.frameRate,
                    isAnalyzing = state.isAnalyzing,
                    analysisProgress = state.analysisProgress,
                    keyframeTimestampsMs = keyframeTimestampsMs,
                    onStepBackward = { controller.stepFrame(-1) },
                    onStepForward = { controller.stepFrame(+1) },
                    onTogglePlayPause = controller::togglePlayPause,
                    onSeekTo = { targetMs -> controller.seekToWithBridge(targetMs) },
                    showKeyframeNav = showKeyframeNav,
                    prevKeyframeMs = prevKeyframeMs,
                    nextKeyframeMs = nextKeyframeMs,
                    hasKeyframeHere = hasKeyframeHere,
                    onSeekToKeyframe = onSeekToKeyframe,
                    onToggleKeyframeAtCurrentTime = onToggleKeyframeAtCurrentTime,
                    onEnterFullscreen = if (state.isFullscreenAllowed) onEnterFullscreen else null,
                    showEmbeddedScrubber = false,
                    displayPositionOverrideMs = bridgeScrubMs,
                    modifier = Modifier.layoutId(SLOT_CONTROLS)
                )
            }
        }
    ) { measurables, constraints ->
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val controlsPlaceable = measurables.firstOrNull { it.layoutId == SLOT_CONTROLS }?.measure(looseConstraints)
        val scrubberPlaceable = measurables.firstOrNull { it.layoutId == SLOT_SCRUBBER }?.measure(looseConstraints)
        val controlsHeight = controlsPlaceable?.height ?: 0

        val viewportConstraints = if (expandViewportToFillHeight && constraints.hasBoundedHeight) {
            val remainingHeight = (constraints.maxHeight - controlsHeight).coerceAtLeast(0)
            constraints.copy(minHeight = remainingHeight, maxHeight = remainingHeight)
        } else {
            val maxViewportH = if (constraints.hasBoundedHeight) {
                (constraints.maxHeight - controlsHeight).coerceAtLeast(0)
            } else {
                constraints.maxHeight
            }
            constraints.copy(minHeight = 0, maxHeight = maxViewportH)
        }
        val viewportPlaceable = measurables.first { it.layoutId == SLOT_VIEWPORT }.measure(viewportConstraints)

        val totalWidth = maxOf(viewportPlaceable.width, controlsPlaceable?.width ?: 0)
        val totalHeight = viewportPlaceable.height + controlsHeight
        val seamY = viewportPlaceable.height

        layout(totalWidth, totalHeight) {
            viewportPlaceable.placeRelative(0, 0)
            controlsPlaceable?.placeRelative(0, seamY)
            if (scrubberPlaceable != null && scrubberPlaceable.height > 0) {
                scrubberPlaceable.placeRelative(0, seamY - scrubberPlaceable.height / 2)
            }
        }
    }
}

private const val SLOT_VIEWPORT = "viewport"
private const val SLOT_SCRUBBER = "scrubber"
private const val SLOT_CONTROLS = "controls"
