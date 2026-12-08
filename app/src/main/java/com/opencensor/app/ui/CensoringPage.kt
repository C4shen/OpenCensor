package com.opencensor.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.opencensor.app.ui.components.CensorSettingsBody
import com.opencensor.app.ui.components.SelectionAndPresetsBar
import com.opencensor.app.ui.components.censor.computeSelectionAgreementForTracks

@Composable
internal fun CensorStepBody(
    state: EditorUiState,
    isPipetteActive: Boolean,
    onPipetteToggleRequested: () -> Unit,
    onPipetteDeactivated: () -> Unit,
    onChooseCustomImage: () -> Unit,
    onAction: (CensorAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedTracks = remember(state.personTracks, state.selectedPersonIds) {
        state.selectedTracks
    }
    val agreement = remember(selectedTracks) {
        computeSelectionAgreementForTracks(selectedTracks)
    }
    CensorSettingsBody(
        agreement = agreement,
        presetsBar = {
            SelectionAndPresetsBar(
                hasSelection = state.selectedPersonIds.isNotEmpty(),
                presets = state.presets,
                activePresetId = state.activePresetId,
                onApplyPreset = { preset -> onAction(CensorAction.ApplyPreset(preset)) },
                onSavePreset = { name -> onAction(CensorAction.SavePreset(name)) },
                onDeletePreset = { id -> onAction(CensorAction.DeletePreset(id)) },
                containerColor = Color.Transparent,
                tonalElevation = 0.dp
            )
        },
        onCensorEnabledChange = { onAction(CensorAction.SetCensorEnabled(it)) },
        onCensorTypeChange = { onAction(CensorAction.SetCensorType(it)) },
        onMaskShapeChange = { onAction(CensorAction.SetMaskShape(it)) },
        onBlurStrengthChange = { onAction(CensorAction.SetBlurStrength(it)) },
        onMosaicSizeChange = { onAction(CensorAction.SetMosaicSize(it)) },
        onSolidColorChange = { colorArgb ->
            onPipetteDeactivated()
            onAction(CensorAction.SetSolidColor(colorArgb))
        },
        onSafetyMarginChange = { onAction(CensorAction.SetSafetyMargin(it)) },
        onEmojiChange = { onAction(CensorAction.SetEmoji(it)) },
        onImportKeyboardSticker = { uri -> onAction(CensorAction.ImportKeyboardSticker(uri)) },
        onChooseCustomImage = onChooseCustomImage,
        onCustomImageChange = { onAction(CensorAction.SetCustomImageUri(it)) },
        isPipetteActive = isPipetteActive,
        onTogglePipette = onPipetteToggleRequested,
        modifier = modifier
    )
}
