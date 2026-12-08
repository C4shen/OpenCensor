package com.opencensor.app.ui

import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.TrackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyframeTrackEditorTest {

    private fun det(tsMs: Long) = PersonFrameDetection(
        timestampMs = tsMs,
        bounds = NormalizedRect(0.2f, 0.2f, 0.4f, 0.4f),
        confidence = 0.9f
    )

    @Test
    fun mergeDetectedFaceTracks_removesEditedAutoFacesButPreservesManualFacesAndRegions() {
        val autoFace = PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = listOf(det(0L)),
            isUserCreated = false,
            isManual = false,
            kind = TrackKind.FACE
        )
        // Simulate a user moving/editing an auto-scanned face -> sets isManual = true, keeps isUserCreated = false
        val editedAutoTracks = KeyframeTrackEditor.transformTrackAt(
            rawTracks = listOf(autoFace),
            displayTracks = listOf(autoFace),
            targetPersonId = 1,
            timestampMs = 0L,
            dxNorm = 0.05f,
            dyNorm = 0f,
            scaleX = 1f,
            scaleY = 1f
        )!!
        assertTrue(editedAutoTracks.first().isManual)
        assertFalse(editedAutoTracks.first().isUserCreated)

        val (manualFace, manualFaceCfg) = KeyframeTrackEditor.createManualTrack(
            personId = 10_000,
            label = "Person 2",
            timestampMs = 500L,
            kind = TrackKind.FACE
        )
        val (manualRegion, manualRegionCfg) = KeyframeTrackEditor.createManualTrack(
            personId = 10_001,
            label = "Region 1",
            timestampMs = 500L,
            kind = TrackKind.REGION
        )
        val newAutoFace = PersonTrack(
            personId = 2,
            label = "Person 1",
            detections = listOf(det(100L)),
            isUserCreated = false,
            kind = TrackKind.FACE
        )

        val (merged, preservedConfigs, nextSelected) = KeyframeTrackEditor.mergeDetectedFaceTracks(
            rawTracks = editedAutoTracks + manualFace + manualRegion,
            personConfigMap = mapOf(
                1 to CensorConfig(isCensored = true),
                10_000 to manualFaceCfg.copy(isCensored = true),
                10_001 to manualRegionCfg.copy(isCensored = true)
            ),
            detectedFaceTracks = listOf(newAutoFace),
            selectedDetectionPersonId = 10_000
        )

        assertEquals(listOf(2, 10_000, 10_001), merged.map { it.personId })
        assertFalse(1 in preservedConfigs)
        assertTrue(10_000 in preservedConfigs)
        assertTrue(10_001 in preservedConfigs)
        assertEquals(10_000, nextSelected)

        // When an edited auto-detected face was selected, re-scanning clears selection cleanly
        val (_, _, clearedSelected) = KeyframeTrackEditor.mergeDetectedFaceTracks(
            rawTracks = editedAutoTracks + manualFace,
            personConfigMap = emptyMap(),
            detectedFaceTracks = emptyList(),
            selectedDetectionPersonId = 1
        )
        assertNull(clearedSelected)
    }

    @Test
    fun mergeDetectedFaceTracks_replacesOnlyAutoFacesAndPreservesManualAndRegions() {
        val autoFace = PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = listOf(det(0L)),
            isUserCreated = false,
            kind = TrackKind.FACE
        )
        val (manualRegion, manualCfg) = KeyframeTrackEditor.createManualTrack(
            personId = 10_000,
            label = "Region 1",
            timestampMs = 0L,
            kind = TrackKind.REGION
        )
        val newFace = PersonTrack(
            personId = 3,
            label = "Person 1",
            detections = listOf(det(100L)),
            isUserCreated = false,
            kind = TrackKind.FACE
        )
        val configs = mapOf(
            1 to CensorConfig(isCensored = true),
            10_000 to manualCfg.copy(isCensored = true)
        )

        // Scanning faces deletes auto-detected faces (id=1) while preserving regions (10_000)
        val (afterFaces, afterFaceCfgs, nextSelected) = KeyframeTrackEditor.mergeDetectedFaceTracks(
            rawTracks = listOf(autoFace, manualRegion),
            personConfigMap = configs,
            detectedFaceTracks = listOf(newFace),
            selectedDetectionPersonId = 10_000
        )
        assertEquals(listOf(3, 10_000), afterFaces.map { it.personId })
        assertFalse(1 in afterFaceCfgs)
        assertTrue(10_000 in afterFaceCfgs)
        assertEquals(10_000, nextSelected)
    }
}
