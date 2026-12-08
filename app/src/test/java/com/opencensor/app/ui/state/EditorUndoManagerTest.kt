package com.opencensor.app.ui.state

import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorUndoManagerTest {

    private fun track(id: Int, left: Float = 0.2f): PersonTrack = PersonTrack(
        personId = id,
        label = "Person $id",
        detections = listOf(
            PersonFrameDetection(
                timestampMs = 0L,
                bounds = NormalizedRect(left, 0.2f, left + 0.2f, 0.4f),
                confidence = 0.9f
            )
        )
    )

    private fun snapshot(
        id: Int,
        left: Float = 0.2f,
        censorType: CensorType = CensorType.BLUR,
        presetId: String? = "preset_1"
    ): EditorStateSnapshot = EditorStateSnapshot(
        rawPersonTracks = listOf(track(id, left)),
        personConfigMap = mapOf(id to CensorConfig(censorType = censorType)),
        selectedDetectionPersonId = id,
        selectedPersonIds = setOf(id),
        activePresetId = presetId
    )

    @Test
    fun pushUndoAndUndoRedo_roundTripsDetectionAndCensorEdits() {
        val history = EditorUndoManager(maxUndoHistory = 3)
        val snap0 = snapshot(1, 0.1f, censorType = CensorType.BLUR, presetId = "p0")
        val snap1 = snapshot(1, 0.2f, censorType = CensorType.MOSAIC, presetId = "p1")
        val snap2 = snapshot(1, 0.3f, censorType = CensorType.SOLID_COLOR, presetId = null)

        history.pushUndo(snap0)
        assertTrue(history.canUndo)
        assertFalse(history.canRedo)

        val undone = history.undo(snap1)
        assertEquals(snap0, undone)
        assertEquals(CensorType.BLUR, undone?.personConfigMap?.get(1)?.censorType)
        assertEquals("p0", undone?.activePresetId)
        assertFalse(history.canUndo)
        assertTrue(history.canRedo)

        val redone = history.redo(snap0)
        assertEquals(snap1, redone)
        assertEquals(CensorType.MOSAIC, redone?.personConfigMap?.get(1)?.censorType)
        assertTrue(history.canUndo)
        assertFalse(history.canRedo)

        // New edit clears any pending redo branch
        history.undo(snap1)
        assertTrue(history.canRedo)
        history.pushUndo(snap2)
        assertFalse(history.canRedo)
    }

    @Test
    fun boundedCapacity_evictsOldestSnapshots() {
        val history = EditorUndoManager(maxUndoHistory = 2)
        val snap1 = snapshot(1, 0.1f)
        val snap2 = snapshot(1, 0.2f)
        val snap3 = snapshot(1, 0.3f)
        val current = snapshot(1, 0.4f)

        history.pushUndo(snap1)
        history.pushUndo(snap2)
        history.pushUndo(snap3) // evicts snap1

        assertEquals(snap3, history.undo(current))
        assertEquals(snap2, history.undo(snap3))
        assertNull(history.undo(snap2))
    }

    @Test
    fun gestureCommit_commitsOnlyWhenRawTracksChanged() {
        val history = EditorUndoManager()
        val start = snapshot(1, 0.1f)

        history.beginGesture(start)
        assertFalse(history.commitGestureIfChanged(start.rawPersonTracks))
        assertFalse(history.canUndo)

        history.beginGesture(start)
        val movedTracks = listOf(track(1, 0.35f))
        assertTrue(history.commitGestureIfChanged(movedTracks))
        assertTrue(history.canUndo)
        assertNotNull(history.undo(snapshot(1, 0.35f)))
    }
}
