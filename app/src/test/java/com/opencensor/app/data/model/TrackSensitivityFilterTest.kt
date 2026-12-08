package com.opencensor.app.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackSensitivityFilterTest {

    private fun detection(timestampMs: Long, confidence: Float): PersonFrameDetection {
        val box = NormalizedRect(0.2f, 0.2f, 0.4f, 0.4f)
        return PersonFrameDetection(
            timestampMs = timestampMs,
            bounds = box,
            confidence = confidence
        )
    }

    @Test
    fun confidenceThreshold_matchesExpectedBounds() {
        assertTrue(TrackSensitivityFilter.confidenceThresholdForSensitivity(0f) > 1f)
        assertEquals(0.95f - 0.78f * 0.70f, TrackSensitivityFilter.confidenceThresholdForSensitivity(0.70f), 1e-4f)
        assertEquals(0.17f, TrackSensitivityFilter.confidenceThresholdForSensitivity(1f), 1e-4f)
        assertEquals(0.17f, TrackSensitivityFilter.confidenceThresholdForSensitivity(1.5f), 1e-4f)
    }

    @Test
    fun zeroSensitivity_dropsAiTracksButKeepsManualTracks() {
        val manual = PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = listOf(detection(0L, 1.0f)),
            isManual = true
        )
        val ai = PersonTrack(
            personId = 2,
            label = "Person 2",
            detections = listOf(detection(0L, 0.99f), detection(200L, 0.99f)),
            isManual = false
        )

        val result = TrackSensitivityFilter.filterTracks(
            rawTracks = listOf(ai, manual),
            sensitivity = 0f
        )

        assertEquals(1, result.size)
        assertEquals(1, result.first().personId)
        assertEquals("Person 1", result.first().label)
    }

    @Test
    fun dualThreshold_requiresConfirmationAndFiltersLowConfidenceFrames() {
        val threshold = TrackSensitivityFilter.confidenceThresholdForSensitivity(0.50f) // 0.56
        val lowThreshold = (threshold * 0.82f).coerceAtLeast(0.17f) // ~0.4592

        val strongTrack = PersonTrack(
            personId = 1,
            label = "Raw 1",
            detections = listOf(
                detection(0L, lowThreshold - 0.05f), // dropped
                detection(200L, threshold + 0.01f),  // strong #1
                detection(400L, threshold - 0.02f),  // kept via hysteresis (> lowThreshold)
                detection(600L, threshold + 0.02f)   // strong #2
            )
        )
        val weakSingleTrack = PersonTrack(
            personId = 2,
            label = "Raw 2",
            detections = listOf(detection(0L, threshold + 0.01f)) // only 1 strong and < high+0.06
        )

        val result = TrackSensitivityFilter.filterTracks(
            rawTracks = listOf(strongTrack, weakSingleTrack),
            sensitivity = 0.50f
        )

        assertEquals(1, result.size)
        assertEquals(1, result.first().personId)
        assertEquals(3, result.first().detections.size)
    }

    @Test
    fun existingConfigs_arePreservedAndLabelsRenumbered() {
        val customConfig = CensorConfig(isCensored = true, censorType = CensorType.MOSAIC)
        val trackA = PersonTrack(
            personId = 10,
            label = "Old",
            detections = listOf(detection(0L, 0.9f), detection(200L, 0.9f))
        )
        val trackB = PersonTrack(
            personId = 20,
            label = "Old 2",
            detections = listOf(detection(0L, 0.9f)),
            isManual = true
        )

        val result = TrackSensitivityFilter.filterTracks(
            rawTracks = listOf(trackA, trackB),
            sensitivity = 0.70f,
            existingConfigs = mapOf(20 to customConfig)
        )

        assertEquals(2, result.size)
        assertEquals("Old", result[0].label)
        assertEquals("Old 2", result[1].label)
        assertEquals(customConfig, result[1].config)
    }

    @Test
    fun regions_surviveZeroSensitivityAndPreserveCustomLabels() {
        val face = PersonTrack(
            personId = 1,
            label = "",
            detections = listOf(detection(0L, 0.99f)),
            isManual = true,
            kind = TrackKind.FACE
        )
        val region1 = PersonTrack(
            personId = 10_000,
            label = "License Plate",
            detections = listOf(detection(0L, 1.0f)),
            isManual = true,
            isUserCreated = true,
            kind = TrackKind.REGION
        )
        val region2 = PersonTrack(
            personId = 10_001,
            label = "",
            detections = listOf(detection(0L, 1.0f)),
            isManual = true,
            isUserCreated = true,
            kind = TrackKind.REGION
        )

        val result = TrackSensitivityFilter.filterTracks(
            rawTracks = listOf(region1, face, region2),
            sensitivity = 0f
        )

        assertEquals(3, result.size)
        assertEquals("License Plate", result[0].label)
        assertEquals("Person 1", result[1].label)
        assertEquals("Region 1", result[2].label)
    }
}
