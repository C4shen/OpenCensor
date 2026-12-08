package com.opencensor.app.ui.components.export

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import com.opencensor.app.domain.render.ExportImageFormat
import com.opencensor.app.domain.render.ExportImageResolutionCap
import com.opencensor.app.domain.render.ExportOptions
import com.opencensor.app.domain.render.ExportQualityPreset
import com.opencensor.app.domain.render.ExportVideoCodec
import com.opencensor.app.domain.render.ExportVideoResolutionCap
import com.opencensor.app.domain.render.availableVideoResolutionCaps
import com.opencensor.app.domain.render.estimateExportVideoSizeMb
import com.opencensor.app.ui.components.common.LabeledSliderWithBadge
import com.opencensor.app.ui.components.common.SegmentedOptionRow
import com.opencensor.app.ui.components.detection.ExtendedSettingsSection
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val BYTES_PER_MIB = 1024f * 1024f

/**
 * Confirmation & compression settings dialog surfaced before saving an anonymized image or video:
 * - Simple tier: 3 Material 3 quality presets (`Compact | Balanced | High`) + live summary line.
 * - Expandable `"Advanced options"` button revealing codec/format, resolution cap, bitrate/quality
 *   sliders, and audio toggle.
 */
@Composable
internal fun ExportSettingsDialog(
    isImage: Boolean,
    durationMs: Long,
    keepAudio: Boolean,
    exportOptions: ExportOptions,
    onSelectQualityPreset: (ExportQualityPreset) -> Unit,
    onSelectVideoCodec: (ExportVideoCodec) -> Unit,
    onSelectVideoResolutionCap: (ExportVideoResolutionCap) -> Unit,
    onChangeVideoBitrateMbps: (Int) -> Unit,
    onChangeKeepAudio: (Boolean) -> Unit,
    onSelectImageFormat: (ExportImageFormat) -> Unit,
    onSelectImageResolutionCap: (ExportImageResolutionCap) -> Unit,
    onChangeImageQuality: (Int) -> Unit,
    onConfirmExport: () -> Unit,
    onDismiss: () -> Unit,
    sourceWidth: Int = 0,
    sourceHeight: Int = 0
) {
    val activePreset = remember(exportOptions, isImage) { exportOptions.matchedPreset(isImage) }
    val presetOptions = listOf(
        ExportQualityPreset.COMPACT to stringResource(R.string.export_preset_compact),
        ExportQualityPreset.BALANCED to stringResource(R.string.export_preset_balanced),
        ExportQualityPreset.HIGH to stringResource(R.string.export_preset_high)
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.FileDownload,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        if (isImage) R.string.export_settings_image_title else R.string.export_settings_video_title
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                SegmentedOptionRow(
                    title = stringResource(R.string.export_quality_label),
                    options = presetOptions,
                    selectedOption = activePreset,
                    onSelect = onSelectQualityPreset
                )

                Text(
                    text = buildExportSummaryLine(
                        isImage = isImage,
                        durationMs = durationMs,
                        sourceWidth = sourceWidth,
                        sourceHeight = sourceHeight,
                        keepAudio = keepAudio,
                        options = exportOptions
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                ExtendedSettingsSection(
                    title = stringResource(R.string.export_advanced_options)
                ) {
                    if (isImage) {
                        AdvancedImageSettingsSection(
                            options = exportOptions,
                            onSelectImageFormat = onSelectImageFormat,
                            onSelectImageResolutionCap = onSelectImageResolutionCap,
                            onChangeImageQuality = onChangeImageQuality
                        )
                    } else {
                        AdvancedVideoSettingsSection(
                            options = exportOptions,
                            sourceWidth = sourceWidth,
                            sourceHeight = sourceHeight,
                            keepAudio = keepAudio,
                            onSelectVideoCodec = onSelectVideoCodec,
                            onSelectVideoResolutionCap = onSelectVideoResolutionCap,
                            onChangeVideoBitrateMbps = onChangeVideoBitrateMbps,
                            onChangeKeepAudio = onChangeKeepAudio
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                shape = CircleShape,
                onClick = {
                    onDismiss()
                    onConfirmExport()
                }
            ) {
                Text(stringResource(R.string.btn_export))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun AdvancedVideoSettingsSection(
    options: ExportOptions,
    sourceWidth: Int,
    sourceHeight: Int,
    keepAudio: Boolean,
    onSelectVideoCodec: (ExportVideoCodec) -> Unit,
    onSelectVideoResolutionCap: (ExportVideoResolutionCap) -> Unit,
    onChangeVideoBitrateMbps: (Int) -> Unit,
    onChangeKeepAudio: (Boolean) -> Unit
) {
    val codecOptions = listOf(
        ExportVideoCodec.H264 to stringResource(R.string.export_codec_h264),
        ExportVideoCodec.H265 to stringResource(R.string.export_codec_h265)
    )
    val resCaps = remember(sourceWidth, sourceHeight) {
        availableVideoResolutionCaps(sourceWidth, sourceHeight)
    }
    val effectiveCap = if (options.videoResolutionCap in resCaps) {
        options.videoResolutionCap
    } else {
        ExportVideoResolutionCap.ORIGINAL
    }
    val resOptions = resCaps.map { cap -> cap to videoResolutionLabel(cap) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SegmentedOptionRow(
            title = stringResource(R.string.export_video_codec_label),
            options = codecOptions,
            selectedOption = options.videoCodec,
            onSelect = onSelectVideoCodec
        )

        SegmentedOptionRow(
            title = stringResource(R.string.export_resolution_label),
            options = resOptions,
            selectedOption = effectiveCap,
            onSelect = onSelectVideoResolutionCap,
            compact = resCaps.size >= 4,
            smallLabel = resCaps.size >= 5
        )

        LabeledSliderWithBadge(
            label = stringResource(R.string.export_bitrate_label),
            badgeText = stringResource(R.string.export_bitrate_badge, options.videoBitrateMbps),
            hint = stringResource(R.string.export_bitrate_hint),
            value = options.videoBitrateMbps.toFloat(),
            onValueChange = { onChangeVideoBitrateMbps(it.roundToInt()) },
            valueRange = ExportOptions.MIN_VIDEO_BITRATE_MBPS.toFloat()..ExportOptions.MAX_VIDEO_BITRATE_MBPS.toFloat()
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.export_keep_audio_label),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Switch(
                checked = keepAudio,
                onCheckedChange = onChangeKeepAudio
            )
        }
    }
}

@Composable
private fun AdvancedImageSettingsSection(
    options: ExportOptions,
    onSelectImageFormat: (ExportImageFormat) -> Unit,
    onSelectImageResolutionCap: (ExportImageResolutionCap) -> Unit,
    onChangeImageQuality: (Int) -> Unit
) {
    val formatOptions = listOf(
        ExportImageFormat.JPEG to stringResource(R.string.export_format_jpeg),
        ExportImageFormat.PNG to stringResource(R.string.export_format_png)
    )
    val resOptions = listOf(
        ExportImageResolutionCap.ORIGINAL to stringResource(R.string.export_resolution_original),
        ExportImageResolutionCap.P2048 to stringResource(R.string.export_resolution_2048px),
        ExportImageResolutionCap.P1080 to stringResource(R.string.export_resolution_1080px)
    )
    val isJpeg = options.imageFormat == ExportImageFormat.JPEG

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SegmentedOptionRow(
            title = stringResource(R.string.export_image_format_label),
            options = formatOptions,
            selectedOption = options.imageFormat,
            onSelect = onSelectImageFormat
        )

        SegmentedOptionRow(
            title = stringResource(R.string.export_resolution_label),
            options = resOptions,
            selectedOption = options.imageResolutionCap,
            onSelect = onSelectImageResolutionCap
        )

        LabeledSliderWithBadge(
            label = stringResource(R.string.export_image_quality_label),
            badgeText = if (isJpeg) {
                "${options.imageJpegQuality}%"
            } else {
                stringResource(R.string.export_image_lossless)
            },
            hint = stringResource(
                if (isJpeg) R.string.export_image_quality_hint_jpeg else R.string.export_image_quality_hint_png
            ),
            value = options.imageJpegQuality.toFloat(),
            onValueChange = { onChangeImageQuality(it.roundToInt()) },
            valueRange = ExportOptions.MIN_IMAGE_QUALITY.toFloat()..ExportOptions.MAX_IMAGE_QUALITY.toFloat(),
            enabled = isJpeg
        )
    }
}

@Composable
private fun videoResolutionLabel(cap: ExportVideoResolutionCap): String = when (cap) {
    ExportVideoResolutionCap.ORIGINAL -> stringResource(R.string.export_resolution_original)
    ExportVideoResolutionCap.P2160 -> stringResource(R.string.export_resolution_4k)
    ExportVideoResolutionCap.P1440 -> stringResource(R.string.export_resolution_1440p)
    ExportVideoResolutionCap.P1080 -> stringResource(R.string.export_resolution_1080p)
    ExportVideoResolutionCap.P720 -> stringResource(R.string.export_resolution_720p)
}

@Composable
private fun buildExportSummaryLine(
    isImage: Boolean,
    durationMs: Long,
    sourceWidth: Int,
    sourceHeight: Int,
    keepAudio: Boolean,
    options: ExportOptions
): String {
    if (isImage) {
        val formatLabel = when (options.imageFormat) {
            ExportImageFormat.JPEG -> "${stringResource(R.string.export_format_jpeg)} ${options.imageJpegQuality}%"
            ExportImageFormat.PNG -> "${stringResource(R.string.export_format_png)} (${stringResource(R.string.export_image_lossless)})"
        }
        val resLabel = when (options.imageResolutionCap) {
            ExportImageResolutionCap.ORIGINAL -> stringResource(R.string.export_resolution_original)
            ExportImageResolutionCap.P2048 -> stringResource(R.string.export_resolution_2048px)
            ExportImageResolutionCap.P1080 -> stringResource(R.string.export_resolution_1080px)
        }
        return "$formatLabel • $resLabel"
    }

    val allowedCaps = remember(sourceWidth, sourceHeight) {
        availableVideoResolutionCaps(sourceWidth, sourceHeight)
    }
    val effectiveCap = if (options.videoResolutionCap in allowedCaps) {
        options.videoResolutionCap
    } else {
        ExportVideoResolutionCap.ORIGINAL
    }
    val resLabel = videoResolutionLabel(effectiveCap)
    val codecLabel = when (options.videoCodec) {
        ExportVideoCodec.H264 -> stringResource(R.string.export_codec_h264)
        ExportVideoCodec.H265 -> stringResource(R.string.export_codec_h265)
    }
    val bitrateLabel = stringResource(R.string.export_bitrate_badge, options.videoBitrateMbps)
    val baseSummary = "$resLabel • $bitrateLabel • $codecLabel"
    if (durationMs <= 0L) return baseSummary

    val estMb = estimateExportVideoSizeMb(
        durationMs = durationMs,
        videoBitrateBps = options.videoBitrateBps,
        includeAudio = keepAudio,
        videoMimeType = options.videoMimeType
    )
    val sizeStr = Formatter.formatShortFileSize(LocalContext.current, (estMb * BYTES_PER_MIB).roundToLong())
    return "$baseSummary • ${stringResource(R.string.export_estimated_size, sizeStr)}"
}
