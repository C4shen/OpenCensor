package com.opencensor.app.ui.state

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.core.HardwareDecoderCoordinator
import com.opencensor.app.core.cancellableRunCatching
import com.opencensor.app.data.model.CensorPreset
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.SampleRatePreset
import com.opencensor.app.data.model.TrackSensitivityFilter
import com.opencensor.app.data.repository.EditorDraftRepository
import com.opencensor.app.data.repository.EditorDraftSnapshot
import com.opencensor.app.domain.detector.FaceThumbnail
import com.opencensor.app.domain.detector.VideoAnalysisManager
import com.opencensor.app.domain.media.PlayheadFrame
import com.opencensor.app.domain.media.ScrubThumbnail
import com.opencensor.app.domain.media.VideoMediaCacheCoordinator
import com.opencensor.app.domain.media.resolveDisplayFileName
import com.opencensor.app.domain.render.ExportImageFormat
import com.opencensor.app.domain.render.ExportImageResolutionCap
import com.opencensor.app.domain.render.ExportOptions
import com.opencensor.app.domain.render.ExportVideoResolutionCap
import com.opencensor.app.ui.EditorError
import com.opencensor.app.ui.EditorPage
import com.opencensor.app.ui.EditorUiState
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Manages active media URI loading, metadata resolution, static image buffer ownership,
 * [SavedStateHandle] settings restoration, atomic draft persistence ([EditorDraftRepository]),
 * and [VideoMediaCacheCoordinator] lifecycle.
 */
