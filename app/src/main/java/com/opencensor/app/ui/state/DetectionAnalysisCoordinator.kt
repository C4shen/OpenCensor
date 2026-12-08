package com.opencensor.app.ui.state

import android.app.Application
import android.graphics.Bitmap
import com.opencensor.app.R
import com.opencensor.app.core.cancellableRunCatching
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.SampleRatePreset
import com.opencensor.app.data.model.TrackKind
import com.opencensor.app.domain.detector.FaceThumbnail
import com.opencensor.app.domain.detector.VideoAnalysisManager
import com.opencensor.app.domain.media.VideoMediaCacheCoordinator
import com.opencensor.app.ui.EditorError
import com.opencensor.app.ui.EditorUiState
import com.opencensor.app.ui.KeyframeTrackEditor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates long-running AI face analysis and bidirectional region object following,
 * ensuring decoder locks, cached thumbnails, and cancellation flags stay consistent.
 */
internal class DetectionAnalysisCoordinator(
    private val application: Application,
    private val scope: CoroutineScope,
    private val analysisManager: VideoAnalysisManager,
    private val mediaCacheCoordinator: VideoMediaCacheCoordinator,
    private val undoManager: EditorUndoManager,
    private val uiState: MutableStateFlow<EditorUiState>,
    private val loadedImageBitmap: StateFlow<Bitmap?>,
    private val faceThumbnails: MutableStateFlow<Map<Int, FaceThumbnail>>,
    private val currentPlaybackPositionMs: () -> Long,
    private val onSyncPlaybackPosition: (Long) -> Unit,
    private val onPersistAnalysisSettings: (Float) -> Unit,
    private val onRequestPause: () -> Unit,
    private val clearDrawHistory: () -> Unit,
    private val snapshotOf: (EditorUiState) -> EditorStateSnapshot,
    private val mergeDetectedTracksIntoState: (EditorUiState, List<PersonTrack>) -> EditorUiState,
    private val rebuildStateWithTracks: (EditorUiState, List<PersonTrack>, Int?) -> EditorUiState
) {
    private var analysisJob: Job? = null
    private var followRegionJob: Job? = null

    suspend fun cancelActive() {
        val job = analysisJob
        job?.cancel()
        val followJob = followRegionJob
        followJob?.cancel()
        job?.join()
        followJob?.join()
        analysisJob = null
        followRegionJob = null
        uiState.update { it.copy(isAnalyzing = false, isFollowingObject = false) }
    }

    fun startVideoAnalysis() {
        val snapshot = uiState.value
        val uri = snapshot.playbackUri ?: return
        if (snapshot.isExporting) return
        val imageBitmap = loadedImageBitmap.value
        if (snapshot.isImage && imageBitmap == null) {
            uiState.update {
                it.copy(error = EditorError.LoadImage(application.getString(R.string.error_image_bitmap_unavailable)))
            }
            return
        }

        onRequestPause()
        val cancelledCacheJobs = mediaCacheCoordinator.cancelBackgroundDecoders(clearThumbnails = false)
        val previousAnalysisJob = analysisJob
        previousAnalysisJob?.cancel()
        val previousFollowJob = followRegionJob
        previousFollowJob?.cancel()
        undoManager.clear()
        clearDrawHistory()

        val preservedTracks = snapshot.rawPersonTracks.filter { it.isUserCreated || it.kind != TrackKind.FACE }
        val preservedTrackIds = preservedTracks.mapTo(HashSet()) { it.personId }
        val initialPersonId = ((preservedTracks.filter { it.personId < 10_000 }
            .maxOfOrNull { it.personId } ?: 0) + 1).coerceAtLeast(1)
        faceThumbnails.update { current -> current.filterKeys { it in preservedTrackIds } }

        val metadata = VideoAnalysisManager.VideoMetadata(
            durationMs = snapshot.durationMs.coerceAtLeast(1L),
            width = snapshot.videoWidth,
            height = snapshot.videoHeight,
            frameRate = snapshot.frameRate
        )
        val maxStep = SampleRatePreset.maxFrameStepForVideo(snapshot.frameRate)
        val effectiveStep = snapshot.sampleFrameStep.coerceIn(1, maxStep)

        uiState.update { state ->
            mergeDetectedTracksIntoState(state, emptyList()).withoutDrawMode().copy(
                isPlaying = false,
                isPipetteActive = false,
                activeDialog = null,
                isAnalyzing = true,
                analysisProgress = 0f,
                isFollowingObject = false,
                followObjectProgress = 0f,
                error = null
            )
        }

        analysisJob = scope.launch {
            try {
                cancelledCacheJobs.forEach { it.join() }
                previousAnalysisJob?.join()
                previousFollowJob?.join()
                if (!isActive) return@launch
                cancellableRunCatching {
                    if (snapshot.isImage && imageBitmap != null) {
                        analysisManager.analyzeImage(
                            imageBitmap = imageBitmap,
                            model = snapshot.faceDetectionModel,
                            initialPersonId = initialPersonId,
                            onProgress = { prog ->
                                prog.faceThumbnails?.takeIf { it.isNotEmpty() }?.let { thumbs ->
                                    faceThumbnails.update { current -> current + thumbs }
                                }
                                uiState.update { state -> state.copy(analysisProgress = prog.progressFraction) }
                            }
                        )
                    } else {
                        analysisManager.analyzeVideo(
                            videoUri = uri,
                            metadata = metadata,
                            sampleFrameStep = effectiveStep,
                            model = snapshot.faceDetectionModel,
                            initialPersonId = initialPersonId,
                            onProgress = { prog ->
                                prog.faceThumbnails?.takeIf { it.isNotEmpty() }?.let { thumbs ->
                                    faceThumbnails.update { current -> current + thumbs }
                                }
                                uiState.update { state ->
                                    val partialTracks = prog.partialRawTracks
                                    if (partialTracks != null) {
                                        mergeDetectedTracksIntoState(state, partialTracks)
                                            .copy(analysisProgress = prog.progressFraction)
                                    } else {
                                        state.copy(analysisProgress = prog.progressFraction)
                                    }
                                }
                            }
                        )
                    }
                }.onSuccess { finalRawTracks ->
                    uiState.update { state ->
                        mergeDetectedTracksIntoState(state, finalRawTracks).copy(
                            hasAnalyzed = true,
                            isAnalyzing = false,
                            analysisProgress = 1f
                        )
                    }
                }.onFailure { e ->
                    uiState.update {
                        it.copy(
                            isAnalyzing = false,
                            error = EditorError.Analysis(e.localizedMessage)
                        )
                    }
                }
            } finally {
                uiState.update {
                    if (it.isAnalyzing) it.copy(isAnalyzing = false) else it
                }
            }
        }
    }

    fun setFollowSampleRatePreset(preset: SampleRatePreset) {
        uiState.update { state ->
            val resolved = preset.resolveFrameStep(state.frameRate, state.followSampleFrameStep)
            state.copy(
                followSampleRatePreset = preset,
                followSampleFrameStep = resolved
            )
        }
    }

    fun setFollowSampleFrameStep(frameStep: Int) {
        uiState.update { state ->
            val maxStep = SampleRatePreset.maxFrameStepForVideo(state.frameRate)
            val clamped = frameStep.coerceIn(1, maxStep)
            state.copy(
                followSampleFrameStep = clamped,
                followSampleRatePreset = SampleRatePreset.presetForFrameStep(clamped, state.frameRate)
            )
        }
    }

    fun setFollowAdaptShape(adaptShape: Boolean) {
        uiState.update { it.copy(followAdaptShape = adaptShape) }
    }

    fun cancelFollowRegion() {
        val job = followRegionJob
        followRegionJob = null
        job?.cancel()
        uiState.update { it.copy(isFollowingObject = false, followObjectProgress = 0f) }
    }

    fun followSelectedRegion() {
        val snapshot = uiState.value
        val uri = snapshot.playbackUri ?: return
        if (snapshot.isImage || snapshot.isAnalyzing || snapshot.isExporting || snapshot.isDrawingRegion) return
        if (snapshot.isFollowingObject) {
            cancelFollowRegion()
            return
        }
        val selectedTrack = snapshot.selectedDetectionTrack ?: return
        if (selectedTrack.kind != TrackKind.REGION) return
        val anchorMs = currentPlaybackPositionMs().coerceIn(0L, snapshot.durationMs)
        val anchorDet = selectedTrack.detectionAt(anchorMs)?.copy(confidence = 1.0f) ?: return

        onSyncPlaybackPosition(anchorMs)
        onRequestPause()
        val cancelledCacheJobs = mediaCacheCoordinator.cancelBackgroundDecoders(clearThumbnails = false)
        val previousFollow = followRegionJob
        previousFollow?.cancel()

        val metadata = VideoAnalysisManager.VideoMetadata(
            durationMs = snapshot.durationMs.coerceAtLeast(1L),
            width = snapshot.videoWidth,
            height = snapshot.videoHeight,
            frameRate = snapshot.frameRate
        )
        val maxStep = SampleRatePreset.maxFrameStepForVideo(snapshot.frameRate)
        val effectiveFollowStep = snapshot.followSampleFrameStep.coerceIn(1, maxStep)
        val targetPersonId = selectedTrack.personId
        val beforeSnapshot = snapshotOf(snapshot)

        uiState.update {
            it.copy(
                isPlaying = false,
                isPipetteActive = false,
                activeDialog = null,
                isFollowingObject = true,
                followObjectProgress = 0f,
                error = null
            )
        }

        followRegionJob = scope.launch {
            try {
                cancelledCacheJobs.forEach { it.join() }
                previousFollow?.join()
                if (!isActive) return@launch
                cancellableRunCatching {
                    analysisManager.trackRegionObject(
                        videoUri = uri,
                        metadata = metadata,
                        sampleFrameStep = effectiveFollowStep,
                        adaptShape = selectedTrack.capabilities.isFreehandRegion && snapshot.followAdaptShape,
                        existingDetections = selectedTrack.detections,
                        anchorDetection = anchorDet,
                        onProgress = { progress ->
                            uiState.update { it.copy(followObjectProgress = progress.coerceIn(0f, 1f)) }
                        }
                    )
                }.onSuccess { result ->
                    var pushedUndo = false
                    uiState.update { state ->
                        val merged = KeyframeTrackEditor.mergeTrackedRegionWindow(
                            rawTracks = state.rawPersonTracks,
                            targetPersonId = targetPersonId,
                            anchorDetection = result.anchorDetection,
                            trackedDetections = result.trackedDetections,
                            lowerBoundExclusiveMs = result.lowerBoundExclusiveMs,
                            upperBoundExclusiveMs = result.upperBoundExclusiveMs
                        )
                        if (merged != null && merged != state.rawPersonTracks) {
                            pushedUndo = true
                            rebuildStateWithTracks(state, merged, targetPersonId).copy(
                                isFollowingObject = false,
                                followObjectProgress = 1f
                            )
                        } else {
                            state.copy(
                                isFollowingObject = false,
                                followObjectProgress = 1f
                            )
                        }
                    }
                    if (pushedUndo) {
                        undoManager.pushUndo(beforeSnapshot)
                        uiState.update {
                            it.copy(
                                canUndoEdit = undoManager.canUndo,
                                canRedoEdit = undoManager.canRedo
                            )
                        }
                    }
                }.onFailure { e ->
                    uiState.update {
                        it.copy(
                            isFollowingObject = false,
                            followObjectProgress = 0f,
                            error = EditorError.Analysis(e.localizedMessage)
                        )
                    }
                }
            } finally {
                uiState.update { if (it.isFollowingObject) it.copy(isFollowingObject = false) else it }
            }
        }
    }

    fun persistSampleSettings(sensitivity: Float) {
        onPersistAnalysisSettings(sensitivity)
    }
}
