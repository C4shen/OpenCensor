import Foundation

/// Dual-threshold ByteTrack-style sensitivity filtering for raw detected `PersonTrack`s.
public enum TrackSensitivityFilter {
    /// Maps user sensitivity in `(0.0...1.0]` to detection confidence threshold in `[0.17...0.95]`.
    public static func confidenceThreshold(for sensitivity: Float) -> Float {
        let clamped = min(max(0, sensitivity), 1)
        if clamped <= 0.005 { return 1.01 }
        return 0.95 - 0.78 * clamped
    }

    public static func filterTracks(
        _ rawTracks: [PersonTrack],
        sensitivity: Float,
        existingConfigs: [Int: CensorConfig] = [:]
    ) -> [PersonTrack] {
        let clamped = min(max(0, sensitivity), 1)
        var filtered: [PersonTrack] = []
        filtered.reserveCapacity(rawTracks.count)

        for track in rawTracks {
            if track.immuneToSensitivityFilter {
                if !track.detections.isEmpty {
                    var updated = track
                    if let existing = existingConfigs[track.personId] {
                        updated.config = existing
                    }
                    filtered.append(updated)
                }
                continue
            }

            if clamped <= 0.005 { continue }

            let highThreshold = confidenceThreshold(for: clamped)
            let lowThreshold = max(0.17, highThreshold * 0.82)

            let keptDetections = track.detections.filter { $0.confidence >= lowThreshold }
            guard !keptDetections.isEmpty else { continue }

            let strongCount = keptDetections.filter { $0.confidence >= highThreshold }.count
            let peakConfidence = keptDetections.map(\.confidence).max() ?? 0

            let isConfirmed: Bool
            if strongCount >= 2 {
                isConfirmed = true
            } else if strongCount == 1 && peakConfidence >= min(0.98, highThreshold + 0.06) {
                isConfirmed = true
            } else if clamped >= 0.92 && strongCount >= 1 {
                isConfirmed = true
            } else {
                isConfirmed = false
            }

            if isConfirmed {
                var updated = track
                updated.detections = keptDetections
                if let existing = existingConfigs[track.personId] {
                    updated.config = existing
                }
                filtered.append(updated)
            }
        }

        var nextPersonNum = 1
        var nextRegionNum = 1
        return filtered.map { track in
            let trimmed = track.label.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { return track }
            var labeled = track
            switch track.kind {
            case .face:
                labeled.label = "Person \(nextPersonNum)"
                nextPersonNum += 1
            case .region:
                labeled.label = "Region \(nextRegionNum)"
                nextRegionNum += 1
            }
            return labeled
        }
    }
}
