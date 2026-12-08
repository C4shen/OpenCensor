package com.opencensor.app.data.model

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Shared aspect-ratio scaling and coordinate metric helpers across [NormalizedRect],
 * [RegionBrushMath], `MultiPersonTracker`, and `RegionFollowMath`.
 */
internal object AspectMetric {

    fun scaleFactors(frameAspectRatio: Float): Pair<Float, Float> {
        val safe = frameAspectRatio.coerceAtLeast(0.1f)
        return if (safe >= 1f) safe to 1f else 1f to (1f / safe)
    }

    fun distance(
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        frameAspectRatio: Float
    ): Float {
        val (sx, sy) = scaleFactors(frameAspectRatio)
        return hypot(((bx - ax) * sx).toDouble(), ((by - ay) * sy).toDouble()).toFloat()
    }

    fun rotatePoint(
        nx: Float,
        ny: Float,
        centerX: Float,
        centerY: Float,
        rotationDegrees: Float,
        frameAspectRatio: Float
    ): Pair<Float, Float> {
        if (kotlin.math.abs(rotationDegrees) < 0.05f) return nx to ny
        val safeAspect = frameAspectRatio.coerceAtLeast(0.1f)
        val rad = rotationDegrees * (PI / 180.0)
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val dx = (nx - centerX) * safeAspect
        val dy = ny - centerY
        val rx = centerX + (dx * cosA - dy * sinA) / safeAspect
        val ry = centerY + (dx * sinA + dy * cosA)
        return rx to ry
    }
}
