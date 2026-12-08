package com.opencensor.app.domain.detector

import com.opencensor.app.data.model.NormalizedRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceThumbnailCropTest {

    @Test
    fun computeSquareFaceCropRectPx_centeredFace_returnsExpectedSquare() {
        val rect = computeSquareFaceCropRectPx(
            frameWidth = 1000,
            frameHeight = 1000,
            bounds = NormalizedRect(0.4f, 0.4f, 0.6f, 0.6f),
            marginMultiplier = 1.5f
        )
        // bounds is 200x200 -> 200 * 1.5 = 300x300 centered at (500, 500) -> (350, 350, 300)
        assertEquals(350, rect.left)
        assertEquals(350, rect.top)
        assertEquals(300, rect.size)
    }

    @Test
    fun computeSquareFaceCropRectPx_edgeFace_clampsInsideFrameBounds() {
        val frameW = 640
        val frameH = 480
        val rect = computeSquareFaceCropRectPx(
            frameWidth = frameW,
            frameHeight = frameH,
            bounds = NormalizedRect(0.90f, 0.85f, 1.0f, 1.0f),
            marginMultiplier = 1.5f
        )
        assertTrue(rect.left >= 0)
        assertTrue(rect.top >= 0)
        assertTrue(rect.size >= 1)
        assertTrue(rect.left + rect.size <= frameW)
        assertTrue(rect.top + rect.size <= frameH)
    }

    @Test
    fun computeSquareFaceCropRectPx_offscreenFace_clampsSafelyInsideFrameBounds() {
        val frameW = 640
        val frameH = 480
        val rect = computeSquareFaceCropRectPx(
            frameWidth = frameW,
            frameHeight = frameH,
            bounds = NormalizedRect(0.95f, 0.90f, 1.25f, 1.20f),
            marginMultiplier = 1.35f
        )
        assertTrue(rect.left >= 0)
        assertTrue(rect.top >= 0)
        assertTrue(rect.size >= 1)
        assertTrue(rect.left + rect.size <= frameW)
        assertTrue(rect.top + rect.size <= frameH)
    }
}