@OptIn(FlowPreview::class)
internal class EditorMediaController(
    private val application: Application,
    private val scope: CoroutineScope,
    private val dispatchers: DispatcherProvider,
    private val savedStateHandle: SavedStateHandle,
    private val draftRepository: EditorDraftRepository,
    private val analysisManager: VideoAnalysisManager,
    private val undoManager: EditorUndoManager,
    private val uiState: MutableStateFlow<EditorUiState>,
    private val playbackPositionMsFlow: StateFlow<Long>,
    private val faceThumbnails: MutableStateFlow<Map<Int, FaceThumbnail>>,
    private val onCancelActiveAnalysisAndExport: suspend () -> Unit,
    private val onRequestPause: () -> Unit,
    private val onSyncPlaybackPosition: (Long) -> Unit = {},
    private val onGetCounters: () -> Pair<Int, Long>,
    private val onRestoreCounters: (Int, Long) -> Unit,
    private val onClearDrawHistory: () -> Unit,
    private val onMediaReadyFlushPending: () -> Unit,
    decoderCoordinator: HardwareDecoderCoordinator
) {
    private val _loadedImageBitmap = MutableStateFlow<Bitmap?>(null)
    val loadedImageBitmap: StateFlow<Bitmap?> = _loadedImageBitmap.asStateFlow()

    val mediaCacheCoordinator = VideoMediaCacheCoordinator(
        context = application,
        scope = scope,
        readSnapshot = {
            val s = uiState.value
            VideoMediaCacheCoordinator.ActiveMediaSnapshot(
                videoUri = s.playbackUri,
                isImage = s.isImage,
                videoWidth = s.videoWidth,
                videoHeight = s.videoHeight,
                durationMs = s.durationMs,
                frameRate = s.frameRate,
                currentPositionMs = playbackPositionMsFlow.value.coerceIn(0L, s.durationMs),
                isPlaying = s.isPlaying,
                isAnalyzing = s.isAnalyzing || s.isFollowingObject,
                isExporting = s.isExporting
            )
        },
        onPlayheadPositionChanged = { positionMs ->
            updatePlaybackPosition(positionMs)
            onSyncPlaybackPosition(positionMs)
        },
        decoderCoordinator = decoderCoordinator,
        dispatchers = dispatchers
    )

    val scrubThumbnails: StateFlow<List<ScrubThumbnail>> = mediaCacheCoordinator.scrubThumbnails
    val activePlayheadFrame: StateFlow<PlayheadFrame?> = mediaCacheCoordinator.activePlayheadFrame

    private var loadJob: Job? = null
    private var draftRestoreJob: Job? = null
    private val explicitLoadRequested = AtomicBoolean(false)
    @Volatile
    private var lastSavedPositionMs: Long = Long.MIN_VALUE

    init {
        // Debounced auto-save to internal draft storage so edits survive OS background process death
        scope.launch(dispatchers.io) {
            combine(
                uiState,
                playbackPositionMsFlow
                    .sample(DRAFT_SAVE_DEBOUNCE_MS)
                    .onStart { emit(playbackPositionMsFlow.value) }
            ) { state, posMs ->
                buildDraftSnapshot(state, posMs)
            }
                .distinctUntilChanged()
                .debounce(DRAFT_SAVE_DEBOUNCE_MS)
                .collect { snapshot ->
                    if (snapshot != null) {
                        draftRepository.saveDraft(snapshot)
                    }
                }
        }
    }

    private fun buildDraftSnapshot(state: EditorUiState, positionMs: Long): EditorDraftSnapshot? {
        val uri = state.videoUri ?: return null
        if (state.isMediaLoading || state.isBusyProcessing || state.isDrawingRegion) return null
        val (manualCounter, brushRevision) = onGetCounters()
        val persistedPage = state.activeEditorStep
        return EditorDraftSnapshot(
            schemaVersion = DRAFT_SCHEMA_VERSION,
            videoUriString = uri.toString(),
            resolvedLocalUriString = state.resolvedMediaUri?.toString(),
            isImage = state.isImage,
            positionMs = positionMs.coerceIn(0L, state.durationMs),
            currentPageName = persistedPage.name,
            hasAnalyzed = state.hasAnalyzed,
            detectionSensitivity = state.detectionSensitivity,
            sampleRatePresetName = state.sampleRatePreset.name,
            sampleFrameStep = state.sampleFrameStep,
            followSampleRatePresetName = state.followSampleRatePreset.name,
            followSampleFrameStep = state.followSampleFrameStep,
            rawPersonTracks = state.rawPersonTracks,
            personConfigMap = state.personConfigMap,
            selectedDetectionPersonId = state.selectedDetectionPersonId,
            selectedPersonIds = state.selectedPersonIds,
            activePresetId = state.activePresetId,
            nextManualIdCounter = manualCounter,
            nextBrushRevisionCounter = brushRevision
        )
    }

    fun restorePersistedSession() {
        val savedUri = savedStateHandle.get<String>(KEY_VIDEO_URI)?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val savedPosMs = savedStateHandle.get<Long>(KEY_POSITION_MS) ?: 0L
        val savedSensitivity = savedStateHandle.get<Float>(KEY_SENSITIVITY)
            ?: PersonTrack.DEFAULT_DETECTION_SENSITIVITY
        val savedKeepAudio = savedStateHandle.get<Boolean>(KEY_KEEP_AUDIO) ?: true
        val savedExportOptions = restoreExportOptions()

        uiState.update { state ->
            state.copy(
                detectionSensitivity = savedSensitivity.coerceIn(0f, 1f),
                sampleRatePreset = SampleRatePreset.MAX,
                sampleFrameStep = DEFAULT_SAMPLE_FRAME_STEP,
                followSampleRatePreset = SampleRatePreset.MAX,
                followSampleFrameStep = DEFAULT_SAMPLE_FRAME_STEP,
                keepAudio = savedKeepAudio,
                exportOptions = savedExportOptions
            )
        }

        if (savedUri != null) {
            uiState.update { it.copy(isMediaLoading = true) }
        }

        draftRestoreJob = scope.launch(dispatchers.io) {
            val draft = draftRepository.loadDraft()
            if (explicitLoadRequested.get()) {
                uiState.update { it.copy(isMediaLoading = false) }
                return@launch
            }
            if (draft != null) {
                restoreFromDraft(draft)
                return@launch
            }
            if (savedUri != null) {
                loadVideoInternal(
                    uri = savedUri,
                    preResolvedDurableUri = null,
                    initialPositionMs = savedPosMs,
                    draftSnapshot = null
                )
            } else {
                uiState.update { it.copy(isMediaLoading = false) }
            }
        }
    }

    private suspend fun restoreFromDraft(draft: EditorDraftSnapshot) {
        val primaryUri = runCatching { Uri.parse(draft.videoUriString) }.getOrNull()
        val cachedUri = draft.resolvedLocalUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val targetUri = primaryUri ?: cachedUri ?: run {
            uiState.update { it.copy(isMediaLoading = false) }
            return
        }
        onRestoreCounters(draft.nextManualIdCounter, draft.nextBrushRevisionCounter)
        loadVideoInternal(
            uri = targetUri,
            preResolvedDurableUri = cachedUri,
            initialPositionMs = draft.positionMs,
            draftSnapshot = draft
        )
    }

    fun persistExportSettings(options: ExportOptions, keepAudio: Boolean) {
        savedStateHandle[KEY_KEEP_AUDIO] = keepAudio
        savedStateHandle[KEY_EXPORT_MIME] = options.videoMimeType
        savedStateHandle[KEY_EXPORT_BITRATE] = options.videoBitrateBps
        savedStateHandle[KEY_EXPORT_VIDEO_RES] = options.videoResolutionCap.name
        savedStateHandle[KEY_EXPORT_IMG_FMT] = options.imageFormat.name
        savedStateHandle[KEY_EXPORT_IMG_RES] = options.imageResolutionCap.name
        savedStateHandle[KEY_EXPORT_IMG_QUALITY] = options.imageJpegQuality
    }

    fun persistAnalysisSettings(sensitivity: Float) {
        savedStateHandle[KEY_SENSITIVITY] = sensitivity
    }

    private fun restoreExportOptions(): ExportOptions {
        val defaults = ExportOptions()
        val mime = savedStateHandle.get<String>(KEY_EXPORT_MIME) ?: defaults.videoMimeType
        val bitrate = savedStateHandle.get<Int>(KEY_EXPORT_BITRATE) ?: defaults.videoBitrateBps
        val videoRes = savedStateHandle.get<String>(KEY_EXPORT_VIDEO_RES)
            ?.let { name -> ExportVideoResolutionCap.entries.firstOrNull { it.name == name } }
            ?: defaults.videoResolutionCap
        val imgFmt = savedStateHandle.get<String>(KEY_EXPORT_IMG_FMT)
            ?.let { name -> ExportImageFormat.entries.firstOrNull { it.name == name } }
            ?: defaults.imageFormat
        val imgRes = savedStateHandle.get<String>(KEY_EXPORT_IMG_RES)
            ?.let { name -> ExportImageResolutionCap.entries.firstOrNull { it.name == name } }
            ?: defaults.imageResolutionCap
        val jpegQuality = savedStateHandle.get<Int>(KEY_EXPORT_IMG_QUALITY) ?: defaults.imageJpegQuality
        return ExportOptions(
            videoMimeType = mime,
            videoBitrateBps = bitrate,
            videoResolutionCap = videoRes,
            imageFormat = imgFmt,
            imageResolutionCap = imgRes,
            imageJpegQuality = jpegQuality
        )
    }

    fun loadVideo(uri: Uri, initialPositionMs: Long = 0L) {
        explicitLoadRequested.set(true)
        val pendingRestore = draftRestoreJob
        pendingRestore?.cancel()
        val previousLoadJob = loadJob
        previousLoadJob?.cancel()
        onRequestPause()
        uiState.update { it.copy(isMediaLoading = true, error = null) }

        loadJob = scope.launch(dispatchers.io) {
            pendingRestore?.join()
            previousLoadJob?.join()
            onCancelActiveAnalysisAndExport()
            if (!isActive) return@launch
            loadVideoInternal(
                uri = uri,
                preResolvedDurableUri = null,
                initialPositionMs = initialPositionMs,
                draftSnapshot = null
            )
        }
    }

    private suspend fun loadVideoInternal(
        uri: Uri,
        preResolvedDurableUri: Uri?,
        initialPositionMs: Long,
        draftSnapshot: EditorDraftSnapshot?
    ) {
        val durableUri = preResolvedDurableUri ?: draftRepository.ensureDurableMediaUri(uri)
        val decodeUri = resolveReadableUri(primary = uri, fallback = durableUri)
        val displayName = resolveDisplayFileName(application, uri)
            ?: resolveDisplayFileName(application, decodeUri)
        val isImage = draftSnapshot?.isImage ?: analysisManager.isImageUri(decodeUri)

        if (isImage) {
            val bitmap = cancellableRunCatching { analysisManager.loadImageBitmap(decodeUri) }.getOrElse { e ->
                uiState.update {
                    it.copy(
                        isMediaLoading = false,
                        error = if (draftSnapshot != null) null else EditorError.LoadImage(e.localizedMessage)
                    )
                }
                if (draftSnapshot != null) {
                    draftRepository.clearDraft()
                }
                return
            }

            val cancelledCacheJobs = mediaCacheCoordinator.cancelBackgroundDecoders(clearThumbnails = true)
            cancelledCacheJobs.forEach { it.join() }
            undoManager.clear()
            onClearDrawHistory()
            faceThumbnails.value = emptyMap()

            savedStateHandle[KEY_VIDEO_URI] = uri.toString()
            savedStateHandle[KEY_POSITION_MS] = 0L
            onSyncPlaybackPosition(0L)
            _loadedImageBitmap.value = bitmap

            applyLoadedMediaState(
                displayUri = uri,
                resolvedDurableUri = decodeUri,
                displayName = displayName,
                isImage = true,
                width = bitmap.width,
                height = bitmap.height,
                durationMs = 1L,
                frameRate = 1f,
                initialPosMs = 0L,
                draft = draftSnapshot
            )
            onMediaReadyFlushPending()
            return
        }

        val metadata = cancellableRunCatching { analysisManager.extractMetadata(decodeUri) }.getOrElse { e ->
            uiState.update {
                it.copy(
                    isMediaLoading = false,
                    error = if (draftSnapshot != null) null else EditorError.LoadVideo(e.localizedMessage)
                )
            }
            if (draftSnapshot != null) {
                draftRepository.clearDraft()
            }
            return
        }

        val cancelledCacheJobs = mediaCacheCoordinator.cancelBackgroundDecoders(clearThumbnails = true)
        cancelledCacheJobs.forEach { it.join() }
        undoManager.clear()
        onClearDrawHistory()
        faceThumbnails.value = emptyMap()

        val clampedInitialPos = initialPositionMs.coerceIn(0L, metadata.durationMs)
        savedStateHandle[KEY_VIDEO_URI] = uri.toString()
        savedStateHandle[KEY_POSITION_MS] = clampedInitialPos
        onSyncPlaybackPosition(clampedInitialPos)
        _loadedImageBitmap.value = null

        applyLoadedMediaState(
            displayUri = uri,
            resolvedDurableUri = decodeUri,
            displayName = displayName,
            isImage = false,
            width = metadata.width,
            height = metadata.height,
            durationMs = metadata.durationMs,
            frameRate = metadata.frameRate,
            initialPosMs = clampedInitialPos,
            draft = draftSnapshot
        )

        mediaCacheCoordinator.startInitialThumbnails(
            uri = decodeUri,
            durationMs = metadata.durationMs,
            width = metadata.width,
            height = metadata.height
        )
        onMediaReadyFlushPending()
    }

    private fun resolveReadableUri(primary: Uri, fallback: Uri): Uri {
        if (primary == fallback) return primary
        val canOpenPrimary = runCatching {
            application.contentResolver.openAssetFileDescriptor(primary, "r")?.use { true } ?: false
        }.getOrDefault(false)
        return if (canOpenPrimary) primary else fallback
    }

    private fun applyLoadedMediaState(
        displayUri: Uri,
        resolvedDurableUri: Uri,
        displayName: String?,
        isImage: Boolean,
        width: Int,
        height: Int,
        durationMs: Long,
        frameRate: Float,
        initialPosMs: Long,
        draft: EditorDraftSnapshot?
    ) {
        if (draft == null) {
            onRestoreCounters(10_000, 1L)
        }
        uiState.update { current ->
            val maxStep = SampleRatePreset.maxFrameStepForVideo(frameRate)
            val restoredAnalyzePreset = draft?.sampleRatePresetName
                ?.let { name -> SampleRatePreset.entries.firstOrNull { it.name == name } }
                ?: SampleRatePreset.MAX
            val restoredAnalyzeStep = (draft?.sampleFrameStep ?: SampleRatePreset.MAX_FRAME_STEP)
                .coerceIn(1, maxStep)
            val restoredFollowPreset = draft?.followSampleRatePresetName
                ?.let { name -> SampleRatePreset.entries.firstOrNull { it.name == name } }
                ?: SampleRatePreset.MAX
            val restoredFollowStep = (draft?.followSampleFrameStep ?: SampleRatePreset.MAX_FRAME_STEP)
                .coerceIn(1, maxStep)
            val targetPage = if (draft != null) {
                EditorPage.entries.firstOrNull { it.name == draft.currentPageName }
                    ?.takeIf { it != EditorPage.LANDING }
                    ?: EditorPage.DETECTION
            } else {
                EditorPage.DETECTION
            }
            val sensitivity = draft?.detectionSensitivity?.coerceIn(0f, 1f) ?: current.detectionSensitivity
            val rawTracks = draft?.rawPersonTracks.orEmpty()
            val configMap = draft?.personConfigMap.orEmpty()
            val filteredTracks = if (rawTracks.isEmpty()) {
                emptyList()
            } else {
                TrackSensitivityFilter.filterTracks(
                    rawTracks = rawTracks,
                    sensitivity = sensitivity,
                    existingConfigs = configMap
                )
            }
            val syncedConfigs = configMap + filteredTracks.associate { it.personId to it.config }
            val validIds = filteredTracks.map { it.personId }.toSet()

            current.copy(
                videoUri = displayUri,
                resolvedMediaUri = resolvedDurableUri,
                loadedFileName = displayName,
                isImage = isImage,
                isMediaLoading = false,
                videoWidth = width,
                videoHeight = height,
                durationMs = durationMs,
                frameRate = frameRate,
                isPlaying = false,
                currentPage = targetPage,
                lastEditorStep = targetPage,
                isFullscreen = false,
                isPipetteActive = false,
                activeDialog = null,
                hasAnalyzed = draft?.hasAnalyzed ?: false,
                isAnalyzing = false,
                analysisProgress = if (draft?.hasAnalyzed == true) 1f else 0f,
                isFollowingObject = false,
                followObjectProgress = 0f,
                followSampleRatePreset = restoredFollowPreset,
                followSampleFrameStep = restoredFollowStep,
                detectionSensitivity = sensitivity,
                sampleRatePreset = restoredAnalyzePreset,
                sampleFrameStep = restoredAnalyzeStep,
                rawPersonTracks = rawTracks,
                personConfigMap = syncedConfigs,
                personTracks = filteredTracks,
                selectedDetectionPersonId = draft?.selectedDetectionPersonId?.takeIf { it in validIds },
                selectedPersonIds = draft?.selectedPersonIds?.intersect(validIds) ?: emptySet(),
                canUndoEdit = false,
                canRedoEdit = false,
                activePresetId = draft?.activePresetId ?: CensorPreset.BUILT_IN_PRESETS.first().id,
                exportOptions = if (isImage) {
                    current.exportOptions
                } else {
                    current.exportOptions.coerceForSourceVideo(width, height)
                },
                exportedVideoUri = null,
                shareableVideoUri = null,
                exportedMimeType = null,
                isExporting = false,
                exportProgress = 0f,
                error = null
            ).withoutDrawMode()
        }
        onSyncPlaybackPosition(initialPosMs.coerceIn(0L, durationMs))
    }

    fun updatePlaybackPosition(positionMs: Long) {
        val clamped = positionMs.coerceIn(0L, uiState.value.durationMs)
        if (clamped == 0L || abs(clamped - lastSavedPositionMs) >= POSITION_SAVE_THRESHOLD_MS) {
            lastSavedPositionMs = clamped
            savedStateHandle[KEY_POSITION_MS] = clamped
        }
    }

    fun setPlaying(playing: Boolean) {
        if (!playing) {
            val clamped = playbackPositionMsFlow.value.coerceIn(0L, uiState.value.durationMs)
            lastSavedPositionMs = clamped
            savedStateHandle[KEY_POSITION_MS] = clamped
        }
        uiState.update { state ->
            state.copy(
                isPlaying = playing,
                // Color pipette strictly works only on paused videos or still images.
                isPipetteActive = if (playing && !state.isImage) false else state.isPipetteActive
            )
        }
        mediaCacheCoordinator.onPlaybackStateChanged(playing)
    }

    fun clear() {
        mediaCacheCoordinator.cancelBackgroundDecoders(clearThumbnails = true)
        _loadedImageBitmap.value = null
    }

    private companion object {
        const val DRAFT_SCHEMA_VERSION = 1
        const val DRAFT_SAVE_DEBOUNCE_MS = 500L
        const val POSITION_SAVE_THRESHOLD_MS = 1000L
        const val DEFAULT_SAMPLE_FRAME_STEP = 1
        const val KEY_VIDEO_URI = "saved_video_uri"
        const val KEY_POSITION_MS = "saved_position_ms"
        const val KEY_SENSITIVITY = "saved_sensitivity"
        const val KEY_KEEP_AUDIO = "saved_keep_audio"
        const val KEY_EXPORT_MIME = "saved_export_mime"
        const val KEY_EXPORT_BITRATE = "saved_export_bitrate"
        const val KEY_EXPORT_VIDEO_RES = "saved_export_video_res"
        const val KEY_EXPORT_IMG_FMT = "saved_export_img_fmt"
        const val KEY_EXPORT_IMG_RES = "saved_export_img_res"
        const val KEY_EXPORT_IMG_QUALITY = "saved_export_img_quality"
    }
}
