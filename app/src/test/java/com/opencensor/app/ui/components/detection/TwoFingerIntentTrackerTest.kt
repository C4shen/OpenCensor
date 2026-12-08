package com.opencensor.app.ui.components.detection

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TwoFingerIntentTrackerTest {

    @Test
    fun twistGesture_locksToRotateAndSuppressesScale() {
        val tracker = TwoFingerIntentTracker()
        // Initial horizontal span: (-100, 0) and (100, 0), radius = 100px
        // Twist ~15 deg counterclockwise without changing span length
        val cos15 = 0.9659258f
        val sin15 = 0.258819f
        val step = tracker.step(
            prevP0 = Offset(-100f, 0f),
            prevP1 = Offset(100f, 0f),
            currP0 = Offset(-100f * cos15, -100f * sin15),
            currP1 = Offset(100f * cos15, 100f * sin15),
            boxRotationDeg = 0f
        )

        assertEquals(TwoFingerLockMode.ROTATE, step.lockedMode)
        assertEquals(1f, step.scaleX, 1e-4f)
        assertEquals(1f, step.scaleY, 1e-4f)
        assertTrue(step.dRotationDeg > 10f)

        // Subsequent radial jitter while locked in ROTATE must still not scale
        val followUp = tracker.step(
            prevP0 = Offset(-100f * cos15, -100f * sin15),
            prevP1 = Offset(100f * cos15, 100f * sin15),
            currP0 = Offset(-130f * cos15, -130f * sin15),
            currP1 = Offset(130f * cos15, 130f * sin15),
            boxRotationDeg = 15f
        )
        assertEquals(TwoFingerLockMode.ROTATE, followUp.lockedMode)
        assertEquals(1f, followUp.scaleX, 1e-4f)
        assertEquals(1f, followUp.scaleY, 1e-4f)
    }

    @Test
    fun pinchAlongLocalAxes_locksToWidthHeightOrUniform() {
        // Horizontal pinch on unrotated box -> WIDTH only
        val horizTracker = TwoFingerIntentTracker()
        val horizStep = horizTracker.step(
            prevP0 = Offset(-50f, 0f),
            prevP1 = Offset(50f, 0f),
            currP0 = Offset(-75f, 0f),
            currP1 = Offset(75f, 0f),
            boxRotationDeg = 0f
        )
        assertEquals(TwoFingerLockMode.SCALE_WIDTH, horizStep.lockedMode)
        assertTrue(horizStep.scaleX > 1.2f)
        assertEquals(1f, horizStep.scaleY, 1e-4f)
        assertEquals(0f, horizStep.dRotationDeg, 1e-4f)

        // Vertical pinch on unrotated box -> HEIGHT only
        val vertTracker = TwoFingerIntentTracker()
        val vertStep = vertTracker.step(
            prevP0 = Offset(0f, -50f),
            prevP1 = Offset(0f, 50f),
            currP0 = Offset(0f, -75f),
            currP1 = Offset(0f, 75f),
            boxRotationDeg = 0f
        )
        assertEquals(TwoFingerLockMode.SCALE_HEIGHT, vertStep.lockedMode)
        assertEquals(1f, vertStep.scaleX, 1e-4f)
        assertTrue(vertStep.scaleY > 1.2f)
        assertEquals(0f, vertStep.dRotationDeg, 1e-4f)

        // 45-degree diagonal pinch on unrotated box -> UNIFORM (both equal)
        val diagTracker = TwoFingerIntentTracker()
        val diagStep = diagTracker.step(
            prevP0 = Offset(-40f, -40f),
            prevP1 = Offset(40f, 40f),
            currP0 = Offset(-65f, -65f),
            currP1 = Offset(65f, 65f),
            boxRotationDeg = 0f
        )
        assertEquals(TwoFingerLockMode.SCALE_UNIFORM, diagStep.lockedMode)
        assertEquals(diagStep.scaleX, diagStep.scaleY, 1e-4f)
        assertTrue(diagStep.scaleX > 1.2f)
        assertEquals(0f, diagStep.dRotationDeg, 1e-4f)

        // 45-degree diagonal pinch when box is ALSO rotated 45 deg -> local WIDTH axis!
        val tiltedTracker = TwoFingerIntentTracker()
        val tiltedStep = tiltedTracker.step(
            prevP0 = Offset(-40f, -40f),
            prevP1 = Offset(40f, 40f),
            currP0 = Offset(-65f, -65f),
            currP1 = Offset(65f, 65f),
            boxRotationDeg = 45f
        )
        assertEquals(TwoFingerLockMode.SCALE_WIDTH, tiltedStep.lockedMode)
        assertTrue(tiltedStep.scaleX > 1.2f)
        assertEquals(1f, tiltedStep.scaleY, 1e-4f)
    }
}
