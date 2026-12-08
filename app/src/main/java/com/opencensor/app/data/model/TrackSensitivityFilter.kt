package com.opencensor.app.data.model

/**
 * Dual-threshold ByteTrack-style sensitivity filtering for raw detected [PersonTrack]s.
 */
object TrackSensitivityFilter {

    /**
     * Maps user-facing [sensitivity] in `(0.0f .. 1.0f]` (where lower sensitivity = fewer
     * false positives, higher sensitivity = more small/angled faces detected) to a CenterFace
     * confidence threshold in `[0.17f .. 0.95f]`.
     * At `sensitivity == 0f`, no AI detections are accepted.
     */
    fun confidenceThresholdForSensitivity(sensitivity: Float): Float {
        val clamped = sensitivity.coerceIn(0f, 1f)
        if (clamped <= 0.005f) return 1.01f
        return 0.95f - 0.78f * clamped
    }

    /**
     * Filters raw detected tracks according to the user's [sensitivity] setting using
     * ByteTrack-style dual-threshold hysteresis:
     * - Manual or user-edited tracks (`track.isManual == true`) are always preserved.
     * - At `sensitivity == 0%` (`<= 0.005f`), all non-manual AI tracks are filtered out.
     */
    fun filterTracks(
        rawTracks: List<PersonTrack>,
        sensitivity: Float,
        existingConfigs: Map<Int, CensorConfig> = emptyMap()
    ): List<PersonTrack> {
        val clamped = sensitivity.coerceIn(0f, 1f)

        val filtered = ArrayList<PersonTrack>()
        for (track in rawTracks) {
            if (track.immuneToSensitivityFilter) {
                if (track.detections.isNotEmpty()) {
                    filtered.add(
                        track.copy(
                            config = existingConfigs[track.personId] ?: track.config
                        )
                    )
                }
                continue
            }

            if (clamped <= 0.005f) continue

            val highThreshold = confidenceThresholdForSensitivity(clamped)
            val lowThreshold = (highThreshold * 0.82f).coerceAtLeast(0.17f)

            val keptDetections = track.detections.filter { it.confidence >= lowThreshold }
            if (keptDetections.isEmpty()) continue

            val strongCount = keptDetections.count { it.confidence >= highThreshold }
            val peakConfidence = keptDetections.maxOf { it.confidence }

            val isConfirmed = when {
                strongCount >= 2 -> true
                strongCount == 1 && peakConfidence >= (highThreshold + 0.06f).coerceAtMost(0.98f) -> true
                clamped >= 0.92f && strongCount >= 1 -> true
                else -> false
            }

            if (isConfirmed) {
                filtered.add(
                    track.copy(
                        detections = keptDetections,
                        config = existingConfigs[track.personId] ?: track.config
                    )
                )
            }
        }

        var nextPersonNum = 1
        var nextRegionNum = 1
        return filtered.map { track ->
            val resolvedLabel = track.label.ifBlank {
                when (track.kind) {
                    TrackKind.FACE -> "Person ${nextPersonNum++}"
                    TrackKind.REGION -> "Region ${nextRegionNum++}"
                }
            }
            if (resolvedLabel == track.label) track else track.copy(label = resolvedLabel)
        }
    }
}
