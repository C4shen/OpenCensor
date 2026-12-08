package com.opencensor.app.domain.render

import org.junit.Assert.assertEquals
import org.junit.Test

class ExportStorageSanitizerTest {

    @Test
    fun sanitizeExportFileName_stripsPathTraversalAndIllegalCharsAndPreservesValidExtension() {
        assertEquals(
            "my_clip_.mp4",
            ExportStorageHelper.sanitizeExportFileName(
                rawName = "../../folder/my:clip*.mp4",
                allowedExtensions = listOf(".mp4"),
                defaultExtension = ".mp4",
                fallbackTimestamp = 123L
            )
        )
        assertEquals(
            "photo_export.jpg",
            ExportStorageHelper.sanitizeExportFileName(
                rawName = "photo_export",
                allowedExtensions = listOf(".jpg", ".jpeg"),
                defaultExtension = ".jpg",
                fallbackTimestamp = 123L
            )
        )
        assertEquals(
            "photo.JPEG",
            ExportStorageHelper.sanitizeExportFileName(
                rawName = ".photo.JPEG",
                allowedExtensions = listOf(".jpg", ".jpeg"),
                defaultExtension = ".jpg",
                fallbackTimestamp = 123L
            )
        )
    }

    @Test
    fun sanitizeExportFileName_fallsBackWhenBlankOrDotsOnly() {
        assertEquals(
            "OpenCensor_999.mp4",
            ExportStorageHelper.sanitizeExportFileName(
                rawName = "   ",
                allowedExtensions = listOf(".mp4"),
                defaultExtension = ".mp4",
                fallbackTimestamp = 999L
            )
        )
        assertEquals(
            "OpenCensor_999.png",
            ExportStorageHelper.sanitizeExportFileName(
                rawName = "...",
                allowedExtensions = listOf(".png"),
                defaultExtension = ".png",
                fallbackTimestamp = 999L
            )
        )
    }
}
