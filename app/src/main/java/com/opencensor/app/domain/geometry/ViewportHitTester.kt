package com.opencensor.app.domain.geometry

import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.TrackKind

private const val INSPECTION_HEAD_MARGIN = 0.15f

/**
 * Pure domain geometry helper resolving canonical box bounds and hit-testing tracks inside a
 * normalized `[0f..1f]` frame coordinate space.
 */
internal object ViewportHitTester {

    fun resolveTrackDetectionAndBox(
        track: PersonTrack,
        timestampMs: Long,
        applyCensorEffects: Boolean
    ): Pair<PersonFrameDetection, NormalizedRect>? {
        if (applyCensorEffects) {
            return track.activeFrameAndBoxAt(timestampMs)
        }
        val det = track.detectionAt(timestampMs) ?: return null
        val margin = if (track.kind == TrackKind.FACE) INSPECTION_HEAD_MARGIN else 0f
        return det to det.bounds.withSafetyMargin(margin)
    }

    fun findHitTrack(
        personTracks: List<PersonTrack>,
        normX: Float,
        normY: Float,
        currentPositionMs: Long,
        applyCensorEffects: Boolean,
        hitPaddingNormX: Float = 0f,
        hitPaddingNormY: Float = 0f,
        frameAspect: Float = 1f
    ): PersonTrack? {
        var bestTrack: PersonTrack? = null
        var bestDistSq = Float.POSITIVE_INFINITY
        for (track in personTracks) {
            val activeBox = resolveTrackDetectionAndBox(track, currentPositionMs, applyCensorEffects)
                ?.second ?: continue
            if (!activeBox.contains(normX, normY, hitPaddingNormX, hitPaddingNormY, frameAspect)) continue

            val dx = (normX - activeBox.centerX) / (activeBox.width * 0.5f).coerceAtLeast(0.01f)
            val dy = (normY - activeBox.centerY) / (activeBox.height * 0.5f).coerceAtLeast(0.01f)
            val distSq = dx * dx + dy * dy
            if (distSq < bestDistSq) {
                bestDistSq = distSq
                bestTrack = track
            }
        }
        return bestTrack
    }
}
