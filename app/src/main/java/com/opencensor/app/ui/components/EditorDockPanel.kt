package com.opencensor.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opencensor.app.R
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.domain.detector.FaceThumbnail
import com.opencensor.app.ui.CensorAction
import com.opencensor.app.ui.CensorStepBody
import com.opencensor.app.ui.DetectionAction
import com.opencensor.app.ui.DetectionStepBody
import com.opencensor.app.ui.EditorDialog
import com.opencensor.app.ui.EditorPage
import com.opencensor.app.ui.EditorUiState
import com.opencensor.app.ui.components.common.EditorMotion
import com.opencensor.app.ui.components.common.FacesDockSection
import com.opencensor.app.ui.player.EditorTimelineController
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Shared bottom sheet dock panel holding the consolidated Areas avatar carousel plus step controls
 * (Detection transform pad or Censor style/preset settings).
 */
@Composable
internal fun EditorDockPanel(
    activeStep: EditorPage,
    state: EditorUiState,
    playbackPositionMsFlow: StateFlow<Long>,
    faceThumbnails: Map<Int, FaceThumbnail>,
    detectionSelectedSet: Set<Int>,
    timelineController: EditorTimelineController,
    isPipetteActive: Boolean,
    onPipetteActiveChange: (Boolean) -> Unit,
    onOpenDialog: (EditorDialog) -> Unit,
    onChooseCustomImage: () -> Unit,
    onDetectionAction: (DetectionAction) -> Unit,
    onCensorAction: (CensorAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val isCensoring = activeStep == EditorPage.CENSORING
    val activeDockSelection = if (isCensoring) state.selectedPersonIds else detectionSelectedSet
    val dockInteractive = !state.isDrawingRegion && !state.isAnalyzing
    val onSelectDockTrack: (PersonTrack) -> Unit = { track ->
        if (!state.isDrawingRegion) {
            val willSelect = if (isCensoring) {
                track.personId !in state.selectedPersonIds
            } else {
                state.selectedDetectionPersonId != track.personId
            }
            if (isCensoring) {
                onCensorAction(CensorAction.TogglePersonSelection(track.personId))
            } else {
                onDetectionAction(DetectionAction.ToggleTrackSelection(track.personId))
            }
            val currentPos = playbackPositionMsFlow.value
            if (willSelect && !state.isImage && track.detectionAt(currentPos) == null) {
                val targetMs = faceThumbnails[track.personId]?.timestampMs
                    ?: track.detections.firstOrNull()?.timestampMs
                if (targetMs != null) {
                    timelineController.seekToWithBridge(targetMs, pauseFirst = true)
                }
            }
        }
    }
    val onDeleteDockTrack: ((PersonTrack) -> Unit)? = if (!isCensoring && dockInteractive) {
        { track -> onOpenDialog(EditorDialog.DeleteTrackConfirm(track.personId)) }
    } else {
        null
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
        shape = RectangleShape,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            val dockAlpha = if (state.isDrawingRegion) 0.45f else 1f
            FacesDockSection(
                title = stringResource(R.string.detected_areas_header),
                emptyIcon = Icons.Default.CropFree,
                emptyHintText = stringResource(R.string.no_areas_tracked_inline),
                deleteAccessibilityLabel = stringResource(R.string.btn_delete_region_track),
                personTracks = state.personTracks,
                faceThumbnails = faceThumbnails,
                selectedPersonIds = activeDockSelection,
                onSelectFaceTrack = onSelectDockTrack,
                onDeleteFaceTrack = onDeleteDockTrack,
                showMultiSelectBadges = isCensoring,
                compactEmptyPlaceholder = !isCensoring,
                modifier = Modifier
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)
                    .graphicsLayer { alpha = dockAlpha },
                headerActions = {
                    AnimatedContent(
                        targetState = isCensoring,
                        transitionSpec = {
                            (fadeIn(tween(180)) + scaleIn(initialScale = 0.94f, animationSpec = tween(180))) togetherWith
                                fadeOut(tween(140))
                        },
                        contentAlignment = Alignment.CenterEnd,
                        label = "areasHeaderActions"
                    ) { censoring ->
                        if (censoring) {
                            val framePeopleCount by remember(playbackPositionMsFlow, state.personTracks) {
                                playbackPositionMsFlow
                                    .map { posMs -> state.visibleTracksAt(posMs).size }
                                    .distinctUntilChanged()
                            }.collectAsStateWithLifecycle(
                                initialValue = state.visibleTracksAt(playbackPositionMsFlow.value).size
                            )
                            CensorDockHeaderActions(
                                personTracksCount = state.personTracks.size,
                                selectedCount = state.selectedPersonIds.size,
                                framePeopleCount = framePeopleCount,
                                onSelectAllInFrame = { onCensorAction(CensorAction.SelectAllInCurrentFrame) },
                                onSelectAllInVideo = { onCensorAction(CensorAction.SelectAllInVideo) },
                                onDeselectAll = { onCensorAction(CensorAction.DeselectAll) }
                            )
                        } else {
                            DetectionDockHeaderActions(
                                durationMs = state.durationMs,
                                isAnalyzing = state.isAnalyzing,
                                analysisProgress = state.analysisProgress,
                                isDrawingRegion = state.isDrawingRegion,
                                onOpenRecognizeFacesDialog = {
                                    if (dockInteractive) onOpenDialog(EditorDialog.Recognize)
                                },
                                onAddRegion = { shape ->
                                    if (!state.isDrawingRegion) {
                                        onDetectionAction(DetectionAction.AddManualRegion(shape))
                                    }
                                }
                            )
                        }
                    }
                }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

            AnimatedContent(
                targetState = activeStep,
                transitionSpec = {
                    EditorMotion.sharedAxisX(
                        forward = targetState == EditorPage.CENSORING,
                        slideFraction = 0.14f,
                        slideDurationMs = 320
                    )
                },
                label = "editorControlsPanel",
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { step ->
                if (step == EditorPage.CENSORING) {
                    CensorStepBody(
                        state = state,
                        isPipetteActive = isPipetteActive,
                        onPipetteToggleRequested = {
                            timelineController.pauseIfPlaying()
                            onPipetteActiveChange(!isPipetteActive)
                        },
                        onPipetteDeactivated = { onPipetteActiveChange(false) },
                        onChooseCustomImage = onChooseCustomImage,
                        onAction = onCensorAction,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val livePosMs by if (state.selectedDetectionTrack != null) {
                        playbackPositionMsFlow.collectAsStateWithLifecycle()
                    } else {
                        remember { mutableLongStateOf(0L) }
                    }
                    DetectionStepBody(
                        state = state,
                        playbackPositionMs = livePosMs,
                        onAction = onDetectionAction,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}
