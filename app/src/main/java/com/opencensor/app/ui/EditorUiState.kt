package com.opencensor.app.ui

import android.net.Uri
import androidx.compose.runtime.Immutable
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorPreset
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.FaceDetectionModel
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionBrushMath
import com.opencensor.app.data.model.RegionBrushStroke
import com.opencensor.app.data.model.SampleRatePreset
import com.opencensor.app.data.model.TrackKind
import com.opencensor.app.domain.render.ExportOptions

@Immutable
sealed interface EditorError {
    val detail: String?

    @Immutable
    data class LoadImage(override val detail: String?) : EditorError

    @Immutable
    data class LoadVideo(override val detail: String?) : EditorError

    @Immutable
    data class Analysis(override val detail: String?) : EditorError

    @Immutable
    data class Export(override val detail: String?) : EditorError
}

@Immutable
sealed interface EditorDialog {
    @Immutable
    data object Recognize : EditorDialog

    @Immutable
    data object FollowObject : EditorDialog

    @Immutable
    data object ExportSettings : EditorDialog

    @Immutable
    data class DeleteTrackConfirm(val personId: Int) : EditorDialog
}

@Immutable
data class EditorUiState(
    val videoUri: Uri? = null,
    val resolvedMediaUri: Uri? = null,
    val loadedFileName: String? = null,
    val isImage: Boolean = false,
    val isMediaLoading: Boolean = false,
    val videoWidth: Int = 1280,
    val videoHeight: Int = 720,
    val durationMs: Long = 0L,
    val frameRate: Float = 30f,
    val isPlaying: Boolean = false,

    // ViewModel-owned editor workflow, viewport mode, and mutually exclusive modals
    val currentPage: EditorPage = EditorPage.LANDING,
    val lastEditorStep: EditorPage = EditorPage.DETECTION,
    val isFullscreen: Boolean = false,
    val isPipetteActive: Boolean = false,
    val activeDialog: EditorDialog? = null,

    // Video analysis & detection settings state
    val hasAnalyzed: Boolean = false,
    val isAnalyzing: Boolean = false,
    val analysisProgress: Float = 0f,
    val isFollowingObject: Boolean = false,
    val followObjectProgress: Float = 0f,
    val followSampleRatePreset: SampleRatePreset = SampleRatePreset.MAX,
    val followSampleFrameStep: Int = 1,
    val followAdaptShape: Boolean = false,
    val detectionSensitivity: Float = PersonTrack.DEFAULT_DETECTION_SENSITIVITY,
    val faceDetectionModel: FaceDetectionModel = FaceDetectionModel.CENTER_FACE,
    val sampleRatePreset: SampleRatePreset = SampleRatePreset.MAX,
    val sampleFrameStep: Int = 1,
    val rawPersonTracks: List<PersonTrack> = emptyList(),
    val personConfigMap: Map<Int, CensorConfig> = emptyMap(),
    val personTracks: List<PersonTrack> = emptyList(),

    // Unified undo/redo & detection single-track selection
    val selectedDetectionPersonId: Int? = null,
    val canUndoEdit: Boolean = false,
    val canRedoEdit: Boolean = false,

    // Region freehand brush drawing session state (stacks live inside BrushDrawingController)
    val isDrawingRegion: Boolean = false,
    val editingDrawTrackId: Int? = null,
    val isDrawEraserActive: Boolean = false,
    val drawBrushRadiusNorm: Float = RegionBrushMath.DEFAULT_BRUSH_RADIUS_NORM,
    val pendingDrawStrokes: List<RegionBrushStroke> = emptyList(),
    val canUndoDraw: Boolean = false,
    val canRedoDraw: Boolean = false,

    // Censor Faces page: multi-person selection for blur/mosaic/solid settings & presets
    val selectedPersonIds: Set<Int> = emptySet(),
    val activePresetId: String? = null,
    val presets: List<CensorPreset> = CensorPreset.BUILT_IN_PRESETS,

    // Viewport & Export options
    val showBoundingBoxHighlights: Boolean = true,
    val keepAudio: Boolean = true,
    val exportOptions: ExportOptions = ExportOptions(),
    val isExporting: Boolean = false,
    val exportProgress: Float = 0f,
    val exportedVideoUri: Uri? = null,
    val shareableVideoUri: Uri? = null,
    val exportedMimeType: String? = null,
    val error: EditorError? = null
) {
    /**
     * Durable local/content URI used for decoding, ExoPlayer playback, and export. Preserves
     * [videoUri] for identity comparisons while allowing transient shared intents to survive
     * background process death via cached storage.
     */
    val playbackUri: Uri?
        get() = resolvedMediaUri ?: videoUri

    val activeEditorStep: EditorPage
        get() = if (currentPage == EditorPage.LANDING) lastEditorStep else currentPage

    val isBusyProcessing: Boolean
        get() = isAnalyzing || isFollowingObject || isExporting

    val isFullscreenAllowed: Boolean
        get() = currentPage != EditorPage.LANDING &&
            videoUri != null &&
            !isExporting &&
            !isDrawingRegion

    val canActivatePipette: Boolean
        get() = currentPage == EditorPage.CENSORING &&
            (isImage || !isPlaying) &&
            !isBusyProcessing &&
            !isDrawingRegion &&
            selectedTracks.any { it.config.isCensored && it.config.censorType == CensorType.SOLID_COLOR }

    val regionTracks: List<PersonTrack>
        get() = personTracks.filter { it.kind == TrackKind.REGION }

    val canUndoActiveMode: Boolean
        get() = if (isDrawingRegion) canUndoDraw else canUndoEdit

    val canRedoActiveMode: Boolean
        get() = if (isDrawingRegion) canRedoDraw else canRedoEdit

    /**
     * Tracks visible at [timestampMs] on the timeline.
     */
    fun visibleTracksAt(timestampMs: Long): List<PersonTrack> =
        personTracks.filter { it.activeBoxAt(timestampMs) != null }

    /**
     * Currently selected [PersonTrack] on the Face Detection page for keyframe editing.
     */
    val selectedDetectionTrack: PersonTrack?
        get() = selectedDetectionPersonId?.let { id -> personTracks.find { it.personId == id } }

    /**
     * Currently selected [PersonTrack]s on the Censor Faces page.
     */
    val selectedTracks: List<PersonTrack>
        get() = personTracks.filter { it.personId in selectedPersonIds }

    /**
     * Clears active freehand draw session flags and pending stroke state.
     */
    fun withoutDrawMode(): EditorUiState = copy(
        isDrawingRegion = false,
        editingDrawTrackId = null,
        isDrawEraserActive = false,
        pendingDrawStrokes = emptyList(),
        canUndoDraw = false,
        canRedoDraw = false
    )

    /**
     * Representative [CensorConfig] displayed in the bottom settings panel for the current selection.
     */
    val activeSelectionConfig: CensorConfig
        get() = selectedTracks.firstOrNull()?.config ?: CensorConfig()
}
