package com.opencensor.app.ui

import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionBrushMask
import com.opencensor.app.data.model.RegionShape
import com.opencensor.app.data.model.TrackKind
import kotlin.math.abs

/**
 * Pure keyframe, manual face, and manual/freehand region editing operations operating on [PersonTrack] lists.
 */
internal object KeyframeTrackEditor {

    fun createManualTrack(
        personId: Int,
        label: String,
        timestampMs: Long,
        kind: TrackKind = TrackKind.FACE,
        maskShape: MaskShape = MaskShape.ELLIPSE,
        safetyMargin: Float = if (kind == TrackKind.REGION) 0f else 0.30f,
        initialBounds: NormalizedRect = NormalizedRect.DEFAULT_CENTER_FACE_BOX,
        brushMask: RegionBrushMask? = null,
        frameAspectRatio: Float = 1f,
        regionShape: RegionShape? = if (kind == TrackKind.REGION) {
            when {
                brushMask != null -> RegionShape.FREEHAND
                maskShape == MaskShape.RECTANGLE -> RegionShape.RECTANGLE
                else -> RegionShape.ELLIPSE
            }
        } else {
            null
        }
    ): Pair<PersonTrack, CensorConfig> {
        val initialKeyframe = PersonFrameDetection(
            timestampMs = timestampMs,
            bounds = initialBounds,
            confidence = 1.0f,
            brushMask = brushMask
        )
        val defaultConfig = CensorConfig(
            isCensored = false,
            censorType = CensorType.SOLID_COLOR,
            maskShape = maskShape,
            safetyMargin = safetyMargin
        )
        val track = PersonTrack(
            personId = personId,
            label = label,
            detections = listOf(initialKeyframe),
            config = defaultConfig,
            sampleIntervalMs = 200L,
            isManual = true,
            isUserCreated = true,
            kind = kind,
            frameAspectRatio = frameAspectRatio,
            regionShape = regionShape,
            isGapSplittingDisabled = true,
            immuneToSensitivityFilter = true
        )
        return track to defaultConfig
    }

    /**
     * Inserts or replaces a keyframe with newly painted [bounds] and [brushMask] at [timestampMs]
     * on an existing draw [PersonTrack], returning the updated raw tracks list or `null` if not found.
     */
    fun upsertDrawKeyframeAt(
        rawTracks: List<PersonTrack>,
        targetPersonId: Int,
        timestampMs: Long,
        bounds: NormalizedRect,
        brushMask: RegionBrushMask
    ): List<PersonTrack>? {
        if (rawTracks.none { it.personId == targetPersonId }) return null
        val tolerance = PersonTrack.KEYFRAME_TOLERANCE_MS
        val newDet = PersonFrameDetection(
            timestampMs = timestampMs,
            bounds = bounds,
            confidence = 1.0f,
            brushMask = brushMask
        )
        return rawTracks.map { rawTrack ->
            if (rawTrack.personId == targetPersonId) {
                val updated = (rawTrack.detections.filterNot { abs(it.timestampMs - timestampMs) <= tolerance } + newDet)
                    .sortedBy { it.timestampMs }
                rawTrack.copy(
                    detections = updated,
                    isManual = true,
                    immuneToSensitivityFilter = true,
                    regionShape = rawTrack.regionShape ?: RegionShape.FREEHAND
                )
            } else {
                rawTrack
            }
        }
    }

    /**
     * Toggles a keyframe for [targetPersonId] at [timestampMs], returning the updated raw tracks
     * list or `null` if [targetPersonId] is not currently active in [displayTracks].
     */
    fun toggleKeyframeAt(
        rawTracks: List<PersonTrack>,
        displayTracks: List<PersonTrack>,
        targetPersonId: Int,
        timestampMs: Long
    ): List<PersonTrack>? {
        val track = displayTracks.find { it.personId == targetPersonId } ?: return null
        val tolerance = PersonTrack.KEYFRAME_TOLERANCE_MS
        val hasExisting = track.hasKeyframeAt(timestampMs, tolerance)

        val updatedDetections = if (hasExisting) {
            track.detections.filterNot { abs(it.timestampMs - timestampMs) <= tolerance }
        } else {
            val baseline = track.baselineDetectionForTimestamp(timestampMs).copy(confidence = 1.0f)
            (track.detections + baseline).sortedBy { it.timestampMs }
        }

        return if (updatedDetections.isEmpty()) {
            rawTracks.filterNot { it.personId == targetPersonId }
        } else {
            rawTracks.map { rawTrack ->
                if (rawTrack.personId == targetPersonId) {
                    rawTrack.copy(detections = updatedDetections, isManual = true, immuneToSensitivityFilter = true)
                } else {
                    rawTrack
                }
            }
        }
    }

