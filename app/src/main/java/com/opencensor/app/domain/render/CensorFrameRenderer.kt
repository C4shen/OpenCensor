package com.opencensor.app.domain.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.RegionBrushMask
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Contract for rendering a single censored person region onto a [Canvas].
 */
fun interface StickerBitmapProvider {
    fun getBitmap(uriOrKey: String, targetWidth: Int, targetHeight: Int): Bitmap?
}

/**
 * Renders per-person anonymization filters (Solid Color, Blur, Mosaic, Emoji, Custom PNG)
 * with safety margins and Ellipse or Box shapes directly onto a frame [Bitmap] or [Canvas].
 *
 * Stateful per instance (owns private [Paint]s, scratch geometry, and reusable pixel arrays)
 * so concurrent live UI preview and background video/image export never contend on shared state.
 */
class CensorFrameRenderer(
    private val stickerProvider: StickerBitmapProvider? = null
) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xDD2A2A2A.toInt()
    }
    private val placeholderTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    private val clipPath = Path()
    private val rotMatrix = Matrix()
    private val brushPathBuilder = BrushPathBuilder()
    private val scratchDestRect = RectF()
    private val scratchSrcRect = Rect()
    private val scratchDrawRect = RectF()

    private var scratchPixels: IntArray = IntArray(0)
    private var scratchTemp: IntArray = IntArray(0)

    fun applyCensorToRegion(
        canvas: Canvas,
        sourceBitmap: Bitmap,
        normBox: NormalizedRect,
        config: CensorConfig,
        canvasWidth: Float,
        canvasHeight: Float,
        context: Context? = null,
        brushMask: RegionBrushMask? = null
    ) {
        val bmpW = sourceBitmap.width.toFloat()
        val bmpH = sourceBitmap.height.toFloat()
        val rawBounds = CensorGeometry.BoundsF(
            left = normBox.left * canvasWidth,
            top = normBox.top * canvasHeight,
            right = normBox.right * canvasWidth,
            bottom = normBox.bottom * canvasHeight
        )
        if (rawBounds.width <= 1f || rawBounds.height <= 1f) return

        val rotationDeg = normBox.rotationDegrees
        val isRotated = abs(rotationDeg) >= 0.05f
        val cx = rawBounds.centerX
        val cy = rawBounds.centerY

        val sampleBounds = CensorGeometry.worldAabbForRotatedRect(
            rect = rawBounds,
            rotationDeg = rotationDeg,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
        if (sampleBounds.width <= 1f || sampleBounds.height <= 1f) return

        val leftPx = ((sampleBounds.left / canvasWidth) * bmpW).roundToInt().coerceIn(0, sourceBitmap.width - 1)
        val topPx = ((sampleBounds.top / canvasHeight) * bmpH).roundToInt().coerceIn(0, sourceBitmap.height - 1)
        val rightPx = ((sampleBounds.right / canvasWidth) * bmpW).roundToInt().coerceIn(leftPx + 1, sourceBitmap.width)
        val bottomPx = ((sampleBounds.bottom / canvasHeight) * bmpH).roundToInt().coerceIn(topPx + 1, sourceBitmap.height)

        val boxW = rightPx - leftPx
        val boxH = bottomPx - topPx
        if (boxW <= 2 || boxH <= 2) return

        scratchDestRect.set(sampleBounds.left, sampleBounds.top, sampleBounds.right, sampleBounds.bottom)
        val saveCount = canvas.save()
        canvas.clipRect(0f, 0f, canvasWidth, canvasHeight)

        val shouldClip = config.censorType != CensorType.EMOJI && config.censorType != CensorType.CUSTOM_PNG
        if (shouldClip) {
            val builtBrushClip = if (brushMask != null) {
                brushPathBuilder.buildClosedMaskPath(
                    mask = brushMask,
                    left = rawBounds.left,
                    top = rawBounds.top,
                    right = rawBounds.right,
                    bottom = rawBounds.bottom,
                    rotationDegrees = rotationDeg,
                    outFillPath = clipPath
                )
            } else {
                false
            }
            if (!builtBrushClip) {
                val maskRect = scratchDrawRect.apply {
                    set(rawBounds.left, rawBounds.top, rawBounds.right, rawBounds.bottom)
                }
                clipPath.reset()
                val cornerRadius = max(4f, min(rawBounds.width, rawBounds.height) * 0.06f)
                when (config.maskShape) {
                    MaskShape.ELLIPSE -> clipPath.addOval(maskRect, Path.Direction.CW)
                    MaskShape.RECTANGLE -> clipPath.addRoundRect(maskRect, cornerRadius, cornerRadius, Path.Direction.CW)
                }
                if (isRotated) {
                    rotMatrix.setRotate(rotationDeg, cx, cy)
                    clipPath.transform(rotMatrix)
                }
            }
            canvas.clipPath(clipPath)
        }

        when (config.censorType) {
            CensorType.SOLID_COLOR -> {
                fillPaint.color = config.solidColorArgb
                canvas.drawRect(scratchDestRect, fillPaint)
            }

            CensorType.MOSAIC -> drawMosaicRegion(
                canvas = canvas,
                sourceBitmap = sourceBitmap,
                leftPx = leftPx,
                topPx = topPx,
                rightPx = rightPx,
                bottomPx = bottomPx,
                destRectF = scratchDestRect,
                mosaicSize = config.mosaicSize.coerceIn(4, 96)
            )

            CensorType.BLUR -> drawBlurredRegion(
                canvas = canvas,
                sourceBitmap = sourceBitmap,
                leftPx = leftPx,
                topPx = topPx,
                boxW = boxW,
                boxH = boxH,
                destRectF = scratchDestRect,
                blurStrength = config.blurStrength.coerceIn(4f, 64f)
            )

            CensorType.EMOJI -> {
                if (isRotated) canvas.rotate(rotationDeg, cx, cy)
                if (!config.customImageUri.isNullOrBlank()) {
                    drawCustomImageCensor(canvas, rawBounds, config.customImageUri, context)
                } else {
                    drawEmojiCensor(canvas, rawBounds, config.emojiChar)
                }
            }

            CensorType.CUSTOM_PNG -> {
                if (isRotated) canvas.rotate(rotationDeg, cx, cy)
                drawCustomImageCensor(canvas, rawBounds, config.customImageUri, context)
            }
        }

        canvas.restoreToCount(saveCount)
    }

    private fun drawEmojiCensor(
        canvas: Canvas,
        bounds: CensorGeometry.BoundsF,
        emojiChar: String
    ) {
        val emoji = emojiChar.ifBlank { "😷" }
        emojiPaint.textSize = max(bounds.width, bounds.height) * 1.05f
        val fontMetrics = emojiPaint.fontMetrics
        val textY = bounds.centerY - (fontMetrics.descent + fontMetrics.ascent) * 0.5f
        canvas.drawText(emoji, bounds.centerX, textY, emojiPaint)
    }

    private fun drawCustomImageCensor(
        canvas: Canvas,
        bounds: CensorGeometry.BoundsF,
        uriOrKey: String?,
        context: Context?
    ) {
        val key = uriOrKey?.takeIf { it.isNotBlank() }
        val targetW = bounds.width.roundToInt().coerceAtLeast(32)
        val targetH = bounds.height.roundToInt().coerceAtLeast(32)
        val bitmap = when {
            key == null -> null
            stickerProvider != null -> stickerProvider.getBitmap(key, targetW, targetH)
            context != null -> CustomCensorBitmapCache.getBitmap(context, key, targetW, targetH)
            else -> null
        }

        if (bitmap != null && !bitmap.isRecycled) {
            val drawBounds = CensorGeometry.computeStickerDestBounds(
                box = bounds,
                bitmapWidth = bitmap.width.toFloat(),
                bitmapHeight = bitmap.height.toFloat(),
                isBuiltInKey = BuiltInStickerCatalog.isBuiltIn(key)
            )
            scratchSrcRect.set(0, 0, bitmap.width, bitmap.height)
            scratchDrawRect.set(drawBounds.left, drawBounds.top, drawBounds.right, drawBounds.bottom)
            canvas.drawBitmap(bitmap, scratchSrcRect, scratchDrawRect, bitmapPaint)
        } else {
            scratchDrawRect.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
            canvas.drawRoundRect(scratchDrawRect, 12f, 12f, placeholderPaint)
            placeholderTextPaint.textSize = (bounds.height * 0.22f).coerceIn(12f, 32f)
            val fm = placeholderTextPaint.fontMetrics
            val textY = bounds.centerY - (fm.descent + fm.ascent) * 0.5f
            canvas.drawText("IMAGE", bounds.centerX, textY, placeholderTextPaint)
        }
    }

    private fun drawMosaicRegion(
        canvas: Canvas,
        sourceBitmap: Bitmap,
        leftPx: Int,
        topPx: Int,
        rightPx: Int,
        bottomPx: Int,
        destRectF: RectF,
        mosaicSize: Int
    ) {
        val roiW = rightPx - leftPx
        val roiH = bottomPx - topPx
        val totalPixels = roiW * roiH
        if (scratchPixels.size < totalPixels) {
            scratchPixels = IntArray(totalPixels)
        }
        // Bulk read the ROI once instead of invoking Bitmap.getPixel per mosaic tile
        sourceBitmap.getPixels(scratchPixels, 0, roiW, leftPx, topPx, roiW, roiH)

        val scaleFactor = max(sourceBitmap.width, sourceBitmap.height) / BASELINE_PREVIEW_PX
        val step = max(3, (mosaicSize * 0.6f * scaleFactor).roundToInt())

        val scaleX = destRectF.width() / roiW.toFloat()
        val scaleY = destRectF.height() / roiH.toFloat()

        var y = 0
        while (y < roiH) {
            val nextY = min(roiH, y + step)
            val sampleY = min(roiH - 1, (y + nextY) / 2)
            val rowOffset = sampleY * roiW
            var x = 0
            while (x < roiW) {
                val nextX = min(roiW, x + step)
                val sampleX = min(roiW - 1, (x + nextX) / 2)
                fillPaint.color = scratchPixels[rowOffset + sampleX]

                canvas.drawRect(
                    destRectF.left + x * scaleX,
                    destRectF.top + y * scaleY,
                    destRectF.left + nextX * scaleX,
                    destRectF.top + nextY * scaleY,
                    fillPaint
                )
                x += step
            }
            y += step
        }
    }

    private fun drawBlurredRegion(
        canvas: Canvas,
        sourceBitmap: Bitmap,
        leftPx: Int,
        topPx: Int,
        boxW: Int,
        boxH: Int,
        destRectF: RectF,
        blurStrength: Float
    ) {
        val resScale = (max(sourceBitmap.width, sourceBitmap.height) / BASELINE_PREVIEW_PX).coerceAtLeast(0.5f)
        val downscaleDivisor = ((blurStrength / 8f).coerceIn(1.5f, 8f) * resScale).coerceAtLeast(1.25f)
        val smallW = max(6, (boxW / downscaleDivisor).roundToInt())
        val smallH = max(6, (boxH / downscaleDivisor).roundToInt())

        val roiBitmap = Bitmap.createBitmap(sourceBitmap, leftPx, topPx, boxW, boxH)
        val smallBitmap = roiBitmap.scale(smallW, smallH, true)
        if (smallBitmap !== roiBitmap && roiBitmap !== sourceBitmap) {
            roiBitmap.recycle()
        }

        val radius = max(2, (blurStrength / 6f).roundToInt())
        val blurredSmall = boxBlurSeparable(smallBitmap, radius = radius)
        if (blurredSmall !== smallBitmap && smallBitmap !== sourceBitmap) {
            smallBitmap.recycle()
        }

        try {
            scratchSrcRect.set(0, 0, blurredSmall.width, blurredSmall.height)
            canvas.drawBitmap(blurredSmall, scratchSrcRect, destRectF, bitmapPaint)
        } finally {
            if (blurredSmall !== sourceBitmap && !blurredSmall.isRecycled) {
                blurredSmall.recycle()
            }
        }
    }

    /**
     * O(W * H * iterations) sliding-window separable box blur (replaces nested inner radius loops).
     */
    private fun boxBlurSeparable(bitmap: Bitmap, radius: Int, iterations: Int = 3): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 2 || h <= 2 || radius <= 0) return bitmap

        val countPixels = w * h
        if (scratchPixels.size < countPixels) scratchPixels = IntArray(countPixels)
        if (scratchTemp.size < countPixels) scratchTemp = IntArray(countPixels)
        val pixels = scratchPixels
        val temp = scratchTemp

        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        repeat(iterations) {
            // Horizontal sliding window
            for (y in 0 until h) {
                val rowOffset = y * w
                var rSum = 0
                var gSum = 0
                var bSum = 0
                val initialEnd = min(w - 1, radius)
                for (ix in 0..initialEnd) {
                    val c = pixels[rowOffset + ix]
                    rSum += (c shr 16) and 0xFF
                    gSum += (c shr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (x in 0 until w) {
                    val leftBound = max(0, x - radius)
                    val rightBound = min(w - 1, x + radius)
                    val count = rightBound - leftBound + 1
                    temp[rowOffset + x] = (0xFF shl 24) or
                        ((rSum / count) shl 16) or
                        ((gSum / count) shl 8) or
                        (bSum / count)

                    val removeX = x - radius
                    if (removeX >= 0) {
                        val c = pixels[rowOffset + removeX]
                        rSum -= (c shr 16) and 0xFF
                        gSum -= (c shr 8) and 0xFF
                        bSum -= c and 0xFF
                    }
                    val addX = x + radius + 1
                    if (addX < w) {
                        val c = pixels[rowOffset + addX]
                        rSum += (c shr 16) and 0xFF
                        gSum += (c shr 8) and 0xFF
                        bSum += c and 0xFF
                    }
                }
            }

            // Vertical sliding window
            for (x in 0 until w) {
                var rSum = 0
                var gSum = 0
                var bSum = 0
                val initialEnd = min(h - 1, radius)
                for (iy in 0..initialEnd) {
                    val c = temp[iy * w + x]
                    rSum += (c shr 16) and 0xFF
                    gSum += (c shr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (y in 0 until h) {
                    val topBound = max(0, y - radius)
                    val bottomBound = min(h - 1, y + radius)
                    val count = bottomBound - topBound + 1
                    pixels[y * w + x] = (0xFF shl 24) or
                        ((rSum / count) shl 16) or
                        ((gSum / count) shl 8) or
                        (bSum / count)

                    val removeY = y - radius
                    if (removeY >= 0) {
                        val c = temp[removeY * w + x]
                        rSum -= (c shr 16) and 0xFF
                        gSum -= (c shr 8) and 0xFF
                        bSum -= c and 0xFF
                    }
                    val addY = y + radius + 1
                    if (addY < h) {
                        val c = temp[addY * w + x]
                        rSum += (c shr 16) and 0xFF
                        gSum += (c shr 8) and 0xFF
                        bSum += c and 0xFF
                    }
                }
            }
        }

        val out = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private companion object {
        const val BASELINE_PREVIEW_PX = 640f
    }
}
