package com.opencensor.app.ui.components.viewport

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import kotlin.math.min
import kotlin.math.roundToInt

private val lensBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG)

internal fun sampleBitmapColor(bitmap: Bitmap, normX: Float, normY: Float): Int? {
    if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
    return runCatching {
        val cx = (normX * (bitmap.width - 1)).roundToInt().coerceIn(0, bitmap.width - 1)
        val cy = (normY * (bitmap.height - 1)).roundToInt().coerceIn(0, bitmap.height - 1)
        var rSum = 0
        var gSum = 0
        var bSum = 0
        var count = 0
        for (dy in -1..1) {
            val y = (cy + dy).coerceIn(0, bitmap.height - 1)
            for (dx in -1..1) {
                val x = (cx + dx).coerceIn(0, bitmap.width - 1)
                val pixel = bitmap.getPixel(x, y)
                rSum += android.graphics.Color.red(pixel)
                gSum += android.graphics.Color.green(pixel)
                bSum += android.graphics.Color.blue(pixel)
                count++
            }
        }
        android.graphics.Color.rgb(rSum / count, gSum / count, bSum / count)
    }.getOrNull()
}

@Composable
internal fun PipetteMagnifierLens(
    touchPos: Offset,
    normPos: Offset,
    previewColor: Int,
    sourceBitmap: Bitmap?,
    modifier: Modifier = Modifier
) {
    Spacer(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val radiusPx = 38.dp.toPx()
                val ringStrokePx = 9.dp.toPx()
                val edgeMarginPx = 8.dp.toPx()
                val verticalOffsetPx = 68.dp.toPx()
                val crossRadius = 4.dp.toPx()
                val innerRadius = (radiusPx - ringStrokePx).coerceAtLeast(8f)

                val targetOuterStroke = Stroke(width = 3.dp.toPx())
                val targetInnerStroke = Stroke(width = 1.5.dp.toPx())
                val crossOuterStroke = Stroke(width = 2.dp.toPx())
                val crossInnerStroke = Stroke(width = 1.dp.toPx())
                val ringSwatchStroke = Stroke(width = ringStrokePx)
                val hairlineStroke = Stroke(width = 1.5.dp.toPx())

                val ovalPath = Path()
                val srcRect = Rect()
                val dstRect = RectF()

                onDrawBehind {
                    val minCenterX = (radiusPx + edgeMarginPx).coerceAtMost(size.width * 0.5f)
                    val maxCenterX = (size.width - radiusPx - edgeMarginPx).coerceAtLeast(minCenterX)
                    val lensCenterX = touchPos.x.coerceIn(minCenterX, maxCenterX)

                    val aboveY = touchPos.y - verticalOffsetPx
                    val belowY = touchPos.y + verticalOffsetPx
                    val lensCenterY = if (aboveY - radiusPx - edgeMarginPx >= 0f) {
                        aboveY
                    } else {
                        belowY.coerceAtMost((size.height - radiusPx - edgeMarginPx).coerceAtLeast(radiusPx))
                    }
                    val lensCenter = Offset(lensCenterX, lensCenterY)

                    drawCircle(
                        color = Color.Black.copy(alpha = 0.65f),
                        radius = 7.dp.toPx(),
                        center = touchPos,
                        style = targetOuterStroke
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 7.dp.toPx(),
                        center = touchPos,
                        style = targetInnerStroke
                    )

                    drawCircle(
                        color = Color.Black.copy(alpha = 0.35f),
                        radius = radiusPx + 2.dp.toPx(),
                        center = lensCenter
                    )

                    if (sourceBitmap != null && !sourceBitmap.isRecycled &&
                        sourceBitmap.width > 0 && sourceBitmap.height > 0
                    ) {
                        ovalPath.reset()
                        ovalPath.addOval(
                            androidx.compose.ui.geometry.Rect(
                                left = lensCenter.x - innerRadius,
                                top = lensCenter.y - innerRadius,
                                right = lensCenter.x + innerRadius,
                                bottom = lensCenter.y + innerRadius
                            )
                        )
                        clipPath(ovalPath) {
                            val patchHalfPx = (min(sourceBitmap.width, sourceBitmap.height) * 0.045f).coerceIn(8f, 36f)
                            val sampleX = (normPos.x * sourceBitmap.width).coerceIn(0f, sourceBitmap.width.toFloat())
                            val sampleY = (normPos.y * sourceBitmap.height).coerceIn(0f, sourceBitmap.height.toFloat())
                            val srcLeft = (sampleX - patchHalfPx).roundToInt()
                                .coerceIn(0, (sourceBitmap.width - 1).coerceAtLeast(0))
                            val srcTop = (sampleY - patchHalfPx).roundToInt()
                                .coerceIn(0, (sourceBitmap.height - 1).coerceAtLeast(0))
                            val srcRight = (sampleX + patchHalfPx).roundToInt()
                                .coerceIn((srcLeft + 1).coerceAtMost(sourceBitmap.width), sourceBitmap.width)
                            val srcBottom = (sampleY + patchHalfPx).roundToInt()
                                .coerceIn((srcTop + 1).coerceAtMost(sourceBitmap.height), sourceBitmap.height)

                            srcRect.set(srcLeft, srcTop, srcRight, srcBottom)
                            dstRect.set(
                                lensCenter.x - innerRadius,
                                lensCenter.y - innerRadius,
                                lensCenter.x + innerRadius,
                                lensCenter.y + innerRadius
                            )
                            drawContext.canvas.nativeCanvas.drawBitmap(sourceBitmap, srcRect, dstRect, lensBitmapPaint)
                        }

                        drawRect(
                            color = Color.Black.copy(alpha = 0.7f),
                            topLeft = Offset(lensCenter.x - crossRadius, lensCenter.y - crossRadius),
                            size = Size(crossRadius * 2f, crossRadius * 2f),
                            style = crossOuterStroke
                        )
                        drawRect(
                            color = Color.White,
                            topLeft = Offset(lensCenter.x - crossRadius, lensCenter.y - crossRadius),
                            size = Size(crossRadius * 2f, crossRadius * 2f),
                            style = crossInnerStroke
                        )
                    } else {
                        drawCircle(
                            color = Color(previewColor),
                            radius = innerRadius,
                            center = lensCenter
                        )
                    }

                    drawCircle(
                        color = Color(previewColor),
                        radius = radiusPx - ringStrokePx * 0.5f,
                        center = lensCenter,
                        style = ringSwatchStroke
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.9f),
                        radius = innerRadius,
                        center = lensCenter,
                        style = hairlineStroke
                    )
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.6f),
                        radius = radiusPx,
                        center = lensCenter,
                        style = hairlineStroke
                    )
                }
            }
    )
}

@Composable
internal fun PipetteActiveHintPill(
    onCancelPipette: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.95f),
        shape = CircleShape,
        shadowElevation = 4.dp,
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Colorize,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = stringResource(R.string.pipette_active_hint),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.cancel),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onCancelPipette)
            )
        }
    }
}
