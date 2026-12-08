package com.opencensor.app.domain.render

import org.junit.Assert.assertEquals
import org.junit.Test

class CensorGeometryTest {

    @Test
    fun worldAabbForRotatedRect_clampsUnrotatedAndRotatedOffscreenBoundsToCanvas() {
        val cornerRect = CensorGeometry.BoundsF(
            left = 850f,
            top = 850f,
            right = 1150f,
            bottom = 1150f
        )
        val clampedUnrotated = CensorGeometry.worldAabbForRotatedRect(
            rect = cornerRect,
            rotationDeg = 0f,
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        assertEquals(850f, clampedUnrotated.left, 1e-3f)
        assertEquals(850f, clampedUnrotated.top, 1e-3f)
        assertEquals(1000f, clampedUnrotated.right, 1e-3f)
        assertEquals(1000f, clampedUnrotated.bottom, 1e-3f)

        val completelyOutside = CensorGeometry.BoundsF(
            left = 1050f,
            top = 200f,
            right = 1250f,
            bottom = 400f
        )
        val emptyOutside = CensorGeometry.worldAabbForRotatedRect(
            rect = completelyOutside,
            rotationDeg = 25f,
            canvasWidth = 1000f,
            canvasHeight = 1000f
        )
        assertEquals(0f, emptyOutside.width, 1e-3f)
    }
}
