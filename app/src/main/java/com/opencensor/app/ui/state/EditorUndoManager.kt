package com.opencensor.app.ui.state

import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.PersonTrack

/**
 * Unified undoable snapshot covering both Detection track/keyframe geometry edits and Censor
 * style/preset/selection edits so Undo & Redo work seamlessly across editor steps.
 */
internal data class EditorStateSnapshot(
    val rawPersonTracks: List<PersonTrack>,
    val personConfigMap: Map<Int, CensorConfig>,
    val selectedDetectionPersonId: Int?,
    val selectedPersonIds: Set<Int> = emptySet(),
    val activePresetId: String? = null
)

/**
 * Bounded undo/redo stack manager for unified editor mutations (tracks, keyframes, brush masks,
 * manual additions, censor styles, and presets).
 */
internal class EditorUndoManager(
    private val maxUndoHistory: Int = 35
) {
    private val undoStack = ArrayDeque<EditorStateSnapshot>()
    private val redoStack = ArrayDeque<EditorStateSnapshot>()
    private var preGestureSnapshot: EditorStateSnapshot? = null

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun pushUndo(snapshot: EditorStateSnapshot) {
        if (undoStack.size >= maxUndoHistory) {
            undoStack.removeFirst()
        }
        undoStack.addLast(snapshot)
        redoStack.clear()
    }

    fun beginGesture(snapshot: EditorStateSnapshot) {
        preGestureSnapshot = snapshot
    }

    fun commitGestureIfChanged(currentRawTracks: List<PersonTrack>): Boolean {
        val snapshot = preGestureSnapshot ?: return false
        preGestureSnapshot = null
        if (currentRawTracks == snapshot.rawPersonTracks) return false
        pushUndo(snapshot)
        return true
    }

    fun undo(currentSnapshot: EditorStateSnapshot): EditorStateSnapshot? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(currentSnapshot)
        return undoStack.removeLast()
    }

    fun redo(currentSnapshot: EditorStateSnapshot): EditorStateSnapshot? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(currentSnapshot)
        return redoStack.removeLast()
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
        preGestureSnapshot = null
    }
}
