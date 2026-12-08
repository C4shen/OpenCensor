package com.opencensor.app.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.opencensor.app.AppContainer
import com.opencensor.app.OpenCensorApplication
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.data.model.SampleRatePreset
import com.opencensor.app.data.repository.EditorDraftRepository
import com.opencensor.app.data.repository.PresetRepository
import com.opencensor.app.domain.detector.FaceThumbnail
import com.opencensor.app.domain.detector.VideoAnalysisManager
import com.opencensor.app.domain.media.PlayheadFrame
import com.opencensor.app.domain.media.ScrubThumbnail
import com.opencensor.app.domain.render.VideoExportManager
import com.opencensor.app.service.ProcessingNotifier
import com.opencensor.app.ui.state.EditorCensorController
import com.opencensor.app.ui.state.EditorDetectionController
import com.opencensor.app.ui.state.EditorExportController
import com.opencensor.app.ui.state.EditorMediaController
import com.opencensor.app.ui.state.EditorUndoManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Facade ViewModel coordinating focused state delegates for Media/Draft Persistence/Playback Cache,
 * Detection & Keyframes, Censoring & Presets, Navigation/Modes, and Media Export.
 */
class EditorViewModel(
    application: Application,
    savedStateHandle: SavedStateHandle,
    container: AppContainer,
    private val presetRepository: PresetRepository = container.presetRepository,
    draftRepository: EditorDraftRepository = container.draftRepository,
    private val analysisManager: VideoAnalysisManager = container.createVideoAnalysisManager(),
    private val exportManager: VideoExportManager = container.createVideoExportManager(),
    private val processingNotifier: ProcessingNotifier = container.processingNotifier,
    dispatchers: DispatcherProvider = container.dispatchers
) : AndroidViewModel(application) {

    /**
     * Convenience constructor preserved for default `AndroidViewModelFactory` and existing
     * instrumentation tests that instantiate `EditorViewModel(application)` directly.
     */
    constructor(application: Application) : this(
        application = application,
        savedStateHandle = SavedStateHandle(),
        container = (application as? OpenCensorApplication)?.container ?: AppContainer(application)
    )

    private sealed interface PendingMediaAction {
        data class Export(val action: ExportAction) : PendingMediaAction
        data class Censor(val action: CensorAction) : PendingMediaAction
    }

    private val undoManager = EditorUndoManager()
    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    // Single authoritative playback position stream; high-frequency ticks never mutate EditorUiState
    private val _playbackPositionMs = MutableStateFlow(0L)
    val playbackPositionMs: StateFlow<Long> = _playbackPositionMs.asStateFlow()

    private val _pausePlayerRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val pausePlayerRequests: SharedFlow<Unit> = _pausePlayerRequests.asSharedFlow()

    private val _faceThumbnails = MutableStateFlow<Map<Int, FaceThumbnail>>(emptyMap())
    val faceThumbnails: StateFlow<Map<Int, FaceThumbnail>> = _faceThumbnails.asStateFlow()

    private val pendingActionsAfterMediaLoad = ArrayDeque<PendingMediaAction>()
    private val pendingActionLock = Any()

    private lateinit var detectionController: EditorDetectionController
    private lateinit var censorController: EditorCensorController
    private lateinit var exportController: EditorExportController

    private val mediaController = EditorMediaController(
        application = application,
        scope = viewModelScope,
        dispatchers = dispatchers,
        savedStateHandle = savedStateHandle,
        draftRepository = draftRepository,
        analysisManager = analysisManager,
        undoManager = undoManager,
        uiState = _uiState,
        playbackPositionMsFlow = _playbackPositionMs,
        faceThumbnails = _faceThumbnails,
        onCancelActiveAnalysisAndExport = {
            detectionController.cancelActiveAnalysis()
            exportController.cancelActiveExport()
        },
        onRequestPause = { _pausePlayerRequests.tryEmit(Unit) },
        onSyncPlaybackPosition = { posMs ->
            val duration = _uiState.value.durationMs
            _playbackPositionMs.value = if (duration > 0L) posMs.coerceIn(0L, duration) else posMs.coerceAtLeast(0L)
        },
        onGetCounters = { detectionController.getCounters() },
        onRestoreCounters = { manualId, brushRev -> detectionController.restoreCounters(manualId, brushRev) },
        onClearDrawHistory = { detectionController.cancelActiveDraw() },
        onMediaReadyFlushPending = { flushPendingMediaActions() },
        decoderCoordinator = container.hardwareDecoderCoordinator
    )

    init {
        detectionController = EditorDetectionController(
            application = application,
            scope = viewModelScope,
            analysisManager = analysisManager,
            mediaCacheCoordinator = mediaController.mediaCacheCoordinator,
            undoManager = undoManager,
            uiState = _uiState,
            loadedImageBitmap = mediaController.loadedImageBitmap,
            activePlayheadFrame = mediaController.activePlayheadFrame,
            faceThumbnails = _faceThumbnails,
            currentPlaybackPositionMs = { _playbackPositionMs.value },
            onSyncPlaybackPosition = { posMs ->
                val clamped = posMs.coerceIn(0L, _uiState.value.durationMs)
                _playbackPositionMs.value = clamped
                mediaController.updatePlaybackPosition(clamped)
            },
            onPersistAnalysisSettings = mediaController::persistAnalysisSettings,
            onRequestPause = { _pausePlayerRequests.tryEmit(Unit) }
        )
        censorController = EditorCensorController(
            application = application,
            scope = viewModelScope,
            dispatchers = dispatchers,
            presetRepository = presetRepository,
            undoManager = undoManager,
            uiState = _uiState,
            currentPlaybackPositionMs = { _playbackPositionMs.value },
            snapshotOf = { detectionController.snapshotOf(it) }
        )
        exportController = EditorExportController(
            application = application,
            scope = viewModelScope,
            exportManager = exportManager,
            mediaCacheCoordinator = mediaController.mediaCacheCoordinator,
            uiState = _uiState,
            loadedImageBitmap = mediaController.loadedImageBitmap,
            onPersistExportSettings = mediaController::persistExportSettings,
            onRequestPause = { _pausePlayerRequests.tryEmit(Unit) }
        )

        mediaController.restorePersistedSession()
    }

    val loadedImageBitmap: StateFlow<Bitmap?> = mediaController.loadedImageBitmap
    val scrubThumbnails: StateFlow<List<ScrubThumbnail>> = mediaController.scrubThumbnails
    val activePlayheadFrame: StateFlow<PlayheadFrame?> = mediaController.activePlayheadFrame

    fun onDetectionAction(action: DetectionAction) = detectionController.handleAction(action)

    fun onCensorAction(action: CensorAction) {
        if (_uiState.value.isMediaLoading &&
            (action is CensorAction.SetCustomImageUri || action is CensorAction.ImportKeyboardSticker)
        ) {
            synchronized(pendingActionLock) {
                pendingActionsAfterMediaLoad.addLast(PendingMediaAction.Censor(action))
            }
            return
        }
        censorController.handleAction(action)
    }

    fun onExportAction(action: ExportAction) {
        if (_uiState.value.isMediaLoading && action is ExportAction.StartExport) {
            synchronized(pendingActionLock) {
                pendingActionsAfterMediaLoad.addLast(PendingMediaAction.Export(action))
            }
            return
        }
        exportController.handleAction(action)
    }

    fun onSessionAction(action: EditorSessionAction) {
        when (action) {
            is EditorSessionAction.NavigateToPage -> navigateToPage(action.page)
            is EditorSessionAction.SetFullscreen -> setFullscreen(action.enabled)
            is EditorSessionAction.SetPipetteActive -> setPipetteActive(action.enabled)
            is EditorSessionAction.OpenDialog -> openDialog(action.dialog)
            EditorSessionAction.DismissDialog -> _uiState.update { it.copy(activeDialog = null) }
            EditorSessionAction.HandleBackPress -> handleBackPress()
        }
    }

    private fun navigateToPage(target: EditorPage) {
        val current = _uiState.value
        if (target != EditorPage.LANDING && current.videoUri == null) return
        if (current.isDrawingRegion) {
            detectionController.cancelActiveDraw()
        }
        _pausePlayerRequests.tryEmit(Unit)
        _uiState.update { state ->
            state.copy(
                currentPage = target,
                lastEditorStep = if (target != EditorPage.LANDING) target else state.lastEditorStep,
                isFullscreen = false,
                isPipetteActive = false,
                activeDialog = null
            )
        }
    }

    private fun setFullscreen(enabled: Boolean) {
        _uiState.update { state ->
            val next = enabled && state.isFullscreenAllowed
            state.copy(
                isFullscreen = next,
                isPipetteActive = if (next) false else state.isPipetteActive
            )
        }
    }

    private fun setPipetteActive(enabled: Boolean) {
        if (enabled) {
            val state = _uiState.value
            if (!state.canActivatePipette) return
            _pausePlayerRequests.tryEmit(Unit)
            _uiState.update { it.copy(isPipetteActive = true, isFullscreen = false) }
        } else {
            _uiState.update { it.copy(isPipetteActive = false) }
        }
    }

    private fun openDialog(dialog: EditorDialog) {
        val state = _uiState.value
        if (state.isBusyProcessing) return
        if (dialog is EditorDialog.ExportSettings) {
            _pausePlayerRequests.tryEmit(Unit)
        }
        _uiState.update { stateNow ->
            when (dialog) {
                EditorDialog.Recognize -> stateNow.copy(
                    activeDialog = dialog,
                    isPipetteActive = false,
                    sampleRatePreset = SampleRatePreset.MAX,
                    sampleFrameStep = SampleRatePreset.MAX_FRAME_STEP
                )
                EditorDialog.FollowObject -> stateNow.copy(
                    activeDialog = dialog,
                    isPipetteActive = false,
                    followSampleRatePreset = SampleRatePreset.MAX,
                    followSampleFrameStep = SampleRatePreset.MAX_FRAME_STEP
                )
                else -> stateNow.copy(
                    activeDialog = dialog,
                    isPipetteActive = false
                )
            }
        }
    }

    private fun handleBackPress() {
        val state = _uiState.value
        when {
            state.activeDialog != null -> _uiState.update { it.copy(activeDialog = null) }
            state.isDrawingRegion -> detectionController.cancelActiveDraw()
            state.isFullscreen -> setFullscreen(false)
            state.isPipetteActive -> setPipetteActive(false)
            state.currentPage == EditorPage.CENSORING -> navigateToPage(EditorPage.DETECTION)
            state.currentPage == EditorPage.DETECTION -> navigateToPage(EditorPage.LANDING)
        }
    }

    private fun flushPendingMediaActions() {
        val queued = synchronized(pendingActionLock) {
            if (pendingActionsAfterMediaLoad.isEmpty()) emptyList()
            else buildList {
                while (pendingActionsAfterMediaLoad.isNotEmpty()) {
                    add(pendingActionsAfterMediaLoad.removeFirst())
                }
            }
        }
        if (queued.isEmpty() || _uiState.value.playbackUri == null) return
        queued.forEach { pending ->
            when (pending) {
                is PendingMediaAction.Censor -> censorController.handleAction(pending.action)
                is PendingMediaAction.Export -> exportController.handleAction(pending.action)
            }
        }
    }

    fun prioritizeScrubThumbnailsAt(timestampMs: Long) =
        mediaController.mediaCacheCoordinator.prioritizeThumbnailsAt(timestampMs)

    fun loadVideo(uri: Uri) {
        _playbackPositionMs.value = 0L
        mediaController.loadVideo(uri)
    }

    fun updatePlaybackPosition(positionMs: Long) {
        val clamped = positionMs.coerceIn(0L, _uiState.value.durationMs)
        _playbackPositionMs.value = clamped
        mediaController.updatePlaybackPosition(clamped)
    }

    fun setPlaying(playing: Boolean) {
        if (playing && (_uiState.value.isBusyProcessing || _uiState.value.isDrawingRegion)) {
            _pausePlayerRequests.tryEmit(Unit)
            mediaController.setPlaying(false)
            return
        }
        mediaController.setPlaying(playing)
    }

    fun onPlayerPlaybackError(detail: String?) {
        _uiState.update {
            it.copy(
                isPlaying = false,
                isPipetteActive = false,
                error = EditorError.LoadVideo(detail)
            )
        }
    }

    fun clearActivePlayheadFrame() = mediaController.mediaCacheCoordinator.clearActivePlayheadFrame()
    fun clearPlayheadFrameCache() = mediaController.mediaCacheCoordinator.clearPlayheadCache()
    fun schedulePlayheadPrewarm(delayMs: Long = 280L) = mediaController.mediaCacheCoordinator.schedulePlayheadPrewarm(delayMs)
    fun stepVideoFrame(direction: Int) = mediaController.mediaCacheCoordinator.stepFrame(direction)

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    override fun onCleared() {
        super.onCleared()
        mediaController.clear()
        analysisManager.close()
        processingNotifier.stop()
    }
}
