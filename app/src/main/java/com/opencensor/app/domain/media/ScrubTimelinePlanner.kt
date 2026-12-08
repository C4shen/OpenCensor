package com.opencensor.app.domain.media

import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.max

/**
 * Pure Kotlin scrub-timeline bucketing, coverage span merging, and priority-window scheduling math.
 */
internal const val SCRUB_TARGET_INTERVAL_MS = 500L
internal const val MIN_THUMBNAIL_COUNT = 20
internal const val MAX_THUMBNAIL_COUNT = 500
internal const val COARSE_MIN_VIDEO_DURATION_MS = 20_000L
private const val COARSE_INTERVAL_MS = 10_000L
private const val MEDIUM_INTERVAL_MS = 5_000L
private const val MAX_COARSE_SYNC_SAMPLES = 40
private const val MAX_MEDIUM_SYNC_SAMPLES = 80
internal const val FOCUS_FINE_WINDOW_MS = 25_000L

internal fun computeThumbnailStepMs(durationMs: Long): Long {
    if (durationMs <= 0L) return SCRUB_TARGET_INTERVAL_MS
    val targetCount = (durationMs / SCRUB_TARGET_INTERVAL_MS).toInt()
        .coerceIn(MIN_THUMBNAIL_COUNT, MAX_THUMBNAIL_COUNT)
    return (durationMs / (targetCount - 1).coerceAtLeast(1)).coerceAtLeast(50L)
}

internal fun computeCoarseStepMs(durationMs: Long): Long {
    if (durationMs <= 0L) return COARSE_INTERVAL_MS
    return max(COARSE_INTERVAL_MS, durationMs / MAX_COARSE_SYNC_SAMPLES)
}

internal fun computeMediumStepMs(durationMs: Long): Long {
    if (durationMs <= 0L) return MEDIUM_INTERVAL_MS
    return max(MEDIUM_INTERVAL_MS, durationMs / MAX_MEDIUM_SYNC_SAMPLES)
}

internal fun bucketIndexForTimestamp(timestampMs: Long, stepMs: Long, totalBuckets: Int): Int =
    ((timestampMs + stepMs / 2L) / stepMs).toInt().coerceIn(0, totalBuckets)

internal fun findNearestScrubThumbnail(
    thumbnails: List<ScrubThumbnail>,
    timestampMs: Long,
    maxDistanceMs: Long = Long.MAX_VALUE
): ScrubThumbnail? {
    if (thumbnails.isEmpty()) return null
    var low = 0
    var high = thumbnails.lastIndex
    while (low <= high) {
        val mid = (low + high) ushr 1
        val midVal = thumbnails[mid].timestampMs
        when {
            midVal < timestampMs -> low = mid + 1
            midVal > timestampMs -> high = mid - 1
            else -> return thumbnails[mid]
        }
    }
    val candidate = when {
        low >= thumbnails.size -> thumbnails.last()
        high < 0 -> thumbnails.first()
        else -> {
            val before = thumbnails[high]
            val after = thumbnails[low]
            if (abs(timestampMs - before.timestampMs) <= abs(after.timestampMs - timestampMs)) {
                before
            } else {
                after
            }
        }
    }
    return candidate.takeIf { abs(timestampMs - it.timestampMs) <= maxDistanceMs }
}

/**
 * Merges fine-precision scrub thumbnails into contiguous `[startMs, endMs]` time spans so priority
 * scheduling can skip regions that are already densely cached.
 */
internal fun computeFineCachedTimeSpansMs(
    fineThumbnails: List<ScrubThumbnail>,
    durationMs: Long
): List<Pair<Long, Long>> {
    if (durationMs <= 0L || fineThumbnails.isEmpty()) return emptyList()

    val stepMs = computeThumbnailStepMs(durationMs)
    val mergeGapMs = max(stepMs * 2L, 1500L)

    val spans = ArrayList<Pair<Long, Long>>()
    var spanStart = fineThumbnails.first().timestampMs.coerceIn(0L, durationMs)
    var spanEnd = spanStart

    for (i in 1 until fineThumbnails.size) {
        val ts = fineThumbnails[i].timestampMs.coerceIn(0L, durationMs)
        if (ts - spanEnd <= mergeGapMs) {
            spanEnd = ts
        } else {
            val paddedStart = if (spanStart <= mergeGapMs) 0L else spanStart
            spans.add(paddedStart to spanEnd)
            spanStart = ts
            spanEnd = ts
        }
    }

    val paddedStart = if (spanStart <= mergeGapMs) 0L else spanStart
    val paddedEnd = if (durationMs - spanEnd <= mergeGapMs) durationMs else spanEnd
    spans.add(paddedStart to paddedEnd)
    return spans
}

