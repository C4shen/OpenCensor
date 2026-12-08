package com.opencensor.app.domain.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.Immutable
import com.opencensor.app.core.DefaultDispatcherProvider
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.domain.detector.SequentialVideoFrameExtractor
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Granularity tier at which a [ScrubThumbnail] was decoded. Higher tiers automatically supersede
 * lower tiers in the same timeline bucket.
 */
enum class ScrubThumbnailPrecision {
    COARSE,
    MEDIUM,
    FINE
}

/**
 * A super-low-resolution cached frame used for instant timeline scrub previews.
 */
@Immutable
data class ScrubThumbnail(
    val timestampMs: Long,
    val bitmap: Bitmap,
    val precision: ScrubThumbnailPrecision = ScrubThumbnailPrecision.FINE
)

/**
 * Stateful background extraction session keeping progressive COARSE -> MEDIUM -> FINE scrub
 * decoding decoupled into concise, readable phases without nested closure capture sprawl.
 */
private class ScrubExtractionSession(
    private val context: Context,
    private val uri: Uri,
    private val durationMs: Long,
    private val dstW: Int,
    private val dstH: Int,
    private val anchorMs: Long,
    existingThumbnails: List<ScrubThumbnail>,
    private val onDecodeCursorMs: (Long) -> Unit,
    private val onBatchReady: (List<ScrubThumbnail>) -> Unit
) {
    val stepMs = computeThumbnailStepMs(durationMs)
    private val sampleIntervalUs = stepMs * 1000L
    val totalBuckets = ((durationMs + stepMs / 2L) / stepMs).toInt().coerceAtLeast(1)
    private val anchorBucket = bucketIndexForTimestamp(anchorMs, stepMs, totalBuckets)

    private val bucketMap = TreeMap<Int, ScrubThumbnail>().apply {
        for (existing in existingThumbnails) {
            val bucket = bucketIndexForTimestamp(existing.timestampMs, stepMs, totalBuckets)
            put(bucket, existing)
        }
    }

    private val extractor = SequentialVideoFrameExtractor(context)
    private var newlyDecoded = 0

    val thumbnailCount: Int get() = bucketMap.size

    suspend fun run(): Boolean {
        var extractionSucceeded = true
        if (durationMs > COARSE_MIN_VIDEO_DURATION_MS) {
            extractSyncPass(
                intervalMs = computeCoarseStepMs(durationMs),
                precision = ScrubThumbnailPrecision.COARSE
            )

            val focusEndBucket = bucketIndexForTimestamp(
                timestampMs = anchorMs + FOCUS_FINE_WINDOW_MS,
                stepMs = stepMs,
                totalBuckets = totalBuckets
            ).coerceIn(anchorBucket, totalBuckets)

            val focusRuns = ScrubTimelinePlanner.findMissingFineBucketRuns(
                bucketMap = bucketMap,
                startBucket = anchorBucket,
                endBucket = focusEndBucket,
                lastValidBucket = totalBuckets
            )
            if (!extractFineRuns(focusRuns, trimFirstToAnchor = true)) {
                extractionSucceeded = false
            }
            emitBatchIfDecoded()

            extractSyncPass(
                intervalMs = computeMediumStepMs(durationMs),
                precision = ScrubThumbnailPrecision.MEDIUM
            )

            if (extractionSucceeded) {
                val forwardRuns = if (focusEndBucket < totalBuckets) {
                    ScrubTimelinePlanner.findMissingFineBucketRuns(
                        bucketMap, focusEndBucket + 1, totalBuckets, totalBuckets
                    )
                } else {
                    emptyList()
                }
                val backfillRuns = if (anchorBucket > 0) {
                    ScrubTimelinePlanner.findMissingFineBucketRuns(
                        bucketMap, 0, anchorBucket - 1, totalBuckets
                    )
                } else {
                    emptyList()
                }
                extractionSucceeded = extractFineRuns(
                    runs = forwardRuns + backfillRuns,
                    trimFirstToAnchor = false
                )
            }
        } else {
            val forwardRuns = ScrubTimelinePlanner.findMissingFineBucketRuns(
                bucketMap, anchorBucket, totalBuckets, totalBuckets
            )
            val backfillRuns = if (anchorBucket > 0) {
                ScrubTimelinePlanner.findMissingFineBucketRuns(
                    bucketMap, 0, anchorBucket - 1, totalBuckets
                )
            } else {
                emptyList()
            }
            extractionSucceeded = extractFineRuns(
                runs = forwardRuns + backfillRuns,
                trimFirstToAnchor = true
            )
        }

        emitBatchIfDecoded()
        return extractionSucceeded && bucketMap.size >= 2
    }

    suspend fun runRetrieverFallback() {
        val count = min(
            (durationMs / SCRUB_TARGET_INTERVAL_MS).toInt().coerceIn(MIN_THUMBNAIL_COUNT, MAX_THUMBNAIL_COUNT),
            FALLBACK_MAX_SAMPLES
        )
        val endMarginMs = (durationMs - 80L).coerceAtLeast(0L)
        val retriever = MediaMetadataRetriever()
        var fallbackDecoded = 0

        try {
            retriever.setUriDataSource(context, uri)
            val allTimestamps = (0 until count).map { i ->
                if (count <= 1) 0L else (endMarginMs * i) / (count - 1)
            }
            val orderedTimestamps = allTimestamps.filter { it >= anchorMs } + allTimestamps.filter { it < anchorMs }

            for (timestampMs in orderedTimestamps) {
                currentCoroutineContext().ensureActive()
                val bucket = bucketIndexForTimestamp(timestampMs, stepMs, totalBuckets)
                if (bucketMap.containsKey(bucket)) continue

                val rawBitmap = runCatching {
                    retriever.decodeScaledFrameAt(
                        timestampUs = timestampMs * 1000L,
                        targetWidth = dstW,
                        targetHeight = dstH,
                        allowFullFrameFallback = true
                    )
                }.getOrNull() ?: continue

                if (storeDecodedFrame(bucket, timestampMs, rawBitmap, ScrubThumbnailPrecision.COARSE)) {
                    fallbackDecoded++
                    if (fallbackDecoded <= 2 || fallbackDecoded % BATCH_EMIT_SIZE == 0) {
                        onBatchReady(bucketMap.values.toList())
                    }
                }
                if (!rawBitmap.isRecycled) {
                    rawBitmap.recycle()
                }
            }
            if (bucketMap.isNotEmpty()) {
                onBatchReady(bucketMap.values.toList())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (bucketMap.isNotEmpty()) {
                onBatchReady(bucketMap.values.toList())
            }
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun storeDecodedFrame(
        bucket: Int,
        effectiveTs: Long,
        frameBitmap: Bitmap,
        precision: ScrubThumbnailPrecision
    ): Boolean {
        val existing = bucketMap[bucket]
        if (existing != null && precision.ordinal <= existing.precision.ordinal) {
            return false
        }
        val thumbBitmap = frameBitmap.copy(Bitmap.Config.RGB_565, false) ?: return false
        bucketMap[bucket] = ScrubThumbnail(
            timestampMs = effectiveTs,
            bitmap = thumbBitmap,
            precision = precision
        )
        return true
    }

    private fun hasThumbnailNear(targetMs: Long, toleranceMs: Long): Boolean {
        val minBucket = ((targetMs - toleranceMs).coerceAtLeast(0L) / stepMs).toInt()
        val maxBucket = (((targetMs + toleranceMs + stepMs) / stepMs).toInt()).coerceAtLeast(minBucket)
        return bucketMap.subMap(minBucket, true, maxBucket, true).values.any {
            abs(it.timestampMs - targetMs) <= toleranceMs
        }
    }

    private fun emitBatchIfDecoded() {
        if (newlyDecoded > 0) {
            onBatchReady(bucketMap.values.toList())
        }
    }

    private suspend fun extractSyncPass(intervalMs: Long, precision: ScrubThumbnailPrecision) {
        val toleranceMs = (intervalMs * 2L) / 5L
        val targets = ScrubTimelinePlanner.buildUncachedSyncTargets(
            durationMs = durationMs,
            anchorMs = anchorMs,
            intervalMs = intervalMs,
            toleranceMs = toleranceMs,
            hasNear = ::hasThumbnailNear
        )
        if (targets.isEmpty()) return

        var passCount = 0
        try {
            extractor.extractSyncFramesAtTimestamps(
                videoUri = uri,
                extractWidth = dstW,
                extractHeight = dstH,
                targetTimestampsMs = targets
            ) { frameBitmap, timestampMs ->
                val bucket = bucketIndexForTimestamp(timestampMs, stepMs, totalBuckets)
                if (storeDecodedFrame(bucket, timestampMs, frameBitmap, precision)) {
                    newlyDecoded++
                    passCount++
                    if (passCount <= 2 || passCount % 3 == 0) {
                        onBatchReady(bucketMap.values.toList())
                    }
                }
            }
            if (passCount > 0) {
                onBatchReady(bucketMap.values.toList())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Continue gracefully to sequential extraction
        }
    }

    private suspend fun extractFineRuns(runs: List<IntRange>, trimFirstToAnchor: Boolean): Boolean {
        var isFirstRun = trimFirstToAnchor
        for (run in runs) {
            val rangeStartMs = if (isFirstRun && run.first == anchorBucket) {
                anchorMs.coerceAtMost((durationMs - stepMs).coerceAtLeast(0L))
            } else {
                run.first * stepMs
            }
            isFirstRun = false
            val rangeEndMs = if (run.last >= totalBuckets - 1) {
                null
            } else {
                ((run.last + 1) * stepMs).coerceAtMost(durationMs)
            }
            if (!extractFineRange(rangeStartMs, rangeEndMs)) {
                return false
            }
        }
        return true
    }

    private suspend fun extractFineRange(rangeStartMs: Long, rangeEndMs: Long?): Boolean {
        return try {
            extractor.extractFrames(
                videoUri = uri,
                extractWidth = dstW,
                extractHeight = dstH,
                sampleIntervalUs = sampleIntervalUs,
                sampleEveryFrame = false,
                startTimeUs = rangeStartMs * 1000L,
                endTimeUs = rangeEndMs?.times(1000L) ?: Long.MAX_VALUE
            ) { frameBitmap, timestampMs, isLastFrame ->
                val effectiveTs = if (isLastFrame) maxOf(timestampMs, durationMs) else timestampMs
                onDecodeCursorMs(effectiveTs)
                val bucket = bucketIndexForTimestamp(effectiveTs, stepMs, totalBuckets)
                if (storeDecodedFrame(bucket, effectiveTs, frameBitmap, ScrubThumbnailPrecision.FINE)) {
                    newlyDecoded++
                    if (newlyDecoded <= 2 || newlyDecoded % BATCH_EMIT_SIZE == 0) {
                        onBatchReady(bucketMap.values.toList())
                    }
                }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val FALLBACK_MAX_SAMPLES = 24
        private const val BATCH_EMIT_SIZE = 4
    }
}

/**
 * Extracts ultra-low-resolution (`max 160px`, `RGB_565`) thumbnails across the video timeline
 * in progressive COARSE -> MEDIUM -> FINE passes, prioritizing the user's current playhead region.
 */
internal object ScrubThumbnailGenerator {

    private const val MAX_THUMBNAIL_SIDE_PX = 160

    suspend fun generateThumbnails(
        context: Context,
        uri: Uri,
        durationMs: Long,
        videoWidth: Int,
        videoHeight: Int,
        startTimestampMs: Long = 0L,
        existingThumbnails: List<ScrubThumbnail> = emptyList(),
        dispatchers: DispatcherProvider = DefaultDispatcherProvider,
        onDecodeCursorMs: (Long) -> Unit = {},
        onBatchReady: (List<ScrubThumbnail>) -> Unit
    ): Boolean {
        if (durationMs <= 0L) return false

        val (dstW, dstH) = DimensionAligner.scaleEvenDimensions(
            width = videoWidth,
            height = videoHeight,
            maxDimension = MAX_THUMBNAIL_SIDE_PX,
            minDimension = 32
        )

        return withContext(dispatchers.io) {
            val session = ScrubExtractionSession(
                context = context.applicationContext,
                uri = uri,
                durationMs = durationMs,
                dstW = dstW,
                dstH = dstH,
                anchorMs = startTimestampMs.coerceIn(0L, durationMs),
                existingThumbnails = existingThumbnails,
                onDecodeCursorMs = onDecodeCursorMs,
                onBatchReady = onBatchReady
            )
            if (!session.run()) {
                session.runRetrieverFallback()
            }
            session.thumbnailCount > 0
        }
    }
}
