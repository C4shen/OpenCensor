package com.opencensor.app.data.model

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable

/**
 * Normalized bounding box in `[0f..1f]` frame coordinates with optional clockwise [rotationDegrees]
 * around its pixel-space center.
 */
@Immutable
@Serializable
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val rotationDegrees: Float = 0f
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val area: Float get() = width * height

    /**
     * Ports `scale_bb(x1, y1, x2, y2, mask_scale)` from `deface.py`:
     * Expands (when `safetyMargin > 0`) or shrinks (when `safetyMargin < 0`) the box
     * symmetrically along width and height. Edges may extend outside `[0f..1f]` so masks near
     * frame borders retain their full un-squished shape while rendering clips to the video frame.
     */
    fun withSafetyMargin(safetyMargin: Float): NormalizedRect {
        val w = width
        val h = height
        val rawLeft = left - w * safetyMargin
        val rawRight = right + w * safetyMargin
        val rawTop = top - h * safetyMargin
        val rawBottom = bottom + h * safetyMargin

        // Ensure box doesn't invert when negative margin is applied
        val minSpan = 0.01f
        val finalLeft = min(rawLeft, centerX - minSpan)
        val finalRight = max(rawRight, centerX + minSpan)
        val finalTop = min(rawTop, centerY - minSpan)
        val finalBottom = max(rawBottom, centerY + minSpan)

        return NormalizedRect(
            left = finalLeft,
            top = finalTop,
            right = finalRight,
            bottom = finalBottom,
            rotationDegrees = rotationDegrees
        )
    }

    /**
     * Adds uniform outward (`paddingNorm > 0`) or subtractive inward (`paddingNorm < 0`) edge
     * padding rather than proportional scaling, using [frameAspectRatio] so horizontal and
     * vertical pixel offsets stay equal across non-square frames.
     */
    fun withUniformPadding(paddingNorm: Float, frameAspectRatio: Float = 1f): NormalizedRect {
        if (abs(paddingNorm) < 1e-5f) return this
        val safeAspect = frameAspectRatio.coerceAtLeast(0.1f)
        val padX = if (safeAspect >= 1f) paddingNorm / safeAspect else paddingNorm
        val padY = if (safeAspect >= 1f) paddingNorm else paddingNorm * safeAspect

        val minHalfSpan = 0.004f
        val finalLeft = min(left - padX, centerX - minHalfSpan)
        val finalRight = max(right + padX, centerX + minHalfSpan)
        val finalTop = min(top - padY, centerY - minHalfSpan)
        val finalBottom = max(bottom + padY, centerY + minHalfSpan)

        return NormalizedRect(
            left = finalLeft,
            top = finalTop,
            right = finalRight,
            bottom = finalBottom,
            rotationDegrees = rotationDegrees
        )
    }

    /**
     * Translates this normalized rectangle by `(dxNorm, dyNorm)`, scales its width and height
     * independently by `(scaleX, scaleY)`, and adjusts rotation by [dRotationDeg].
     *
     * Allows the box to slide across and leave any video edge/corner without squishing, while
     * keeping the center within a reasonable margin beyond `[0f..1f]` so it cannot be lost far
     * off-screen.
     */
    fun translatedAndScaled(
        dxNorm: Float,
        dyNorm: Float,
        scaleX: Float,
        scaleY: Float = scaleX,
        dRotationDeg: Float = 0f
    ): NormalizedRect {
        val clampedScaleX = scaleX.coerceIn(0.2f, 5.0f)
        val clampedScaleY = scaleY.coerceIn(0.2f, 5.0f)
        val newW = (width.coerceAtLeast(0.02f) * clampedScaleX).coerceIn(0.02f, 2.5f)
        val newH = (height.coerceAtLeast(0.02f) * clampedScaleY).coerceIn(0.02f, 2.5f)
        val halfW = newW * 0.5f
        val halfH = newH * 0.5f

        val maxOvershootX = halfW + OFFSCREEN_CENTER_MARGIN
        val maxOvershootY = halfH + OFFSCREEN_CENTER_MARGIN
        val newCx = (centerX + dxNorm).coerceIn(-maxOvershootX, 1f + maxOvershootX)
        val newCy = (centerY + dyNorm).coerceIn(-maxOvershootY, 1f + maxOvershootY)

        return NormalizedRect(
            left = newCx - halfW,
            top = newCy - halfH,
            right = newCx + halfW,
            bottom = newCy + halfH,
            rotationDegrees = normalizeRotationDegrees(rotationDegrees + dRotationDeg)
        )
    }

    fun contains(
        normX: Float,
        normY: Float,
        padX: Float = 0f,
        padY: Float = 0f,
        frameAspect: Float = 1f
    ): Boolean {
        if (abs(rotationDegrees) < 0.05f) {
            return normX in (left - padX)..(right + padX) &&
                normY in (top - padY)..(bottom + padY)
        }
        val (rx, ry) = AspectMetric.rotatePoint(
            nx = normX,
            ny = normY,
            centerX = centerX,
            centerY = centerY,
            rotationDegrees = -rotationDegrees,
            frameAspectRatio = frameAspect
        )
        val halfW = width * 0.5f + padX
        val halfH = height * 0.5f + padY
        return abs(rx - centerX) <= halfW && abs(ry - centerY) <= halfH
    }

    fun iou(other: NormalizedRect): Float {
        val interLeft = max(left, other.left)
        val interTop = max(top, other.top)
        val interRight = min(right, other.right)
        val interBottom = min(bottom, other.bottom)
        val interW = max(0f, interRight - interLeft)
        val interH = max(0f, interBottom - interTop)
        val interArea = interW * interH
        val unionArea = area + other.area - interArea
        return if (unionArea <= 1e-6f) 0f else interArea / unionArea
    }

    fun lerp(other: NormalizedRect, t: Float): NormalizedRect {
        val clamped = t.coerceIn(0f, 1f)
        val deltaAngle = normalizeRotationDegrees(other.rotationDegrees - rotationDegrees)
        return NormalizedRect(
            left = left + (other.left - left) * clamped,
            top = top + (other.top - top) * clamped,
            right = right + (other.right - right) * clamped,
            bottom = bottom + (other.bottom - bottom) * clamped,
            rotationDegrees = normalizeRotationDegrees(rotationDegrees + deltaAngle * clamped)
        )
    }

    companion object {
        /**
         * Wraps any angle in degrees into `(-180f, 180f]`.
         */
        fun normalizeRotationDegrees(deg: Float): Float {
            if (!deg.isFinite()) return 0f
            var wrapped = deg % 360f
            if (wrapped <= -180f) wrapped += 360f
            if (wrapped > 180f) wrapped -= 360f
            return if (wrapped == -0f) 0f else wrapped
        }
        val DEFAULT_CENTER_FACE_BOX = NormalizedRect(
            left = 0.38f,
            top = 0.32f,
            right = 0.62f,
            bottom = 0.68f
        )

        /**
         * Returns a centered 1:1 visual square (or circle bounding box for [RegionShape.ELLIPSE])
         * compensated for [frameAspectRatio] (`width / height`), so custom shapes start visually
         * circular/square regardless of landscape or portrait video dimensions.
         */
        fun defaultCenterSquare(
            frameAspectRatio: Float,
            sizeFraction: Float = 0.28f
        ): NormalizedRect {
            val safeAspect = if (frameAspectRatio.isFinite() && frameAspectRatio > 0.05f) frameAspectRatio else 1f
            val (normW, normH) = if (safeAspect >= 1f) {
                (sizeFraction / safeAspect) to sizeFraction
            } else {
                sizeFraction to (sizeFraction * safeAspect)
            }
            val halfW = (normW * 0.5f).coerceIn(0.02f, 0.45f)
            val halfH = (normH * 0.5f).coerceIn(0.02f, 0.45f)
            return NormalizedRect(
                left = 0.5f - halfW,
                top = 0.5f - halfH,
                right = 0.5f + halfW,
                bottom = 0.5f + halfH
            )
        }

        private const val OFFSCREEN_CENTER_MARGIN = 0.20f
    }
}
