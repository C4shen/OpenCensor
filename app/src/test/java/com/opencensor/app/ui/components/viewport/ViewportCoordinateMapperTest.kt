package com.opencensor.app.ui.components.viewport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ViewportCoordinateMapperTest {

    @Test
    fun fitVideoDimensions_respectsContainerForPortraitAndLandscape() {
        val (wLand, hLand) = fitVideoDimensions(320.dp, 240.dp, videoAspect = 16f / 9f)
        assertEquals(320f, wLand.value, 0.1f)
        assertEquals(180f, hLand.value, 0.1f)

        val (wPort, hPort) = fitVideoDimensions(320.dp, 240.dp, videoAspect = 9f / 16f)
        assertEquals(135f, wPort.value, 0.1f)
        assertEquals(240f, hPort.value, 0.1f)
    }

    @Test
    fun mapper_accountsForZoomAndPanWhenUnprojectingToNormalizedFrame() {
        val mapper = ViewportCoordinateMapper(
            viewportWidthPx = 400f,
            viewportHeightPx = 300f,
            frameWidthPx = 200f,
            frameHeightPx = 100f
        )

        val centerNorm = mapper.toNormalizedFramePos(
            pos = Offset(200f, 150f),
            zoomScale = 1f,
            panOffset = Offset.Zero
        )
        assertEquals(0.5f, centerNorm.x, 1e-4f)
        assertEquals(0.5f, centerNorm.y, 1e-4f)

        // Zoom 2x with +40px pan -> point at center (200,150) shifts -20px in unzoomed space -> (80, 50) -> x=0.4
        val pannedNorm = mapper.toNormalizedFramePos(
            pos = Offset(200f, 150f),
            zoomScale = 2f,
            panOffset = Offset(40f, 0f)
        )
        assertEquals(0.4f, pannedNorm.x, 1e-4f)
        assertEquals(0.5f, pannedNorm.y, 1e-4f)
    }

    @Test
    fun findHitPersonTrack_selectsClosestCenterWithinPadding() {
        val leftTrack = PersonTrack(
            personId = 1,
            label = "Left",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.10f, 0.20f, 0.40f, 0.50f),
                    confidence = 0.9f
                )
            ),
            config = CensorConfig(isCensored = true, safetyMargin = 0f)
        )
        val rightTrack = PersonTrack(
            personId = 2,
            label = "Right",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.30f, 0.20f, 0.60f, 0.50f),
                    confidence = 0.9f
                )
            ),
            config = CensorConfig(isCensored = true, safetyMargin = 0f)
        )

        val hitRight = findHitPersonTrack(
            personTracks = listOf(leftTrack, rightTrack),
            normX = 0.39f,
            normY = 0.35f,
            currentPositionMs = 0L,
            applyCensorEffects = false
        )
        assertEquals(2, hitRight?.personId)

        val miss = findHitPersonTrack(
            personTracks = listOf(leftTrack, rightTrack),
            normX = 0.95f,
            normY = 0.95f,
            currentPositionMs = 0L,
            applyCensorEffects = false
        )
        assertNull(miss)
    }
}
