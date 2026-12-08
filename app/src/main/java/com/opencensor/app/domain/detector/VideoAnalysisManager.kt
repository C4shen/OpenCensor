package com.opencensor.app.domain.detector

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.graphics.scale
import com.opencensor.app.core.DefaultDispatcherProvider
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.core.HardwareDecoderCoordinator
import com.opencensor.app.core.cancellableRunCatching
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.FaceDetectionModel
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.TrackKind
import com.opencensor.app.domain.media.BitmapDecoderUtils
import com.opencensor.app.domain.media.DimensionAligner
import com.opencensor.app.domain.media.decodeScaledFrameAt
import com.opencensor.app.domain.media.findVideoTrackIndex
import com.opencensor.app.domain.media.setUriDataSource
import com.opencensor.app.service.ProcessingNotifier
import com.opencensor.app.service.VideoProcessingForegroundService.ProcessingMode
import com.opencensor.app.service.withSession
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Coordinates video metadata extraction and multi-frame face detection & tracking.
 */
class VideoAnalysisManager(
    context: Context,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
    private val decoderCoordinator: HardwareDecoderCoordinator,
    private val processingNotifier: ProcessingNotifier,
    private val detectorFactory: () -> FramePersonDetector = {
        OnnxPersonDetector(context.applicationContext, dispatchers)
    }
) : AutoCloseable {

    private val appContext = context.applicationContext
    private val detectorMutex = Mutex()
    private val closed = AtomicBoolean(false)
    private val regionFollowTracker = RegionFollowTracker(
        context = appContext,
        dispatchers = dispatchers,
        decoderCoordinator = decoderCoordinator,
        processingNotifier = processingNotifier
    )

    @Volatile
    private var cachedDetector: FramePersonDetector? = null

    private suspend inline fun <T> withDetector(
        crossinline block: suspend (FramePersonDetector) -> T
    ): T {
        return detectorMutex.withLock {
            check(!closed.get()) { "VideoAnalysisManager is already closed" }
            val detector = cachedDetector ?: detectorFactory().also { cachedDetector = it }
            try {
                block(detector)
            } finally {
                if (closed.get()) {
                    closeDetectorSafely()
                }
            }
        }
    }

    private fun closeDetectorSafely() {
        runCatching { cachedDetector?.close() }
            .onFailure { Log.w(TAG, "Error closing cached detector", it) }
        cachedDetector = null
    }

    override fun close() {
        closed.set(true)
        if (detectorMutex.tryLock()) {
            try {
                closeDetectorSafely()
            } finally {
                detectorMutex.unlock()
            }
        }
    }

    data class VideoMetadata(
        val durationMs: Long,
        val width: Int,
        val height: Int,
        val frameRate: Float
    )

    data class AnalysisProgress(
        val progressFraction: Float,
        val partialRawTracks: List<PersonTrack>? = null,
        val faceThumbnails: Map<Int, FaceThumbnail>? = null
    )

    private fun updateBestFaceThumbnail(
        bestThumbnails: MutableMap<Int, Pair<Float, FaceThumbnail>>,
        personId: Int,
        frameBitmap: Bitmap,
        det: PersonFrameDetection
    ) {
        val qualityScore = det.confidence * det.bounds.area.coerceAtLeast(0.001f)
        val existing = bestThumbnails[personId]
        if (existing == null || qualityScore > existing.first * 1.08f) {
            val crop = runCatching { cropSquareFaceThumbnail(frameBitmap, det.bounds) }.getOrNull() ?: return
            bestThumbnails[personId] = qualityScore to FaceThumbnail(
                bitmap = crop,
                timestampMs = det.timestampMs,
                cropBox = det.bounds
            )
        }
    }

    suspend fun extractFaceThumbnailAt(
        videoUri: Uri,
        loadedImage: Bitmap?,
        cachedFrameBitmap: Bitmap?,
        timestampMs: Long,
        bounds: NormalizedRect
    ): FaceThumbnail? = withContext(dispatchers.io) {
        val inMemorySource = loadedImage?.takeIf { !it.isRecycled }
            ?: cachedFrameBitmap?.takeIf { !it.isRecycled }
        if (inMemorySource != null) {
            val crop = runCatching { cropSquareFaceThumbnail(inMemorySource, bounds) }.getOrNull()
                ?: return@withContext null
            return@withContext FaceThumbnail(bitmap = crop, timestampMs = timestampMs, cropBox = bounds)
        }

        val retriever = MediaMetadataRetriever()
        var decodedFrame: Bitmap? = null
        try {
            retriever.setUriDataSource(appContext, videoUri)
            decodedFrame = retriever.decodeScaledFrameAt(
                timestampUs = timestampMs * 1000L,
                targetWidth = 640,
                targetHeight = 640,
                allowFullFrameFallback = true
            )
            val src = decodedFrame ?: return@withContext null
            val crop = runCatching { cropSquareFaceThumbnail(src, bounds) }.getOrNull() ?: return@withContext null
            FaceThumbnail(bitmap = crop, timestampMs = timestampMs, cropBox = bounds)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        } finally {
            if (decodedFrame != null && decodedFrame !== loadedImage && !decodedFrame.isRecycled) {
                decodedFrame.recycle()
            }
            runCatching { retriever.release() }
        }
    }

    fun isImageUri(uri: Uri): Boolean {
        val mime = runCatching { appContext.contentResolver.getType(uri) }.getOrNull()?.lowercase()
        if (mime != null) {
            if (mime.startsWith("image/")) return true
            if (mime.startsWith("video/")) return false
        }
        val path = uri.toString().lowercase()
        return path.endsWith(".jpg") || path.endsWith(".jpeg") ||
            path.endsWith(".png") || path.endsWith(".webp") || path.endsWith(".bmp")
    }

    fun loadImageBitmap(imageUri: Uri): Bitmap {
        return BitmapDecoderUtils.decodeSampledBitmapFromUri(
            context = appContext,
            uri = imageUri,
            maxDimension = 2560,
            applyExifOrientation = true
        ) ?: throw IllegalStateException("Could not decode image from $imageUri")
    }

    suspend fun analyzeImage(
        imageBitmap: Bitmap,
        model: FaceDetectionModel = FaceDetectionModel.CENTER_FACE,
        initialPersonId: Int = 1,
        onProgress: suspend (AnalysisProgress) -> Unit
    ): List<PersonTrack> = withContext(dispatchers.default) {
        withDetector { detector ->
            val origW = imageBitmap.width.coerceAtLeast(1)
            val origH = imageBitmap.height.coerceAtLeast(1)
            val (extractW, extractH) = DimensionAligner.alignDimensions32(origW, origH, maxDimension = 640)

            val scaledBitmap = if (extractW != origW || extractH != origH) {
                imageBitmap.scale(extractW, extractH, true)
            } else {
                imageBitmap
            }

            val detections = try {
                detector.detectFrame(
                    bitmap = scaledBitmap,
                    timestampMs = 0L,
                    faceModel = model
                )
            } finally {
                if (scaledBitmap !== imageBitmap && !scaledBitmap.isRecycled) {
                    scaledBitmap.recycle()
                }
            }

            val frameAspect = origW.toFloat() / origH.toFloat()
            val startId = initialPersonId.coerceAtLeast(1)
            val tracks = detections.mapIndexed { idx, det ->
                PersonTrack(
                    personId = startId + idx,
                    label = "Person ${idx + 1}",
                    detections = listOf(det),
                    config = CensorConfig(),
                    sampleIntervalMs = 200L,
                    kind = TrackKind.FACE,
                    frameAspectRatio = frameAspect
                )
            }
            val thumbnails = LinkedHashMap<Int, FaceThumbnail>()
            for ((idx, det) in detections.withIndex()) {
                val crop = runCatching { cropSquareFaceThumbnail(imageBitmap, det.bounds) }.getOrNull()
                if (crop != null) {
                    thumbnails[startId + idx] = FaceThumbnail(
                        bitmap = crop,
                        timestampMs = 0L,
                        cropBox = det.bounds
                    )
                }
            }
            onProgress(
                AnalysisProgress(
                    progressFraction = 1f,
                    partialRawTracks = tracks,
                    faceThumbnails = thumbnails
                )
            )
            tracks
        }
    }

    fun extractMetadata(videoUri: Uri): VideoMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setUriDataSource(appContext, videoUri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 1280
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 720
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0

            val captureFps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                ?.toFloatOrNull()
            val frameCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull()
            } else {
                null
            }
            val countBasedFps = if (frameCount != null && frameCount > 0L && durationMs > 0L) {
                (frameCount.toFloat() * 1000f) / durationMs.toFloat()
            } else {
                null
            }

            val extractorFps = probeVideoTrackFrameRate(videoUri)
            val detectedFps = extractorFps ?: countBasedFps ?: captureFps ?: 30f

            val isRotated = rotation == 90 || rotation == 270
            VideoMetadata(
                durationMs = max(1L, durationMs),
                width = if (isRotated) rawH else rawW,
                height = if (isRotated) rawW else rawH,
                frameRate = detectedFps.coerceIn(1f, 120f)
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun probeVideoTrackFrameRate(videoUri: Uri): Float? {
        val extractor = MediaExtractor()
        return try {
            extractor.setUriDataSource(appContext, videoUri)
            val videoTrackIndex = extractor.findVideoTrackIndex()
            if (videoTrackIndex < 0) return null

            val format = extractor.getTrackFormat(videoTrackIndex)
            if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                val fps = runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }
                    .getOrElse { runCatching { format.getFloat(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(0f) }
                if (fps in 1f..240f) return fps
            }
            extractor.selectTrack(videoTrackIndex)

            val timestampsUs = ArrayList<Long>(32)
            while (timestampsUs.size < 32) {
                val pts = extractor.sampleTime
                if (pts < 0L) break
                timestampsUs.add(pts)
                if (!extractor.advance()) break
            }

            if (timestampsUs.size >= 3) {
                timestampsUs.sort()
                val totalSpanUs = timestampsUs.last() - timestampsUs.first()
                if (totalSpanUs > 0L) {
                    val avgFrameUs = totalSpanUs.toDouble() / (timestampsUs.size - 1).toDouble()
                    val estimatedFps = (1_000_000.0 / avgFrameUs).toFloat()
                    if (estimatedFps in 1f..240f) return estimatedFps
                }
            }
            null
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    internal suspend fun trackRegionObject(
        videoUri: Uri,
        metadata: VideoMetadata,
        sampleFrameStep: Int,
        adaptShape: Boolean = false,
        existingDetections: List<PersonFrameDetection>,
        anchorDetection: PersonFrameDetection,
        onProgress: suspend (Float) -> Unit
    ): RegionFollowTracker.TrackRegionResult {
        return regionFollowTracker.trackRegion(
            videoUri = videoUri,
            durationMs = metadata.durationMs,
            videoWidth = metadata.width,
            videoHeight = metadata.height,
            videoFrameRate = metadata.frameRate,
            sampleFrameStep = sampleFrameStep,
            adaptShape = adaptShape,
            existingDetections = existingDetections,
            anchorDetection = anchorDetection,
            onProgress = onProgress
        )
    }

    suspend fun analyzeVideo(
        videoUri: Uri,
        metadata: VideoMetadata,
        sampleFrameStep: Int = 1,
        model: FaceDetectionModel = FaceDetectionModel.CENTER_FACE,
        initialPersonId: Int = 1,
        onProgress: suspend (AnalysisProgress) -> Unit
    ): List<PersonTrack> = withContext(dispatchers.io) {
        val durationMs = metadata.durationMs.coerceAtLeast(1L)
        val clampedStep = sampleFrameStep.coerceIn(
            1,
            com.opencensor.app.data.model.SampleRatePreset.maxFrameStepForVideo(metadata.frameRate)
        )
        val sampleEveryFrame = clampedStep == 1
        val effectiveIntervalMs = com.opencensor.app.data.model.SampleRatePreset.intervalMsForFrameStep(
            frameStep = clampedStep,
            videoFrameRate = metadata.frameRate
        )
        val sampleIntervalUs = effectiveIntervalMs * 1000L
        val frameAspectRatio = metadata.width.coerceAtLeast(1).toFloat() /
            metadata.height.coerceAtLeast(1).toFloat()

        val tracker = MultiPersonTracker(
            sampleIntervalMs = effectiveIntervalMs,
            frameAspectRatio = frameAspectRatio,
            initialPersonId = initialPersonId
        )
        val (extractW, extractH) = DimensionAligner.alignDimensions32(
            width = metadata.width,
            height = metadata.height,
            maxDimension = 640
        )

        var lastNotifiedPercent = 0
        processingNotifier.withSession(ProcessingMode.ANALYSIS) { sessionToken ->
            val reportProgress: suspend (AnalysisProgress) -> Unit = { progress ->
                val percent = (progress.progressFraction.coerceIn(0f, 1f) * 100f).roundToInt()
                if (percent != lastNotifiedPercent) {
                    lastNotifiedPercent = percent
                    processingNotifier.updateProgress(sessionToken, percent, ProcessingMode.ANALYSIS)
                }
                onProgress(progress)
            }

            withDetector { detector ->
                var sampledCount = 0
                var lastSampledTimestampMs = -1L
                val bestThumbnails = LinkedHashMap<Int, Pair<Float, FaceThumbnail>>()
                val sequentialExtractor = SequentialVideoFrameExtractor(appContext)

                val sequentialSuccess = cancellableRunCatching {
                    decoderCoordinator.withLock {
                        sequentialExtractor.extractFrames(
                            videoUri = videoUri,
                            extractWidth = extractW,
                            extractHeight = extractH,
                            sampleIntervalUs = sampleIntervalUs,
                            sampleEveryFrame = sampleEveryFrame,
                            sampleFrameStep = clampedStep
                        ) { frameBitmap, timestampMs, isLastFrame ->
                            val effectiveTimestampMs = if (isLastFrame) max(timestampMs, durationMs) else timestampMs
                            val detections = detector.detectFrame(
                                bitmap = frameBitmap,
                                timestampMs = effectiveTimestampMs,
                                faceModel = model
                            )
                            tracker.processFrameDetections(effectiveTimestampMs, detections) { personId, det ->
                                updateBestFaceThumbnail(bestThumbnails, personId, frameBitmap, det)
                            }
                            lastSampledTimestampMs = effectiveTimestampMs
                            sampledCount++

                            val fraction = (effectiveTimestampMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 0.99f)
                            val includeSnapshot = sampledCount == 1 || sampledCount % 4 == 0 || isLastFrame
                            reportProgress(
                                AnalysisProgress(
                                    progressFraction = fraction,
                                    partialRawTracks = if (includeSnapshot) tracker.buildRawTracks() else null,
                                    faceThumbnails = if (includeSnapshot) bestThumbnails.mapValues { it.value.second } else null
                                )
                            )
                        }
                    }
                    sampledCount > 0
                }.onFailure { err ->
                    Log.w(TAG, "Sequential extraction interrupted; falling back to retriever", err)
                }.getOrDefault(false)

                if (!sequentialSuccess) {
                    val resumeStartMs = if (lastSampledTimestampMs < 0L) {
                        0L
                    } else {
                        (lastSampledTimestampMs + effectiveIntervalMs).coerceAtMost(durationMs)
                    }
                    analyzeWithMetadataRetrieverFallback(
                        videoUri = videoUri,
                        startTimestampMs = resumeStartMs,
                        durationMs = durationMs,
                        effectiveIntervalMs = effectiveIntervalMs,
                        extractW = extractW,
                        extractH = extractH,
                        detector = detector,
                        model = model,
                        tracker = tracker,
                        bestThumbnails = bestThumbnails,
                        onProgress = reportProgress
                    )
                }

                val finalRawTracks = tracker.buildRawTracks()
                reportProgress(
                    AnalysisProgress(
                        progressFraction = 1f,
                        partialRawTracks = finalRawTracks,
                        faceThumbnails = bestThumbnails.mapValues { it.value.second }
                    )
                )
                finalRawTracks
            }
        }
    }

    private suspend fun analyzeWithMetadataRetrieverFallback(
        videoUri: Uri,
        startTimestampMs: Long = 0L,
        durationMs: Long,
        effectiveIntervalMs: Long,
        extractW: Int,
        extractH: Int,
        detector: FramePersonDetector,
        model: FaceDetectionModel = FaceDetectionModel.CENTER_FACE,
        tracker: MultiPersonTracker,
        bestThumbnails: MutableMap<Int, Pair<Float, FaceThumbnail>>,
        onProgress: suspend (AnalysisProgress) -> Unit
    ) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setUriDataSource(appContext, videoUri)
            val sampleTimestampsMs = ArrayList<Long>()
            var ts = startTimestampMs
            while (ts < durationMs) {
                sampleTimestampsMs.add(ts)
                ts += effectiveIntervalMs
            }
            if (sampleTimestampsMs.isEmpty() || sampleTimestampsMs.last() < durationMs) {
                sampleTimestampsMs.add(durationMs)
            }
            val totalSamples = sampleTimestampsMs.size

            for (sampleIdx in 0 until totalSamples) {
                currentCoroutineContext().ensureActive()
                val tsMs = sampleTimestampsMs[sampleIdx]

                val frameBitmap: Bitmap? = cancellableRunCatching {
                    retriever.decodeScaledFrameAt(
                        timestampUs = tsMs * 1000L,
                        targetWidth = extractW,
                        targetHeight = extractH,
                        allowFullFrameFallback = true
                    )
                }.getOrNull()

                if (frameBitmap != null) {
                    try {
                        val detections = detector.detectFrame(
                            bitmap = frameBitmap,
                            timestampMs = tsMs,
                            faceModel = model
                        )
                        tracker.processFrameDetections(tsMs, detections) { personId, det ->
                            updateBestFaceThumbnail(bestThumbnails, personId, frameBitmap, det)
                        }
                    } finally {
                        if (!frameBitmap.isRecycled) frameBitmap.recycle()
                    }
                }

                val fraction = (tsMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 0.99f)
                val includeSnapshot = sampleIdx == 0 || sampleIdx % 4 == 0 || sampleIdx == totalSamples - 1
                onProgress(
                    AnalysisProgress(
                        progressFraction = fraction,
                        partialRawTracks = if (includeSnapshot) tracker.buildRawTracks() else null,
                        faceThumbnails = if (includeSnapshot) bestThumbnails.mapValues { it.value.second } else null
                    )
                )
            }
        } finally {
            runCatching { retriever.release() }
        }
    }

    private companion object {
        const val TAG = "VideoAnalysisManager"
    }
}
