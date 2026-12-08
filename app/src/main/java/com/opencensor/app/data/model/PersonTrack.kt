package com.opencensor.app.data.model

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.max
import kotlinx.serialization.Serializable

@Serializable
enum class TrackKind {
    FACE,
    REGION
}

@Serializable
enum class RegionShape {
    ELLIPSE,
    RECTANGLE,
    FREEHAND
}

@Immutable
data class TrackCapabilities(
    val supportsMaskShape: Boolean,
    val usesUniformMargin: Boolean,
    val isFreehandRegion: Boolean
)

/**
 * Detected face or manual region geometry at a specific timestamp.
 */
@Immutable
@Serializable
data class PersonFrameDetection(
    val timestampMs: Long,
    val bounds: NormalizedRect,
    val confidence: Float,
    val brushMask: RegionBrushMask? = null
) {
    fun lerp(other: PersonFrameDetection, t: Float, targetTimestampMs: Long): PersonFrameDetection {
        val interpolatedBrush = RegionBrushMath.interpolateBrushMask(brushMask, other.brushMask, t)
        return PersonFrameDetection(
            timestampMs = targetTimestampMs,
            bounds = bounds.lerp(other.bounds, t),
            confidence = confidence + (other.confidence - confidence) * t,
            brushMask = interpolatedBrush
        )
    }
}

/**
 * Tracked face or user-created region across video frames with its own [CensorConfig] and keyframe list.
 */
