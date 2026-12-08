package com.opencensor.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import com.opencensor.app.data.model.CensorPreset
import com.opencensor.app.ui.theme.OpenCensorTheme

/**
 * Presets Bar:
 * Reusable Censor Presets row with one-tap apply to all selected people and "+ Save Preset" dialog.
 */
@Composable
fun SelectionAndPresetsBar(
    hasSelection: Boolean,
    presets: List<CensorPreset>,
    activePresetId: String?,
    onApplyPreset: (CensorPreset) -> Unit,
    onSavePreset: (String) -> Unit,
    onDeletePreset: (String) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    tonalElevation: Dp = 2.dp
) {
    var showSavePresetDialog by rememberSaveable { mutableStateOf(false) }

    Surface(
        color = containerColor,
        tonalElevation = tonalElevation,
        modifier = modifier.fillMaxWidth()
    ) {
        LazyRow(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            item(key = "presets_header") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.presets_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )

                    AssistChip(
                        onClick = { showSavePresetDialog = true },
                        enabled = hasSelection,
                        shape = MaterialTheme.shapes.medium,
                        label = {
                            Text(
                                text = stringResource(R.string.save_preset),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = stringResource(R.string.save_preset_content_desc),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                }
            }

            items(presets, key = { it.id }) { preset ->
                val isPresetActive = preset.id == activePresetId
                val presetLabel = preset.displayLabel()
                FilterChip(
                    selected = isPresetActive,
                    enabled = hasSelection,
                    onClick = { onApplyPreset(preset) },
                    shape = MaterialTheme.shapes.medium,
                    label = {
                        Text(
                            text = presetLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isPresetActive) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    trailingIcon = if (!preset.isBuiltIn) {
                        {
                            IconButton(
                                onClick = { onDeletePreset(preset.id) },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.delete_preset),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    } else {
                        null
                    }
                )
            }
        }
    }

    if (showSavePresetDialog) {
        SavePresetDialog(
            onSave = { name ->
                onSavePreset(name)
                showSavePresetDialog = false
            },
            onDismiss = { showSavePresetDialog = false }
        )
    }
}

@Composable
private fun SavePresetDialog(
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var presetName by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(stringResource(R.string.save_preset_dialog_title)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.save_preset_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it },
                    label = { Text(stringResource(R.string.preset_name_hint)) },
                    placeholder = { Text(stringResource(R.string.preset_name_placeholder)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(presetName) }) {
                Text(stringResource(R.string.save))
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
private fun CensorPreset.displayLabel(): String = when (id) {
    "builtin_default_blur" -> stringResource(R.string.preset_classic_blur)
    "builtin_face_mosaic" -> stringResource(R.string.preset_face_mosaic)
    "builtin_black_box" -> stringResource(R.string.preset_blackout_box)
    "builtin_mask_emoji" -> stringResource(R.string.preset_mask_emoji)
    else -> name
}

@Preview(showBackground = true, backgroundColor = 0xFF16131D)
@Composable
private fun SelectionAndPresetsBarPreview() {
    OpenCensorTheme(darkTheme = true) {
        SelectionAndPresetsBar(
            hasSelection = true,
            presets = CensorPreset.BUILT_IN_PRESETS,
            activePresetId = CensorPreset.BUILT_IN_PRESETS.first().id,
            onApplyPreset = {},
            onSavePreset = {},
            onDeletePreset = {}
        )
    }
}
