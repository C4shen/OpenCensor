package com.opencensor.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.opencensor.app.core.cancellableRunCatching
import com.opencensor.app.domain.media.buildExportFileName
import com.opencensor.app.domain.render.ExportImageFormat

@Stable
internal class EditorActivityLaunchers(
    private val launchMediaPicker: () -> Unit,
    private val launchCustomImagePicker: () -> Unit,
    private val launchVideoExport: (String) -> Unit,
    private val launchPngExport: (String) -> Unit,
    private val launchJpegExport: (String) -> Unit
) {
    fun pickMedia() = launchMediaPicker()
    fun pickCustomImage() = launchCustomImagePicker()

    fun pickExportDestination(
        loadedFileName: String?,
        isImage: Boolean,
        imageFormat: ExportImageFormat
    ) {
        val targetName = buildExportFileName(
            loadedFileName = loadedFileName,
            isImage = isImage,
            imageExtension = imageFormat.extension
        )
        when {
            !isImage -> launchVideoExport(targetName)
            imageFormat == ExportImageFormat.PNG -> launchPngExport(targetName)
            else -> launchJpegExport(targetName)
        }
    }
}

@Composable
internal fun rememberEditorActivityLaunchers(
    onMediaPicked: (Uri) -> Unit,
    onCustomImagePicked: (Uri) -> Unit,
    onExportDestinationSelected: (Uri) -> Unit
): EditorActivityLaunchers {
    val context = LocalContext.current

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            cancellableRunCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            onMediaPicked(uri)
        }
    }

    val customImagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            cancellableRunCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            onCustomImagePicked(uri)
        }
    }

    val exportVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri -> if (uri != null) onExportDestinationSelected(uri) }

    val exportJpegLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/jpeg")
    ) { uri -> if (uri != null) onExportDestinationSelected(uri) }

    val exportPngLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { uri -> if (uri != null) onExportDestinationSelected(uri) }

    return remember(
        mediaPickerLauncher,
        customImagePickerLauncher,
        exportVideoLauncher,
        exportJpegLauncher,
        exportPngLauncher
    ) {
        EditorActivityLaunchers(
            launchMediaPicker = { mediaPickerLauncher.launch(arrayOf("video/*", "image/*")) },
            launchCustomImagePicker = { customImagePickerLauncher.launch(arrayOf("image/*")) },
            launchVideoExport = { name -> exportVideoLauncher.launch(name) },
            launchPngExport = { name -> exportPngLauncher.launch(name) },
            launchJpegExport = { name -> exportJpegLauncher.launch(name) }
        )
    }
}
