package com.opencensor.app.domain.media

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Immutable
import com.opencensor.app.core.DefaultDispatcherProvider
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.domain.detector.SequentialVideoFrameExtractor
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * A preview-resolution decoded video frame keyed by its exact presentation timestamp for instant
 * forward/backward single-frame stepping without flushing [androidx.media3.exoplayer.ExoPlayer]'s GOP.
 */
@Immutable
data class PlayheadFrame(
    val timestampMs: Long,
    val bitmap: Bitmap
)

internal sealed interface PlayheadStepLookup {
    data class Hit(
        val frame: PlayheadFrame,
        val remainingForward: Int,
        val remainingBackward: Int,
        val earliestMs: Long,
        val latestMs: Long
    ) : PlayheadStepLookup

    data object CacheMiss : PlayheadStepLookup
}

internal const val PLAYHEAD_FRAME_RADIUS = 5
internal const val PLAYHEAD_MAX_CACHED_FRAMES = 17
internal const val PLAYHEAD_REFILL_THRESHOLD = 3

/**
 * Thread-safe sliding window holding decoded [PlayheadFrame]s around the active paused playhead.
 */
internal class PlayheadFrameBuffer {
    private val lock = Any()
    private val framesByPts = TreeMap<Long, PlayheadFrame>()

    fun clear() {
        synchronized(lock) {
            framesByPts.clear()
        }
    }

    fun hasCoverageAround(
        centerMs: Long,
        frameDurationMs: Long,
        durationMs: Long
    ): Boolean = synchronized(lock) {
        if (framesByPts.isEmpty()) return false
        val firstTs = framesByPts.firstKey()
        val lastTs = framesByPts.lastKey()
        val nearCenter = framesByPts.keys.any { abs(it - centerMs) <= max(frameDurationMs * 2L, 80L) }
        if (!nearCenter) return false
        val coversBackward = centerMs <= frameDurationMs * 2L || firstTs <= centerMs - frameDurationMs
        val coversForward = centerMs >= durationMs - frameDurationMs * 2L || lastTs >= centerMs + frameDurationMs
        coversBackward && coversForward
    }

    fun merge(newFrames: List<PlayheadFrame>, anchorMs: Long) {
        if (newFrames.isEmpty()) return
        synchronized(lock) {
            for (frame in newFrames) {
                val floorKey = framesByPts.floorKey(frame.timestampMs)
                val ceilKey = framesByPts.ceilingKey(frame.timestampMs)
                val existingCloseKey = when {
                    floorKey != null && abs(frame.timestampMs - floorKey) <= 8L -> floorKey
                    ceilKey != null && abs(ceilKey - frame.timestampMs) <= 8L -> ceilKey
                    else -> null
                }
                if (existingCloseKey != null) {
                    framesByPts.remove(existingCloseKey)
                }
                framesByPts[frame.timestampMs] = frame
            }

            while (framesByPts.size > PLAYHEAD_MAX_CACHED_FRAMES) {
                val first = framesByPts.firstKey()
                val last = framesByPts.lastKey()
                if (abs(first - anchorMs) >= abs(last - anchorMs)) {
                    framesByPts.remove(first)
                } else {
                    framesByPts.remove(last)
                }
            }
        }
    }

    fun findStepTarget(
        currentMs: Long,
        direction: Int,
        frameDurationMs: Long,
        durationMs: Long
    ): PlayheadStepLookup = synchronized(lock) {
        if (framesByPts.isEmpty()) return PlayheadStepLookup.CacheMiss

        val sorted = framesByPts.values.toList()
        var nearestIdx = 0
        var bestDiff = abs(sorted[0].timestampMs - currentMs)
        for (i in 1 until sorted.size) {
            val diff = abs(sorted[i].timestampMs - currentMs)
            if (diff < bestDiff) {
                bestDiff = diff
                nearestIdx = i
            }
        }

        val maxAnchorDiff = max(frameDurationMs * 2L, 80L)
        if (bestDiff > maxAnchorDiff) {
            return PlayheadStepLookup.CacheMiss
        }

        val nearestTs = sorted[nearestIdx].timestampMs
        val targetIdx = if (direction >= 0) {
            if (nearestTs > currentMs + 8L) nearestIdx else nearestIdx + 1
        } else {
            if (nearestTs + 8L < currentMs) nearestIdx else nearestIdx - 1
        }

        val resolvedIdx = when {
            targetIdx < 0 -> {
                if (currentMs <= 8L || sorted.first().timestampMs <= frameDurationMs / 2L) {
                    0
                } else {
                    return PlayheadStepLookup.CacheMiss
                }
            }

            targetIdx >= sorted.size -> {
                if (currentMs >= durationMs - 8L || sorted.last().timestampMs >= durationMs - frameDurationMs / 2L) {
                    sorted.lastIndex
                } else {
                    return PlayheadStepLookup.CacheMiss
                }
            }

            else -> targetIdx
        }

        PlayheadStepLookup.Hit(
            frame = sorted[resolvedIdx],
            remainingForward = sorted.lastIndex - resolvedIdx,
            remainingBackward = resolvedIdx,
            earliestMs = sorted.first().timestampMs,
            latestMs = sorted.last().timestampMs
        )
    }
}

/**
 * Decodes every frame inside a short `[windowStartMs, windowEndMs]` slice in one sequential pass
 * using [SequentialVideoFrameExtractor].
 */
internal object PlayheadFrameWindowDecoder {

    private const val MAX_PLAYHEAD_FRAME_SIDE_PX = 960

    suspend fun decodeWindow(
        context: Context,
        uri: Uri,
        videoWidth: Int,
        videoHeight: Int,
        durationMs: Long,
        windowStartMs: Long,
        windowEndMs: Long,
        dispatchers: DispatcherProvider = DefaultDispatcherProvider
    ): List<PlayheadFrame> {
        if (durationMs <= 0L || windowEndMs < windowStartMs) return emptyList()

        val (dstW, dstH) = DimensionAligner.scaleEvenDimensions(
            width = videoWidth,
            height = videoHeight,
            maxDimension = MAX_PLAYHEAD_FRAME_SIDE_PX,
            minDimension = 64
        )

        val decoded = ArrayList<PlayheadFrame>(PLAYHEAD_FRAME_RADIUS * 2 + 3)
        return withContext(dispatchers.io) {
            try {
                val extractor = SequentialVideoFrameExtractor(context.applicationContext)
                extractor.extractFrames(
                    videoUri = uri,
                    extractWidth = dstW,
                    extractHeight = dstH,
                    sampleIntervalUs = 1_000L,
                    sampleEveryFrame = true,
                    startTimeUs = windowStartMs.coerceAtLeast(0L) * 1000L,
                    endTimeUs = windowEndMs.coerceAtMost(durationMs) * 1000L
                ) { frameBitmap, timestampMs, _ ->
                    val copy = frameBitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return@extractFrames
                    decoded.add(
                        PlayheadFrame(
                            timestampMs = timestampMs.coerceIn(0L, durationMs),
                            bitmap = copy
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Return whatever frames were captured cleanly; callers fall back gracefully if empty.
            }
            decoded
        }
    }
}
