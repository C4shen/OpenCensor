package com.opencensor.app.ui.components

import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.ui.components.censor.CustomEmojiStickerDialog
import com.opencensor.app.ui.components.censor.CustomImageSettingsSection
import com.opencensor.app.ui.components.censor.EmojiStickerSection
import com.opencensor.app.ui.components.censor.SelectionAgreement
import com.opencensor.app.ui.components.censor.SolidColorSettingsSection
import com.opencensor.app.ui.components.common.ExpressiveConnectedSegment
import com.opencensor.app.ui.components.common.FacesHeaderPillButton
import com.opencensor.app.ui.components.common.LabeledSliderWithBadge
import java.util.Locale
import kotlin.math.roundToInt

@Composable
private fun ExpressiveLabeledOptionSegment(
    checked: Boolean,
    onClick: () -> Unit,
    index: Int,
    count: Int,
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    ExpressiveConnectedSegment(
        checked = checked,
        onClick = onClick,
        index = index,
        count = count,
        enabled = enabled,
        modifier = modifier
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (checked) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun CensorDockHeaderActions(
    personTracksCount: Int,
    selectedCount: Int,
    framePeopleCount: Int,
    onSelectAllInFrame: () -> Unit,
    onSelectAllInVideo: () -> Unit,
    onDeselectAll: () -> Unit
) {
    val allSelected = personTracksCount > 0 && selectedCount == personTracksCount
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        FacesHeaderPillButton(
            text = stringResource(R.string.btn_select_in_picture_short),
            icon = Icons.Default.CropFree,
            onClick = onSelectAllInFrame,
            enabled = framePeopleCount > 0,
            accessibilityLabel = if (framePeopleCount > 0) {
                stringResource(R.string.select_in_frame, framePeopleCount)
            } else {
                stringResource(R.string.select_in_frame_empty)
            },
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        )

        FacesHeaderPillButton(
            text = stringResource(R.string.btn_select_all_short),
            icon = Icons.Default.DoneAll,
            onClick = onSelectAllInVideo,
            enabled = personTracksCount > 0 && !allSelected,
            accessibilityLabel = stringResource(R.string.select_all_people, personTracksCount),
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        )

        FacesHeaderPillButton(
            text = stringResource(R.string.btn_clear_selection_short),
            icon = Icons.Default.Clear,
            onClick = onDeselectAll,
            enabled = selectedCount > 0,
            accessibilityLabel = stringResource(R.string.deselect_all),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CensorSettingsBody(
    agreement: SelectionAgreement?,
    onCensorEnabledChange: (Boolean) -> Unit,
    onCensorTypeChange: (CensorType) -> Unit,
    onMaskShapeChange: (MaskShape) -> Unit,
    onBlurStrengthChange: (Float) -> Unit,
    onMosaicSizeChange: (Int) -> Unit,
    onSolidColorChange: (Int) -> Unit,
    onSafetyMarginChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    presetsBar: (@Composable () -> Unit)? = null,
    isPipetteActive: Boolean = false,
    onTogglePipette: () -> Unit = {},
    onEmojiChange: (String) -> Unit = {},
    onImportKeyboardSticker: (Uri) -> Unit = {},
    onChooseCustomImage: () -> Unit = {},
    onCustomImageChange: (String?) -> Unit = {}
) {
    var showCustomEmojiDialog by rememberSaveable { mutableStateOf(false) }
    var customEmojiInput by rememberSaveable { mutableStateOf("") }
    var showColorPickerDialog by rememberSaveable { mutableStateOf(false) }
    val allSelectedUseUniformMargin = agreement?.allAreRegions ?: false
    val anySelectedSupportsShape = agreement?.anySupportsShape ?: true

    Column(modifier = modifier) {
        if (presetsBar != null) {
            presetsBar()
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
        }

        if (agreement == null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 24.dp, horizontal = 24.dp)
            ) {
                Text(
                    text = stringResource(R.string.censor_regions_prompt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            val representativeConfig = agreement.representative
            val anyCensored = agreement.anyCensored

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
            // Line 1: Censor activation (None | Active)
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.censoring_status),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                val targetOptions = listOf(
                    Triple(false, stringResource(R.string.target_none), Icons.Default.Block),
                    Triple(true, stringResource(R.string.target_active), Icons.Default.CropFree)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                ) {
                    targetOptions.forEachIndexed { index, (enabledOption, label, icon) ->
                        ExpressiveLabeledOptionSegment(
                            checked = agreement.commonCensored == enabledOption,
                            onClick = { onCensorEnabledChange(enabledOption) },
                            index = index,
                            count = targetOptions.size,
                            label = label,
                            icon = icon,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Line 2: Mask Shape (Oval | Box) — only available for auto-detected faces
            if (anySelectedSupportsShape) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.mask_shape),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    val shapeOptions = listOf(
                        Triple(MaskShape.ELLIPSE, stringResource(R.string.shape_oval), Icons.Default.Circle),
                        Triple(MaskShape.RECTANGLE, stringResource(R.string.shape_box), Icons.Default.CropSquare)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        shapeOptions.forEachIndexed { index, (shape, label, icon) ->
                            ExpressiveLabeledOptionSegment(
                                checked = agreement.commonMaskShape == shape,
                                onClick = { if (anyCensored) onMaskShapeChange(shape) },
                                enabled = anyCensored,
                                index = index,
                                count = shapeOptions.size,
                                label = label,
                                icon = icon,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Line 3: Area Size Slider (Uniform Padding for Regions vs Scale Multiplier for Faces)
            val marginPct = (representativeConfig.safetyMargin * 100f).roundToInt()
            val signPrefix = if (marginPct > 0) "+" else ""
            val marginBadge = when {
                !agreement.allSameMargin -> stringResource(R.string.mixed_values)
                allSelectedUseUniformMargin -> "$signPrefix$marginPct%"
                else -> "$signPrefix$marginPct% (${String.format(Locale.US, "%.2fx", 1f + representativeConfig.safetyMargin)})"
            }
            LabeledSliderWithBadge(
                label = stringResource(R.string.safety_margin),
                badgeText = marginBadge,
                value = representativeConfig.safetyMargin,
                onValueChange = onSafetyMarginChange,
                valueRange = -0.25f..1.00f,
                enabled = anyCensored
            )

            // Line 4: Censor Type (Solid | Blur | Mosaic | Emoji | Image)
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.censor_type),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                val typeOptions = listOf(
                    Triple(CensorType.SOLID_COLOR, stringResource(R.string.type_solid), Icons.Default.Palette),
                    Triple(CensorType.BLUR, stringResource(R.string.type_blur), Icons.Default.BlurOn),
                    Triple(CensorType.MOSAIC, stringResource(R.string.type_mosaic), Icons.Default.GridOn),
                    Triple(CensorType.EMOJI, stringResource(R.string.type_emoji), Icons.Default.EmojiEmotions),
                    Triple(CensorType.CUSTOM_PNG, stringResource(R.string.type_custom_png), Icons.Default.Image)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                ) {
                    typeOptions.forEachIndexed { index, (type, label, icon) ->
                        ExpressiveLabeledOptionSegment(
                            checked = agreement.commonCensorType == type,
                            onClick = { if (anyCensored) onCensorTypeChange(type) },
                            enabled = anyCensored,
                            index = index,
                            count = typeOptions.size,
                            label = label,
                            icon = icon,
                            modifier = Modifier.widthIn(min = 78.dp)
                        )
                    }
                }
            }

            // Line 5: Mode-Specific Settings
            val mixedText = stringResource(R.string.mixed_values)
            when (agreement.commonCensorType) {
                null -> {
                    if (anyCensored) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.differing_censor_types_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                CensorType.BLUR -> {
                    LabeledSliderWithBadge(
                        label = stringResource(R.string.blur_strength),
                        badgeText = if (agreement.allSameBlur) {
                            stringResource(R.string.value_px_badge, representativeConfig.blurStrength.roundToInt())
                        } else {
                            mixedText
                        },
                        value = representativeConfig.blurStrength,
                        onValueChange = onBlurStrengthChange,
                        valueRange = 4f..64f,
                        enabled = anyCensored
                    )
                }

                CensorType.MOSAIC -> {
                    LabeledSliderWithBadge(
                        label = stringResource(R.string.mosaic_size),
                        badgeText = if (agreement.allSameMosaic) {
                            stringResource(R.string.value_px_badge, representativeConfig.mosaicSize)
                        } else {
                            mixedText
                        },
                        value = representativeConfig.mosaicSize.toFloat(),
                        onValueChange = { onMosaicSizeChange(it.roundToInt()) },
                        valueRange = 4f..64f,
                        enabled = anyCensored
                    )
                }

                CensorType.SOLID_COLOR -> {
                    SolidColorSettingsSection(
                        commonColorArgb = agreement.commonSolidColorArgb,
                        enabled = anyCensored,
                        isPipetteActive = isPipetteActive,
                        onTogglePipette = onTogglePipette,
                        onOpenColorPicker = { showColorPickerDialog = true },
                        onSolidColorChange = onSolidColorChange
                    )
                }

                CensorType.EMOJI -> {
                    EmojiStickerSection(
                        representativeConfig = representativeConfig,
                        enabled = anyCensored,
                        onEmojiChange = onEmojiChange,
                        onOpenCustomEmojiDialog = { initial ->
                            customEmojiInput = initial
                            showCustomEmojiDialog = true
                        }
                    )
                }

                CensorType.CUSTOM_PNG -> {
                    CustomImageSettingsSection(
                        hasCustomUri = !representativeConfig.customImageUri.isNullOrBlank(),
                        enabled = anyCensored,
                        onChooseCustomImage = onChooseCustomImage,
                        onClearCustomImage = { onCustomImageChange(null) }
                    )
                }
            }
        }

        if (showCustomEmojiDialog) {
            CustomEmojiStickerDialog(
                emojiInput = customEmojiInput,
                onEmojiInputChange = { customEmojiInput = it },
                onConfirmEmoji = onEmojiChange,
                onImportKeyboardSticker = onImportKeyboardSticker,
                onDismiss = { showCustomEmojiDialog = false }
            )
        }

        if (showColorPickerDialog) {
            ColorPickerDialog(
                initialColorArgb = representativeConfig.solidColorArgb,
                onDismiss = { showColorPickerDialog = false },
                onColorSelected = { pickedArgb ->
                    onSolidColorChange(pickedArgb)
                    showColorPickerDialog = false
                }
            )
        }
        }
    }
}
