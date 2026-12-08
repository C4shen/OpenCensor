package com.opencensor.app.ui.components.detection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import com.opencensor.app.data.model.SampleRatePreset

/**
 * Settings confirmation dialog for launching "Follow object" tracking with 3-tier sample-rate
 * presets (and extended FPS slider) plus an optional shape-adapting segmentation toggle for freehand regions.
 */
@Composable
internal fun FollowObjectSettingsDialog(
    durationMs: Long,
    isFollowingObject: Boolean,
    videoFrameRate: Float,
    followSampleFrameStep: Int,
    followSampleRatePreset: SampleRatePreset = SampleRatePreset.presetForFrameStep(followSampleFrameStep, videoFrameRate),
    onSelectFollowSampleRatePreset: (SampleRatePreset) -> Unit = {},
    onFollowSampleFrameStepChange: (Int) -> Unit,
    isFreehandRegion: Boolean = false,
    adaptShape: Boolean = false,
    onAdaptShapeChange: (Boolean) -> Unit = {},
    onStartFollow: () -> Unit,
    onDismiss: () -> Unit
) {
    TrackingSettingsDialog(
        titleText = stringResource(R.string.btn_follow_object),
        confirmText = stringResource(R.string.btn_start_recognition),
        confirmEnabled = durationMs > 0L && !isFollowingObject,
        onConfirm = onStartFollow,
        onDismiss = onDismiss
    ) {
        SampleRatePresetSelector(
            title = stringResource(R.string.follow_sample_rate),
            videoFrameRate = videoFrameRate,
            selectedPreset = followSampleRatePreset,
            sampleFrameStep = followSampleFrameStep,
            onSelectPreset = onSelectFollowSampleRatePreset,
            onSampleFrameStepChange = onFollowSampleFrameStepChange
        )

        if (isFreehandRegion) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.follow_adapt_shape_label),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Switch(
                            checked = adaptShape,
                            onCheckedChange = onAdaptShapeChange,
                            modifier = Modifier.testTag("switch_follow_adapt_shape")
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.follow_adapt_shape_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
