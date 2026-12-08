package com.opencensor.app.domain.detector

import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MultiPersonTrackerTest {

    private fun det(ts: Long, left: Float, top: Float, size: Float = 0.12f, conf: Float = 0.85f): PersonFrameDetection {
        val head = NormalizedRect(left, top, left + size, top + size)
        return PersonFrameDetection(ts, head, conf)
    }

    @Test
    fun tracksMovingPersonAcrossFramesAndLowConfidenceDip() {
        val tracker = MultiPersonTracker(sampleIntervalMs = 200L)

        tracker.processFrameDetections(0L, listOf(det(0L, 0.20f, 0.20f, conf = 0.80f)))
        tracker.processFrameDetections(200L, listOf(det(200L, 0.22f, 0.20f, conf = 0.20f))) // Stage 2 low conf
        tracker.processFrameDetections(400L, listOf(det(400L, 0.24f, 0.20f, conf = 0.82f)))

        val tracks = tracker.buildRawTracks()
        assertEquals(1, tracks.size)
        assertEquals(3, tracks.first().detections.size)
    }

    @Test
    fun separatesDistinctFacesAndHandlesTrackExpirationAfterMaxCoast() {
        val tracker = MultiPersonTracker(sampleIntervalMs = 200L, maxCoastMs = 500L)

        // Two distinct people in frame 0
        tracker.processFrameDetections(
            0L,
            listOf(
                det(0L, 0.10f, 0.20f, conf = 0.85f),
                det(0L, 0.70f, 0.20f, conf = 0.85f)
            )
        )
        // Jump past maxCoastMs (1000ms > 500ms) -> old tracks expire, new track ID is issued
        tracker.processFrameDetections(1000L, listOf(det(1000L, 0.10f, 0.20f, conf = 0.85f)))

        val tracks = tracker.buildRawTracks()
        assertEquals(3, tracks.size)
        assertNotEquals(tracks[0].personId, tracks[1].personId)
        assertNotEquals(tracks[0].personId, tracks[2].personId)
    }
}
