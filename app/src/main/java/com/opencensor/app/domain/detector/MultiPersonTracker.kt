package com.opencensor.app.domain.detector

import com.opencensor.app.data.model.AspectMetric
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.TrackKind
import kotlin.math.max

/**
 * Multi-Object Tracker (ByteTrack / Velocity-IoU Tracker) that associates per-frame
 * [PersonFrameDetection]s into persistent [PersonTrack] identities across the video timeline.
 *
 * Designed for both short clips and long multi-minute videos in vertical or horizontal format.
 */
class MultiPersonTracker(
    private val sampleIntervalMs: Long = 200L,
    private val maxCoastMs: Long = max(2200L, sampleIntervalMs * 7L),
    private val frameAspectRatio: Float = 1f,
    initialPersonId: Int = 1
) {
    private class ActiveTrack(
        val personId: Int,
        val detections: MutableList<PersonFrameDetection> = ArrayList(),
        var vx: Float = 0f,
        var vy: Float = 0f
    ) {
        val lastDetection: PersonFrameDetection get() = detections.last()

        fun predictedBoxAt(timestampMs: Long): NormalizedRect {
            val last = lastDetection
            val rawDtSec = ((timestampMs - last.timestampMs).coerceAtLeast(0L)) / 1000f
            // Dampen velocity extrapolation beyond 0.6s so coasting tracks stay near last seen position
            val effectiveDtSec = rawDtSec.coerceAtMost(0.60f)
            val dx = (vx * effectiveDtSec).coerceIn(-0.22f, 0.22f)
            val dy = (vy * effectiveDtSec).coerceIn(-0.22f, 0.22f)
            return last.bounds.translatedAndScaled(dxNorm = dx, dyNorm = dy, scaleX = 1f, scaleY = 1f)
        }

        fun append(det: PersonFrameDetection) {
            if (detections.isNotEmpty()) {
                val prev = detections.last()
                val dtSec = ((det.timestampMs - prev.timestampMs).coerceAtLeast(1L)) / 1000f
                if (dtSec in 0.01f..2.5f) {
                    val instVx = (det.bounds.centerX - prev.bounds.centerX) / dtSec
                    val instVy = (det.bounds.centerY - prev.bounds.centerY) / dtSec
                    vx = vx * 0.5f + instVx * 0.5f
                    vy = vy * 0.5f + instVy * 0.5f
                } else {
                    vx = 0f
                    vy = 0f
                }
            }
            detections.add(det)
        }
    }

    private data class MatchPair(val track: ActiveTrack, val detIdx: Int, val score: Float)

    private var nextPersonId = initialPersonId.coerceAtLeast(1)
    private val tracks = ArrayList<ActiveTrack>()

    fun processFrameDetections(
        timestampMs: Long,
        frameDetections: List<PersonFrameDetection>,
        onTrackMatched: (personId: Int, detection: PersonFrameDetection) -> Unit = { _, _ -> }
    ) {
        if (frameDetections.isEmpty()) return

        // Candidate active tracks that have been seen within maxCoastMs
        val eligibleTracks = tracks.filter {
            val age = timestampMs - it.lastDetection.timestampMs
            age in 0L..maxCoastMs
        }

        val matchedTrackIds = HashSet<Int>()
        val matchedDetIndices = HashSet<Int>()

        // ByteTrack Stage 1: Associate higher-confidence detections first
        val highConfIndices = frameDetections.indices.filter { frameDetections[it].confidence >= HIGH_DET_THRESHOLD }
        val lowConfIndices = frameDetections.indices.filter { frameDetections[it].confidence < HIGH_DET_THRESHOLD }

        matchDetectionsToTracks(
            timestampMs = timestampMs,
            eligibleTracks = eligibleTracks,
            candidateDetIndices = highConfIndices,
            frameDetections = frameDetections,
            minMatchScore = 0.22f,
            matchedTrackIds = matchedTrackIds,
            matchedDetIndices = matchedDetIndices,
            onTrackMatched = onTrackMatched
        )

        // ByteTrack Stage 2: Associate remaining lower-confidence detections to remaining active tracks
        val remainingTracks = eligibleTracks.filter { it.personId !in matchedTrackIds }
        if (remainingTracks.isNotEmpty() && lowConfIndices.isNotEmpty()) {
            matchDetectionsToTracks(
                timestampMs = timestampMs,
                eligibleTracks = remainingTracks,
                candidateDetIndices = lowConfIndices,
                frameDetections = frameDetections,
                minMatchScore = 0.28f,
                matchedTrackIds = matchedTrackIds,
                matchedDetIndices = matchedDetIndices,
                onTrackMatched = onTrackMatched
            )
        }

        // Create new tracks for unmatched detections
        for (detIdx in frameDetections.indices) {
            if (detIdx !in matchedDetIndices) {
                val det = frameDetections[detIdx]
                val newTrack = ActiveTrack(personId = nextPersonId++)
                newTrack.append(det)
                tracks.add(newTrack)
                onTrackMatched(newTrack.personId, det)
            }
        }
    }

    private fun matchDetectionsToTracks(
        timestampMs: Long,
        eligibleTracks: List<ActiveTrack>,
        candidateDetIndices: List<Int>,
        frameDetections: List<PersonFrameDetection>,
        minMatchScore: Float,
        matchedTrackIds: MutableSet<Int>,
        matchedDetIndices: MutableSet<Int>,
        onTrackMatched: (personId: Int, detection: PersonFrameDetection) -> Unit
    ) {
        val pairs = ArrayList<MatchPair>()

        for (track in eligibleTracks) {
            if (track.personId in matchedTrackIds) continue
            val predictedBox = track.predictedBoxAt(timestampMs)

            for (detIdx in candidateDetIndices) {
                if (detIdx in matchedDetIndices) continue
                val det = frameDetections[detIdx]
                val boxIou = predictedBox.iou(det.bounds)

                val centerDist = AspectMetric.distance(
                    ax = predictedBox.centerX,
                    ay = predictedBox.centerY,
                    bx = det.bounds.centerX,
                    by = det.bounds.centerY,
                    frameAspectRatio = frameAspectRatio
                )
                val (sx, sy) = AspectMetric.scaleFactors(frameAspectRatio)
                val refSize = max(predictedBox.width * sx, det.bounds.width * sx)
                    .coerceAtLeast(max(predictedBox.height * sy, det.bounds.height * sy))
                    .coerceAtLeast(0.04f)
                val normDistScore = (1f - (centerDist / (refSize * 2.6f))).coerceIn(0f, 1f)

                val scaleRatio = (minOf(predictedBox.width, det.bounds.width) /
                    maxOf(predictedBox.width, det.bounds.width).coerceAtLeast(1e-4f))

                if (scaleRatio >= 0.42f) {
                    val combinedScore = boxIou * 0.60f + normDistScore * 0.40f
                    if (combinedScore >= minMatchScore) {
                        pairs.add(MatchPair(track, detIdx, combinedScore))
                    }
                }
            }
        }

        pairs.sortByDescending { it.score }

        for ((track, detIdx) in pairs) {
            if (track.personId in matchedTrackIds || detIdx in matchedDetIndices) continue
            matchedTrackIds.add(track.personId)
            matchedDetIndices.add(detIdx)
            val det = frameDetections[detIdx]
            track.append(det)
            onTrackMatched(track.personId, det)
        }
    }

    /**
     * Builds the list of raw [PersonTrack]s (before user-adjustable sensitivity filtering),
     * preserving existing per-person [CensorConfig] if a personId already existed.
     */
    fun buildRawTracks(existingConfigs: Map<Int, CensorConfig> = emptyMap()): List<PersonTrack> {
        return tracks.mapIndexed { idx, track ->
            PersonTrack(
                personId = track.personId,
                label = "Person ${idx + 1}",
                detections = track.detections.toList(),
                config = existingConfigs[track.personId] ?: CensorConfig(),
                sampleIntervalMs = sampleIntervalMs,
                kind = TrackKind.FACE,
                frameAspectRatio = frameAspectRatio
            )
        }
    }

    companion object {
        private const val HIGH_DET_THRESHOLD = 0.26f
    }
}
