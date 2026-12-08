package com.opencensor.app.ui.state

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.core.cancellableRunCatching
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorPreset
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.FacePresetDefaults
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.repository.PresetRepository
import com.opencensor.app.domain.render.CustomCensorBitmapCache
import com.opencensor.app.ui.CensorAction
import com.opencensor.app.ui.EditorError
import com.opencensor.app.ui.EditorUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns multi-person censoring selection, style updates with unified undo/redo coalescing,
 * custom preset persistence (carrying face-only optional defaults), and keyboard sticker imports.
 */
internal class EditorCensorController(
    private val application: Application,
    private val scope: CoroutineScope,
    private val dispatchers: DispatcherProvider,
    private val presetRepository: PresetRepository,
    private val undoManager: EditorUndoManager,
    private val uiState: MutableStateFlow<EditorUiState>,
    private val currentPlaybackPositionMs: () -> Long,
    private val snapshotOf: (EditorUiState) -> EditorStateSnapshot
) {
    private var lastSliderEditKey: String? = null
    private var lastSliderEditElapsedMs: Long = 0L

    init {
        scope.launch {
            var pruned = false
            presetRepository.presetsFlow.collect { presets ->
                uiState.update { it.copy(presets = presets) }
                if (!pruned) {
                    pruned = true
                    val activeUris = uiState.value.personTracks.mapNotNull { it.config.customImageUri }.toSet()
                    val presetUris = presets.mapNotNull { it.config.customImageUri }.toSet()
                    launch(dispatchers.io) {
                        CustomCensorBitmapCache.pruneUnusedStickers(
                            context = application,
                            referencedUris = activeUris + presetUris,
                            dispatchers = dispatchers
                        )
                    }
                }
            }
        }
    }

    fun handleAction(action: CensorAction) {
        when (action) {
            is CensorAction.TogglePersonSelection -> togglePersonSelection(action.personId)
            CensorAction.DeselectAll -> deselectAllPeople()
            CensorAction.SelectAllInCurrentFrame -> selectAllInCurrentFrame()
            CensorAction.SelectAllInVideo -> selectAllInVideo()
            CensorAction.ToggleBoundingBoxHighlights -> toggleShowBoundingBoxHighlights()
            is CensorAction.SetCensorEnabled -> setCensorEnabledForSelection(action.enabled)
            is CensorAction.SetCensorType -> setCensorTypeForSelection(action.censorType)
            is CensorAction.SetMaskShape -> setMaskShapeForSelection(action.maskShape)
            is CensorAction.SetBlurStrength -> setBlurStrengthForSelection(action.blurStrength)
            is CensorAction.SetMosaicSize -> setMosaicSizeForSelection(action.mosaicSize)
            is CensorAction.SetSolidColor -> setSolidColorForSelection(action.colorArgb)
            is CensorAction.SetEmoji -> setEmojiForSelection(action.emoji)
            is CensorAction.ImportKeyboardSticker -> importKeyboardSticker(action.stickerUri)
            is CensorAction.SetCustomImageUri -> setCustomImageUriForSelection(action.uri)
            is CensorAction.SetSafetyMargin -> setSafetyMarginForSelection(action.safetyMargin)
            is CensorAction.ApplyPreset -> applyPresetToSelection(action.preset)
            is CensorAction.SavePreset -> saveCurrentSelectionAsPreset(action.name)
            is CensorAction.DeletePreset -> deleteCustomPreset(action.presetId)
        }
    }

    private fun togglePersonSelection(personId: Int) {
        lastSliderEditKey = null
        uiState.update { state ->
            if (state.isAnalyzing) return@update state
            val updated = if (personId in state.selectedPersonIds) {
                state.selectedPersonIds - personId
            } else {
                state.selectedPersonIds + personId
            }
            val nextPipette = state.isPipetteActive && updated.isNotEmpty()
            state.copy(selectedPersonIds = updated, isPipetteActive = nextPipette)
        }
    }

    private fun deselectAllPeople() {
        lastSliderEditKey = null
        uiState.update { it.copy(selectedPersonIds = emptySet(), isPipetteActive = false) }
    }

    private fun selectAllInCurrentFrame() {
        lastSliderEditKey = null
        val currentMs = currentPlaybackPositionMs()
        uiState.update { state ->
            if (state.isAnalyzing) return@update state
            val frameIds = state.personTracks
                .filter { it.activeBoxAt(currentMs) != null }
                .map { it.personId }
                .toSet()
            state.copy(selectedPersonIds = frameIds)
        }
    }

    private fun selectAllInVideo() {
        lastSliderEditKey = null
        uiState.update { state ->
            if (state.isAnalyzing) return@update state
            val allIds = state.personTracks.map { it.personId }.toSet()
            state.copy(selectedPersonIds = allIds)
        }
    }

    private fun coerceConfigForTrack(
        track: PersonTrack,
        config: CensorConfig,
        preserveRegionMargin: Boolean
    ): CensorConfig {
        var coerced = config
        // Manual additions keep the geometry (circle/rectangle/draw) chosen when created,
        // and custom regions preserve user area padding when applying a preset.
        if (!track.capabilities.supportsMaskShape && coerced.maskShape != track.config.maskShape) {
            coerced = coerced.copy(maskShape = track.config.maskShape)
        }
        if (track.capabilities.usesUniformMargin && preserveRegionMargin && coerced.safetyMargin != track.config.safetyMargin) {
            coerced = coerced.copy(safetyMargin = track.config.safetyMargin)
        }
        return coerced
    }

    private fun applyConfigToPeople(
        targetIds: Set<Int>,
        presetId: String?,
        preserveRegionMargin: Boolean = false,
        sliderCoalesceKey: String? = null,
        transformForTrack: (track: PersonTrack, currentConfig: CensorConfig) -> CensorConfig
    ) {
        val currentState = uiState.value
        if (targetIds.isEmpty()) return

        val now = SystemClock.elapsedRealtime()
        val shouldPushUndo = if (sliderCoalesceKey == null) {
            lastSliderEditKey = null
            true
        } else {
            val isNewStreak = lastSliderEditKey != sliderCoalesceKey ||
                (now - lastSliderEditElapsedMs) > SLIDER_UNDO_COALESCE_MS
            lastSliderEditKey = sliderCoalesceKey
            lastSliderEditElapsedMs = now
            isNewStreak
        }

        val beforeSnapshot = if (shouldPushUndo) snapshotOf(currentState) else null
        var anyTrackChanged = false

        uiState.update { state ->
            if (targetIds.isEmpty()) return@update state
            val updatedMap = state.personConfigMap.toMutableMap()
            val updatedTracks = state.personTracks.map { track ->
                if (track.personId in targetIds) {
                    val updatedCfg = coerceConfigForTrack(
                        track = track,
                        config = transformForTrack(track, track.config),
                        preserveRegionMargin = preserveRegionMargin
                    )
                    if (updatedCfg != track.config) {
                        anyTrackChanged = true
                    }
                    updatedMap[track.personId] = updatedCfg
                    track.copy(config = updatedCfg)
                } else {
                    track
                }
            }
            if (!anyTrackChanged && state.activePresetId == presetId) {
                return@update state
            }
            val updatedRawTracks = state.rawPersonTracks.map { track ->
                if (track.personId in targetIds) {
                    track.copy(config = updatedMap[track.personId] ?: track.config)
                } else {
                    track
                }
            }
            val nextPipette = state.isPipetteActive && updatedTracks.any {
                it.personId in state.selectedPersonIds &&
                    it.config.isCensored &&
                    it.config.censorType == CensorType.SOLID_COLOR
            }
            state.copy(
                rawPersonTracks = updatedRawTracks,
                personTracks = updatedTracks,
                personConfigMap = updatedMap,
                activePresetId = presetId,
                isPipetteActive = nextPipette
            )
        }

        if (beforeSnapshot != null && anyTrackChanged) {
            undoManager.pushUndo(beforeSnapshot)
            uiState.update {
                it.copy(
                    canUndoEdit = undoManager.canUndo,
                    canRedoEdit = undoManager.canRedo
                )
            }
        }
    }

    private fun updateSelectedPeopleConfig(
        sliderCoalesceKey: String? = null,
        transform: (CensorConfig) -> CensorConfig
    ) {
        val currentState = uiState.value
        applyConfigToPeople(
            targetIds = currentState.selectedPersonIds,
            presetId = null,
            sliderCoalesceKey = sliderCoalesceKey,
            transformForTrack = { _, current -> transform(current) }
        )
    }

    private fun setCensorEnabledForSelection(enabled: Boolean) {
        updateSelectedPeopleConfig {
            if (!enabled) {
                it.copy(
                    isCensored = false,
                    censorType = CensorType.SOLID_COLOR
                )
            } else {
                it.copy(
                    isCensored = true,
                    censorType = if (!it.isCensored) CensorType.SOLID_COLOR else it.censorType
                )
            }
        }
    }

    private fun setCensorTypeForSelection(censorType: CensorType) {
        updateSelectedPeopleConfig { it.copy(censorType = censorType) }
    }

    private fun setMaskShapeForSelection(maskShape: MaskShape) {
        updateSelectedPeopleConfig { it.copy(maskShape = maskShape) }
    }

    private fun setBlurStrengthForSelection(blurStrength: Float) {
        updateSelectedPeopleConfig(sliderCoalesceKey = "blur") {
            it.copy(blurStrength = blurStrength.coerceIn(4f, 64f))
        }
    }

    private fun setMosaicSizeForSelection(mosaicSize: Int) {
        updateSelectedPeopleConfig(sliderCoalesceKey = "mosaic") {
            it.copy(mosaicSize = mosaicSize.coerceIn(4, 64))
        }
    }

    private fun setSolidColorForSelection(colorArgb: Int) {
        updateSelectedPeopleConfig { it.copy(solidColorArgb = colorArgb) }
    }

    private fun setEmojiForSelection(emoji: String) {
        updateSelectedPeopleConfig { it.copy(censorType = CensorType.EMOJI, emojiChar = emoji, customImageUri = null) }
    }

    private fun importKeyboardSticker(stickerUri: Uri) {
        scope.launch {
            val savedUri = CustomCensorBitmapCache.saveKeyboardSticker(
                context = application,
                stickerUri = stickerUri,
                dispatchers = dispatchers
            )
            val resolvedUri = savedUri ?: stickerUri.toString()
            updateSelectedPeopleConfig { it.copy(censorType = CensorType.EMOJI, customImageUri = resolvedUri) }
        }
    }

    private fun setCustomImageUriForSelection(uri: String?) {
        updateSelectedPeopleConfig { it.copy(censorType = CensorType.CUSTOM_PNG, customImageUri = uri) }
    }

    private fun setSafetyMarginForSelection(safetyMargin: Float) {
        updateSelectedPeopleConfig(sliderCoalesceKey = "margin") {
            it.copy(safetyMargin = safetyMargin.coerceIn(-0.25f, 1.0f))
        }
    }

    private fun applyPresetToSelection(preset: CensorPreset) {
        applyConfigToPeople(
            targetIds = uiState.value.selectedPersonIds,
            presetId = preset.id,
            preserveRegionMargin = true,
            transformForTrack = { track, currentConfig -> preset.appliedTo(track, currentConfig) }
        )
    }

    private fun saveCurrentSelectionAsPreset(presetName: String) {
        val snapshot = uiState.value
        val currentConfig = snapshot.activeSelectionConfig
        val representativeFace = snapshot.selectedTracks.firstOrNull { it.capabilities.supportsMaskShape }
        val faceDefaults = representativeFace?.config?.let { cfg ->
            FacePresetDefaults(
                maskShape = cfg.maskShape,
                safetyMargin = cfg.safetyMargin
            )
        }
        scope.launch {
            cancellableRunCatching {
                presetRepository.savePreset(
                    name = presetName,
                    config = currentConfig,
                    faceDefaults = faceDefaults
                )
            }.onSuccess { saved ->
                uiState.update { it.copy(activePresetId = saved.id) }
            }.onFailure { err ->
                uiState.update {
                    it.copy(error = EditorError.Analysis(err.localizedMessage))
                }
            }
        }
    }

    private fun deleteCustomPreset(presetId: String) {
        scope.launch {
            cancellableRunCatching {
                presetRepository.deletePreset(presetId)
            }.onFailure { err ->
                uiState.update {
                    it.copy(error = EditorError.Analysis(err.localizedMessage))
                }
            }
        }
    }

    private fun toggleShowBoundingBoxHighlights() {
        uiState.update { it.copy(showBoundingBoxHighlights = !it.showBoundingBoxHighlights) }
    }

    private companion object {
        const val SLIDER_UNDO_COALESCE_MS = 600L
    }
}
