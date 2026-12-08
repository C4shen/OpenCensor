package com.opencensor.app.domain.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.core.graphics.scale
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.opencensor.app.core.DefaultDispatcherProvider
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.core.HardwareDecoderCoordinator
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.domain.media.setUriDataSource
import com.opencensor.app.service.ProcessingNotifier
import com.opencensor.app.service.VideoProcessingForegroundService.ProcessingMode
import com.opencensor.app.service.withSession
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Exports full videos or static images with all configured per-person [PersonTrack] censor settings.
 */
@OptIn(UnstableApi::class)
class VideoExportManager(
    context: Context,
    private val exportOptions: ExportOptions = ExportOptions(),
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
    private val decoderCoordinator: HardwareDecoderCoordinator,
    private val processingNotifier: ProcessingNotifier
) {
    private val appContext = context.applicationContext

    data class ExportOutput(
        val file: File,
        val destinationUri: Uri?,
        val shareableUri: Uri
    )

    suspend fun exportVideo(
        sourceUri: Uri,
        tracks: List<PersonTrack>,
        destinationUri: Uri? = null,
        keepAudio: Boolean = true,
        options: ExportOptions = exportOptions,
        sourceWidth: Int = 0,
        sourceHeight: Int = 0,
        onProgress: (Float) -> Unit
    ): ExportOutput {
        val outputFile = withContext(dispatchers.io) {
            val exportDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
            ExportStorageHelper.pruneOldTempExports(exportDir)
            ExportStorageHelper.resolveOutputFile(
                context = appContext,
                exportDir = exportDir,
                destinationUri = destinationUri,
                allowedExtensions = listOf(".mp4"),
                defaultExtension = ".mp4"
            )
        }

        val (resolvedW, resolvedH) = resolveVideoDimensions(sourceUri, sourceWidth, sourceHeight)
        val tracksSnapshot = tracks.toList()
        CustomCensorBitmapCache.preloadForTracks(
            context = appContext,
            tracks = tracksSnapshot,
            targetWidth = resolvedW.coerceAtLeast(512),
            targetHeight = resolvedH.coerceAtLeast(512),
            dispatchers = dispatchers
        )

        val videoEffects = ArrayList<Effect>(2)
        val capShortSide = options.videoResolutionCap.shortSidePx
        if (capShortSide != null) {
            computeExportVideoTargetSize(resolvedW, resolvedH, capShortSide)?.let { (targetW, targetH) ->
                videoEffects.add(
                    Presentation.createForWidthAndHeight(
                        targetW,
                        targetH,
                        Presentation.LAYOUT_SCALE_TO_FIT
                    )
                )
            }
        }
        videoEffects.add(CensorGlEffect(tracksProvider = { tracksSnapshot }))

        val editedMediaItem = EditedMediaItem.Builder(MediaItem.fromUri(sourceUri))
            .setRemoveAudio(!keepAudio)
            .setEffects(Effects(emptyList(), videoEffects))
            .build()
        val composition = Composition.Builder(
            EditedMediaItemSequence.Builder(editedMediaItem).build()
        )
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()

        var lastNotifiedPercent = 0
        return processingNotifier.withSession(ProcessingMode.EXPORT) { sessionToken ->
            val reportProgress: (Float) -> Unit = { fraction ->
                val clamped = fraction.coerceIn(0f, 1f)
                val percent = (clamped * 100f).roundToInt()
                if (percent != lastNotifiedPercent) {
                    lastNotifiedPercent = percent
                    processingNotifier.updateProgress(sessionToken, percent, ProcessingMode.EXPORT)
                }
                onProgress(clamped)
            }

            try {
                decoderCoordinator.withLock {
                    withContext(dispatchers.main) {
                        runMedia3Transformer(
                            composition = composition,
                            outputFile = outputFile,
                            options = options,
                            reportProgress = reportProgress
                        )
                    }
                }

                withContext(dispatchers.io) {
                    val finalDestinationUri = ExportStorageHelper.persistOutput(
                        context = appContext,
                        sourceFile = outputFile,
                        destinationUri = destinationUri,
                        mimeType = "video/mp4",
                        isVideo = true
                    )
                    ExportOutput(
                        file = outputFile,
                        destinationUri = finalDestinationUri,
                        shareableUri = createShareableUri(outputFile)
                    )
                }
            } catch (t: Throwable) {
                withContext(NonCancellable + dispatchers.io) {
                    runCatching { outputFile.delete() }
                    if (destinationUri != null) {
                        runCatching { DocumentsContract.deleteDocument(appContext.contentResolver, destinationUri) }
                    }
                }
                throw t
            }
        }
    }

    private suspend fun runMedia3Transformer(
        composition: Composition,
        outputFile: File,
        options: ExportOptions,
        reportProgress: (Float) -> Unit
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        var pollRunnable: Runnable? = null
        var transformerRef: Transformer? = null
        var completedNormally = false

        try {
            suspendCancellableCoroutine { cont: CancellableContinuation<Unit> ->
                val encoderSettings = VideoEncoderSettings.Builder()
                    .setBitrate(options.videoBitrateBps)
                    .build()
                val encoderFactory = DefaultEncoderFactory.Builder(appContext)
                    .setRequestedVideoEncoderSettings(encoderSettings)
                    .setEnableFallback(true)
                    .build()

                val transformer = Transformer.Builder(appContext)
                    .setVideoMimeType(options.videoMimeType)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoderFactory)
                    .setEnsureFileStartsOnVideoFrameEnabled(true)
                    .setLooper(Looper.getMainLooper())
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            completedNormally = true
                            pollRunnable?.let { mainHandler.removeCallbacks(it) }
                            reportProgress(1f)
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            pollRunnable?.let { mainHandler.removeCallbacks(it) }
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    })
                    .build()
                transformerRef = transformer

                transformer.start(composition, outputFile.absolutePath)

                val progressHolder = ProgressHolder()
                val runnable = object : Runnable {
                    override fun run() {
                        if (!cont.isActive) return
                        val state = transformer.getProgress(progressHolder)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            reportProgress((progressHolder.progress / 100f).coerceIn(0f, 0.99f))
                        }
                        mainHandler.postDelayed(this, PROGRESS_POLL_INTERVAL_MS)
                    }
                }
                pollRunnable = runnable
                mainHandler.postDelayed(runnable, PROGRESS_POLL_INTERVAL_MS)

                cont.invokeOnCancellation {
                    mainHandler.post {
                        pollRunnable?.let { mainHandler.removeCallbacks(it) }
                        runCatching { transformer.cancel() }
                    }
                }
            }
        } finally {
            withContext(NonCancellable + dispatchers.main) {
                pollRunnable?.let { mainHandler.removeCallbacks(it) }
                if (!completedNormally) {
                    runCatching { transformerRef?.cancel() }
                }
            }
        }
    }

    suspend fun exportImage(
        sourceBitmap: Bitmap,
        tracks: List<PersonTrack>,
        destinationUri: Uri? = null,
        options: ExportOptions = exportOptions,
        onProgress: (Float) -> Unit
    ): ExportOutput {
        withContext(dispatchers.main) { onProgress(0.15f) }

        val outputFile = withContext(dispatchers.io) {
            val exportDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
            ExportStorageHelper.pruneOldTempExports(exportDir)
            ExportStorageHelper.resolveOutputFile(
                context = appContext,
                exportDir = exportDir,
                destinationUri = destinationUri,
                allowedExtensions = listOf(".jpg", ".jpeg", ".png"),
                defaultExtension = ".${options.imageFormat.extension}"
            )
        }

        val (targetW, targetH) = computeScaledImageDimensions(
            width = sourceBitmap.width,
            height = sourceBitmap.height,
            maxDimensionPx = options.imageResolutionCap.maxDimensionPx
        )

        CustomCensorBitmapCache.preloadForTracks(
            context = appContext,
            tracks = tracks,
            targetWidth = targetW,
            targetHeight = targetH,
            dispatchers = dispatchers
        )

        val isPng = outputFile.name.endsWith(".png", ignoreCase = true) ||
            options.imageFormat == ExportImageFormat.PNG
        val compressFormat = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val quality = if (isPng) 100 else options.imageJpegQuality.coerceIn(1, 100)
        val mimeType = if (isPng) "image/png" else "image/jpeg"

        val finalBitmap = withContext(dispatchers.default) {
            val workingSource = if (targetW != sourceBitmap.width || targetH != sourceBitmap.height) {
                sourceBitmap.scale(targetW, targetH, true)
            } else {
                sourceBitmap
            }
            val resultBitmap = workingSource.copy(Bitmap.Config.ARGB_8888, true)
            val frameRenderer = CensorFrameRenderer()
            try {
                val canvas = Canvas(resultBitmap)
                val w = resultBitmap.width.toFloat()
                val h = resultBitmap.height.toFloat()
                for (track in tracks) {
                    val cfg = track.config
                    if (!cfg.isCensored) continue
                    val (det, activeBox) = track.activeFrameAndBoxAt(0L) ?: continue
                    frameRenderer.applyCensorToRegion(
                        canvas = canvas,
                        sourceBitmap = workingSource,
                        normBox = activeBox,
                        config = cfg,
                        canvasWidth = w,
                        canvasHeight = h,
                        context = appContext,
                        brushMask = det.brushMask
                    )
                }
                resultBitmap
            } catch (t: Throwable) {
                if (!resultBitmap.isRecycled) resultBitmap.recycle()
                throw t
            } finally {
                if (workingSource !== sourceBitmap && !workingSource.isRecycled) {
                    workingSource.recycle()
                }
            }
        }

        withContext(dispatchers.main) { onProgress(0.75f) }

        return withContext(dispatchers.io) {
            try {
                try {
                    val compressedOk = outputFile.outputStream().use { outStream ->
                        finalBitmap.compress(compressFormat, quality, outStream)
                    }
                    check(compressedOk) { "Failed to encode output image (${compressFormat.name})" }
                } finally {
                    if (!finalBitmap.isRecycled) finalBitmap.recycle()
                }

                val finalDestinationUri = ExportStorageHelper.persistOutput(
                    context = appContext,
                    sourceFile = outputFile,
                    destinationUri = destinationUri,
                    mimeType = mimeType,
                    isVideo = false
                )
                withContext(dispatchers.main) { onProgress(1f) }

                ExportOutput(
                    file = outputFile,
                    destinationUri = finalDestinationUri,
                    shareableUri = createShareableUri(outputFile)
                )
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    runCatching { outputFile.delete() }
                    if (destinationUri != null) {
                        runCatching { DocumentsContract.deleteDocument(appContext.contentResolver, destinationUri) }
                    }
                }
                throw t
            }
        }
    }

    private suspend fun resolveVideoDimensions(
        sourceUri: Uri,
        knownWidth: Int,
        knownHeight: Int
    ): Pair<Int, Int> {
        if (knownWidth > 0 && knownHeight > 0) {
            return knownWidth to knownHeight
        }
        return withContext(dispatchers.io) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setUriDataSource(appContext, sourceUri)
                val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
                val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull() ?: 0
                if (rotation == 90 || rotation == 270) rawH to rawW else rawW to rawH
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                0 to 0
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    private fun createShareableUri(outputFile: File): Uri {
        return FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            outputFile
        )
    }

    private companion object {
        const val PROGRESS_POLL_INTERVAL_MS = 150L
    }
}
