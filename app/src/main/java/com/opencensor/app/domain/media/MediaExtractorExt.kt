package com.opencensor.app.domain.media

import com.opencensor.app.core.cancellableRunCatching
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Attaches [uri] as the data source for this [MediaExtractor], trying a direct read-only
 * file descriptor first and falling back to `(context, uri, null)` when necessary.
 */
internal fun MediaExtractor.setUriDataSource(context: Context, uri: Uri) {
    val attachedViaFd = cancellableRunCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            setDataSource(pfd.fileDescriptor)
            true
        } ?: false
    }.getOrDefault(false)
    if (!attachedViaFd) {
        setDataSource(context, uri, null)
    }
}

/**
 * Returns the index of the first `video/` track in this [MediaExtractor], or `-1` if none exists.
 */
internal fun MediaExtractor.findVideoTrackIndex(): Int {
    for (i in 0 until trackCount) {
        val format = getTrackFormat(i)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
        if (mime.startsWith("video/")) {
            return i
        }
    }
    return -1
}

/**
 * Estimates the per-frame step duration in milliseconds from [frameRate], floored at `15fps` (`67ms`
 * cap) and `16ms` minimum so corrupted or missing container metadata still steps cleanly.
 */
internal fun estimateFrameDurationMs(frameRate: Float): Long =
    max(16L, (1000f / frameRate.coerceAtLeast(15f)).roundToLong())

/**
 * Queries the user-facing display filename for [uri] via [OpenableColumns.DISPLAY_NAME], falling
 * back to the trailing segment of the URI path when unavailable.
 */
internal fun resolveDisplayFileName(context: Context, uri: Uri): String? {
    val queried = cancellableRunCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            val colIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (colIdx >= 0 && cursor.moveToFirst()) {
                cursor.getString(colIdx)?.takeIf { it.isNotBlank() }
            } else {
                null
            }
        }
    }.getOrNull()
    return queried ?: uri.lastPathSegment
        ?.substringAfterLast('/')
        ?.substringAfterLast(':')
        ?.takeIf { it.isNotBlank() }
}

/**
 * Builds the default pre-filled export filename from [loadedFileName] by preserving its stem and
 * applying the matching output container extension (`.jpg`/`.png` for images, `.mp4` for videos).
 */
internal fun buildExportFileName(
    loadedFileName: String?,
    isImage: Boolean,
    imageExtension: String = "jpg"
): String {
    val ext = if (isImage) imageExtension else "mp4"
    val fallbackBase = if (isImage) "opencensor_image" else "opencensor_video"
    val stem = loadedFileName
        ?.trim()
        ?.let { name ->
            val dotIndex = name.lastIndexOf('.')
            if (dotIndex > 0) name.substring(0, dotIndex) else name
        }
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    return "${stem ?: fallbackBase}.$ext"
}
