package com.opencensor.app.domain.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.core.graphics.scale
import com.opencensor.app.core.cancellableRunCatching

/**
 * Attaches [uri] as the data source for this [MediaMetadataRetriever], trying a read-only
 * file descriptor first and falling back cleanly to `(context, uri)` if unavailable.
 */
internal fun MediaMetadataRetriever.setUriDataSource(context: Context, uri: Uri) {
    val attachedViaFd = cancellableRunCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            setDataSource(pfd.fileDescriptor)
            true
        } ?: false
    }.getOrDefault(false)
    if (!attachedViaFd) {
        setDataSource(context, uri)
    }
}

/**
 * Decodes a single frame at [timestampUs] scaled to fit `(targetWidth, targetHeight)`, abstracting
 * API 27+ [MediaMetadataRetriever.getScaledFrameAtTime] and pre-O_MR1 scaling fallback in one place.
 */
internal fun MediaMetadataRetriever.decodeScaledFrameAt(
    timestampUs: Long,
    targetWidth: Int,
    targetHeight: Int,
    option: Int = MediaMetadataRetriever.OPTION_CLOSEST,
    allowFullFrameFallback: Boolean = true
): Bitmap? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
        val scaled = getScaledFrameAtTime(timestampUs, option, targetWidth, targetHeight)
        if (scaled != null || !allowFullFrameFallback) {
            return scaled
        }
    }
    val original = getFrameAtTime(timestampUs, option) ?: return null
    if (original.width == targetWidth && original.height == targetHeight) {
        return original
    }
    val scaled = original.scale(targetWidth, targetHeight, true)
    if (scaled !== original) {
        original.recycle()
    }
    return scaled
}
