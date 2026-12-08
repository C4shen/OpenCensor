package com.opencensor.app.domain.render

import androidx.compose.runtime.Immutable
import androidx.media3.common.MimeTypes
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Simple 3-tier export quality presets surfaced by default before expanding Advanced Options.
 */
enum class ExportQualityPreset {
    COMPACT,
    BALANCED,
    HIGH
}

enum class ExportVideoCodec(val mimeType: String) {
    H264(MimeTypes.VIDEO_H264),
    H265(MimeTypes.VIDEO_H265)
}

enum class ExportVideoResolutionCap(val shortSidePx: Int?) {
    ORIGINAL(null),
    P2160(2160),
    P1440(1440),
    P1080(1080),
    P720(720)
}

enum class ExportImageFormat(val mimeType: String, val extension: String) {
    JPEG("image/jpeg", "jpg"),
    PNG("image/png", "png")
}

enum class ExportImageResolutionCap(val maxDimensionPx: Int?) {
    ORIGINAL(null),
    P2048(2048),
    P1080(1080)
}

/**
 * Configures video & image export encoding, resolution, and compression parameters.
 */
@Immutable
data class ExportOptions(
    val videoBitrateBps: Int = HIGH_VIDEO_BITRATE_BPS,
    val videoMimeType: String = MimeTypes.VIDEO_H264,
    val imageJpegQuality: Int = HIGH_IMAGE_QUALITY,
    val videoResolutionCap: ExportVideoResolutionCap = ExportVideoResolutionCap.ORIGINAL,
    val imageFormat: ExportImageFormat = ExportImageFormat.JPEG,
    val imageResolutionCap: ExportImageResolutionCap = ExportImageResolutionCap.ORIGINAL
) {
    val videoBitrateMbps: Int
        get() = (videoBitrateBps / 1_000_000).coerceIn(MIN_VIDEO_BITRATE_MBPS, MAX_VIDEO_BITRATE_MBPS)

    val videoCodec: ExportVideoCodec
        get() = if (videoMimeType == MimeTypes.VIDEO_H265) ExportVideoCodec.H265 else ExportVideoCodec.H264

    fun matchedPreset(isImage: Boolean): ExportQualityPreset? = if (isImage) {
        when {
            imageFormat == ExportImageFormat.JPEG &&
                imageJpegQuality == COMPACT_IMAGE_QUALITY &&
                imageResolutionCap == ExportImageResolutionCap.P1080 -> ExportQualityPreset.COMPACT

            imageFormat == ExportImageFormat.JPEG &&
                imageJpegQuality == BALANCED_IMAGE_QUALITY &&
                imageResolutionCap == ExportImageResolutionCap.P2048 -> ExportQualityPreset.BALANCED

            imageFormat == ExportImageFormat.JPEG &&
                imageJpegQuality == HIGH_IMAGE_QUALITY &&
                imageResolutionCap == ExportImageResolutionCap.ORIGINAL -> ExportQualityPreset.HIGH

            else -> null
        }
    } else {
        when {
            videoMimeType == MimeTypes.VIDEO_H264 &&
                videoBitrateBps == COMPACT_VIDEO_BITRATE_BPS &&
                videoResolutionCap == ExportVideoResolutionCap.P720 -> ExportQualityPreset.COMPACT

            videoMimeType == MimeTypes.VIDEO_H264 &&
                videoBitrateBps == BALANCED_VIDEO_BITRATE_BPS &&
                videoResolutionCap == ExportVideoResolutionCap.P1080 -> ExportQualityPreset.BALANCED

            videoMimeType == MimeTypes.VIDEO_H264 &&
                videoBitrateBps == HIGH_VIDEO_BITRATE_BPS &&
                videoResolutionCap == ExportVideoResolutionCap.ORIGINAL -> ExportQualityPreset.HIGH

            else -> null
        }
    }

    fun applyPreset(preset: ExportQualityPreset, isImage: Boolean): ExportOptions = if (isImage) {
        when (preset) {
            ExportQualityPreset.COMPACT -> copy(
                imageFormat = ExportImageFormat.JPEG,
                imageJpegQuality = COMPACT_IMAGE_QUALITY,
                imageResolutionCap = ExportImageResolutionCap.P1080
            )
            ExportQualityPreset.BALANCED -> copy(
                imageFormat = ExportImageFormat.JPEG,
                imageJpegQuality = BALANCED_IMAGE_QUALITY,
                imageResolutionCap = ExportImageResolutionCap.P2048
            )
            ExportQualityPreset.HIGH -> copy(
                imageFormat = ExportImageFormat.JPEG,
                imageJpegQuality = HIGH_IMAGE_QUALITY,
                imageResolutionCap = ExportImageResolutionCap.ORIGINAL
            )
        }
    } else {
        when (preset) {
            ExportQualityPreset.COMPACT -> copy(
                videoMimeType = MimeTypes.VIDEO_H264,
                videoBitrateBps = COMPACT_VIDEO_BITRATE_BPS,
                videoResolutionCap = ExportVideoResolutionCap.P720
            )
            ExportQualityPreset.BALANCED -> copy(
                videoMimeType = MimeTypes.VIDEO_H264,
                videoBitrateBps = BALANCED_VIDEO_BITRATE_BPS,
                videoResolutionCap = ExportVideoResolutionCap.P1080
            )
            ExportQualityPreset.HIGH -> copy(
                videoMimeType = MimeTypes.VIDEO_H264,
                videoBitrateBps = HIGH_VIDEO_BITRATE_BPS,
                videoResolutionCap = ExportVideoResolutionCap.ORIGINAL
            )
        }
    }

    /**
     * Updates [videoResolutionCap] and scales [videoBitrateBps] proportionally when the effective
     * output short-side pixel count changes (for example, 1080p -> 720p).
     */
    fun withVideoResolutionCap(
        newCap: ExportVideoResolutionCap,
        sourceWidth: Int,
        sourceHeight: Int
    ): ExportOptions {
        if (newCap == videoResolutionCap) return this
        val oldShortSide = effectiveVideoShortSidePx(videoResolutionCap, sourceWidth, sourceHeight)
        val newShortSide = effectiveVideoShortSidePx(newCap, sourceWidth, sourceHeight)
        if (oldShortSide == newShortSide) {
            return copy(videoResolutionCap = newCap)
        }
        val oldFactor = resolutionBitrateFactor(oldShortSide)
        val newFactor = resolutionBitrateFactor(newShortSide)
        val scaledMbps = (videoBitrateMbps * (newFactor / oldFactor))
            .roundToInt()
            .coerceIn(MIN_VIDEO_BITRATE_MBPS, MAX_VIDEO_BITRATE_MBPS)
        return copy(
            videoResolutionCap = newCap,
            videoBitrateBps = scaledMbps * 1_000_000
        )
    }

    /**
     * Resets [videoResolutionCap] to [ExportVideoResolutionCap.ORIGINAL] when the newly loaded
     * video is smaller than the currently selected cap.
     */
    fun coerceForSourceVideo(sourceWidth: Int, sourceHeight: Int): ExportOptions {
        val allowed = availableVideoResolutionCaps(sourceWidth, sourceHeight)
        return if (videoResolutionCap in allowed) this else copy(videoResolutionCap = ExportVideoResolutionCap.ORIGINAL)
    }

    companion object {
        const val MIN_VIDEO_BITRATE_MBPS = 2
        const val MAX_VIDEO_BITRATE_MBPS = 25
        const val MIN_IMAGE_QUALITY = 50
        const val MAX_IMAGE_QUALITY = 100

        const val COMPACT_VIDEO_BITRATE_BPS = 4_000_000
        const val BALANCED_VIDEO_BITRATE_BPS = 10_000_000
        const val HIGH_VIDEO_BITRATE_BPS = 18_000_000

        const val COMPACT_IMAGE_QUALITY = 70
        const val BALANCED_IMAGE_QUALITY = 85
        const val HIGH_IMAGE_QUALITY = 95

        // Hardware MediaCodec VBR encoders typically average ~48% of the configured target ceiling
        // on real-world clips (especially with censored regions), and HEVC saves ~28% over AVC.
        internal const val H264_VBR_EFFICIENCY_FACTOR = 0.48f
        internal const val H265_RELATIVE_CODEC_FACTOR = 0.72f
    }
}