/**
 * Resolves the target timestamp from which fine scrub-thumbnail decoding should be prioritized for
 * [targetMs] (considering only [ScrubThumbnailPrecision.FINE] coverage so coarse skeletons do not
 * mask unrefined regions).
 */
internal fun resolvePriorityStartTimestampMs(
    thumbnails: List<ScrubThumbnail>,
    targetMs: Long,
    durationMs: Long
): Long? {
    if (durationMs <= 0L) return null
    val clampedMs = targetMs.coerceIn(0L, durationMs)
    val stepMs = computeThumbnailStepMs(durationMs)
    val maxDistanceMs = max(stepMs * 2L, 1200L)

    val fineThumbnails = thumbnails.filter { it.precision == ScrubThumbnailPrecision.FINE }
    val nearestFine = findNearestScrubThumbnail(fineThumbnails, clampedMs, maxDistanceMs)
        ?: return clampedMs

    val fineSpans = computeFineCachedTimeSpansMs(fineThumbnails, durationMs)
    val containingSpan = fineSpans.firstOrNull { (startMs, endMs) ->
        nearestFine.timestampMs in startMs..endMs
    }
    val blockEndMs = containingSpan?.second ?: nearestFine.timestampMs
    if (blockEndMs >= durationMs - maxDistanceMs) {
        return null
    }
    return (blockEndMs + stepMs).coerceAtMost(durationMs)
}

internal object ScrubTimelinePlanner {

    fun findMissingFineBucketRuns(
        bucketMap: TreeMap<Int, ScrubThumbnail>,
        startBucket: Int,
        endBucket: Int,
        lastValidBucket: Int
    ): List<IntRange> {
        if (startBucket > endBucket) return emptyList()
        val runs = ArrayList<IntRange>()
        var cursor = startBucket
        while (cursor <= endBucket) {
            while (cursor <= endBucket && bucketMap[cursor]?.precision == ScrubThumbnailPrecision.FINE) {
                cursor++
            }
            if (cursor > endBucket) break
            val runStart = cursor
            while (cursor <= endBucket && bucketMap[cursor]?.precision != ScrubThumbnailPrecision.FINE) {
                cursor++
            }
            val runEnd = cursor - 1
            // Skip isolated 1-bucket interior holes caused by frame-timestamp rounding jitter
            val isSingleInteriorHole = (runStart == runEnd) && runStart > 0 && runEnd < lastValidBucket
            if (!isSingleInteriorHole) {
                runs.add(runStart..runEnd)
            }
        }
        return runs
    }

    fun buildUncachedSyncTargets(
        durationMs: Long,
        anchorMs: Long,
        intervalMs: Long,
        toleranceMs: Long,
        hasNear: (Long, Long) -> Boolean
    ): List<Long> {
        val endMarginMs = (durationMs - 120L).coerceAtLeast(0L)
        val gridTargets = ArrayList<Long>()
        var t = 0L
        while (t < endMarginMs) {
            gridTargets.add(t)
            t += intervalMs
        }
        if (gridTargets.isEmpty() || endMarginMs - gridTargets.last() > toleranceMs) {
            gridTargets.add(endMarginMs)
        }

        val ordered = ArrayList<Long>(gridTargets.size + 1)
        if (!hasNear(anchorMs, toleranceMs)) {
            ordered.add(anchorMs)
        }
        for (target in gridTargets) {
            if (target >= anchorMs && !hasNear(target, toleranceMs)) {
                ordered.add(target)
            }
        }
        for (target in gridTargets) {
            if (target < anchorMs && !hasNear(target, toleranceMs)) {
                ordered.add(target)
            }
        }
        return ordered
    }
}
