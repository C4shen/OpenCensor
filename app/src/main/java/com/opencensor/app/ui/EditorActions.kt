package com.opencensor.app.ui

import android.net.Uri
import com.opencensor.app.data.model.BrushPoint
import com.opencensor.app.data.model.CensorPreset
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.FaceDetectionModel
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.RegionShape
import com.opencensor.app.data.model.SampleRatePreset
import com.opencensor.app.domain.render.ExportImageFormat
import com.opencensor.app.domain.render.ExportImageResolutionCap
import com.opencensor.app.domain.render.ExportQualityPreset
import com.opencensor.app.domain.render.ExportVideoCodec
import com.opencensor.app.domain.render.ExportVideoResolutionCap

/**
 * Unidirectional UI action intents for the Face Detection & Region step.
 */
sealed interface DetectionAction {
    data object StartAnalysis : DetectionAction
    data class SetSensitivity(val sensitivity: Float) : DetectionAction
    data class SetFaceDetectionModel(val model: FaceDetectionModel) : DetectionAction
    data class SetSampleRatePreset(val preset: SampleRatePreset) : DetectionAction
    data class SetSampleFrameStep(val frameStep: Int) : DetectionAction
    data class SetFollowSampleRatePreset(val preset: SampleRatePreset) : DetectionAction
    data class SetFollowSampleFrameStep(val frameStep: Int) : DetectionAction
    data class SetFollowAdaptShape(val adaptShape: Boolean) : DetectionAction
    data object Undo : DetectionAction
    data object Redo : DetectionAction
    data class AddManualRegion(val shape: RegionShape) : DetectionAction
    data object StartEditDrawRegion : DetectionAction
    data class AddDrawStroke(val points: List<BrushPoint>) : DetectionAction
    data class SetDrawBrushRadius(val radiusNorm: Float) : DetectionAction
    data object ToggleDrawEraser : DetectionAction
    data object FinishDrawMode : DetectionAction
    data object CancelDrawMode : DetectionAction
    data object FollowSelectedRegion : DetectionAction
    data object CancelFollowRegion : DetectionAction
    data object ToggleKeyframeAtCurrentTime : DetectionAction
    data class DeleteTrack(val personId: Int) : DetectionAction
    data object DeleteSelectedTrack : DetectionAction
    data class ToggleTrackSelection(val personId: Int) : DetectionAction
    data class SelectTrackForEdit(val personId: Int) : DetectionAction
    data object TransformGestureStart : DetectionAction
    data object TransformGestureEnd : DetectionAction
    data class TransformSelectedFace(
        val dxNorm: Float,
        val dyNorm: Float,
        val scaleX: Float,
        val scaleY: Float = scaleX,
        val dRotationDeg: Float = 0f
    ) : DetectionAction
}

/**
 * Unidirectional UI action intents for the Censoring step & per-person style settings.
 */
sealed interface CensorAction {
    data class TogglePersonSelection(val personId: Int) : CensorAction
    data object DeselectAll : CensorAction
    data object SelectAllInCurrentFrame : CensorAction
    data object SelectAllInVideo : CensorAction
    data object ToggleBoundingBoxHighlights : CensorAction
    data class SetCensorEnabled(val enabled: Boolean) : CensorAction
    data class SetCensorType(val censorType: CensorType) : CensorAction
    data class SetMaskShape(val maskShape: MaskShape) : CensorAction
    data class SetBlurStrength(val blurStrength: Float) : CensorAction
    data class SetMosaicSize(val mosaicSize: Int) : CensorAction
    data class SetSolidColor(val colorArgb: Int) : CensorAction
    data class SetEmoji(val emoji: String) : CensorAction
    data class ImportKeyboardSticker(val stickerUri: Uri) : CensorAction
    data class SetCustomImageUri(val uri: String?) : CensorAction
    data class SetSafetyMargin(val safetyMargin: Float) : CensorAction
    data class ApplyPreset(val preset: CensorPreset) : CensorAction
    data class SavePreset(val name: String) : CensorAction
    data class DeletePreset(val presetId: String) : CensorAction
}

/**
 * Unidirectional UI action intents for configuring and executing media export.
 */
sealed interface ExportAction {
    data class SelectQualityPreset(val preset: ExportQualityPreset) : ExportAction
    data class SetVideoCodec(val codec: ExportVideoCodec) : ExportAction
    data class SetVideoResolutionCap(val cap: ExportVideoResolutionCap) : ExportAction
    data class SetVideoBitrateMbps(val mbps: Int) : ExportAction
    data class SetKeepAudio(val keep: Boolean) : ExportAction
    data class SetImageFormat(val format: ExportImageFormat) : ExportAction
    data class SetImageResolutionCap(val cap: ExportImageResolutionCap) : ExportAction
    data class SetImageJpegQuality(val quality: Int) : ExportAction
    data class StartExport(val destinationUri: Uri? = null) : ExportAction
    data object CancelExport : ExportAction
    data object DismissSuccess : ExportAction
}

/**
 * Navigation, viewport mode, and mutually exclusive dialog intents owned by [EditorViewModel].
 */
sealed interface EditorSessionAction {
    data class NavigateToPage(val page: EditorPage) : EditorSessionAction
    data class SetFullscreen(val enabled: Boolean) : EditorSessionAction
    data class SetPipetteActive(val enabled: Boolean) : EditorSessionAction
    data class OpenDialog(val dialog: EditorDialog) : EditorSessionAction
    data object DismissDialog : EditorSessionAction
    data object HandleBackPress : EditorSessionAction
}
