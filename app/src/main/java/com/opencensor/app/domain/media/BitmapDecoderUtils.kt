package com.opencensor.app.domain.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.opencensor.app.core.cancellableRunCatching
import kotlin.math.max

/**
 * Shared bitmap decoding, power-of-two subsampling, and EXIF upright rotation utilities.
 * Dimension alignment math delegates to pure-Kotlin [DimensionAligner].
 */
internal object BitmapDecoderUtils {

    fun alignDimensions32(
        width: Int,
        height: Int,
        maxDimension: Int = 640
    ): Pair<Int, Int> = DimensionAligner.alignDimensions32(width, height, maxDimension)

    /**
     * Decodes a bitmap from [uri] with power-of-two subsampling capped by [maxDimension] and
     * optional EXIF orientation correction. Returns `null` if decoding fails.
     */
    fun decodeSampledBitmapFromUri(
        context: Context,
        uri: Uri,
        maxDimension: Int,
        preferHalfStepMinimum: Boolean = false,
        applyExifOrientation: Boolean = false
    ): Bitmap? {
        val resolver = context.contentResolver
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        val origW = boundsOpts.outWidth
        val origH = boundsOpts.outHeight
        if (origW <= 0 || origH <= 0) return null

        var sampleSize = 1
        if (preferHalfStepMinimum) {
            while ((origW / (sampleSize * 2)) >= maxDimension || (origH / (sampleSize * 2)) >= maxDimension) {
                sampleSize *= 2
            }
        } else {
            while (max(origW / sampleSize, origH / sampleSize) > maxDimension) {
                sampleSize *= 2
            }
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        if (!applyExifOrientation) return decoded

        val exifOrientation = cancellableRunCatching {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val matrix = Matrix()
        when (exifOrientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
        }

        if (matrix.isIdentity) return decoded

        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) {
            decoded.recycle()
        }
        return rotated
    }
}
