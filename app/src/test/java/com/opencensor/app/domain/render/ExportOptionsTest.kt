package com.opencensor.app.domain.render

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportOptionsTest {

    @Test
    fun applyPreset_video_updatesBitrateResolutionAndMatchesPreset() {
        val compact = ExportOptions().applyPreset(ExportQualityPreset.COMPACT, isImage = false)
        assertEquals(ExportQualityPreset.COMPACT, compact.matchedPreset(isImage = false))
        assertEquals(ExportOptions.COMPACT_VIDEO_BITRATE_BPS, compact.videoBitrateBps)
        assertEquals(ExportVideoResolutionCap.P720, compact.videoResolutionCap)
        assertEquals(MimeTypes.VIDEO_H264, compact.videoMimeType)

        val balanced = compact.applyPreset(ExportQualityPreset.BALANCED, isImage = false)
        assertEquals(ExportQualityPreset.BALANCED, balanced.matchedPreset(isImage = false))
        assertEquals(ExportOptions.BALANCED_VIDEO_BITRATE_BPS, balanced.videoBitrateBps)
        assertEquals(ExportVideoResolutionCap.P1080, balanced.videoResolutionCap)

        // Switching to H.265 customizes beyond canonical presets -> matchedPreset becomes null
        val customCodec = balanced.copy(videoMimeType = MimeTypes.VIDEO_H265)
        assertNull(customCodec.matchedPreset(isImage = false))
    }

    @Test
    fun applyPreset_image_updatesQualityResolutionAndFormat() {
        val balanced = ExportOptions().applyPreset(ExportQualityPreset.BALANCED, isImage = true)
        assertEquals(ExportQualityPreset.BALANCED, balanced.matchedPreset(isImage = true))
        assertEquals(ExportOptions.BALANCED_IMAGE_QUALITY, balanced.imageJpegQuality)
        assertEquals(ExportImageResolutionCap.P2048, balanced.imageResolutionCap)

        val customPng = balanced.copy(imageFormat = ExportImageFormat.PNG)
        assertNull(customPng.matchedPreset(isImage = true))
    }

    @Test
    fun computeScaledImageDimensions_downscalesLargeImagesAndNeverUpscalesSmall() {
        assertEquals(1920 to 1080, computeScaledImageDimensions(1920, 1080, null))
        assertEquals(800 to 600, computeScaledImageDimensions(800, 600, 1080))
        assertEquals(1080 to 540, computeScaledImageDimensions(4000, 2000, 1080))
        assertEquals(1024 to 2048, computeScaledImageDimensions(3000, 6000, 2048))
    }

    @Test
    fun estimateExportVideoSizeMb_reflectsRealisticVbrAndCodec() {
        val compactNoAudio = estimateExportVideoSizeMb(10_000L, 4_000_000, includeAudio = false)
        val compactWithAudio = estimateExportVideoSizeMb(10_000L, 4_000_000, includeAudio = true)
        val highH264 = estimateExportVideoSizeMb(
            durationMs = 13_900L,
            videoBitrateBps = 18_000_000,
            includeAudio = true,
            videoMimeType = MimeTypes.VIDEO_H264
        )
        val highH265 = estimateExportVideoSizeMb(
            durationMs = 13_900L,
            videoBitrateBps = 18_000_000,
            includeAudio = true,
            videoMimeType = MimeTypes.VIDEO_H265
        )

        assertTrue(compactWithAudio > compactNoAudio)
        assertTrue(highH264 in 12f..17f)
        assertTrue(highH265 < highH264)
    }

    @Test
    fun withVideoResolutionCap_scalesBitrateWhenEffectiveResolutionChanges() {
        val start1080 = ExportOptions(
            videoBitrateBps = 18_000_000,
            videoResolutionCap = ExportVideoResolutionCap.P1080
        )
        val down720 = start1080.withVideoResolutionCap(
            newCap = ExportVideoResolutionCap.P720,
            sourceWidth = 1920,
            sourceHeight = 1080
        )
        assertEquals(ExportVideoResolutionCap.P720, down720.videoResolutionCap)
        assertEquals(8_000_000, down720.videoBitrateBps)

        val restored1080 = down720.withVideoResolutionCap(
            newCap = ExportVideoResolutionCap.P1080,
            sourceWidth = 1920,
            sourceHeight = 1080
        )
        assertEquals(18_000_000, restored1080.videoBitrateBps)

        // Switching ORIGINAL <-> P1080 on a 1080p source keeps the same effective resolution & bitrate
        val originalOn1080 = start1080.withVideoResolutionCap(
            newCap = ExportVideoResolutionCap.ORIGINAL,
            sourceWidth = 1920,
            sourceHeight = 1080
        )
        assertEquals(18_000_000, originalOn1080.videoBitrateBps)

        // Switching ORIGINAL -> P1080 on a 4K source reduces bitrate proportionally
        val downscaleFrom4k = originalOn1080.withVideoResolutionCap(
            newCap = ExportVideoResolutionCap.P1080,
            sourceWidth = 3840,
            sourceHeight = 2160
        )
        assertTrue(downscaleFrom4k.videoBitrateBps < originalOn1080.videoBitrateBps)
    }

    @Test
    fun availableVideoResolutionCaps_filtersOptionsExceedingSourceResolution() {
        assertEquals(
            listOf(ExportVideoResolutionCap.ORIGINAL),
            availableVideoResolutionCaps(640, 360)
        )
        assertEquals(
            listOf(ExportVideoResolutionCap.ORIGINAL, ExportVideoResolutionCap.P720),
            availableVideoResolutionCaps(1280, 720)
        )
        assertEquals(
            listOf(ExportVideoResolutionCap.ORIGINAL, ExportVideoResolutionCap.P720),
            availableVideoResolutionCaps(720, 1280)
        )
        assertEquals(
            listOf(
                ExportVideoResolutionCap.ORIGINAL,
                ExportVideoResolutionCap.P1080,
                ExportVideoResolutionCap.P720
            ),
            availableVideoResolutionCaps(1920, 1080)
        )
        assertEquals(
            listOf(
                ExportVideoResolutionCap.ORIGINAL,
                ExportVideoResolutionCap.P1440,
                ExportVideoResolutionCap.P1080,
                ExportVideoResolutionCap.P720
            ),
            availableVideoResolutionCaps(2560, 1440)
        )
        assertEquals(
            listOf(
                ExportVideoResolutionCap.ORIGINAL,
                ExportVideoResolutionCap.P2160,
                ExportVideoResolutionCap.P1440,
                ExportVideoResolutionCap.P1080,
                ExportVideoResolutionCap.P720
            ),
            availableVideoResolutionCaps(3840, 2160)
        )
        assertEquals(
            listOf(
                ExportVideoResolutionCap.ORIGINAL,
                ExportVideoResolutionCap.P2160,
                ExportVideoResolutionCap.P1440,
                ExportVideoResolutionCap.P1080,
                ExportVideoResolutionCap.P720
            ),
            availableVideoResolutionCaps(2160, 3840)
        )
    }

    @Test
    fun coerceForSourceVideo_resetsUnavailableResolutionCapToOriginal() {
        val options4k = ExportOptions(videoResolutionCap = ExportVideoResolutionCap.P1440)
        assertEquals(ExportVideoResolutionCap.P1440, options4k.coerceForSourceVideo(3840, 2160).videoResolutionCap)
        assertEquals(ExportVideoResolutionCap.ORIGINAL, options4k.coerceForSourceVideo(1280, 720).videoResolutionCap)
    }

    @Test
    fun computeExportVideoTargetSize_respectsOrientationAndEvenAlignment() {
        assertNull(computeExportVideoTargetHeight(1920, 1080, null))
        assertNull(computeExportVideoTargetHeight(1280, 720, 1080))
        assertNull(computeExportVideoTargetSize(1920, 1080, 1080))
        assertNull(computeExportVideoTargetSize(3840, 2160, 2160))
        // 4K landscape -> 1440p and 1080p
        assertEquals(2560 to 1440, computeExportVideoTargetSize(3840, 2160, 1440))
        assertEquals(1920 to 1080, computeExportVideoTargetSize(3840, 2160, 1080))
        assertEquals(1080, computeExportVideoTargetHeight(3840, 2160, 1080))
        // 1080x1920 portrait capped to 720p short side -> 720x1280
        assertEquals(720 to 1280, computeExportVideoTargetSize(1080, 1920, 720))
        assertEquals(1280, computeExportVideoTargetHeight(1080, 1920, 720))
        // Odd aspect ratio (e.g. 1080x2341) still yields even width & height
        val oddScaled = computeExportVideoTargetSize(1080, 2341, 720)!!
        assertEquals(0, oddScaled.first % 2)
        assertEquals(0, oddScaled.second % 2)
    }
}
