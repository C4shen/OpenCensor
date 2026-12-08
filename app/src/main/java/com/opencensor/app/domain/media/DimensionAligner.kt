package com.opencensor.app.domain.media

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin frame dimension alignment utilities shared by detection, scrub thumbnails,
 * and playhead frame caching without Android framework dependencies.
 */
internal object DimensionAligner {

    /**
     * Scales `(width, height)` proportionally so its longest side is at most [maxDimension],
     * rounding both dimensions to multiples of 2 (clamped to at least [minDimension]).
     */
    fun scaleEvenDimensions(
        width: Int,
        height: Int,
        maxDimension: Int,
        minDimension: Int
    ): Pair<Int, Int> {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val safeMinEven = if (minDimension % 2 == 0) minDimension else minDimension + 1
        val scale = min(1f, maxDimension.toFloat() / max(safeW, safeH).toFloat())
        val dstW = (((safeW * scale).roundToInt() / 2) * 2).coerceAtLeast(safeMinEven)
        val dstH = (((safeH * scale).roundToInt() / 2) * 2).coerceAtLeast(safeMinEven)
        return dstW to dstH
    }

    /**
     * Scales `(width, height)` proportionally so its longest side is at most [maxDimension],
     * rounding both dimensions up to multiples of 32 (matching CenterFace network stride requirements).
     */
    fun alignDimensions32(
        width: Int,
        height: Int,
        maxDimension: Int = 640
    ): Pair<Int, Int> {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val scaleDown = min(1f, maxDimension.toFloat() / max(safeW, safeH).toFloat())
        val alignedW = max(32, (ceil((safeW * scaleDown) / 32.0) * 32).toInt())
        val alignedH = max(32, (ceil((safeH * scaleDown) / 32.0) * 32).toInt())
        return alignedW to alignedH
    }
}
