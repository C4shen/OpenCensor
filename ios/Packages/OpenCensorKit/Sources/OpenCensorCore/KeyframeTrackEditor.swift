import Foundation

/// Pure keyframe, manual face, and manual/freehand region editing operations operating on `[PersonTrack]`.
public enum KeyframeTrackEditor {
    public static func createManualTrack(
        personId: Int,
        label: String,
        timestampMs: Int64,
        kind: TrackKind = .face,
        maskShape: MaskShape = .ellipse,
        safetyMargin: Float? = nil,
        initialBounds: NormalizedRect = .defaultCenterFaceBox,
        brushMask: RegionBrushMask? = nil,
        frameAspectRatio: Float = 1,
        regionShape: RegionShape? = nil
    ) -> (track: PersonTrack, config: CensorConfig) {
        let resolvedSafetyMargin = safetyMargin ?? (kind == .region ? 0 : 0.30)
        let resolvedRegionShape: RegionShape?
        if let regionShape {
            resolvedRegionShape = regionShape
        } else if kind == .region {
            if brushMask != nil {
                resolvedRegionShape = .freehand
            } else if maskShape == .rectangle {
                resolvedRegionShape = .rectangle
            } else {
                resolvedRegionShape = .ellipse
            }
        } else {
            resolvedRegionShape = nil
        }

        let initialKeyframe = PersonFrameDetection(
            timestampMs: timestampMs,
            bounds: initialBounds,
            confidence: 1.0,
            brushMask: brushMask
        )
        let defaultConfig = CensorConfig(
            isCensored: false,
            censorType: .solidColor,
            maskShape: maskShape,
            safetyMargin: resolvedSafetyMargin
        )
        let track = PersonTrack(
            personId: personId,
            label: label,
            detections: [initialKeyframe],
            config: defaultConfig,
            sampleIntervalMs: 200,
            isManual: true,
            isUserCreated: true,
            kind: kind,
            frameAspectRatio: frameAspectRatio,
            regionShape: resolvedRegionShape,
            isGapSplittingDisabled: true,
            immuneToSensitivityFilter: true
        )
        return (track, defaultConfig)
    }

    public static func upsertDrawKeyframe(
        in rawTracks: [PersonTrack],
        targetPersonId: Int,
        timestampMs: Int64,
        bounds: NormalizedRect,
        brushMask: RegionBrushMask
    ) -> [PersonTrack]? {
        guard rawTracks.contains(where: { $0.personId == targetPersonId }) else { return nil }
        let tolerance = PersonTrack.keyframeToleranceMs
        let newDet = PersonFrameDetection(
            timestampMs: timestampMs,
            bounds: bounds,
            confidence: 1.0,
            brushMask: brushMask
        )
        return rawTracks.map { raw in
            guard raw.personId == targetPersonId else { return raw }
            var copy = raw
            copy.detections = (raw.detections.filter { abs($0.timestampMs - timestampMs) > tolerance } + [newDet])
                .sorted { $0.timestampMs < $1.timestampMs }
            copy.isManual = true
            copy.immuneToSensitivityFilter = true
            copy.regionShape = raw.regionShape ?? .freehand
            return copy
        }
    }

    public static func toggleKeyframe(
        in rawTracks: [PersonTrack],
        displayTracks: [PersonTrack],
        targetPersonId: Int,
        timestampMs: Int64
    ) -> [PersonTrack]? {
        guard let track = displayTracks.first(where: { $0.personId == targetPersonId }) else { return nil }
        let tolerance = PersonTrack.keyframeToleranceMs
        let updatedDetections: [PersonFrameDetection]

        if track.hasKeyframe(at: timestampMs, toleranceMs: tolerance) {
            updatedDetections = track.detections.filter { abs($0.timestampMs - timestampMs) > tolerance }
        } else {
            var baseline = track.baselineDetection(for: timestampMs)
            baseline.confidence = 1.0
            updatedDetections = (track.detections + [baseline]).sorted { $0.timestampMs < $1.timestampMs }
        }

        if updatedDetections.isEmpty {
            return rawTracks.filter { $0.personId != targetPersonId }
        }

        return rawTracks.map { raw in
            guard raw.personId == targetPersonId else { return raw }
            var copy = raw
            copy.detections = updatedDetections
            copy.isManual = true
            copy.immuneToSensitivityFilter = true
            return copy
        }
    }

    public static func transformKeyframe(
        in rawTracks: [PersonTrack],
        displayTracks: [PersonTrack],
        targetPersonId: Int,
        timestampMs: Int64,
        dxNorm: Float,
        dyNorm: Float,
        scaleX: Float,
        scaleY: Float? = nil,
        dRotationDeg: Float = 0
    ) -> [PersonTrack]? {
        guard let track = displayTracks.first(where: { $0.personId == targetPersonId }) else { return nil }
        let tolerance = PersonTrack.keyframeToleranceMs

        let existingMatch = track.detections
            .filter { abs($0.timestampMs - timestampMs) <= tolerance }
            .min { abs($0.timestampMs - timestampMs) < abs($1.timestampMs - timestampMs) }

        let baseline: PersonFrameDetection
        if let existingMatch, existingMatch.timestampMs == timestampMs {
            baseline = existingMatch
        } else {
            baseline = track.baselineDetection(for: timestampMs)
        }

        let newBounds = baseline.bounds.translatedAndScaled(
            dxNorm: dxNorm,
            dyNorm: dyNorm,
            scaleX: scaleX,
            scaleY: scaleY ?? scaleX,
            dRotationDeg: dRotationDeg
        )

        let newDet = PersonFrameDetection(
            timestampMs: timestampMs,
            bounds: newBounds,
            confidence: existingMatch?.confidence ?? 1.0,
            brushMask: baseline.brushMask
        )

        let updatedDetections = (track.detections.filter { abs($0.timestampMs - timestampMs) > tolerance } + [newDet])
            .sorted { $0.timestampMs < $1.timestampMs }

        return rawTracks.map { raw in
            guard raw.personId == targetPersonId else { return raw }
            var copy = raw
            copy.detections = updatedDetections
            copy.isManual = true
            copy.immuneToSensitivityFilter = true
            return copy
        }
    }

    public static func deleteTrack(
        in rawTracks: [PersonTrack],
        personId: Int
    ) -> [PersonTrack] {
        rawTracks.filter { $0.personId != personId }
    }
}
