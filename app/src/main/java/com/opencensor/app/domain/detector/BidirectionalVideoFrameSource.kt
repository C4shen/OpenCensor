package com.opencensor.app.domain.detector

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.core.HardwareDecoderCoordinator
import com.opencensor.app.core.cancellableRunCatching
import com.opencensor.app.domain.media.DimensionAligner
import com.opencensor.app.domain.media.decodeScaledFrameAt
import com.opencensor.app.domain.media.setUriDataSource
import kotlin.math.abs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Decodes video frames for bidirectional object tracking (`forward` and `backward` in 2-second
 * chunks from an anchor timestamp) using [SequentialVideoFrameExtractor] with
 * [MediaMetadataRetriever] fallback so memory stays bounded regardless of video duration.
 */
internal class BidirectionalVideoFrameSource(
    context: Context,
    private val dispatchers: DispatcherProvider,
    private val decoderCoordinator: HardwareDecoderCoordinator
) {
    private val appContext = context.applicationContext
    private val sequentialExtractor = SequentialVideoFrameExtractor(appContext)

    data class FrameDimensionSpec(
        val width: Int,
        val height: Int
    )

    fun resolveExtractionDimensions(
        videoWidth: Int,
        videoHeight: Int,
        maxDimensionPx: Int
    ): FrameDimensionSpec {
        val (w, h) = DimensionAligner.scaleEvenDimensions(
            width = videoWidth,
            height = videoHeight,
            maxDimension = maxDimensionPx,
            minDimension = 64
        )
        return FrameDimensionSpec(width = w, height = h)
    }

    /**
     * Decodes a single frame closest to [timestampMs].
     */
    suspend fun decodeSingleFrame(
        videoUri: Uri,
        timestampMs: Long,
        dims: FrameDimensionSpec
    ): Bitmap? = withContext(dispatchers.io) {
        var result: Bitmap? = null
        cancellableRunCatching {
            decoderCoordinator.withLock {
                val startUs = (timestampMs - 80L).coerceAtLeast(0L) * 1000L
                val endUs = (timestampMs + 120L) * 1000L
                var bestDiff = Long.MAX_VALUE
                sequentialExtractor.extractFrames(
                    videoUri = videoUri,
                    extractWidth = dims.width,
                    extractHeight = dims.height,
                    sampleIntervalUs = 16_000L,
                    sampleEveryFrame = true,
                    startTimeUs = startUs,
                    endTimeUs = endUs
                ) { bitmap, ptsMs, _ ->
                    val diff = abs(ptsMs - timestampMs)
                    if (diff < bestDiff) {
                        bestDiff = diff
                        result?.recycle()
                        result = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                    }
                }
            }
        }
        return@withContext result ?: decodeSingleViaRetriever(videoUri, timestampMs, dims)
    }

    /**
     * Streams frames in chronological order for [targetTimestampsMs] (must be non-empty ascending).
     * [onFrame] returns `true` to continue or `false` to stop early.
     */
    suspend fun streamForward(
        videoUri: Uri,
        targetTimestampsMs: List<Long>,
        dims: FrameDimensionSpec,
        onFrame: suspend (bitmap: Bitmap, targetTimestampMs: Long) -> Boolean
    ) {
        if (targetTimestampsMs.isEmpty()) return
        withContext(dispatchers.io) {
            val pending = ArrayDeque(targetTimestampsMs)
            val stepMs = if (targetTimestampsMs.size >= 2) {
                abs(targetTimestampsMs[1] - targetTimestampsMs[0]).coerceAtLeast(8L)
            } else {
                100L
            }
            val earlyMatchMs = (stepMs / 2L - 1L).coerceIn(4L, FRAME_MATCH_EARLY_MS)
            val startUs = (targetTimestampsMs.first() - 60L).coerceAtLeast(0L) * 1000L
            val endUs = (targetTimestampsMs.last() + 120L) * 1000L
            var shouldStop = false
            var lastDecodedMs = Long.MIN_VALUE

            cancellableRunCatching {
                decoderCoordinator.withLock {
                    var lastEmittedPtsMs = Long.MIN_VALUE
                    sequentialExtractor.extractFrames(
                        videoUri = videoUri,
                        extractWidth = dims.width,
                        extractHeight = dims.height,
                        sampleIntervalUs = 33_000L,
                        sampleEveryFrame = true,
                        startTimeUs = startUs,
                        endTimeUs = endUs
                    ) { bitmap, ptsMs, _ ->
                        if (shouldStop || pending.isEmpty()) return@extractFrames
                        lastDecodedMs = ptsMs
                        while (pending.isNotEmpty()) {
                            val nextTarget = pending.first()
                            if (ptsMs + earlyMatchMs < nextTarget) {
                                break
                            }
                            pending.removeFirst()
                            if (ptsMs == lastEmittedPtsMs) {
                                continue
                            }
                            lastEmittedPtsMs = ptsMs
                            val keepGoing = onFrame(bitmap, nextTarget)
                            if (!keepGoing) {
                                shouldStop = true
                                pending.clear()
                                return@extractFrames
                            }
                        }
                    }
                }
            }.onFailure { err ->
                Log.w(TAG, "Forward sequential decode partial/failed at ${lastDecodedMs}ms", err)
            }

            if (!shouldStop && pending.isNotEmpty()) {
                streamWithRetriever(videoUri, pending.toList(), dims, onFrame)
            }
        }
    }

    /**
     * Streams frames in reverse chronological order for [targetTimestampsDescMs] (must be
     * non-empty descending), decoding small bounded chunks from nearest-to-anchor backward so
     * memory stays capped and early termination skips earlier video chunks cleanly.
     */
    suspend fun streamBackward(
        videoUri: Uri,
        targetTimestampsDescMs: List<Long>,
        dims: FrameDimensionSpec,
        onFrame: suspend (bitmap: Bitmap, targetTimestampMs: Long) -> Boolean
    ) {
        if (targetTimestampsDescMs.isEmpty()) return
        withContext(dispatchers.io) {
            val remaining = ArrayList(targetTimestampsDescMs)
            // Keep one MediaCodec + OffscreenGlFrameReader session alive across consecutive
            // reverse chunks so multi-second backward tracking avoids recreating EGL/MediaCodec.
            var session: SequentialVideoFrameExtractor.DecoderSession? = null
            try {
                var idx = 0
                while (idx < remaining.size) {
                    currentCoroutineContext().ensureActive()
                    val chunkEndTargetMs = remaining[idx]
                    val chunkMinFloorMs = (chunkEndTargetMs - REVERSE_CHUNK_SPAN_MS).coerceAtLeast(0L)
                    val chunkDesc = ArrayList<Long>()
                    while (
                        idx < remaining.size &&
                        remaining[idx] >= chunkMinFloorMs &&
                        chunkDesc.size < MAX_REVERSE_CHUNK_FRAMES
                    ) {
                        chunkDesc.add(remaining[idx])
                        idx++
                    }
                    val chunkAsc = chunkDesc.asReversed()
                    val stepMs = if (chunkAsc.size >= 2) {
                        abs(chunkAsc[1] - chunkAsc[0]).coerceAtLeast(8L)
                    } else {
                        100L
                    }
                    val earlyMatchMs = (stepMs / 2L - 1L).coerceIn(4L, FRAME_MATCH_EARLY_MS)
                    val captured = HashMap<Long, Bitmap>(chunkAsc.size)

                    try {
                        val startUs = (chunkAsc.first() - 60L).coerceAtLeast(0L) * 1000L
                        val endUs = (chunkAsc.last() + 120L) * 1000L
                        val pendingAsc = ArrayDeque(chunkAsc)
                        var lastEmittedPtsMs = Long.MIN_VALUE
                        cancellableRunCatching {
                            decoderCoordinator.withLock {
                                val activeSession = session ?: sequentialExtractor.openSession(
                                    videoUri = videoUri,
                                    extractWidth = dims.width,
                                    extractHeight = dims.height
                                ).also { session = it }
                                activeSession.decodeRange(
                                    sampleIntervalUs = 33_000L,
                                    sampleEveryFrame = true,
                                    startTimeUs = startUs,
                                    endTimeUs = endUs
                                ) { bitmap, ptsMs, _ ->
                                    while (pendingAsc.isNotEmpty() && ptsMs + earlyMatchMs >= pendingAsc.first()) {
                                        val targetTs = pendingAsc.removeFirst()
                                        if (ptsMs != lastEmittedPtsMs) {
                                            lastEmittedPtsMs = ptsMs
                                            captured[targetTs] = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                                        }
                                    }
                                }
                            }
                        }.onFailure {
                            runCatching { session?.close() }
                            session = null
                        }

                        var stop = false
                        for (targetTs in chunkDesc) {
                            currentCoroutineContext().ensureActive()
                            val cachedBmp = captured[targetTs]
                            val retrieverBmp = if (cachedBmp == null) {
                                decodeSingleViaRetriever(videoUri, targetTs, dims)
                            } else {
                                null
                            }
                            val bmp = cachedBmp ?: retrieverBmp
                            if (bmp != null) {
                                val keepGoing = try {
                                    onFrame(bmp, targetTs)
                                } finally {
                                    if (retrieverBmp != null && !retrieverBmp.isRecycled) {
                                        retrieverBmp.recycle()
                                    }
                                }
                                if (!keepGoing) {
                                    stop = true
                                    break
                                }
                            }
                        }
                        if (stop) break
                    } finally {
                        for (bmp in captured.values) {
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                        captured.clear()
                    }
                }
            } finally {
                runCatching { session?.close() }
            }
        }
    }

    private suspend fun decodeSingleViaRetriever(
        videoUri: Uri,
        timestampMs: Long,
        dims: FrameDimensionSpec
    ): Bitmap? {
        return cancellableRunCatching {
            decoderCoordinator.withLock {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setUriDataSource(appContext, videoUri)
                    retriever.decodeScaledFrameAt(
                        timestampUs = timestampMs * 1000L,
                        targetWidth = dims.width,
                        targetHeight = dims.height,
                        allowFullFrameFallback = true
                    )
                } finally {
                    runCatching { retriever.release() }
                }
            }
        }.getOrNull()
    }

    private suspend fun streamWithRetriever(
        videoUri: Uri,
        timestampsMs: List<Long>,
        dims: FrameDimensionSpec,
        onFrame: suspend (bitmap: Bitmap, targetTimestampMs: Long) -> Boolean
    ) {
        cancellableRunCatching {
            decoderCoordinator.withLock {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setUriDataSource(appContext, videoUri)
                    for (tsMs in timestampsMs) {
                        currentCoroutineContext().ensureActive()
                        val bmp = retriever.decodeScaledFrameAt(
                            timestampUs = tsMs * 1000L,
                            targetWidth = dims.width,
                            targetHeight = dims.height,
                            allowFullFrameFallback = true
                        ) ?: continue
                        val keepGoing = try {
                            onFrame(bmp, tsMs)
                        } finally {
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                        if (!keepGoing) break
                    }
                } finally {
                    runCatching { retriever.release() }
                }
            }
        }
    }

    private companion object {
        const val TAG = "BidirVideoFrameSource"
        const val REVERSE_CHUNK_SPAN_MS = 1_800L
        const val MAX_REVERSE_CHUNK_FRAMES = 24
        const val FRAME_MATCH_EARLY_MS = 18L
    }
}
