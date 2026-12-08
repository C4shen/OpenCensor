package com.opencensor.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.opencensor.app.ui.components.FaceDetectionBody

@Composable
internal fun DetectionStepBody(
    state: EditorUiState,
    playbackPositionMs: Long,
    onAction: (DetectionAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeTimestampMs = if (state.isImage) 0L else playbackPositionMs
    val currentRotationDegrees = state.selectedDetectionTrack
        ?.detectionAt(activeTimestampMs)
        ?.bounds
        ?.rotationDegrees
        ?: 0f

    FaceDetectionBody(
        isAnalyzing = state.isAnalyzing,
        selectedTrack = state.selectedDetectionTrack,
        currentRotationDegrees = currentRotationDegrees,
        isDrawingRegion = state.isDrawingRegion,
        onTransformGestureStart = { onAction(DetectionAction.TransformGestureStart) },
        onTransformGestureEnd = { onAction(DetectionAction.TransformGestureEnd) },
        onTransformSelectedFace = { dxNorm, dyNorm, scaleX, scaleY, dRotationDeg ->
            onAction(
                DetectionAction.TransformSelectedFace(
                    dxNorm = dxNorm,
                    dyNorm = dyNorm,
                    scaleX = scaleX,
                    scaleY = scaleY,
                    dRotationDeg = dRotationDeg
                )
            )
        },
        modifier = modifier
    )
}
