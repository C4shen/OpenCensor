package com.opencensor.app.ui.components

import androidx.compose.runtime.Composable
import com.opencensor.app.data.model.TrackKind
import com.opencensor.app.ui.DetectionAction
import com.opencensor.app.ui.EditorDialog
import com.opencensor.app.ui.EditorUiState
import com.opencensor.app.ui.components.common.DeleteFaceConfirmDialog
import com.opencensor.app.ui.components.detection.FollowObjectSettingsDialog
import com.opencensor.app.ui.components.detection.RecognizeSettingsDialog

/**
 * Renders the single active workspace modal dialog driven by [EditorUiState.activeDialog].
 */
@Composable
internal fun EditorDialogsHost(
    state: EditorUiState,
    onDetectionAction: (DetectionAction) -> Unit,
    onDismissDialog: () -> Unit
) {
    when (val dialog = state.activeDialog) {
        is EditorDialog.DeleteTrackConfirm -> {
            val targetTrack = state.personTracks.firstOrNull { it.personId == dialog.personId }
            DeleteFaceConfirmDialog(
                trackKind = targetTrack?.kind ?: TrackKind.FACE,
                onConfirm = {
                    onDismissDialog()
                    onDetectionAction(DetectionAction.DeleteTrack(dialog.personId))
                },
                onDismiss = onDismissDialog
            )
        }
        EditorDialog.Recognize -> {
            RecognizeSettingsDialog(
                durationMs = state.durationMs,
                isAnalyzing = state.isAnalyzing,
                isImage = state.isImage,
                videoFrameRate = state.frameRate,
                detectionSensitivity = state.detectionSensitivity,
                faceDetectionModel = state.faceDetectionModel,
                sampleFrameStep = state.sampleFrameStep,
                sampleRatePreset = state.sampleRatePreset,
                onDetectionSensitivityChange = { sens ->
                    onDetectionAction(DetectionAction.SetSensitivity(sens))
                },
                onSelectFaceDetectionModel = { onDetectionAction(DetectionAction.SetFaceDetectionModel(it)) },
                onSelectSampleRatePreset = { onDetectionAction(DetectionAction.SetSampleRatePreset(it)) },
                onSampleFrameStepChange = { onDetectionAction(DetectionAction.SetSampleFrameStep(it)) },
                onStartAnalysis = {
                    onDetectionAction(DetectionAction.StartAnalysis)
                },
                onDismiss = onDismissDialog
            )
        }
        EditorDialog.FollowObject -> {
            val isFreehandSelected = state.selectedDetectionTrack?.capabilities?.isFreehandRegion == true
            FollowObjectSettingsDialog(
                durationMs = state.durationMs,
                isFollowingObject = state.isFollowingObject,
                videoFrameRate = state.frameRate,
                followSampleFrameStep = state.followSampleFrameStep,
                followSampleRatePreset = state.followSampleRatePreset,
                onSelectFollowSampleRatePreset = { onDetectionAction(DetectionAction.SetFollowSampleRatePreset(it)) },
                onFollowSampleFrameStepChange = { onDetectionAction(DetectionAction.SetFollowSampleFrameStep(it)) },
                isFreehandRegion = isFreehandSelected,
                adaptShape = state.followAdaptShape,
                onAdaptShapeChange = { onDetectionAction(DetectionAction.SetFollowAdaptShape(it)) },
                onStartFollow = { onDetectionAction(DetectionAction.FollowSelectedRegion) },
                onDismiss = onDismissDialog
            )
        }
        EditorDialog.ExportSettings, null -> Unit
    }
}
