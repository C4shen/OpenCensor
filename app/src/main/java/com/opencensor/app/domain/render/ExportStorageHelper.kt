package com.opencensor.app.domain.render

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.opencensor.app.core.cancellableRunCatching
import com.opencensor.app.domain.media.resolveDisplayFileName
import java.io.File
import kotlinx.coroutines.CancellationException

/**
 * Shared SAF display-name sanitization, MediaStore persistence (`IS_PENDING`), and temp cache
 * hygiene helpers used by both video and image export pipelines.
 */
internal object ExportStorageHelper {

    private const val TAG = "ExportStorageHelper"
    private const val DEFAULT_SUBDIR = "OpenCensor"
    private const val TEMP_EXPORT_MAX_AGE_MS = 24L * 60 * 60 * 1000L
    private val INVALID_FILENAME_CHARS = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    fun pruneOldTempExports(exportDir: File, maxAgeMs: Long = TEMP_EXPORT_MAX_AGE_MS) {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        runCatching {
            exportDir.listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() < cutoff) {
                    file.delete()
                }
            }
        }
    }

    /**
     * Pure Kotlin filename sanitizer ensuring extension conformance and stripping path separators,
     * leading dots, and FAT/exFAT reserved characters.
     */
    fun sanitizeExportFileName(
        rawName: String?,
        allowedExtensions: List<String>,
        defaultExtension: String,
        fallbackTimestamp: Long = System.currentTimeMillis()
    ): String {
        val candidate = rawName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.replace(INVALID_FILENAME_CHARS, "_")
            ?.trimStart('.')
            ?.takeIf { it.isNotBlank() && it != "." && it != ".." }
            ?: "${DEFAULT_SUBDIR}_$fallbackTimestamp$defaultExtension"

        val hasAllowedExt = allowedExtensions.any { ext -> candidate.endsWith(ext, ignoreCase = true) }
        return if (hasAllowedExt) candidate else "$candidate$defaultExtension"
    }

    fun resolveOutputFile(
        context: Context,
        exportDir: File,
        destinationUri: Uri?,
        allowedExtensions: List<String>,
        defaultExtension: String
    ): File {
        val userChosenName = destinationUri?.let { uri ->
            resolveDisplayFileName(context, uri)
        }

        val safeFileName = sanitizeExportFileName(
            rawName = userChosenName,
            allowedExtensions = allowedExtensions,
            defaultExtension = defaultExtension
        )

        return File(exportDir, safeFileName).apply {
            if (exists()) delete()
        }
    }

    fun persistOutput(
        context: Context,
        sourceFile: File,
        destinationUri: Uri?,
        mimeType: String,
        isVideo: Boolean
    ): Uri? {
        if (destinationUri != null) {
            val outStream = context.contentResolver.openOutputStream(destinationUri)
                ?: throw IllegalStateException("Unable to open export destination URI: $destinationUri")
            outStream.use { stream ->
                sourceFile.inputStream().use { inStream ->
                    inStream.copyTo(stream)
                }
                stream.flush()
            }
            return destinationUri
        }

        val finalUri = saveToMediaStore(
            context = context.applicationContext,
            sourceFile = sourceFile,
            displayName = sourceFile.name,
            mimeType = mimeType,
            isVideo = isVideo
        )
        return finalUri ?: throw IllegalStateException("Failed to save exported media to MediaStore")
    }

    private fun saveToMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        isVideo: Boolean
    ): Uri? {
        val resolver = context.contentResolver
        val relativeDirectory = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$relativeDirectory/$DEFAULT_SUBDIR")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val collection = if (isVideo) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
        }

        val itemUri = cancellableRunCatching { resolver.insert(collection, values) }
            .onFailure { Log.w(TAG, "MediaStore insert failed", it) }
            .getOrNull() ?: return null

        return try {
            val wroteData = resolver.openOutputStream(itemUri)?.use { outStream ->
                sourceFile.inputStream().use { inStream ->
                    inStream.copyTo(outStream)
                }
                outStream.flush()
                true
            } ?: false
            if (!wroteData) {
                runCatching { resolver.delete(itemUri, null, null) }
                return null
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val completeValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(itemUri, completeValues, null, null)
            }
            itemUri
        } catch (c: CancellationException) {
            runCatching { resolver.delete(itemUri, null, null) }
            throw c
        } catch (t: Exception) {
            // Never leave an orphaned IS_PENDING = 1 entry if copying fails mid-write
            runCatching { resolver.delete(itemUri, null, null) }
            Log.w(TAG, "Failed writing export to MediaStore; deleted pending entry", t)
            null
        }
    }
}
