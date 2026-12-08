package com.opencensor.app.domain.detector

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.core.graphics.scale
import com.opencensor.app.data.model.NormalizedRect
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Low-resolution circular avatar crop for a detected or manual [com.opencensor.app.data.model.PersonTrack],
 * paired with the video [timestampMs] where the snapshot was taken.
 */
@Immutable
data class FaceThumbnail(
    val bitmap: Bitmap,
    val timestampMs: Long,
    val cropBox: NormalizedRect? = null
)

/**
 * Pure Kotlin pixel bounds for extracting a square face avatar from a video frame.
 */
internal data class SquareCropRect(
    val left: Int,
    val top: Int,
    val size: Int
)

/**
 * Computes pixel crop bounds `(left, top, size)` for a square face/area thumbnail centered on [bounds].
 */
internal fun computeSquareFaceCropRectPx(
    frameWidth: Int,
    frameHeight: Int,
    bounds: NormalizedRect,
    marginMultiplier: Float = 1.35f
): SquareCropRect {
    val safeW = frameWidth.coerceAtLeast(1)
    val safeH = frameHeight.coerceAtLeast(1)
    val boxW = (bounds.width * safeW).coerceAtLeast(1f)
    val boxH = (bounds.height * safeH).coerceAtLeast(1f)
    val rawSide = max(boxW, boxH) * marginMultiplier
    val side = rawSide.roundToInt().coerceIn(1, minOf(safeW, safeH))

    val centerX = (bounds.centerX * safeW).roundToInt()
    val centerY = (bounds.centerY * safeH).roundToInt()
    val left = (centerX - side / 2).coerceIn(0, (safeW - side).coerceAtLeast(0))
    val top = (centerY - side / 2).coerceIn(0, (safeH - side).coerceAtLeast(0))
    return SquareCropRect(left = left, top = top, size = side)
}

/**
 * Extracts a compact owned `sizePx x sizePx` square bitmap centered on [bounds] from [frameBitmap].
 */
internal fun cropSquareFaceThumbnail(
    frameBitmap: Bitmap,
    bounds: NormalizedRect,
    sizePx: Int = 96
): Bitmap {
    require(!frameBitmap.isRecycled && frameBitmap.width > 0 && frameBitmap.height > 0) {
        "Cannot crop face thumbnail from invalid or recycled frameBitmap"
    }
    val cropRect = computeSquareFaceCropRectPx(
        frameWidth = frameBitmap.width,
        frameHeight = frameBitmap.height,
        bounds = bounds
    )
    val cropped = Bitmap.createBitmap(
        frameBitmap,
        cropRect.left,
        cropRect.top,
        cropRect.size,
        cropRect.size
    )
    val scaled = if (cropped.width == sizePx && cropped.height == sizePx) {
        // Ensure we never share the caller's source Bitmap instance if full frame matched sizePx
        if (cropped === frameBitmap) cropped.copy(cropped.config ?: Bitmap.Config.ARGB_8888, false)
        else cropped
    } else {
        cropped.scale(sizePx, sizePx, true).also {
            if (it !== cropped && cropped !== frameBitmap) {
                cropped.recycle()
            }
        }
    }
    return scaled
}
