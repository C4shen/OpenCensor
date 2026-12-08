package com.opencensor.app.data.repository

import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionShape
import com.opencensor.app.data.model.TrackKind
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorDraftStoreSerializationTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }

    @Test
    fun draftSnapshot_roundTripsTracksConfigsSelectionsAndCounters() {
        val faceTrack = PersonTrack(
            personId = 1,
            label = "Person 1",
            kind = TrackKind.FACE,
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 500L,
                    bounds = NormalizedRect(0.2f, 0.2f, 0.4f, 0.4f, rotationDegrees = 12f),
                    confidence = 0.92f
                )
            )
        )
        val regionTrack = PersonTrack(
            personId = 10_002,
            label = "Region 1",
            kind = TrackKind.REGION,
            regionShape = RegionShape.RECTANGLE,
            isUserCreated = true,
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 1_250L,
                    bounds = NormalizedRect(0.5f, 0.4f, 0.8f, 0.7f),
                    confidence = 1f
                )
            )
        )
        val snapshot = EditorDraftSnapshot(
            schemaVersion = 1,
            videoUriString = "content://media/external/video/media/42",
            resolvedLocalUriString = "file:///data/user/0/com.opencensor.app/files/draft_media/media_test.mp4",
            isImage = false,
            positionMs = 1_250L,
            currentPageName = "CENSORING",
            hasAnalyzed = true,
            detectionSensitivity = 0.65f,
            sampleRatePresetName = "MEDIUM",
            sampleFrameStep = 4,
            followSampleRatePresetName = "CUSTOM",
            followSampleFrameStep = 3,
            rawPersonTracks = listOf(faceTrack, regionTrack),
            personConfigMap = mapOf(
                1 to CensorConfig(
                    isCensored = true,
                    censorType = CensorType.MOSAIC,
                    mosaicSize = 18
                ),
                10_002 to CensorConfig(
                    isCensored = true,
                    maskShape = MaskShape.RECTANGLE,
                    censorType = CensorType.SOLID_COLOR,
                    solidColorArgb = 0xFF112233.toInt()
                )
            ),
            selectedDetectionPersonId = 10_002,
            selectedPersonIds = setOf(1, 10_002),
            activePresetId = "custom_1",
            nextManualIdCounter = 10_003,
            nextBrushRevisionCounter = 7L
        )

        val encoded = json.encodeToString(snapshot)
        val decoded = json.decodeFromString<EditorDraftSnapshot>(encoded)
        assertEquals(snapshot, decoded)
    }
}
