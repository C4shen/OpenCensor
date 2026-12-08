package com.opencensor.app.domain.render

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Pure Kotlin geometric calculations for rotated censor bounding boxes and sticker placement.
 */
internal object CensorGeometry {

    data class BoundsF(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    /**
     * Computes the world-aligned AABB enclosing [rect] rotated clockwise by [rotationDeg] around
     * its center, clamped to `[0f..canvasWidth] x [0f..canvasHeight]`.
     */
    fun worldAabbForRotatedRect(
        rect: BoundsF,
        rotationDeg: Float,
        canvasWidth: Float,
        canvasHeight: Float
    ): BoundsF {
        val rawLeft: Float
        val rawTop: Float
        val rawRight: Float
        val rawBottom: Float
        if (abs(rotationDeg) < 0.05f) {
            rawLeft = rect.left
            rawTop = rect.top
            rawRight = rect.right
            rawBottom = rect.bottom
        } else {
            val cx = rect.centerX
            val cy = rect.centerY
            val rad = rotationDeg * PI / 180.0
            val absCos = abs(cos(rad)).toFloat()
            val absSin = abs(sin(rad)).toFloat()
            val halfW = rect.width * 0.5f * absCos + rect.height * 0.5f * absSin
            val halfH = rect.width * 0.5f * absSin + rect.height * 0.5f * absCos
            rawLeft = cx - halfW
            rawTop = cy - halfH
            rawRight = cx + halfW
            rawBottom = cy + halfH
        }
        val left = rawLeft.coerceIn(0f, canvasWidth)
        val top = rawTop.coerceIn(0f, canvasHeight)
        val right = rawRight.coerceIn(left, canvasWidth)
        val bottom = rawBottom.coerceIn(top, canvasHeight)
        return BoundsF(
            left = left,
            top = top,
            right = right,
            bottom = bottom
        )
    }

    /**
     * Computes sticker/custom-image destination bounds inside [box] (fitting width cleanly for wide
     * built-in banners like "CENSORED", otherwise covering proportionally).
     */
    fun computeStickerDestBounds(
        box: BoundsF,
        bitmapWidth: Float,
        bitmapHeight: Float,
        isBuiltInKey: Boolean
    ): BoundsF {
        val boxW = box.width
        val boxH = box.height
        return if (isBuiltInKey && bitmapWidth > bitmapHeight * 1.3f) {
            val scale = boxW / bitmapWidth.coerceAtLeast(1f)
            val drawH = bitmapHeight * scale
            val top = box.centerY - drawH * 0.5f
            BoundsF(box.left, top, box.right, top + drawH)
        } else {
            val scale = max(boxW / bitmapWidth.coerceAtLeast(1f), boxH / bitmapHeight.coerceAtLeast(1f))
            val drawW = bitmapWidth * scale
            val drawH = bitmapHeight * scale
            val left = box.centerX - drawW * 0.5f
            val top = box.centerY - drawH * 0.5f
            BoundsF(left, top, left + drawW, top + drawH)
        }
    }
}