@Immutable
@Serializable
data class PersonTrack(
    val personId: Int,
    val label: String,
    val detections: List<PersonFrameDetection>,
    val config: CensorConfig = CensorConfig(),
    val sampleIntervalMs: Long = 200L,
    val isManual: Boolean = false,
    val isUserCreated: Boolean = false,
    val kind: TrackKind = TrackKind.FACE,
    val frameAspectRatio: Float = 1f,
    val regionShape: RegionShape? = null,
    val isGapSplittingDisabled: Boolean = isUserCreated,
    val immuneToSensitivityFilter: Boolean = isManual || isUserCreated || kind == TrackKind.REGION
) {
    private val defaultMaxGapMs: Long
        get() = if (isGapSplittingDisabled) Long.MAX_VALUE else max(2200L, sampleIntervalMs * 7L)

    val capabilities: TrackCapabilities
        get() = TrackCapabilities(
            supportsMaskShape = kind == TrackKind.FACE && !isUserCreated,
            usesUniformMargin = kind == TrackKind.REGION,
            isFreehandRegion = kind == TrackKind.REGION &&
                (regionShape == RegionShape.FREEHAND || detections.any { it.brushMask != null })
        )

    /**
     * Returns the interpolated [PersonFrameDetection] at [timestampMs], or null if outside
     * the track's `[firstKeyframe .. lastKeyframe]` range.
     * Tracking is strictly disabled/hidden before the first keyframe and after the last keyframe
     * (with a tiny 28ms single-frame tolerance so paused playback on the first/last keyframe matches).
     */
    fun detectionAt(timestampMs: Long, maxGapMs: Long = defaultMaxGapMs): PersonFrameDetection? {
        if (detections.isEmpty()) return null
        val first = detections.first()
        val last = detections.last()

        if (timestampMs < first.timestampMs - KEYFRAME_TOLERANCE_MS ||
            timestampMs > last.timestampMs + KEYFRAME_TOLERANCE_MS
        ) {
            return null
        }
        if (timestampMs <= first.timestampMs) return first
        if (timestampMs >= last.timestampMs) return last

        // Binary search for surrounding keyframes
        var low = 0
        var high = detections.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val midTime = detections[mid].timestampMs
            when {
                midTime < timestampMs -> low = mid + 1
                midTime > timestampMs -> high = mid - 1
                else -> return detections[mid]
            }
        }

        val prev = detections[high.coerceAtLeast(0)]
        val next = detections[low.coerceAtMost(detections.lastIndex)]
        val gap = next.timestampMs - prev.timestampMs
        if (gap <= 0L) return prev
        if (gap > maxGapMs) {
            return when {
                timestampMs - prev.timestampMs <= KEYFRAME_TOLERANCE_MS -> prev
                next.timestampMs - timestampMs <= KEYFRAME_TOLERANCE_MS -> next
                else -> null
            }
        }

        val fraction = (timestampMs - prev.timestampMs).toFloat() / gap.toFloat()
        return prev.lerp(next, fraction, timestampMs)
    }

    /**
     * Computes the active bounding box with the configured safety margin applied at [timestampMs].
     */
    fun activeBoxAt(timestampMs: Long, maxGapMs: Long = defaultMaxGapMs): NormalizedRect? =
        activeFrameAndBoxAt(timestampMs, applySafetyMargin = true, maxGapMs = maxGapMs)?.second

    /**
     * Resolves the interpolated keyframe detection alongside safety-margin-adjusted active box so
     * callers rendering freehand brush masks get both the bounds and interpolated brush geometry.
     * For [TrackKind.REGION], area size applies uniform outward/inward padding instead of scaling.
     */
    fun activeFrameAndBoxAt(
        timestampMs: Long,
        applySafetyMargin: Boolean = true,
        maxGapMs: Long = defaultMaxGapMs
    ): Pair<PersonFrameDetection, NormalizedRect>? {
        val det = detectionAt(timestampMs, maxGapMs) ?: return null
        val baseBox = det.bounds
        if (!applySafetyMargin) return det to baseBox

        if (kind == TrackKind.REGION) {
            val mask = det.brushMask
            if (mask != null) {
                val (paddedBox, paddedMask) = RegionBrushMath.applyUniformPadding(
                    bounds = baseBox,
                    mask = mask,
                    safetyMargin = config.safetyMargin,
                    frameAspectRatio = frameAspectRatio
                ) ?: return null
                return det.copy(brushMask = paddedMask) to paddedBox
            }
            val paddedBox = baseBox.withUniformPadding(
                paddingNorm = config.safetyMargin * RegionBrushMath.REGION_PADDING_SCALE,
                frameAspectRatio = frameAspectRatio
            )
            return det to paddedBox
        }

        return det to baseBox.withSafetyMargin(config.safetyMargin)
    }

    /**
     * Returns true if this track has an explicit keyframe within [toleranceMs] of [timestampMs].
     */
    fun hasKeyframeAt(timestampMs: Long, toleranceMs: Long = KEYFRAME_TOLERANCE_MS): Boolean {
        return detections.any { abs(it.timestampMs - timestampMs) <= toleranceMs }
    }

    /**
     * Returns the timestamp of the previous keyframe strictly before `timestampMs - toleranceMs`, or null.
     */
    fun previousKeyframeTimestamp(timestampMs: Long, toleranceMs: Long = KEYFRAME_TOLERANCE_MS): Long? {
        return detections
            .lastOrNull { it.timestampMs < timestampMs - toleranceMs }
            ?.timestampMs
    }

    /**
     * Returns the timestamp of the next keyframe strictly after `timestampMs + toleranceMs`, or null.
     */
    fun nextKeyframeTimestamp(timestampMs: Long, toleranceMs: Long = KEYFRAME_TOLERANCE_MS): Long? {
        return detections
            .firstOrNull { it.timestampMs > timestampMs + toleranceMs }
            ?.timestampMs
    }

    /**
     * Returns a baseline [PersonFrameDetection] (including any [RegionBrushMask]) suitable for
     * inserting a new keyframe at [timestampMs]. Uses the interpolated detection if within
     * `[first..last]`, or the nearest endpoint keyframe if outside.
     */
    fun baselineDetectionForTimestamp(timestampMs: Long): PersonFrameDetection {
        if (detections.isEmpty()) {
            val head = NormalizedRect.DEFAULT_CENTER_FACE_BOX
            return PersonFrameDetection(
                timestampMs = timestampMs,
                bounds = head,
                confidence = 1.0f
            )
        }
        val active = detectionAt(timestampMs, maxGapMs = Long.MAX_VALUE)
        if (active != null) {
            return active.copy(timestampMs = timestampMs)
        }
        val nearest = if (timestampMs < detections.first().timestampMs) {
            detections.first()
        } else {
            detections.last()
        }
        return nearest.copy(timestampMs = timestampMs)
    }

    companion object {
        const val DEFAULT_DETECTION_SENSITIVITY = 0.70f
        const val KEYFRAME_TOLERANCE_MS = 28L
    }
}
