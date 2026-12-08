package com.opencensor.app.ui.components.detection

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal enum class TwoFingerLockMode {
    UNDECIDED,
    ROTATE,
    SCALE_WIDTH,
    SCALE_HEIGHT,
    SCALE_UNIFORM
}

internal data class TransformStep(
    val scaleX: Float,
    val scaleY: Float,
    val dRotationDeg: Float,
    val lockedMode: TwoFingerLockMode
)

private const val AXIS_ALIGNMENT_COS_THRESHOLD = 0.891f // cos(27 deg)

/**
 * Classifies whether a two-finger pinch chord is aligned with the box's local width axis, local
 * height axis, or diagonal (uniform scaling) taking the box's current [boxRotationDegrees] into account.
 */
internal fun classifyPinchAxis(
    chordVec: Offset,
    boxRotationDegrees: Float
): TwoFingerLockMode {
    val chordDeg = atan2(chordVec.y.toDouble(), chordVec.x.toDouble()) * 180.0 / PI
    val relRad = (chordDeg - boxRotationDegrees.toDouble()) * PI / 180.0
    val absCos = abs(cos(relRad)).toFloat()
    val absSin = abs(sin(relRad)).toFloat()
    return when {
        absCos >= AXIS_ALIGNMENT_COS_THRESHOLD -> TwoFingerLockMode.SCALE_WIDTH
        absSin >= AXIS_ALIGNMENT_COS_THRESHOLD -> TwoFingerLockMode.SCALE_HEIGHT
        else -> TwoFingerLockMode.SCALE_UNIFORM
    }
}

/**
 * Stateful per-engagement two-finger intent disambiguator that locks a gesture into either
 * twist rotation or local-axis scaling after exceeding a small motion threshold.
 */
internal class TwoFingerIntentTracker {
    var mode: TwoFingerLockMode = TwoFingerLockMode.UNDECIDED
        private set

    private var startSpanPx: Float = 0f
    private var cumArcPx: Float = 0f
    private var cumRotationDeg: Float = 0f
    private var boxRotationAtLock: Float = 0f

    fun reset() {
        mode = TwoFingerLockMode.UNDECIDED
        startSpanPx = 0f
        cumArcPx = 0f
        cumRotationDeg = 0f
        boxRotationAtLock = 0f
    }

    fun step(
        prevP0: Offset,
        prevP1: Offset,
        currP0: Offset,
        currP1: Offset,
        boxRotationDeg: Float
    ): TransformStep {
        val vPrev = prevP1 - prevP0
        val vCurr = currP1 - currP0
        val dPrev = hypot(vPrev.x, vPrev.y)
        val dCurr = hypot(vCurr.x, vCurr.y)
        if (dPrev < MIN_SPAN_PX || dCurr < MIN_SPAN_PX) {
            return TransformStep(1f, 1f, 0f, mode)
        }

        if (startSpanPx <= 0f) {
            startSpanPx = dPrev
            boxRotationAtLock = boxRotationDeg
        }

        val cross = vPrev.x * vCurr.y - vPrev.y * vCurr.x
        val dot = vPrev.x * vCurr.x + vPrev.y * vCurr.y
        val dAngleDeg = (atan2(cross.toDouble(), dot.toDouble()) * 180.0 / PI).toFloat()
        val arcStepPx = abs(dAngleDeg) * (PI / 180.0).toFloat() * (dPrev * 0.5f)

        if (mode == TwoFingerLockMode.UNDECIDED) {
            cumArcPx += arcStepPx
            cumRotationDeg += dAngleDeg
            val cumRadialPx = abs(dCurr - startSpanPx)

            val shouldRotate =
                (abs(cumRotationDeg) >= MIN_LOCK_ROTATION_DEG && cumArcPx > cumRadialPx * 1.15f) ||
                    (cumArcPx >= LOCK_MOTION_PX && cumArcPx > cumRadialPx * 1.30f)
            val shouldScale = cumRadialPx >= LOCK_MOTION_PX && cumRadialPx >= cumArcPx * 1.20f

            if (shouldRotate) {
                mode = TwoFingerLockMode.ROTATE
                return TransformStep(1f, 1f, cumRotationDeg, mode)
            }
            if (shouldScale) {
                mode = classifyPinchAxis(vCurr, boxRotationAtLock)
                val initialScale = (dCurr / startSpanPx).coerceIn(MIN_STEP_SCALE, MAX_STEP_SCALE)
                return scaleStepForMode(initialScale, mode)
            }
            if (cumArcPx + cumRadialPx >= LOCK_MOTION_PX * 2.2f) {
                if (cumArcPx > cumRadialPx) {
                    mode = TwoFingerLockMode.ROTATE
                    return TransformStep(1f, 1f, cumRotationDeg, mode)
                } else {
                    mode = classifyPinchAxis(vCurr, boxRotationAtLock)
                    val initialScale = (dCurr / startSpanPx).coerceIn(MIN_STEP_SCALE, MAX_STEP_SCALE)
                    return scaleStepForMode(initialScale, mode)
                }
            }
            return TransformStep(1f, 1f, 0f, TwoFingerLockMode.UNDECIDED)
        }

        return if (mode == TwoFingerLockMode.ROTATE) {
            TransformStep(1f, 1f, dAngleDeg, mode)
        } else {
            val stepScale = (dCurr / dPrev).coerceIn(MIN_STEP_SCALE, MAX_STEP_SCALE)
            scaleStepForMode(stepScale, mode)
        }
    }

    private fun scaleStepForMode(scale: Float, axisMode: TwoFingerLockMode): TransformStep =
        when (axisMode) {
            TwoFingerLockMode.SCALE_WIDTH -> TransformStep(scale, 1f, 0f, axisMode)
            TwoFingerLockMode.SCALE_HEIGHT -> TransformStep(1f, scale, 0f, axisMode)
            TwoFingerLockMode.SCALE_UNIFORM -> TransformStep(scale, scale, 0f, axisMode)
            TwoFingerLockMode.UNDECIDED,
            TwoFingerLockMode.ROTATE -> TransformStep(1f, 1f, 0f, axisMode)
        }

    companion object {
        private const val MIN_SPAN_PX = 28f
        private const val LOCK_MOTION_PX = 20f
        private const val MIN_LOCK_ROTATION_DEG = 5.5f
        private const val MIN_STEP_SCALE = 0.75f
        private const val MAX_STEP_SCALE = 1.35f
    }
}