/**
 * Returns the export resolution caps that do not exceed the source video's native short-side
 * resolution (`ORIGINAL` is always included). When source dimensions are unknown (`<= 0`), falls
 * back to `ORIGINAL`, `1080p`, and `720p`.
 */
internal fun availableVideoResolutionCaps(
    sourceWidth: Int,
    sourceHeight: Int
): List<ExportVideoResolutionCap> {
    if (sourceWidth <= 0 || sourceHeight <= 0) {
        return listOf(
            ExportVideoResolutionCap.ORIGINAL,
            ExportVideoResolutionCap.P1080,
            ExportVideoResolutionCap.P720
        )
    }
    val sourceShort = minOf(sourceWidth, sourceHeight)
    return ExportVideoResolutionCap.entries.filter { cap ->
        cap.shortSidePx == null || sourceShort >= cap.shortSidePx
    }
}

private fun effectiveVideoShortSidePx(
    cap: ExportVideoResolutionCap,
    sourceWidth: Int,
    sourceHeight: Int
): Int {
    val capPx = cap.shortSidePx
    if (sourceWidth > 0 && sourceHeight > 0) {
        val sourceShort = minOf(sourceWidth, sourceHeight)
        return if (capPx != null) minOf(sourceShort, capPx) else sourceShort
    }
    return capPx ?: 1080
}

