package com.opencensor.app.ui.state

import android.app.Application
import android.graphics.Bitmap
import com.opencensor.app.R
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionShape
import com.opencensor.app.data.model.SampleRatePreset
import com.opencensor.app.data.model.TrackKind
import com.opencensor.app.data.model.TrackSensitivityFilter
import com.opencensor.app.domain.detector.FaceThumbnail
import com.opencensor.app.domain.detector.VideoAnalysisManager
import com.opencensor.app.domain.media.PlayheadFrame
import com.opencensor.app.domain.media.VideoMediaCacheCoordinator
import com.opencensor.app.ui.DetectionAction
import com.opencensor.app.ui.EditorUiState
import com.opencensor.app.ui.KeyframeTrackEditor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Facade controller for the Detection & Regions step, delegating thumbnail sync, freehand brush
 * drawing, and long-running AI/OpenCV/MagicTouch pipelines to focused coordinators.
 */
internal class EditorDetectionController(
    private val application: Application,
    scope: CoroutineScope,
    analysisManager: VideoAnalysisManager,
    mediaCacheCoordinator: VideoMediaCacheCoordinator,
    private val undoManager: EditorUndoManager,
    private val uiState: MutableStateFlow<EditorUiState>,
    loadedImageBitmap: StateFlow<Bitmap?>,
    activePlayheadFrame: StateFlow<PlayheadFrame?>,
    private val faceThumbnails: MutableStateFlow<Map<Int, FaceThumbnail>>,
    private val currentPlaybackPositionMs: () -> Long,
    private val onSyncPlaybackPosition: (Long) -> Unit,
    onPersistAnalysisSettings: (Float) -> Unit,
    private val onRequestPause: () -> Unit
) {
    private val counterLock = Any()
    private var nextManualIdCounter = 10_000
    private var nextBrushRevisionCounter = 1L

    fun allocateManualId(): Int = synchronized(counterLock) { nextManualIdCounter++ }
    fun allocateBrushRevisionId(): Long = synchronized(counterLock) { nextBrushRevisionCounter++ }

    fun getCounters(): Pair<Int, Long> = synchronized(counterLock) {
        nextManualIdCounter to nextBrushRevisionCounter
    }

    fun restoreCounters(manualId: Int, brushRevision: Long) = synchronized(counterLock) {
        nextManualIdCounter = manualId.coerceAtLeast(10_000)
        nextBrushRevisionCounter = brushRevision.coerceAtLeast(1L)
    }

    @Suppress("unused")
    private val thumbnailSyncCoordinator = FaceThumbnailSyncCoordinator(
        scope = scope,
        uiState = uiState,
        loadedImageBitmap = loadedImageBitmap,
        activePlayheadFrame = activePlayheadFrame,
        faceThumbnails = faceThumbnails,
        analysisManager = analysisManager
    )

    private val brushController = BrushDrawingController(
        application = application,
        uiState = uiState,
        currentPlaybackPositionMs = currentPlaybackPositionMs,
        onSyncPlaybackPosition = onSyncPlaybackPosition,
        onRequestPause = onRequestPause,
        allocateManualId = ::allocateManualId,
        allocateBrushRevisionId = ::allocateBrushRevisionId,
        onBeforeCommitTrackEdit = { snapshotState ->
            undoManager.pushUndo(snapshotOf(snapshotState))
        },
        rebuildStateWithTracks = { state, rawTracks, configMap, preferredDetectionId ->
            state.withRecomputedTracks(
                rawTracks = rawTracks,
                configMap = configMap,
                preferredDetectionPersonId = preferredDetectionId
            )
        }
    )

    private val analysisCoordinator = DetectionAnalysisCoordinator(
        application = application,
        scope = scope,
        analysisManager = analysisManager,
        mediaCacheCoordinator = mediaCacheCoordinator,
        undoManager = undoManager,
        uiState = uiState,
        loadedImageBitmap = loadedImageBitmap,
        faceThumbnails = faceThumbnails,
        currentPlaybackPositionMs = currentPlaybackPositionMs,
        onSyncPlaybackPosition = onSyncPlaybackPosition,
        onPersistAnalysisSettings = onPersistAnalysisSettings,
        onRequestPause = onRequestPause,
        clearDrawHistory = brushController::clearHistory,
        snapshotOf = ::snapshotOf,
        mergeDetectedTracksIntoState = { state, tracks ->
            state.withDetectedFacesMerged(tracks)
        },
        rebuildStateWithTracks = { state, rawTracks, preferredDetectionId ->
            state.withRecomputedTracks(
                rawTracks = rawTracks,
                preferredDetectionPersonId = preferredDetectionId
            )
        }
    )

    suspend fun cancelActiveAnalysis() = analysisCoordinator.cancelActive()

    fun cancelActiveDraw() = brushController.cancel()

    fun handleAction(action: DetectionAction) {
        when (action) {
            DetectionAction.StartAnalysis -> analysisCoordinator.startVideoAnalysis()
            is DetectionAction.SetSensitivity -> setDetectionSensitivity(action.sensitivity)
            is DetectionAction.SetFaceDetectionModel -> uiState.update { it.copy(faceDetectionModel = action.model) }
            is DetectionAction.SetSampleRatePreset -> setSampleRatePreset(action.preset)
            is DetectionAction.SetSampleFrameStep -> setSampleFrameStep(action.frameStep)
            is DetectionAction.SetFollowSampleRatePreset -> analysisCoordinator.setFollowSampleRatePreset(action.preset)
            is DetectionAction.SetFollowSampleFrameStep -> analysisCoordinator.setFollowSampleFrameStep(action.frameStep)
            is DetectionAction.SetFollowAdaptShape -> analysisCoordinator.setFollowAdaptShape(action.adaptShape)
            DetectionAction.Undo -> if (uiState.value.isDrawingRegion) {
                brushController.undoStroke()
            } else {
                undoEditAction()
            }
            DetectionAction.Redo -> if (uiState.value.isDrawingRegion) {
                brushController.redoStroke()
            } else {
                redoEditAction()
            }
            is DetectionAction.AddManualRegion -> addManualRegionAtCurrentTime(action.shape)
            DetectionAction.StartEditDrawRegion -> brushController.startEditSelected()
            is DetectionAction.AddDrawStroke -> brushController.addStroke(action.points)
            is DetectionAction.SetDrawBrushRadius -> brushController.setBrushRadius(action.radiusNorm)
            DetectionAction.ToggleDrawEraser -> brushController.toggleEraser()
            DetectionAction.FinishDrawMode -> brushController.finish()
            DetectionAction.CancelDrawMode -> brushController.cancel()
            DetectionAction.FollowSelectedRegion -> analysisCoordinator.followSelectedRegion()
            DetectionAction.CancelFollowRegion -> analysisCoordinator.cancelFollowRegion()
            DetectionAction.ToggleKeyframeAtCurrentTime -> toggleKeyframeAtCurrentTime()
            is DetectionAction.DeleteTrack -> deletePersonTrack(action.personId)
            DetectionAction.DeleteSelectedTrack -> deleteSelectedPersonTrack()
            is DetectionAction.ToggleTrackSelection -> toggleDetectionTrackSelection(action.personId)
            is DetectionAction.SelectTrackForEdit -> selectDetectionTrack(action.personId)
            DetectionAction.TransformGestureStart -> startTransformGesture()
            DetectionAction.TransformGestureEnd -> endTransformGesture()
            is DetectionAction.TransformSelectedFace -> transformSelectedFaceAtCurrentTime(
                dxNorm = action.dxNorm,
                dyNorm = action.dyNorm,
                scaleX = action.scaleX,
                scaleY = action.scaleY,
                dRotationDeg = action.dRotationDeg
            )
        }
    }

    fun snapshotOf(state: EditorUiState = uiState.value): EditorStateSnapshot {
        return EditorStateSnapshot(
            rawPersonTracks = state.rawPersonTracks,
            personConfigMap = state.personConfigMap,
            selectedDetectionPersonId = state.selectedDetectionPersonId,
            selectedPersonIds = state.selectedPersonIds,
            activePresetId = state.activePresetId
        )
    }

    fun applyEditorSnapshot(snapshot: EditorStateSnapshot) {
        uiState.update { state ->
            state.withRecomputedTracks(
                rawTracks = snapshot.rawPersonTracks,
                configMap = snapshot.personConfigMap,
                preferredDetectionPersonId = snapshot.selectedDetectionPersonId,
                preferredSelectedPersonIds = snapshot.selectedPersonIds
            ).copy(activePresetId = snapshot.activePresetId)
        }
    }

    private fun EditorUiState.withRecomputedTracks(
        rawTracks: List<PersonTrack> = this.rawPersonTracks,
        configMap: Map<Int, CensorConfig> = this.personConfigMap + this.personTracks.associate { it.personId to it.config },
        sensitivity: Float = this.detectionSensitivity,
        preserveSelections: Boolean = true,
        preferredDetectionPersonId: Int? = this.selectedDetectionPersonId,
        preferredSelectedPersonIds: Set<Int> = this.selectedPersonIds
    ): EditorUiState {
        val filteredTracks = TrackSensitivityFilter.filterTracks(
            rawTracks = rawTracks,
            sensitivity = sensitivity,
            existingConfigs = configMap
        )
        val syncedConfigs = configMap + filteredTracks.associate { it.personId to it.config }
        val validIds = filteredTracks.map { it.personId }.toSet()
        return copy(
            rawPersonTracks = rawTracks,
            personConfigMap = syncedConfigs,
            personTracks = filteredTracks,
            selectedDetectionPersonId = if (preserveSelections) {
                preferredDetectionPersonId?.takeIf { it in validIds }
            } else {
                null
            },
            selectedPersonIds = if (preserveSelections) {
                preferredSelectedPersonIds.intersect(validIds)
            } else {
                emptySet()
            },
            canUndoEdit = undoManager.canUndo,
            canRedoEdit = undoManager.canRedo
        )
    }

    private fun EditorUiState.withDetectedFacesMerged(
        detectedTracks: List<PersonTrack>
    ): EditorUiState {
        val (mergedTracks, preservedConfigs, nextSelectedId) = KeyframeTrackEditor.mergeDetectedFaceTracks(
            rawTracks = rawPersonTracks,
            personConfigMap = personConfigMap,
            detectedFaceTracks = detectedTracks,
            selectedDetectionPersonId = selectedDetectionPersonId
        )
        return withRecomputedTracks(
            rawTracks = mergedTracks,
            configMap = preservedConfigs,
            preserveSelections = true,
            preferredDetectionPersonId = nextSelectedId
        )
    }

    private fun setDetectionSensitivity(sensitivity: Float) {
        val clamped = sensitivity.coerceIn(0f, 1f)
        analysisCoordinator.persistSampleSettings(clamped)
        uiState.update { state ->
            state.withRecomputedTracks(sensitivity = clamped).copy(detectionSensitivity = clamped)
        }
    }

    private fun setSampleRatePreset(preset: SampleRatePreset) {
        val current = uiState.value
        val resolved = preset.resolveFrameStep(current.frameRate, current.sampleFrameStep)
        uiState.update { state ->
            state.copy(
                sampleRatePreset = preset,
                sampleFrameStep = resolved
            )
        }
    }

    private fun setSampleFrameStep(frameStep: Int) {
        val current = uiState.value
        val maxStep = SampleRatePreset.maxFrameStepForVideo(current.frameRate)
        val clamped = frameStep.coerceIn(1, maxStep)
        val matchedPreset = SampleRatePreset.presetForFrameStep(clamped, current.frameRate)
        uiState.update { state ->
            state.copy(
                sampleRatePreset = matchedPreset,
                sampleFrameStep = clamped
            )
        }
    }

    private fun startTransformGesture() {
        onRequestPause()
        undoManager.beginGesture(snapshotOf())
    }

    private fun endTransformGesture() {
        if (undoManager.commitGestureIfChanged(uiState.value.rawPersonTracks)) {
            uiState.update {
                it.copy(
                    canUndoEdit = undoManager.canUndo,
                    canRedoEdit = undoManager.canRedo
                )
            }
        }
    }

    fun undoEditAction() {
        val target = undoManager.undo(snapshotOf()) ?: return
        applyEditorSnapshot(target)
    }

    fun redoEditAction() {
        val target = undoManager.redo(snapshotOf()) ?: return
        applyEditorSnapshot(target)
    }

    private fun deletePersonTrack(personId: Int) {
        if (uiState.value.rawPersonTracks.none { it.personId == personId }) return
        onRequestPause()
        undoManager.pushUndo(snapshotOf())
        faceThumbnails.update { it - personId }
        uiState.update { state ->
            val nextSelectedId = if (state.selectedDetectionPersonId == personId) {
                null
            } else {
                state.selectedDetectionPersonId
            }
            state.withRecomputedTracks(
                rawTracks = state.rawPersonTracks.filterNot { it.personId == personId },
                configMap = state.personConfigMap - personId,
                preferredDetectionPersonId = nextSelectedId
            ).copy(isPlaying = false, isPipetteActive = false)
        }
    }

    private fun deleteSelectedPersonTrack() {
        val targetId = uiState.value.selectedDetectionPersonId ?: return
        deletePersonTrack(targetId)
    }

    private fun toggleDetectionTrackSelection(personId: Int) {
        uiState.update { state ->
            if (state.isAnalyzing || state.isDrawingRegion) return@update state
            val nextId = if (state.selectedDetectionPersonId == personId) null else personId
            state.copy(selectedDetectionPersonId = nextId)
        }
    }

    private fun selectDetectionTrack(personId: Int) {
        uiState.update { state ->
            if (state.isAnalyzing || state.isDrawingRegion || state.selectedDetectionPersonId == personId) {
                return@update state
            }
            state.copy(selectedDetectionPersonId = personId)
        }
    }

    private fun resolveActiveTimestampMs(state: EditorUiState): Long =
        if (state.isImage) 0L else currentPlaybackPositionMs().coerceIn(0L, state.durationMs)

    private fun addManualRegionAtCurrentTime(shape: RegionShape) {
        val currentState = uiState.value
        if (currentState.isBusyProcessing) return
        if (shape == RegionShape.FREEHAND) {
            brushController.startNewFreehand()
            return
        }

        val maskShape = if (shape == RegionShape.RECTANGLE) MaskShape.RECTANGLE else MaskShape.ELLIPSE
        onRequestPause()
        undoManager.pushUndo(snapshotOf(currentState))
        val newId = allocateManualId()
        val timestampMs = resolveActiveTimestampMs(currentState)
        onSyncPlaybackPosition(timestampMs)
        brushController.clearHistory()

        uiState.update { state ->
            val frameAspect = state.videoWidth.coerceAtLeast(1).toFloat() /
                state.videoHeight.coerceAtLeast(1).toFloat()
            val (newTrack, defaultConfig) = KeyframeTrackEditor.createManualTrack(
                personId = newId,
                label = application.getString(R.string.region_track_label, state.regionTracks.size + 1),
                timestampMs = timestampMs,
                kind = TrackKind.REGION,
                maskShape = maskShape,
                safetyMargin = 0f,
                initialBounds = NormalizedRect.defaultCenterSquare(frameAspect),
                frameAspectRatio = frameAspect,
                regionShape = shape
            )
            state.withRecomputedTracks(
                rawTracks = state.rawPersonTracks + newTrack,
                configMap = state.personConfigMap + (newId to defaultConfig),
                preferredDetectionPersonId = newId
            ).withoutDrawMode().copy(isPlaying = false)
        }
    }

    private fun toggleKeyframeAtCurrentTime() {
        val currentState = uiState.value
        val targetId = currentState.selectedDetectionPersonId ?: return
        val currentMs = resolveActiveTimestampMs(currentState)
        val updatedRaw = KeyframeTrackEditor.toggleKeyframeAt(
            rawTracks = currentState.rawPersonTracks,
            displayTracks = currentState.personTracks,
            targetPersonId = targetId,
            timestampMs = currentMs
        ) ?: return

        onSyncPlaybackPosition(currentMs)
        onRequestPause()
        undoManager.pushUndo(snapshotOf(currentState))
        uiState.update { state ->
            state.withRecomputedTracks(rawTracks = updatedRaw).copy(
                isPlaying = false
            )
        }
    }

    private fun transformSelectedFaceAtCurrentTime(
        dxNorm: Float,
        dyNorm: Float,
        scaleX: Float,
        scaleY: Float = scaleX,
        dRotationDeg: Float = 0f
    ) {
        if (dxNorm == 0f && dyNorm == 0f && scaleX == 1f && scaleY == 1f && dRotationDeg == 0f) return
        onRequestPause()
        val timestampMs = resolveActiveTimestampMs(uiState.value)
        uiState.update { state ->
            val targetId = state.selectedDetectionPersonId ?: return@update state
            val updatedRaw = KeyframeTrackEditor.transformTrackAt(
                rawTracks = state.rawPersonTracks,
                displayTracks = state.personTracks,
                targetPersonId = targetId,
                timestampMs = timestampMs,
                dxNorm = dxNorm,
                dyNorm = dyNorm,
                scaleX = scaleX,
                scaleY = scaleY,
                dRotationDeg = dRotationDeg
            ) ?: return@update state

            state.withRecomputedTracks(rawTracks = updatedRaw)
        }
    }
}
