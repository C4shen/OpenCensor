package com.opencensor.app.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.ExoPlayer
import com.opencensor.app.data.model.TrackKind
import com.opencensor.app.domain.detector.FaceThumbnail
import com.opencensor.app.domain.media.PlayheadFrame
import com.opencensor.app.domain.media.ScrubThumbnail
import com.opencensor.app.ui.components.EditorDialogsHost
import com.opencensor.app.ui.components.EditorDockPanel
import com.opencensor.app.ui.components.EditorViewportWithTimeline
import com.opencensor.app.ui.components.FaceDetectionTopBarActions
import com.opencensor.app.ui.components.VideoPreviewViewport
import com.opencensor.app.ui.components.common.AdaptiveEditorScaffold
import com.opencensor.app.ui.components.common.ContinueButton
import com.opencensor.app.ui.components.common.EditorMotion
import com.opencensor.app.ui.components.common.EditorTopBarShell
import com.opencensor.app.ui.components.common.ExportTopBarButton
import com.opencensor.app.ui.components.common.TopBarBackButton
import com.opencensor.app.ui.components.viewport.FullscreenMediaOverlay
import com.opencensor.app.ui.player.EditorTimelineController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Shared editor workspace hosting the Face Detection and Censor Faces steps inside one
 * persistent [AdaptiveEditorScaffold]. Decoupled from [EditorViewModel] via sealed actions and
 * isolated [playbackPositionMsFlow] collection so 30Hz playback ticks only recompose the viewport
 * and timeline without churning the controls panel or faces dock.
 */