    /**
     * Moves, scales, and rotates the keyframe for [targetPersonId] at [timestampMs], inserting or
     * updating an anchored keyframe at [timestampMs]. Returns `null` if [targetPersonId] is not found.
     */
    fun transformTrackAt(
        rawTracks: List<PersonTrack>,
        displayTracks: List<PersonTrack>,
        targetPersonId: Int,
        timestampMs: Long,
        dxNorm: Float,
        dyNorm: Float,
        scaleX: Float,
        scaleY: Float,
        dRotationDeg: Float = 0f
    ): List<PersonTrack>? {
        val track = displayTracks.find { it.personId == targetPersonId } ?: return null
        val tolerance = PersonTrack.KEYFRAME_TOLERANCE_MS

        val existingMatch = track.detections
            .filter { abs(it.timestampMs - timestampMs) <= tolerance }
            .minByOrNull { abs(it.timestampMs - timestampMs) }

        val baseline = if (existingMatch != null && existingMatch.timestampMs == timestampMs) {
            existingMatch
        } else {
            track.baselineDetectionForTimestamp(timestampMs)
        }

        val newHead = baseline.bounds.translatedAndScaled(dxNorm, dyNorm, scaleX, scaleY, dRotationDeg)

        val newDet = PersonFrameDetection(
            timestampMs = timestampMs,
            bounds = newHead,
            confidence = existingMatch?.confidence ?: 1.0f,
            brushMask = baseline.brushMask
        )
        val updatedDetections = (
            track.detections.filterNot { abs(it.timestampMs - timestampMs) <= tolerance } + newDet
            ).sortedBy { it.timestampMs }

        return rawTracks.map { rawTrack ->
            if (rawTrack.personId == targetPersonId) {
                rawTrack.copy(detections = updatedDetections, isManual = true, immuneToSensitivityFilter = true)
            } else {
                rawTrack
            }
        }
    }

    /**
     * Replaces only keyframes strictly inside `(lowerBoundExclusiveMs .. upperBoundExclusiveMs)`
     * with [anchorDetection] plus [trackedDetections], preserving any keyframes at or outside
     * `lowerBoundExclusiveMs` and `upperBoundExclusiveMs` untouched.
     */
    fun mergeTrackedRegionWindow(
        rawTracks: List<PersonTrack>,
        targetPersonId: Int,
        anchorDetection: PersonFrameDetection,
        trackedDetections: List<PersonFrameDetection>,
        lowerBoundExclusiveMs: Long?,
        upperBoundExclusiveMs: Long?
    ): List<PersonTrack>? {
        if (rawTracks.none { it.personId == targetPersonId }) return null
        val tolerance = PersonTrack.KEYFRAME_TOLERANCE_MS
        return rawTracks.map { rawTrack ->
            if (rawTrack.personId != targetPersonId) {
                rawTrack
            } else {
                val preserved = rawTrack.detections.filter { det ->
                    val beforeOrAtLower = lowerBoundExclusiveMs != null &&
                        det.timestampMs <= lowerBoundExclusiveMs + tolerance
                    val afterOrAtUpper = upperBoundExclusiveMs != null &&
                        det.timestampMs >= upperBoundExclusiveMs - tolerance
                    beforeOrAtLower || afterOrAtUpper
                }
                val windowCombined = (listOf(anchorDetection) + trackedDetections)
                    .filter { det ->
                        val afterLower = lowerBoundExclusiveMs == null ||
                            det.timestampMs > lowerBoundExclusiveMs + tolerance
                        val beforeUpper = upperBoundExclusiveMs == null ||
                            det.timestampMs < upperBoundExclusiveMs - tolerance
                        afterLower && beforeUpper
                    }
                    .distinctBy { it.timestampMs }
                val merged = (preserved + windowCombined).sortedBy { it.timestampMs }
                rawTrack.copy(detections = merged, isManual = true, immuneToSensitivityFilter = true)
            }
        }
    }

    /**
     * Replaces only previously auto-detected face tracks (`isUserCreated == false &&
     * kind == TrackKind.FACE`, even if user-edited) with [detectedFaceTracks], preserving
     * manual additions and all custom regions.
     */
    fun mergeDetectedFaceTracks(
        rawTracks: List<PersonTrack>,
        personConfigMap: Map<Int, CensorConfig>,
        detectedFaceTracks: List<PersonTrack>,
        selectedDetectionPersonId: Int?
    ): Triple<List<PersonTrack>, Map<Int, CensorConfig>, Int?> {
        val preservedTracks = rawTracks.filter { it.isUserCreated || it.kind != TrackKind.FACE }
        val preservedIds = preservedTracks.mapTo(HashSet()) { it.personId }
        val preservedConfigs = personConfigMap.filterKeys { it in preservedIds }
        val newAutoTracks = detectedFaceTracks.filterNot { it.personId in preservedIds }
        return Triple(
            newAutoTracks + preservedTracks,
            preservedConfigs,
            selectedDetectionPersonId?.takeIf { it in preservedIds }
        )
    }
}
