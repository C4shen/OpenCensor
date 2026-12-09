import Foundation

/// ByteTrack / Velocity-IoU tracker associating per-frame detections into persistent `PersonTrack` identities.
public final class MultiPersonTracker {
    private static let highDetThreshold: Float = 0.26

    private final class ActiveTrack {
        let personId: Int
        var detections: [PersonFrameDetection] = []
        var vx: Float = 0
        var vy: Float = 0

        init(personId: Int) {
            self.personId = personId
        }

        var lastDetection: PersonFrameDetection {
            detections[detections.count - 1]
        }

        func predictedBox(at timestampMs: Int64) -> NormalizedRect {
            let last = lastDetection
            let rawDtSec = Float(max(0, timestampMs - last.timestampMs)) / 1000
            let effectiveDtSec = min(rawDtSec, 0.60)
            let dx = min(max(vx * effectiveDtSec, -0.22), 0.22)
            let dy = min(max(vy * effectiveDtSec, -0.22), 0.22)
            return last.bounds.translatedAndScaled(dxNorm: dx, dyNorm: dy, scaleX: 1, scaleY: 1)
        }

        func append(_ det: PersonFrameDetection) {
            if let prev = detections.last {
                let dtSec = Float(max(1, det.timestampMs - prev.timestampMs)) / 1000
                if dtSec >= 0.01 && dtSec <= 2.5 {
                    let instVx = (det.bounds.centerX - prev.bounds.centerX) / dtSec
                    let instVy = (det.bounds.centerY - prev.bounds.centerY) / dtSec
                    vx = vx * 0.5 + instVx * 0.5
                    vy = vy * 0.5 + instVy * 0.5
                } else {
                    vx = 0
                    vy = 0
                }
            }
            detections.append(det)
        }
    }

    private struct MatchPair {
        let track: ActiveTrack
        let detIndex: Int
        let score: Float
    }

    private let sampleIntervalMs: Int64
    private let maxCoastMs: Int64
    private let frameAspectRatio: Float
    private var nextPersonId: Int
    private var activeTracks: [ActiveTrack] = []

    public init(
        sampleIntervalMs: Int64 = 200,
        maxCoastMs: Int64? = nil,
        frameAspectRatio: Float = 1,
        initialPersonId: Int = 1
    ) {
        self.sampleIntervalMs = sampleIntervalMs
        self.maxCoastMs = maxCoastMs ?? max(2200, sampleIntervalMs * 7)
        self.frameAspectRatio = frameAspectRatio
        self.nextPersonId = max(1, initialPersonId)
    }

    public func processFrameDetections(
        timestampMs: Int64,
        frameDetections: [PersonFrameDetection],
        onTrackMatched: (Int, PersonFrameDetection) -> Void = { _, _ in }
    ) {
        guard !frameDetections.isEmpty else { return }

        let eligibleTracks = activeTracks.filter { track in
            let age = timestampMs - track.lastDetection.timestampMs
            return age >= 0 && age <= maxCoastMs
        }

        var matchedTrackIds = Set<Int>()
        var matchedDetIndices = Set<Int>()

        let highConfIndices = frameDetections.indices.filter { frameDetections[$0].confidence >= Self.highDetThreshold }
        let lowConfIndices = frameDetections.indices.filter { frameDetections[$0].confidence < Self.highDetThreshold }

        match(
            timestampMs: timestampMs,
            eligibleTracks: eligibleTracks,
            candidateDetIndices: highConfIndices,
            frameDetections: frameDetections,
            minMatchScore: 0.22,
            matchedTrackIds: &matchedTrackIds,
            matchedDetIndices: &matchedDetIndices,
            onTrackMatched: onTrackMatched
        )

        let remainingTracks = eligibleTracks.filter { !matchedTrackIds.contains($0.personId) }
        if !remainingTracks.isEmpty && !lowConfIndices.isEmpty {
            match(
                timestampMs: timestampMs,
                eligibleTracks: remainingTracks,
                candidateDetIndices: lowConfIndices,
                frameDetections: frameDetections,
                minMatchScore: 0.28,
                matchedTrackIds: &matchedTrackIds,
                matchedDetIndices: &matchedDetIndices,
                onTrackMatched: onTrackMatched
            )
        }

        for detIdx in frameDetections.indices where !matchedDetIndices.contains(detIdx) {
            let det = frameDetections[detIdx]
            let newTrack = ActiveTrack(personId: nextPersonId)
            nextPersonId += 1
            newTrack.append(det)
            activeTracks.append(newTrack)
            onTrackMatched(newTrack.personId, det)
        }
    }

    private func match(
        timestampMs: Int64,
        eligibleTracks: [ActiveTrack],
        candidateDetIndices: [Int],
        frameDetections: [PersonFrameDetection],
        minMatchScore: Float,
        matchedTrackIds: inout Set<Int>,
        matchedDetIndices: inout Set<Int>,
        onTrackMatched: (Int, PersonFrameDetection) -> Void
    ) {
        var pairs: [MatchPair] = []

        for track in eligibleTracks where !matchedTrackIds.contains(track.personId) {
            let predicted = track.predictedBox(at: timestampMs)
            for detIdx in candidateDetIndices where !matchedDetIndices.contains(detIdx) {
                let det = frameDetections[detIdx]
                let boxIou = predicted.iou(with: det.bounds)

                let centerDist = AspectMetric.distance(
                    ax: predicted.centerX,
                    ay: predicted.centerY,
                    bx: det.bounds.centerX,
                    by: det.bounds.centerY,
                    frameAspectRatio: frameAspectRatio
                )
                let (sx, sy) = AspectMetric.scaleFactors(frameAspectRatio: frameAspectRatio)
                let refSize = max(
                    0.04,
                    max(
                        max(predicted.width * sx, det.bounds.width * sx),
                        max(predicted.height * sy, det.bounds.height * sy)
                    )
                )
                let normDistScore = min(max(0, 1 - (centerDist / (refSize * 2.6))), 1)
                let scaleRatio = min(predicted.width, det.bounds.width) / max(1e-4, max(predicted.width, det.bounds.width))

                if scaleRatio >= 0.42 {
                    let combinedScore = boxIou * 0.60 + normDistScore * 0.40
                    if combinedScore >= minMatchScore {
                        pairs.append(MatchPair(track: track, detIndex: detIdx, score: combinedScore))
                    }
                }
            }
        }

        pairs.sort { $0.score > $1.score }

        for pair in pairs {
            if matchedTrackIds.contains(pair.track.personId) || matchedDetIndices.contains(pair.detIndex) {
                continue
            }
            matchedTrackIds.insert(pair.track.personId)
            matchedDetIndices.insert(pair.detIndex)
            let det = frameDetections[pair.detIndex]
            pair.track.append(det)
            onTrackMatched(pair.track.personId, det)
        }
    }

    public func buildRawTracks(existingConfigs: [Int: CensorConfig] = [:]) -> [PersonTrack] {
        activeTracks.enumerated().map { idx, track in
            PersonTrack(
                personId: track.personId,
                label: "Person \(idx + 1)",
                detections: track.detections,
                config: existingConfigs[track.personId] ?? CensorConfig(),
                sampleIntervalMs: sampleIntervalMs,
                kind: .face,
                frameAspectRatio: frameAspectRatio
            )
        }
    }
}