private fun resolutionBitrateFactor(shortSidePx: Int): Float {
    val clamped = shortSidePx.toFloat().coerceIn(480f, 2160f)
    return when {
        clamped <= 720f -> {
            // 480p -> 0.30, 720p -> 0.45
            val t = (clamped - 480f) / (720f - 480f)
            0.30f + t * (0.45f - 0.30f)
        }
        clamped <= 1080f -> {
            // 720p -> 0.45, 1080p -> 1.00
            val t = (clamped - 720f) / (1080f - 720f)
            0.45f + t * (1.00f - 0.45f)
        }
        else -> {
            // 1080p -> 1.00, 2160p -> 1.60
            val t = (clamped - 1080f) / (2160f - 1080f)
            1.00f + t * (1.60f - 1.00f)
        }
    }
}

/**
 * Computes approximate output size in megabytes from clip duration, target video bitrate, codec,
 * and audio inclusion using realistic VBR hardware-encoder efficiency.
 */
internal fun estimateExportVideoSizeMb(
    durationMs: Long,
    videoBitrateBps: Int,
    includeAudio: Boolean,
    videoMimeType: String = MimeTypes.VIDEO_H264
): Float {
    val safeDurationSec = (durationMs.coerceAtLeast(0L) / 1000f)
    val codecFactor = if (videoMimeType == MimeTypes.VIDEO_H265) {
        ExportOptions.H265_RELATIVE_CODEC_FACTOR
    } else {
        1.0f
    }
    val effectiveVideoBps = videoBitrateBps.coerceAtLeast(1).toFloat() *
        ExportOptions.H264_VBR_EFFICIENCY_FACTOR *
        codecFactor
    val audioBps = if (includeAudio) 128_000f else 0f
    val totalBits = safeDurationSec * (effectiveVideoBps + audioBps)
    return totalBits / (8f * 1024f * 1024f)
}

/**
 * Downscales `(width, height)` proportionally when its longest side exceeds [maxDimensionPx].
 */
internal fun computeScaledImageDimensions(
    width: Int,
    height: Int,
    maxDimensionPx: Int?
): Pair<Int, Int> {
    val safeW = width.coerceAtLeast(1)
    val safeH = height.coerceAtLeast(1)
    val cap = maxDimensionPx ?: return safeW to safeH
    val longest = max(safeW, safeH)
    if (longest <= cap) return safeW to safeH
    val scale = cap.toFloat() / longest.toFloat()
    val scaledW = (safeW * scale).roundToInt().coerceAtLeast(1)
    val scaledH = (safeH * scale).roundToInt().coerceAtLeast(1)
    return scaledW to scaledH
}

/**
 * Computes even-aligned `(width, height)` when scaling a video so its short side does not exceed
 * [maxShortSidePx], or returns null when no downscaling is needed.
 */
internal fun computeExportVideoTargetSize(
    width: Int,
    height: Int,
    maxShortSidePx: Int?
): Pair<Int, Int>? {
    val cap = maxShortSidePx ?: return null
    if (width <= 0 || height <= 0 || cap <= 0) return null
    val shortSide = minOf(width, height)
    if (shortSide <= cap) return null
    val scale = cap.toFloat() / shortSide.toFloat()
    val evenW = (((width * scale).roundToInt().coerceAtLeast(2)) / 2) * 2
    val evenH = (((height * scale).roundToInt().coerceAtLeast(2)) / 2) * 2
    return evenW to evenH
}

/**
 * Computes an even target frame height when scaling a video so its short side does not exceed
 * [maxShortSidePx], or returns null when no downscaling is needed.
 */
internal fun computeExportVideoTargetHeight(
    width: Int,
    height: Int,
    maxShortSidePx: Int?
): Int? = computeExportVideoTargetSize(width, height, maxShortSidePx)?.second
