package com.opencensor.app.ui.components.detection

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import com.opencensor.app.data.model.SampleRatePreset
import com.opencensor.app.ui.components.common.LabeledSliderWithBadge
import com.opencensor.app.ui.components.common.SegmentedOptionRow
import kotlin.math.roundToInt

/**
 * Shared 3-preset (`Low | Medium | Max`) tracking cadence selector with live summary text
 * underneath and a collapsible extended-settings distance slider (`1..maxFrameStep`).
 */
@Composable
internal fun SampleRatePresetSelector(
    title: String,
    videoFrameRate: Float,
    selectedPreset: SampleRatePreset,
    sampleFrameStep: Int,
    onSelectPreset: (SampleRatePreset) -> Unit,
    onSampleFrameStepChange: (Int) -> Unit,
    extraExtendedContent: (@Composable ColumnScope.() -> Unit)? = null
) {
    val maxStep = SampleRatePreset.maxFrameStepForVideo(videoFrameRate)
    val resolvedStep = selectedPreset.resolveFrameStep(videoFrameRate, sampleFrameStep)
    val effectivePreset = remember(selectedPreset, resolvedStep, videoFrameRate) {
        if (selectedPreset == SampleRatePreset.CUSTOM) {
            SampleRatePreset.presetForFrameStep(resolvedStep, videoFrameRate)
        } else {
            selectedPreset
        }
    }

    val presetOptions = listOf(
        SampleRatePreset.LOW to stringResource(R.string.sample_rate_preset_low),
        SampleRatePreset.MEDIUM to stringResource(R.string.sample_rate_preset_medium),
        SampleRatePreset.MAX to stringResource(R.string.sample_rate_preset_max)
    )

    val summaryText = when (effectivePreset) {
        SampleRatePreset.MAX -> stringResource(R.string.sample_rate_summary_max)
        SampleRatePreset.MEDIUM -> stringResource(R.string.sample_rate_summary_medium)
        SampleRatePreset.LOW -> stringResource(R.string.sample_rate_summary_low)
        SampleRatePreset.CUSTOM -> stringResource(R.string.sample_rate_summary_custom)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        SegmentedOptionRow(
            title = title,
            options = presetOptions,
            selectedOption = effectivePreset.takeIf { it != SampleRatePreset.CUSTOM },
            onSelect = onSelectPreset
        )

        Text(
            text = summaryText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        ExtendedSettingsSection {
            val badgeText = if (resolvedStep == 1) {
                stringResource(R.string.sample_frame_step_badge_single)
            } else {
                stringResource(R.string.sample_frame_step_badge, resolvedStep)
            }
            LabeledSliderWithBadge(
                label = stringResource(R.string.sample_frame_step_label),
                badgeText = badgeText,
                hint = stringResource(R.string.sample_frame_step_hint),
                value = resolvedStep.toFloat(),
                onValueChange = { onSampleFrameStepChange(it.roundToInt()) },
                valueRange = 1f..maxStep.toFloat().coerceAtLeast(2f),
                steps = (maxStep - 2).coerceAtLeast(0),
                enabled = maxStep > 1
            )
            extraExtendedContent?.invoke(this)
        }
    }
}

/**
 * Collapsible accordion container for advanced tracking/detection sliders.
 */
@Composable
internal fun ExtendedSettingsSection(
    title: String = stringResource(R.string.sample_rate_extended_options),
    content: @Composable ColumnScope.() -> Unit
) {
    var extendedExpanded by rememberSaveable { mutableStateOf(false) }
    val arrowRotation by animateFloatAsState(
        targetValue = if (extendedExpanded) 180f else 0f,
        label = "sample_rate_extended_chevron"
    )

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Surface(
            onClick = { extendedExpanded = !extendedExpanded },
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = arrowRotation }
                )
            }
        }

        AnimatedVisibility(
            visible = extendedExpanded,
            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                )
                content()
            }
        }
    }
}
