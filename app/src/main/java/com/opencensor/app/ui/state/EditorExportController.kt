package com.opencensor.app.ui.state

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import com.opencensor.app.R
import com.opencensor.app.core.cancellableRunCatching
import com.opencensor.app.domain.media.VideoMediaCacheCoordinator
import com.opencensor.app.domain.render.ExportImageFormat
import com.opencensor.app.domain.render.ExportImageResolutionCap
import com.opencensor.app.domain.render.ExportOptions
import com.opencensor.app.domain.render.ExportQualityPreset
import com.opencensor.app.domain.render.ExportVideoCodec
import com.opencensor.app.domain.render.ExportVideoResolutionCap
import com.opencensor.app.domain.render.VideoExportManager
import com.opencensor.app.ui.EditorError
import com.opencensor.app.ui.EditorUiState
import com.opencensor.app.ui.ExportAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Owns export preset/advanced settings mutations and serialized [VideoExportManager] execution.
 */
internal class EditorExportController(
    private val application: Application,
    private val scope: CoroutineScope,
    private val exportManager: VideoExportManager,
    private val mediaCacheCoordinator: VideoMediaCacheCoordinator,
    private val uiState: MutableStateFlow<EditorUiState>,
    private val loadedImageBitmap: StateFlow<Bitmap?>,
    private val onPersistExportSettings: (ExportOptions, Boolean) -> Unit,
    private val onRequestPause: () -> Unit
) {
    private var exportJob: Job? = null

    suspend fun cancelActiveExport() {
        val job = exportJob
        job?.cancel()
        job?.join()
        exportJob = null
        uiState.update { it.copy(isExporting = false) }
    }

    fun handleAction(action: ExportAction) {
        when (action) {
            is ExportAction.SelectQualityPreset -> selectExportQualityPreset(action.preset)
            is ExportAction.SetVideoCodec -> setExportVideoCodec(action.codec)
            is ExportAction.SetVideoResolutionCap -> setExportVideoResolutionCap(action.cap)
            is ExportAction.SetVideoBitrateMbps -> setExportVideoBitrateMbps(action.mbps)
            is ExportAction.SetKeepAudio -> setKeepAudio(action.keep)
            is ExportAction.SetImageFormat -> setExportImageFormat(action.format)
            is ExportAction.SetImageResolutionCap -> setExportImageResolutionCap(action.cap)
            is ExportAction.SetImageJpegQuality -> setExportImageJpegQuality(action.quality)
            is ExportAction.StartExport -> startExport(action.destinationUri)
            ExportAction.CancelExport -> cancelExport()
            ExportAction.DismissSuccess -> dismissExportSuccess()
        }
    }

    private fun updateOptions(transform: (EditorUiState) -> ExportOptions) {
        uiState.update { state ->
            val updated = transform(state)
            onPersistExportSettings(updated, state.keepAudio)
            state.copy(exportOptions = updated)
        }
    }

    private fun selectExportQualityPreset(preset: ExportQualityPreset) {
        updateOptions { state -> state.exportOptions.applyPreset(preset, isImage = state.isImage) }
    }

    private fun setExportVideoCodec(codec: ExportVideoCodec) {
        updateOptions { state -> state.exportOptions.copy(videoMimeType = codec.mimeType) }
    }

    private fun setExportVideoResolutionCap(cap: ExportVideoResolutionCap) {
        updateOptions { state ->
            state.exportOptions.withVideoResolutionCap(
                newCap = cap,
                sourceWidth = state.videoWidth,
                sourceHeight = state.videoHeight
            )
        }
    }

    private fun setExportVideoBitrateMbps(mbps: Int) {
        val clampedMbps = mbps.coerceIn(
            ExportOptions.MIN_VIDEO_BITRATE_MBPS,
            ExportOptions.MAX_VIDEO_BITRATE_MBPS
        )
        updateOptions { state ->
            state.exportOptions.copy(videoBitrateBps = clampedMbps * 1_000_000)
        }
    }

    private fun setKeepAudio(keep: Boolean) {
        uiState.update { state ->
            onPersistExportSettings(state.exportOptions, keep)
            state.copy(keepAudio = keep)
        }
    }

    private fun setExportImageFormat(format: ExportImageFormat) {
        updateOptions { state -> state.exportOptions.copy(imageFormat = format) }
    }

    private fun setExportImageResolutionCap(cap: ExportImageResolutionCap) {
        updateOptions { state -> state.exportOptions.copy(imageResolutionCap = cap) }
    }

    private fun setExportImageJpegQuality(quality: Int) {
        val clamped = quality.coerceIn(
            ExportOptions.MIN_IMAGE_QUALITY,
            ExportOptions.MAX_IMAGE_QUALITY
        )
        updateOptions { state -> state.exportOptions.copy(imageJpegQuality = clamped) }
    }

    private fun startExport(destinationUri: Uri? = null) {
        val state = uiState.value
        val sourceUri = state.playbackUri ?: return
        if (state.isExporting || state.isAnalyzing || state.isFollowingObject) return
        val imageBitmap = loadedImageBitmap.value
        if (state.isImage && imageBitmap == null) {
            uiState.update {
                it.copy(error = EditorError.LoadImage(application.getString(R.string.error_image_bitmap_unavailable)))
            }
            return
        }
        val options = state.exportOptions
        val expectedMimeType = if (state.isImage) options.imageFormat.mimeType else "video/mp4"

        onRequestPause()
        val cancelledCacheJobs = mediaCacheCoordinator.cancelBackgroundDecoders(clearThumbnails = false)
        val previousExportJob = exportJob
        previousExportJob?.cancel()
        uiState.update {
            it.copy(
                isPlaying = false,
                isFullscreen = false,
                isPipetteActive = false,
                activeDialog = null,
                isExporting = true,
                exportProgress = 0f,
                exportedVideoUri = null,
                shareableVideoUri = null,
                exportedMimeType = null,
                error = null
            )
        }

        exportJob = scope.launch {
            try {
                cancelledCacheJobs.forEach { it.join() }
                previousExportJob?.join()
                if (!isActive) return@launch
                cancellableRunCatching {
                    if (state.isImage) {
                        exportManager.exportImage(
                            sourceBitmap = imageBitmap!!,
                            tracks = state.personTracks,
                            destinationUri = destinationUri,
                            options = options,
                            onProgress = { prog ->
                                uiState.update { it.copy(exportProgress = prog) }
                            }
                        )
                    } else {
                        exportManager.exportVideo(
                            sourceUri = sourceUri,
                            tracks = state.personTracks,
                            destinationUri = destinationUri,
                            keepAudio = state.keepAudio,
                            options = options,
                            sourceWidth = state.videoWidth,
                            sourceHeight = state.videoHeight,
                            onProgress = { prog ->
                                uiState.update { it.copy(exportProgress = prog) }
                            }
                        )
                    }
                }.onSuccess { output ->
                    uiState.update {
                        it.copy(
                            isExporting = false,
                            exportProgress = 1f,
                            exportedVideoUri = output.destinationUri ?: output.shareableUri,
                            shareableVideoUri = output.shareableUri,
                            exportedMimeType = expectedMimeType
                        )
                    }
                }.onFailure { e ->
                    uiState.update {
                        it.copy(
                            isExporting = false,
                            error = EditorError.Export(e.localizedMessage)
                        )
                    }
                }
            } finally {
                uiState.update { if (it.isExporting) it.copy(isExporting = false) else it }
            }
        }
    }

    private fun cancelExport() {
        exportJob?.cancel()
        uiState.update { it.copy(isExporting = false, exportProgress = 0f) }
    }

    private fun dismissExportSuccess() {
        uiState.update {
            it.copy(exportedVideoUri = null, shareableVideoUri = null, exportedMimeType = null)
        }
    }
}
