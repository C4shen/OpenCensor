package com.opencensor.app.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonTrackAndRectTest {

    @Test
    fun normalizedRect_safetyMarginAndTranslationPreserveSizeAcrossVideoBorders() {
        val nearOrigin = NormalizedRect(0.05f, 0.05f, 0.25f, 0.25f)
        val expanded = nearOrigin.withSafetyMargin(0.5f)
        // Symmetrical +50% margin extends past 0 without squishing center
        assertEquals(nearOrigin.centerX, expanded.centerX, 1e-4f)
        assertEquals(nearOrigin.centerY, expanded.centerY, 1e-4f)
        assertEquals(0.40f, expanded.width, 1e-4f)
        assertEquals(-0.05f, expanded.left, 1e-4f)
        assertEquals(0.35f, expanded.right, 1e-4f)

        val shrunk = nearOrigin.withSafetyMargin(-0.8f)
        assertTrue(shrunk.right > shrunk.left)
        assertTrue(shrunk.bottom > shrunk.top)

        // Dragging past the top-right corner lets the box cross the boundary without squishing width/height
        val cornerBox = NormalizedRect(0.80f, 0.80f, 1.00f, 1.00f)
        val movedOffCorner = cornerBox.translatedAndScaled(
            dxNorm = 0.10f,
            dyNorm = 0.10f,
            scaleX = 1.0f,
            scaleY = 1.0f
        )
        assertEquals(0.20f, movedOffCorner.width, 1e-4f)
        assertEquals(0.20f, movedOffCorner.height, 1e-4f)
        assertEquals(1.00f, movedOffCorner.centerX, 1e-4f)
        assertEquals(1.00f, movedOffCorner.centerY, 1e-4f)
        assertEquals(1.10f, movedOffCorner.right, 1e-4f)
        assertEquals(1.10f, movedOffCorner.bottom, 1e-4f)
    }

    @Test
    fun personTrack_detectionAtInterpolatesAndRespectsStartEndAndMaxGap() {
        val d0 = PersonFrameDetection(1000L, NormalizedRect(0.1f, 0.1f, 0.2f, 0.2f), 0.9f)
        val d1 = PersonFrameDetection(2000L, NormalizedRect(0.3f, 0.1f, 0.4f, 0.2f), 0.9f)
        val d2 = PersonFrameDetection(8000L, NormalizedRect(0.6f, 0.1f, 0.7f, 0.2f), 0.9f)

        val track = PersonTrack(personId = 1, label = "Person 1", detections = listOf(d0, d1, d2))

        assertNull(track.detectionAt(900L))
        assertEquals(d0, track.detectionAt(980L))

        val mid = track.detectionAt(1500L)
        assertNotNull(mid)
        assertEquals(0.2f, mid!!.bounds.left, 1e-4f)
        assertNull(track.detectionAt(5000L))

        // Keyframe edit preserves gap splitting for AI tracks, while manual tracks allow continuous lerp
        val editedAiTrack = track.copy(isManual = true, immuneToSensitivityFilter = true)
        assertNull(editedAiTrack.detectionAt(5000L))

        val manualTrack = track.copy(isManual = true, isGapSplittingDisabled = true)
        assertNotNull(manualTrack.detectionAt(5000L))
    }

    @Test
    fun normalizedRect_rotationWrapsInterpolatesShortestArcAndHitsRotatedBounds() {
        val base = NormalizedRect(0.40f, 0.40f, 0.60f, 0.60f, rotationDegrees = 170f)
        val rotated = base.translatedAndScaled(dxNorm = 0f, dyNorm = 0f, scaleX = 1f, scaleY = 1f, dRotationDeg = 20f)
        assertEquals(-170f, rotated.rotationDegrees, 1e-3f)

        val mid = base.lerp(rotated, 0.5f)
        assertEquals(180f, kotlin.math.abs(mid.rotationDegrees), 1e-3f)

        val tiltedBar = NormalizedRect(0.35f, 0.45f, 0.65f, 0.55f, rotationDegrees = 45f)
        assertTrue(tiltedBar.contains(0.50f, 0.50f))
        assertTrue(tiltedBar.contains(0.58f, 0.58f))
        assertTrue(!tiltedBar.contains(0.62f, 0.46f))
    }

    @Test
    fun regionTrack_appliesUniformOutwardAndInwardPaddingInsteadOfScaling() {
        // Elongated horizontal bar: width = 0.60, height = 0.10
        val bar = NormalizedRect(0.20f, 0.45f, 0.80f, 0.55f)
        val det = PersonFrameDetection(0L, bar, 1f)
        val regionTrack = PersonTrack(
            personId = 10,
            label = "Region 1",
            detections = listOf(det),
            config = CensorConfig(isCensored = true, safetyMargin = 0.50f),
            isManual = true,
            isUserCreated = true,
            kind = TrackKind.REGION,
            frameAspectRatio = 1f
        )

        val expanded = regionTrack.activeBoxAt(0L)!!
        // Uniform outward pad = 0.50 * 0.10 = +0.05 per edge (+0.10 to both width and height)
        assertEquals(0.70f, expanded.width, 1e-4f)
        assertEquals(0.20f, expanded.height, 1e-4f)

        val shrunkTrack = regionTrack.copy(
            config = CensorConfig(isCensored = true, safetyMargin = -0.25f)
        )
        val shrunk = shrunkTrack.activeBoxAt(0L)!!
        // Uniform inward pad = -0.25 * 0.10 = -0.025 per edge (-0.05 from both width and height)
        assertEquals(0.55f, shrunk.width, 1e-4f)
        assertEquals(0.05f, shrunk.height, 1e-4f)
    }

    @Test
    fun presetAppliedTo_appliesFaceDefaultsToFacesOnlyAndPreservesRegionGeometry() {
        val blackBoxPreset = CensorPreset.BUILT_IN_PRESETS.first { it.id == "builtin_black_box" }

        val aiFace = PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = emptyList(),
            kind = TrackKind.FACE,
            isUserCreated = false
        )
        val appliedAiFace = blackBoxPreset.appliedTo(aiFace, aiFace.config)
        assertEquals(CensorType.SOLID_COLOR, appliedAiFace.censorType)
        assertEquals(MaskShape.RECTANGLE, appliedAiFace.maskShape)
        assertEquals(0.25f, appliedAiFace.safetyMargin, 1e-4f)

        val circleRegion = PersonTrack(
            personId = 2,
            label = "Region 1",
            detections = emptyList(),
            kind = TrackKind.REGION,
            isUserCreated = true,
            regionShape = RegionShape.ELLIPSE,
            config = CensorConfig(
                isCensored = false,
                maskShape = MaskShape.ELLIPSE,
                safetyMargin = 0.0f
            )
        )
        val appliedRegion = blackBoxPreset.appliedTo(circleRegion, circleRegion.config)
        assertTrue(appliedRegion.isCensored)
        assertEquals(CensorType.SOLID_COLOR, appliedRegion.censorType)
        assertEquals(MaskShape.ELLIPSE, appliedRegion.maskShape)
        assertEquals(0.0f, appliedRegion.safetyMargin, 1e-4f)
    }

    @Test
    fun defaultCenterSquare_producesVisual1To1RatioAcrossAspectRatios() {
        val landscape = NormalizedRect.defaultCenterSquare(frameAspectRatio = 16f / 9f)
        assertEquals(landscape.width * (16f / 9f), landscape.height, 1e-4f)
        assertEquals(0.5f, landscape.centerX, 1e-4f)
        assertEquals(0.5f, landscape.centerY, 1e-4f)

        val portrait = NormalizedRect.defaultCenterSquare(frameAspectRatio = 9f / 16f)
        assertEquals(portrait.width * (9f / 16f), portrait.height, 1e-4f)
        assertEquals(0.5f, portrait.centerX, 1e-4f)
        assertEquals(0.5f, portrait.centerY, 1e-4f)

        val square = NormalizedRect.defaultCenterSquare(frameAspectRatio = 1f)
        assertEquals(square.width, square.height, 1e-4f)
    }

    @Test
    fun trackCapabilities_enablesMaskShapeForDetectedFacesOnly() {
        val detectedFace = PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = emptyList(),
            kind = TrackKind.FACE,
            isUserCreated = false
        )
        assertTrue(detectedFace.capabilities.supportsMaskShape)
        assertFalse(detectedFace.capabilities.usesUniformMargin)

        val manualFace = PersonTrack(
            personId = 3,
            label = "Person 2",
            detections = emptyList(),
            kind = TrackKind.FACE,
            isUserCreated = true
        )
        assertFalse(manualFace.capabilities.supportsMaskShape)

        val manualRegion = PersonTrack(
            personId = 4,
            label = "Region 1",
            detections = emptyList(),
            kind = TrackKind.REGION,
            isUserCreated = true,
            regionShape = RegionShape.RECTANGLE
        )
        assertFalse(manualRegion.capabilities.supportsMaskShape)
        assertTrue(manualRegion.capabilities.usesUniformMargin)
    }
}
