package com.opencensor.app.ui.components.detection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import com.opencensor.app.data.model.FaceDetectionModel
import com.opencensor.app.data.model.SampleRatePreset
import com.opencensor.app.ui.components.common.LabeledSliderWithBadge
import com.opencensor.app.ui.components.common.SegmentedOptionRow
import com.opencensor.app.ui.theme.OnWarningContainerDark
import com.opencensor.app.ui.theme.OnWarningContainerLight
import com.opencensor.app.ui.theme.WarningContainerDark
import com.opencensor.app.ui.theme.WarningContainerLight
import kotlin.math.roundToInt

/**
 * Confirmation dialog for launching automatic Face detection with Sensitivity, Face model,
 * and video Accuracy / Tracking Interval controls.
 */
@Composable
internal fun RecognizeSettingsDialog(
    durationMs: Long,
    isAnalyzing: Boolean,
    isImage: Boolean,
    videoFrameRate: Float,
    detectionSensitivity: Float,
    faceDetectionModel: FaceDetectionModel = FaceDetectionModel.CENTER_FACE,
    sampleFrameStep: Int,
    sampleRatePreset: SampleRatePreset = SampleRatePreset.presetForFrameStep(sampleFrameStep, videoFrameRate),
    onDetectionSensitivityChange: (Float) -> Unit,
    onSelectFaceDetectionModel: (FaceDetectionModel) -> Unit = {},
    onSelectSampleRatePreset: (SampleRatePreset) -> Unit = {},
    onSampleFrameStepChange: (Int) -> Unit,
    onStartAnalysis: () -> Unit,
    onDismiss: () -> Unit
) {
    TrackingSettingsDialog(
        titleText = stringResource(R.string.btn_recognize_faces),
        confirmText = stringResource(R.string.btn_start_recognition),
        confirmEnabled = (isImage || durationMs > 0L) && !isAnalyzing,
        onConfirm = onStartAnalysis,
        onDismiss = onDismiss
    ) {
        val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        val warningBg = if (isDark) WarningContainerDark else WarningContainerLight
        val warningFg = if (isDark) OnWarningContainerDark else OnWarningContainerLight
        Surface(
            color = warningBg.copy(alpha = 0.92f),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = warningFg,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.recognize_faces_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = warningFg,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        val extendedSettingsContent: @Composable () -> Unit = {
            LabeledSliderWithBadge(
                label = stringResource(R.string.detection_sensitivity),
                badgeText = "${(detectionSensitivity.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                hint = stringResource(R.string.sensitivity_hint),
                value = detectionSensitivity.coerceIn(0.0f, 1.0f),
                onValueChange = onDetectionSensitivityChange,
                valueRange = 0.0f..1.0f
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SegmentedOptionRow(
                    title = stringResource(R.string.detection_model_label),
                    options = listOf(
                        FaceDetectionModel.CENTER_FACE to stringResource(R.string.detection_model_centerface),
                        FaceDetectionModel.YUNET to stringResource(R.string.detection_model_yunet)
                    ),
                    selectedOption = faceDetectionModel,
                    onSelect = onSelectFaceDetectionModel
                )
                Text(
                    text = stringResource(R.string.detection_model_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (!isImage) {
            SampleRatePresetSelector(
                title = stringResource(R.string.sample_rate),
                videoFrameRate = videoFrameRate,
                selectedPreset = sampleRatePreset,
                sampleFrameStep = sampleFrameStep,
                onSelectPreset = onSelectSampleRatePreset,
                onSampleFrameStepChange = onSampleFrameStepChange,
                extraExtendedContent = { extendedSettingsContent() }
            )
        } else {
            ExtendedSettingsSection {
                extendedSettingsContent()
            }
        }
    }
}
