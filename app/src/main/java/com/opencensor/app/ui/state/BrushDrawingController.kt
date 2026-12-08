package com.opencensor.app.ui.state

import android.app.Application
import com.opencensor.app.R
import com.opencensor.app.data.model.BrushPoint
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionBrushMath
import com.opencensor.app.data.model.RegionBrushStroke
import com.opencensor.app.data.model.RegionShape
import com.opencensor.app.data.model.TrackKind
import com.opencensor.app.ui.EditorUiState
import com.opencensor.app.ui.KeyframeTrackEditor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Owns active freehand brush drawing strokes and a bounded stroke undo/redo stack outside of
 * [EditorUiState] snapshots, producing finalized brush keyframes via [KeyframeTrackEditor].
 */
internal class BrushDrawingController(
    private val application: Application,
    private val uiState: MutableStateFlow<EditorUiState>,
    private val currentPlaybackPositionMs: () -> Long,
    private val onSyncPlaybackPosition: (Long) -> Unit,
    private val onRequestPause: () -> Unit,
    private val allocateManualId: () -> Int,
    private val allocateBrushRevisionId: () -> Long,
    private val onBeforeCommitTrackEdit: (EditorUiState) -> Unit,
    private val rebuildStateWithTracks: (
        state: EditorUiState,
        rawTracks: List<PersonTrack>,
        configMap: Map<Int, com.opencensor.app.data.model.CensorConfig>,
        preferredDetectionPersonId: Int?
    ) -> EditorUiState
) {
    private val strokeUndoStack = ArrayDeque<List<RegionBrushStroke>>()
    private val strokeRedoStack = ArrayDeque<List<RegionBrushStroke>>()

    fun clearHistory() {
        strokeUndoStack.clear()
        strokeRedoStack.clear()
    }

    fun startNewFreehand() {
        if (uiState.value.isAnalyzing || uiState.value.isExporting) return
        clearHistory()
        onRequestPause()
        val timestampMs = resolveTimestamp(uiState.value)
        onSyncPlaybackPosition(timestampMs)
        uiState.update { state ->
            state.copy(
                isPlaying = false,
                isPipetteActive = false,
                activeDialog = null,
                isDrawingRegion = true,
                isDrawEraserActive = false,
                editingDrawTrackId = null,
                pendingDrawStrokes = emptyList(),
                canUndoDraw = false,
                canRedoDraw = false
            )
        }
    }

    fun startEditSelected() {
        val state = uiState.value
        if (state.isAnalyzing || state.isExporting) return
        val selected = state.selectedDetectionTrack ?: return
        if (selected.kind != TrackKind.REGION) return
        val currentMs = resolveTimestamp(state)
        val currentDet = selected.detectionAt(currentMs, maxGapMs = Long.MAX_VALUE)
        val currentMask = currentDet?.brushMask
        val frameAspect = state.videoWidth.coerceAtLeast(1).toFloat() /
            state.videoHeight.coerceAtLeast(1).toFloat()
        val initialStrokes = if (currentDet != null && currentMask != null) {
            RegionBrushMath.extractEditableFrameStrokes(
                mask = currentMask,
                bounds = currentDet.bounds,
                frameAspectRatio = frameAspect
            )
        } else {
            emptyList()
        }
        clearHistory()
        onRequestPause()
        onSyncPlaybackPosition(currentMs)
        uiState.update {
            it.copy(
                isPlaying = false,
                isPipetteActive = false,
                activeDialog = null,
                isDrawingRegion = true,
                isDrawEraserActive = false,
                editingDrawTrackId = selected.personId,
                drawBrushRadiusNorm = currentMask?.brushRadiusNorm ?: it.drawBrushRadiusNorm,
                pendingDrawStrokes = initialStrokes,
                canUndoDraw = false,
                canRedoDraw = false
            )
        }
    }

    fun addStroke(points: List<BrushPoint>) {
        if (points.isEmpty()) return
        val snapshot = uiState.value
        if (!snapshot.isDrawingRegion) return
        val frameAspect = snapshot.videoWidth.coerceAtLeast(1).toFloat() /
            snapshot.videoHeight.coerceAtLeast(1).toFloat()
        val stroke = RegionBrushStroke(
            points = points,
            brushRadiusNorm = snapshot.drawBrushRadiusNorm,
            isEraser = snapshot.isDrawEraserActive
        )
        val prevStrokes = snapshot.pendingDrawStrokes
        val nextStrokes = RegionBrushMath.appendStrokeConnected(
            existingStrokes = prevStrokes,
            newStroke = stroke,
            frameAspectRatio = frameAspect
        )
        if (nextStrokes == prevStrokes) return
        if (strokeUndoStack.size >= MAX_DRAW_UNDO_HISTORY) {
            strokeUndoStack.removeFirst()
        }
        strokeUndoStack.addLast(prevStrokes)
        strokeRedoStack.clear()
        uiState.update { state ->
            if (!state.isDrawingRegion) state else state.copy(
                pendingDrawStrokes = nextStrokes,
                canUndoDraw = strokeUndoStack.isNotEmpty(),
                canRedoDraw = strokeRedoStack.isNotEmpty()
            )
        }
    }

    fun undoStroke() {
        val state = uiState.value
        if (!state.isDrawingRegion || strokeUndoStack.isEmpty()) return
        val previous = strokeUndoStack.removeLast()
        strokeRedoStack.addLast(state.pendingDrawStrokes)
        uiState.update {
            it.copy(
                pendingDrawStrokes = previous,
                canUndoDraw = strokeUndoStack.isNotEmpty(),
                canRedoDraw = strokeRedoStack.isNotEmpty()
            )
        }
    }

    fun redoStroke() {
        val state = uiState.value
        if (!state.isDrawingRegion || strokeRedoStack.isEmpty()) return
        val restored = strokeRedoStack.removeLast()
        strokeUndoStack.addLast(state.pendingDrawStrokes)
        uiState.update {
            it.copy(
                pendingDrawStrokes = restored,
                canUndoDraw = strokeUndoStack.isNotEmpty(),
                canRedoDraw = strokeRedoStack.isNotEmpty()
            )
        }
    }

    fun toggleEraser() {
        uiState.update { state ->
            state.copy(isDrawEraserActive = !state.isDrawEraserActive)
        }
    }

    fun setBrushRadius(radiusNorm: Float) {
        uiState.update { state ->
            state.copy(
                drawBrushRadiusNorm = radiusNorm.coerceIn(
                    RegionBrushMath.MIN_BRUSH_RADIUS_NORM,
                    RegionBrushMath.MAX_BRUSH_RADIUS_NORM
                )
            )
        }
    }

    fun cancel() {
        clearHistory()
        uiState.update { it.withoutDrawMode() }
    }

    fun finish() {
        val snapshotState = uiState.value
        if (!snapshotState.isDrawingRegion) return
        val frameAspect = snapshotState.videoWidth.coerceAtLeast(1).toFloat() /
            snapshotState.videoHeight.coerceAtLeast(1).toFloat()
        val revisionId = allocateBrushRevisionId()
        val built = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = snapshotState.pendingDrawStrokes,
            brushRadiusNorm = snapshotState.drawBrushRadiusNorm,
            frameAspectRatio = frameAspect,
            revisionId = revisionId
        )
        if (built == null) {
            cancel()
            return
        }

        val (bounds, brushMask) = built
        val timestampMs = resolveTimestamp(snapshotState)
        onSyncPlaybackPosition(timestampMs)
        onRequestPause()
        onBeforeCommitTrackEdit(snapshotState)

        val targetEditId = snapshotState.editingDrawTrackId
        val newId = if (targetEditId == null) allocateManualId() else null
        clearHistory()

        uiState.update { state ->
            val updatedState = if (targetEditId != null) {
                val updatedRaw = KeyframeTrackEditor.upsertDrawKeyframeAt(
                    rawTracks = state.rawPersonTracks,
                    targetPersonId = targetEditId,
                    timestampMs = timestampMs,
                    bounds = bounds,
                    brushMask = brushMask
                )
                if (updatedRaw != null) {
                    rebuildStateWithTracks(state, updatedRaw, state.personConfigMap, targetEditId)
                } else {
                    state
                }
            } else {
                val createdId = newId!!
                val (newTrack, defaultConfig) = KeyframeTrackEditor.createManualTrack(
                    personId = createdId,
                    label = application.getString(R.string.region_track_label, state.regionTracks.size + 1),
                    timestampMs = timestampMs,
                    kind = TrackKind.REGION,
                    maskShape = MaskShape.ELLIPSE,
                    safetyMargin = 0f,
                    initialBounds = bounds,
                    brushMask = brushMask,
                    frameAspectRatio = frameAspect,
                    regionShape = RegionShape.FREEHAND
                )
                rebuildStateWithTracks(
                    state,
                    state.rawPersonTracks + newTrack,
                    state.personConfigMap + (createdId to defaultConfig),
                    createdId
                )
            }
            updatedState.withoutDrawMode().copy(isPlaying = false)
        }
    }

    private fun resolveTimestamp(state: EditorUiState): Long =
        if (state.isImage) 0L else currentPlaybackPositionMs().coerceIn(0L, state.durationMs)

    private companion object {
        const val MAX_DRAW_UNDO_HISTORY = 40
    }
}
