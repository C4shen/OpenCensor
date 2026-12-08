package com.opencensor.app.domain.detector

import android.content.Context
import android.graphics.Bitmap
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.core.HardwareDecoderCoordinator
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.service.ProcessingNotifier
import com.opencensor.app.service.VideoProcessingForegroundService.ProcessingMode
import com.opencensor.app.service.withSession
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Coordinates bidirectional configurable-fps ("Follow object") tracking for [TrackKind.REGION] items:
 * - Default mode for geometric and freehand regions uses [OpenCvKeypointBoxTracker] (Pyramidal LK
 *   optical flow), carrying any drawn [RegionBrushMask] across keypoint-tracked boxes.
 * - Optional `adaptShape` mode for drawn (`brushMask != null`) regions pairs [OpenCvKeypointBoxTracker]
 *   with [MediaPipeInteractiveSegmenterTracker] (`magic_touch.tflite` inside the KLT-predicted ROI),
 *   adjusting both silhouette mask and tight box per frame with an area/center drift guard.
 *
 * Strictly stays inside existing surrounding keyframes and stops in each direction as soon as the
 * object loses visibility.
 */
internal class RegionFollowTracker(
    context: Context,
    private val dispatchers: DispatcherProvider,
    private val decoderCoordinator: HardwareDecoderCoordinator,
    private val processingNotifier: ProcessingNotifier
) {
    private val appContext = context.applicationContext
    private val frameSource = BidirectionalVideoFrameSource(
        context = appContext,
        dispatchers = dispatchers,
        decoderCoordinator = decoderCoordinator
    )

    data class TrackRegionResult(
        val anchorDetection: PersonFrameDetection,
        val trackedDetections: List<PersonFrameDetection>,
        val lowerBoundExclusiveMs: Long?,
        val upperBoundExclusiveMs: Long?
    )

    suspend fun trackRegion(
        videoUri: android.net.Uri,
        durationMs: Long,
        videoWidth: Int,
        videoHeight: Int,
        videoFrameRate: Float,
        sampleFrameStep: Int,
        adaptShape: Boolean = false,
        existingDetections: List<PersonFrameDetection>,
        anchorDetection: PersonFrameDetection,
        onProgress: suspend (Float) -> Unit
    ): TrackRegionResult = withContext(dispatchers.io) {
        val safeDuration = durationMs.coerceAtLeast(1L)
        val safeAspect = videoWidth.coerceAtLeast(1).toFloat() / videoHeight.coerceAtLeast(1).toFloat()
        val intervalMs = RegionFollowMath.intervalMsForFrameStep(
            frameStep = sampleFrameStep,
            videoFrameRate = videoFrameRate
        )
        val plan = RegionFollowMath.buildTimestampPlan(
            detections = existingDetections,
            anchorTimestampMs = anchorDetection.timestampMs,
            durationMs = safeDuration,
            intervalMs = intervalMs
        )
        val exactAnchor = anchorDetection.copy(
            timestampMs = plan.anchorTimestampMs,
            confidence = 1.0f
        )

        val totalSteps = plan.backwardTimestampsMs.size + plan.forwardTimestampsMs.size
        if (totalSteps == 0) {
            onProgress(1f)
            return@withContext TrackRegionResult(
                anchorDetection = exactAnchor,
                trackedDetections = emptyList(),
                lowerBoundExclusiveMs = plan.lowerBoundExclusiveMs,
                upperBoundExclusiveMs = plan.upperBoundExclusiveMs
            )
        }

        val useSegmentation = adaptShape && exactAnchor.brushMask != null
        val dims = frameSource.resolveExtractionDimensions(videoWidth, videoHeight, OPENCV_DECODE_MAX_DIM)

        var lastNotifiedPercent = 0
        processingNotifier.withSession(ProcessingMode.ANALYSIS) { sessionToken ->
            suspend fun report(completedSteps: Int) {
                val frac = (completedSteps.toFloat() / totalSteps.toFloat()).coerceIn(0f, 0.99f)
                val pct = (frac * 100f).roundToInt()
                if (pct != lastNotifiedPercent) {
                    lastNotifiedPercent = pct
                    processingNotifier.updateProgress(sessionToken, pct, ProcessingMode.ANALYSIS)
                }
                onProgress(frac)
            }

            var anchorBitmap: Bitmap? = null
            try {
                anchorBitmap = frameSource.decodeSingleFrame(videoUri, plan.anchorTimestampMs, dims)
                    ?: return@withSession TrackRegionResult(
                        anchorDetection = exactAnchor,
                        trackedDetections = emptyList(),
                        lowerBoundExclusiveMs = plan.lowerBoundExclusiveMs,
                        upperBoundExclusiveMs = plan.upperBoundExclusiveMs
                    )

                val tracked = if (useSegmentation) {
                    trackDrawnWithKltAndSegmenter(
                        videoUri = videoUri,
                        dims = dims,
                        frameAspectRatio = safeAspect,
                        anchorBitmap = anchorBitmap,
                        anchorDetection = exactAnchor,
                        backwardTimestampsMs = plan.backwardTimestampsMs,
                        forwardTimestampsMs = plan.forwardTimestampsMs,
                        onStepCompleted = ::report
                    )
                } else {
                    trackBoxWithOpenCv(
                        videoUri = videoUri,
                        dims = dims,
                        frameAspectRatio = safeAspect,
                        anchorBitmap = anchorBitmap,
                        anchorDetection = exactAnchor,
                        backwardTimestampsMs = plan.backwardTimestampsMs,
                        forwardTimestampsMs = plan.forwardTimestampsMs,
                        onStepCompleted = ::report
                    )
                }

                onProgress(1f)
                TrackRegionResult(
                    anchorDetection = exactAnchor,
                    trackedDetections = tracked.sortedBy { it.timestampMs },
                    lowerBoundExclusiveMs = plan.lowerBoundExclusiveMs,
                    upperBoundExclusiveMs = plan.upperBoundExclusiveMs
                )
            } finally {
                anchorBitmap?.let { bmp -> if (!bmp.isRecycled) bmp.recycle() }
            }
        }
    }

    private suspend fun trackBoxWithOpenCv(
        videoUri: android.net.Uri,
        dims: BidirectionalVideoFrameSource.FrameDimensionSpec,
        frameAspectRatio: Float,
        anchorBitmap: Bitmap,
        anchorDetection: PersonFrameDetection,
        backwardTimestampsMs: List<Long>,
        forwardTimestampsMs: List<Long>,
        onStepCompleted: suspend (Int) -> Unit
    ): List<PersonFrameDetection> {
        val anchorMask = anchorDetection.brushMask
        val backwardOut = trackDirectionWithKlt(
            videoUri = videoUri,
            dims = dims,
            frameAspectRatio = frameAspectRatio,
            anchorBitmap = anchorBitmap,
            anchorDetection = anchorDetection,
            timestampsMs = backwardTimestampsMs,
            forward = false,
            initialCompleted = 0,
            onStepCompleted = onStepCompleted
        ) { _, _, step ->
            val det = step.detection
            if (anchorMask != null) det.copy(brushMask = anchorMask) else det
        }

        val forwardOut = trackDirectionWithKlt(
            videoUri = videoUri,
            dims = dims,
            frameAspectRatio = frameAspectRatio,
            anchorBitmap = anchorBitmap,
            anchorDetection = anchorDetection,
            timestampsMs = forwardTimestampsMs,
            forward = true,
            initialCompleted = backwardTimestampsMs.size,
            onStepCompleted = onStepCompleted
        ) { _, _, step ->
            val det = step.detection
            if (anchorMask != null) det.copy(brushMask = anchorMask) else det
        }

        return backwardOut + forwardOut
    }

    private suspend fun trackDrawnWithKltAndSegmenter(
        videoUri: android.net.Uri,
        dims: BidirectionalVideoFrameSource.FrameDimensionSpec,
        frameAspectRatio: Float,
        anchorBitmap: Bitmap,
        anchorDetection: PersonFrameDetection,
        backwardTimestampsMs: List<Long>,
        forwardTimestampsMs: List<Long>,
        onStepCompleted: suspend (Int) -> Unit
    ): List<PersonFrameDetection> {
        val anchorForegroundArea = RegionFollowMath.estimateMaskNormalizedArea(
            box = anchorDetection.bounds,
            mask = anchorDetection.brushMask
        )
        val initialPolylines = RegionFollowMath.extractInitialInteriorScribble(
            anchorBox = anchorDetection.bounds,
            mask = anchorDetection.brushMask,
            frameAspectRatio = frameAspectRatio
        )
        var revisionCounter = (System.nanoTime() ushr 4).coerceAtLeast(1_000_000L)

        MediaPipeInteractiveSegmenterTracker(appContext).use { segmenter ->
            suspend fun trackAdaptiveDirection(
                timestampsMs: List<Long>,
                forward: Boolean,
                initialCompleted: Int
            ): List<PersonFrameDetection> {
                var currentMask = anchorDetection.brushMask
                var currentPolylines = initialPolylines
                return trackDirectionWithKlt(
                    videoUri = videoUri,
                    dims = dims,
                    frameAspectRatio = frameAspectRatio,
                    anchorBitmap = anchorBitmap,
                    anchorDetection = anchorDetection,
                    timestampsMs = timestampsMs,
                    forward = forward,
                    initialCompleted = initialCompleted,
                    onStepCompleted = onStepCompleted
                ) { tracker, bmp, kltStep ->
                    val advected = RegionFollowMath.advectPromptScribble(
                        polylines = currentPolylines,
                        motionPairs = kltStep.motionPairs,
                        prevBox = kltStep.prevBoxUsed,
                        nextBox = kltStep.detection.bounds,
                        frameAspectRatio = frameAspectRatio
                    )
                    currentPolylines = advected
                    val segmented = segmenter.segmentInRoi(
                        frameBitmap = bmp,
                        expectedBox = kltStep.detection.bounds,
                        previousMask = currentMask,
                        frameAspectRatio = frameAspectRatio,
                        revisionId = revisionCounter++,
                        promptPolylines = advected,
                        anchorForegroundArea = anchorForegroundArea
                    )
                    if (segmented != null) {
                        val (segBox, segMask) = segmented
                        currentMask = segMask
                        currentPolylines = RegionFollowMath.recenterPromptScribbleInMask(
                            polylines = advected,
                            segBox = segBox,
                            segMask = segMask,
                            frameAspectRatio = frameAspectRatio
                        )
                        tracker.updateValidatedRegion(segBox, segMask)
                        kltStep.detection.copy(bounds = segBox, brushMask = segMask)
                    } else {
                        kltStep.detection.copy(brushMask = currentMask)
                    }
                }
            }

            val backwardOut = trackAdaptiveDirection(backwardTimestampsMs, forward = false, initialCompleted = 0)
            val forwardOut = trackAdaptiveDirection(
                forwardTimestampsMs,
                forward = true,
                initialCompleted = backwardTimestampsMs.size
            )
            return backwardOut + forwardOut
        }
    }

    private suspend fun trackDirectionWithKlt(
        videoUri: android.net.Uri,
        dims: BidirectionalVideoFrameSource.FrameDimensionSpec,
        frameAspectRatio: Float,
        anchorBitmap: Bitmap,
        anchorDetection: PersonFrameDetection,
        timestampsMs: List<Long>,
        forward: Boolean,
        initialCompleted: Int,
        onStepCompleted: suspend (Int) -> Unit,
        transformStep: (OpenCvKeypointBoxTracker, Bitmap, OpenCvKeypointBoxTracker.KltTrackStep) -> PersonFrameDetection
    ): List<PersonFrameDetection> {
        if (timestampsMs.isEmpty()) return emptyList()
        val out = ArrayList<PersonFrameDetection>(timestampsMs.size)
        var completed = initialCompleted
        val tracker = OpenCvKeypointBoxTracker()
        try {
            val initialized = tracker.initialize(
                anchorBitmap = anchorBitmap,
                anchorBox = anchorDetection.bounds,
                anchorTimestampMs = anchorDetection.timestampMs,
                anchorMask = anchorDetection.brushMask,
                frameAspectRatio = frameAspectRatio
            )
            if (initialized) {
                val streamBlock: suspend (Bitmap, Long) -> Boolean = { bmp, tsMs ->
                    currentCoroutineContext().ensureActive()
                    val step = tracker.stepWithFlow(bmp, tsMs)
                    completed++
                    onStepCompleted(completed)
                    if (step != null) {
                        out.add(transformStep(tracker, bmp, step))
                        true
                    } else {
                        false
                    }
                }
                if (forward) {
                    frameSource.streamForward(videoUri, timestampsMs, dims, streamBlock)
                } else {
                    frameSource.streamBackward(videoUri, timestampsMs, dims, streamBlock)
                }
            }
        } finally {
            tracker.release()
        }
        onStepCompleted(initialCompleted + timestampsMs.size)
        return if (forward) out else out.asReversed()
    }

    private companion object {
        const val OPENCV_DECODE_MAX_DIM = 640
    }
}