@Composable
internal fun EditorWorkspace(
    activeStep: EditorPage,
    state: EditorUiState,
    playbackPositionMsFlow: StateFlow<Long>,
    loadedImageBitmap: Bitmap?,
    scrubThumbnails: List<ScrubThumbnail>,
    activePlayheadFrame: PlayheadFrame?,
    faceThumbnails: Map<Int, FaceThumbnail>,
    exoPlayer: ExoPlayer,
    timelineController: EditorTimelineController,
    isLandscape: Boolean,
    isFullscreen: Boolean,
    onFullscreenChange: (Boolean) -> Unit,
    isPipetteActive: Boolean,
    onPipetteActiveChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onContinue: () -> Unit,
    onExportClick: () -> Unit,
    onOpenDialog: (EditorDialog) -> Unit,
    onDismissDialog: () -> Unit,
    onChooseCustomImage: () -> Unit,
    onDetectionAction: (DetectionAction) -> Unit,
    onCensorAction: (CensorAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val isCensoring = activeStep == EditorPage.CENSORING
    val selectedTrack = state.selectedDetectionTrack
    val detectionKeyframeTimestamps = remember(selectedTrack) {
        selectedTrack?.detections?.map { it.timestampMs }.orEmpty()
    }
    val detectionSelectedSet = remember(state.selectedDetectionPersonId) {
        state.selectedDetectionPersonId?.let { setOf(it) } ?: emptySet()
    }
    val canContinueToCensoring = state.personTracks.isNotEmpty() &&
        !state.isAnalyzing &&
        !state.isFollowingObject &&
        !state.isDrawingRegion
    val canExport = state.videoUri != null &&
        state.durationMs > 0L &&
        !state.isAnalyzing &&
        !state.isFollowingObject &&
        !state.isExporting &&
        !state.isDrawingRegion

    var isEditMode by rememberSaveable(state.videoUri) { mutableStateOf(false) }
    var isCensorSelectMode by rememberSaveable(state.videoUri) { mutableStateOf(false) }

    LaunchedEffect(activeStep, state.isAnalyzing, isPipetteActive) {
        if (activeStep != EditorPage.DETECTION || state.isAnalyzing) {
            isEditMode = false
        }
        if (activeStep != EditorPage.CENSORING || state.isAnalyzing || isPipetteActive) {
            isCensorSelectMode = false
        }
    }

    EditorDialogsHost(
        state = state,
        onDetectionAction = onDetectionAction,
        onDismissDialog = onDismissDialog
    )

    var showMediaControls by remember(state.videoUri, isFullscreen) { mutableStateOf(true) }
    var isScrubbingHud by remember(state.videoUri, isFullscreen) { mutableStateOf(false) }
    var hudInteractionTick by remember { mutableIntStateOf(0) }

    val isViewportInteractionMode = (!isCensoring && (isEditMode || state.isDrawingRegion)) ||
        (isCensoring && isCensorSelectMode) ||
        isPipetteActive
    val showMediaHud = showMediaControls && !isViewportInteractionMode

    LaunchedEffect(
        isFullscreen,
        isViewportInteractionMode,
        showMediaControls,
        state.isPlaying,
        state.isImage,
        isScrubbingHud,
        hudInteractionTick
    ) {
        if (showMediaControls && !isViewportInteractionMode && !state.isImage && state.isPlaying && !isScrubbingHud) {
            delay(3000L)
            showMediaControls = false
        }
    }

    val latestState by rememberUpdatedState(state)
    val latestImageBitmap by rememberUpdatedState(loadedImageBitmap)
    val latestScrubThumbnails by rememberUpdatedState(scrubThumbnails)
    val latestPlayheadFrame by rememberUpdatedState(activePlayheadFrame)
    val latestIsCensoring by rememberUpdatedState(isCensoring)
    val latestDetectionSelectedSet by rememberUpdatedState(detectionSelectedSet)
    val latestIsPipetteActive by rememberUpdatedState(isPipetteActive)
    val latestIsEditMode by rememberUpdatedState(isEditMode)
    val latestIsCensorSelectMode by rememberUpdatedState(isCensorSelectMode)
    val latestShowMediaHud by rememberUpdatedState(showMediaHud)
    val latestOnPipetteActiveChange by rememberUpdatedState(onPipetteActiveChange)
    val latestOnOpenDialog by rememberUpdatedState(onOpenDialog)

    val sharedViewport = remember(exoPlayer, timelineController, onDetectionAction, onCensorAction) {
        movableContentOf {
                viewportModifier: Modifier,
                inFullscreen: Boolean,
                showOverlayControls: Boolean,
                onViewportTap: () -> Unit ->
            val s = latestState
            val censoring = latestIsCensoring
            val editing = !censoring && latestIsEditMode
            val selecting = censoring && latestIsCensorSelectMode
            val livePositionMs by playbackPositionMsFlow.collectAsStateWithLifecycle()

            VideoPreviewViewport(
                exoPlayer = exoPlayer,
                videoUri = s.playbackUri,
                imageBitmap = latestImageBitmap,
                playheadFrameBitmap = latestPlayheadFrame?.bitmap,
                videoWidth = s.videoWidth,
                videoHeight = s.videoHeight,
                durationMs = s.durationMs,
                scrubThumbnails = latestScrubThumbnails,
                scrubSeekBridge = timelineController.scrubSeekBridge,
                currentPositionMs = livePositionMs,
                isPlaying = s.isPlaying,
                personTracks = s.personTracks,
                selectedPersonIds = if (censoring) s.selectedPersonIds else latestDetectionSelectedSet,
                showBoundingBoxHighlights = s.showBoundingBoxHighlights,
                applyCensorEffects = censoring,
                isPipetteActive = !inFullscreen && censoring && latestIsPipetteActive,
                onPipetteColorPicked = { colorArgb ->
                    onCensorAction(CensorAction.SetSolidColor(colorArgb))
                    latestOnPipetteActiveChange(false)
                },
                onCancelPipette = { latestOnPipetteActiveChange(false) },
                isDrawMode = !censoring && s.isDrawingRegion,
                editingDrawTrackId = s.editingDrawTrackId,
                isDrawEraserActive = s.isDrawEraserActive,
                pendingDrawStrokes = s.pendingDrawStrokes,
                drawBrushRadiusNorm = s.drawBrushRadiusNorm,
                onAddDrawStroke = { points -> onDetectionAction(DetectionAction.AddDrawStroke(points)) },
                onDrawBrushRadiusChange = { radius -> onDetectionAction(DetectionAction.SetDrawBrushRadius(radius)) },
                onToggleDrawEraser = { onDetectionAction(DetectionAction.ToggleDrawEraser) },
                onFinishDrawMode = { onDetectionAction(DetectionAction.FinishDrawMode) },
                canEditSelectedBrush = !censoring &&
                    s.selectedDetectionTrack?.detections?.any { it.brushMask != null } == true,
                onStartEditDrawBrush = if (!censoring && !s.isAnalyzing && !s.isFollowingObject) {
                    { onDetectionAction(DetectionAction.StartEditDrawRegion) }
                } else {
                    null
                },
                canFollowObject = !censoring &&
                    !s.isImage &&
                    !s.isAnalyzing &&
                    !s.isExporting &&
                    s.selectedDetectionTrack?.kind == TrackKind.REGION &&
                    s.selectedDetectionTrack?.activeBoxAt(livePositionMs) != null,
                isFollowingObject = s.isFollowingObject,
                followObjectProgress = s.followObjectProgress,
                onFollowObjectClick = if (!censoring && !s.isImage && !s.isAnalyzing && !s.isExporting) {
                    {
                        hudInteractionTick++
                        if (s.isFollowingObject) {
                            onDetectionAction(DetectionAction.CancelFollowRegion)
                        } else {
                            latestOnOpenDialog(EditorDialog.FollowObject)
                        }
                    }
                } else {
                    null
                },
                onTogglePersonSelection = { personId ->
                    if (censoring) {
                        onCensorAction(CensorAction.TogglePersonSelection(personId))
                    } else {
                        onDetectionAction(DetectionAction.ToggleTrackSelection(personId))
                    }
                },
                isFullscreen = inFullscreen,
                showOverlayControls = showOverlayControls,
                isMediaControlsVisible = latestShowMediaHud,
                isEditMode = editing,
                onToggleEditMode = if (!censoring && !s.isAnalyzing) {
                    {
                        val nextEdit = !latestIsEditMode
                        if (nextEdit) {
                            timelineController.pauseIfPlaying()
                        }
                        if (!nextEdit) {
                            showMediaControls = true
                            hudInteractionTick++
                        }
                        isEditMode = nextEdit
                    }
                } else {
                    null
                },
                isSelectMode = selecting,
                onToggleSelectMode = if (censoring && !s.isAnalyzing) {
                    {
                        val nextSelect = !latestIsCensorSelectMode
                        if (nextSelect) {
                            timelineController.pauseIfPlaying()
                        }
                        if (!nextSelect) {
                            showMediaControls = true
                            hudInteractionTick++
                        }
                        isCensorSelectMode = nextSelect
                    }
                } else {
                    null
                },
                onSelectPersonForEdit = { onDetectionAction(DetectionAction.SelectTrackForEdit(it)) },
                onMovePersonGestureStart = { onDetectionAction(DetectionAction.TransformGestureStart) },
                onMovePersonGestureEnd = { onDetectionAction(DetectionAction.TransformGestureEnd) },
                onMovePersonDelta = { dxNorm, dyNorm ->
                    onDetectionAction(DetectionAction.TransformSelectedFace(dxNorm, dyNorm, 1f, 1f))
                },
                hasKeyframeHere = s.selectedDetectionTrack?.hasKeyframeAt(livePositionMs) == true,
                onToggleKeyframeAtCurrentTime = if (!censoring && !s.isImage) {
                    {
                        hudInteractionTick++
                        onDetectionAction(DetectionAction.ToggleKeyframeAtCurrentTime)
                    }
                } else {
                    null
                },
                onDeleteSelectedFace = if (!censoring) {
                    {
                        hudInteractionTick++
                        onDetectionAction(DetectionAction.DeleteSelectedTrack)
                    }
                } else {
                    null
                },
                onToggleHighlights = { onCensorAction(CensorAction.ToggleBoundingBoxHighlights) },
                onViewportTap = onViewportTap,
                modifier = viewportModifier
            )
        }
    }

    if (isFullscreen) {
        WorkspaceFullscreenHost(
            state = state,
            playbackPositionMsFlow = playbackPositionMsFlow,
            isCensoring = isCensoring,
            detectionKeyframeTimestamps = detectionKeyframeTimestamps,
            showMediaHud = showMediaHud,
            showOverlayControls = showMediaControls || isViewportInteractionMode,
            isViewportInteractionMode = isViewportInteractionMode,
            timelineController = timelineController,
            onToggleMediaControls = {
                showMediaControls = !showMediaControls
                hudInteractionTick++
            },
            onScrubbingChanged = { isScrubbingHud = it },
            onInteraction = { hudInteractionTick++ },
            onExitFullscreen = { onFullscreenChange(false) },
            sharedViewport = sharedViewport,
            modifier = modifier
        )
        return
    }

    AdaptiveEditorScaffold(
        isLandscape = isLandscape,
        modifier = modifier,
        topBar = {
            WorkspaceTopBar(
                activeStep = activeStep,
                canUndo = state.canUndoActiveMode,
                canRedo = state.canRedoActiveMode,
                canContinueToCensoring = canContinueToCensoring,
                canExport = canExport,
                onBack = {
                    timelineController.pauseIfPlaying()
                    onBack()
                },
                onUndo = { onDetectionAction(DetectionAction.Undo) },
                onRedo = { onDetectionAction(DetectionAction.Redo) },
                onContinue = {
                    timelineController.pauseIfPlaying()
                    onContinue()
                },
                onExportClick = {
                    timelineController.pauseIfPlaying()
                    onExportClick()
                }
            )
        },
        viewportAndTimeline = { viewportModifier ->
            EditorViewportWithTimeline(
                state = state,
                playbackPositionMsFlow = playbackPositionMsFlow,
                controller = timelineController,
                expandViewportToFillHeight = isLandscape,
                viewportContent = {
                    sharedViewport(
                        if (isLandscape) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
                        false,
                        true
                    ) {}
                },
                keyframeTimestampsMs = if (isCensoring) emptyList() else detectionKeyframeTimestamps,
                showKeyframeNav = !isCensoring && selectedTrack != null,
                onSeekToKeyframe = { targetMs ->
                    timelineController.seekToWithBridge(targetMs, pauseFirst = true)
                },
                onToggleKeyframeAtCurrentTime = {
                    onDetectionAction(DetectionAction.ToggleKeyframeAtCurrentTime)
                },
                onEnterFullscreen = {
                    onPipetteActiveChange(false)
                    onFullscreenChange(true)
                },
                modifier = viewportModifier
            )
        },
        controlsPanel = { panelModifier ->
            EditorDockPanel(
                activeStep = activeStep,
                state = state,
                playbackPositionMsFlow = playbackPositionMsFlow,
                faceThumbnails = faceThumbnails,
                detectionSelectedSet = detectionSelectedSet,
                timelineController = timelineController,
                isPipetteActive = isPipetteActive,
                onPipetteActiveChange = onPipetteActiveChange,
                onOpenDialog = onOpenDialog,
                onChooseCustomImage = onChooseCustomImage,
                onDetectionAction = onDetectionAction,
                onCensorAction = onCensorAction,
                modifier = panelModifier
            )
        }
    )
}

@Composable
private fun WorkspaceFullscreenHost(
    state: EditorUiState,
    playbackPositionMsFlow: StateFlow<Long>,
    isCensoring: Boolean,
    detectionKeyframeTimestamps: List<Long>,
    showMediaHud: Boolean,
    showOverlayControls: Boolean,
    isViewportInteractionMode: Boolean,
    timelineController: EditorTimelineController,
    onToggleMediaControls: () -> Unit,
    onScrubbingChanged: (Boolean) -> Unit,
    onInteraction: () -> Unit,
    onExitFullscreen: () -> Unit,
    sharedViewport: @Composable (Modifier, Boolean, Boolean, () -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    val livePosMs by playbackPositionMsFlow.collectAsStateWithLifecycle()
    val selectedTrack = state.selectedDetectionTrack

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        sharedViewport(
            Modifier.fillMaxSize(),
            true,
            showOverlayControls
        ) {
            if (!isViewportInteractionMode) {
                onToggleMediaControls()
            }
        }

        FullscreenMediaOverlay(
            visible = showMediaHud,
            isFullscreen = true,
            isImage = state.isImage,
            currentPositionMs = livePosMs,
            durationMs = state.durationMs,
            isPlaying = state.isPlaying,
            isReadyToPlay = timelineController.isReadyToPlay,
            isSeeking = timelineController.scrubSeekBridge.pendingSeekTargetMs != null,
            isAnalyzing = state.isAnalyzing,
            analysisProgress = state.analysisProgress,
            keyframeTimestampsMs = if (isCensoring) emptyList() else detectionKeyframeTimestamps,
            showKeyframeNav = !isCensoring && selectedTrack != null,
            prevKeyframeMs = selectedTrack?.previousKeyframeTimestamp(livePosMs),
            nextKeyframeMs = selectedTrack?.nextKeyframeTimestamp(livePosMs),
            onSeekToKeyframe = { targetMs ->
                timelineController.seekToWithBridge(targetMs, pauseFirst = true)
            },
            onTogglePlayPause = timelineController::togglePlayPause,
            onStepBackward = { timelineController.stepFrame(-1) },
            onStepForward = { timelineController.stepFrame(+1) },
            onSeekTo = { targetMs -> timelineController.seekToWithBridge(targetMs) },
            onScrubPositionSettled = timelineController::onScrubPositionSettled,
            onScrubStateChanged = { scrubbing, posMs ->
                onScrubbingChanged(scrubbing)
                timelineController.onScrubStateChanged(scrubbing, posMs)
            },
            onInteraction = onInteraction,
            onExitFullscreen = onExitFullscreen
        )
    }
}

@Composable
private fun WorkspaceTopBar(
    activeStep: EditorPage,
    canUndo: Boolean,
    canRedo: Boolean,
    canContinueToCensoring: Boolean,
    canExport: Boolean,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onContinue: () -> Unit,
    onExportClick: () -> Unit
) {
    EditorTopBarShell(
        leading = { TopBarBackButton(onClick = onBack) },
        middle = {
            AnimatedContent(
                targetState = activeStep,
                transitionSpec = {
                    EditorMotion.sharedAxisX(
                        forward = targetState == EditorPage.CENSORING,
                        slideFraction = 0.22f,
                        slideDurationMs = 280,
                        clip = false
                    )
                },
                contentAlignment = Alignment.CenterStart,
                label = "editorTopBarActions"
            ) { step ->
                if (step == EditorPage.CENSORING) {
                    Box(Modifier)
                } else {
                    FaceDetectionTopBarActions(
                        canUndo = canUndo,
                        canRedo = canRedo,
                        onUndo = onUndo,
                        onRedo = onRedo
                    )
                }
            }
        },
        trailing = {
            AnimatedContent(
                targetState = activeStep,
                transitionSpec = {
                    EditorMotion.sharedAxisX(
                        forward = targetState == EditorPage.CENSORING,
                        slideFraction = 0.25f,
                        slideDurationMs = 280,
                        clip = false
                    )
                },
                contentAlignment = Alignment.CenterEnd,
                label = "editorTopBarCta"
            ) { step ->
                if (step == EditorPage.CENSORING) {
                    ExportTopBarButton(enabled = canExport, onClick = onExportClick)
                } else {
                    ContinueButton(enabled = canContinueToCensoring, onClick = onContinue)
                }
            }
        }
    )
}
