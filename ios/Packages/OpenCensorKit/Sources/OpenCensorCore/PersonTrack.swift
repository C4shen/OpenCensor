import Foundation

public enum TrackKind: String, Sendable, Equatable, Codable, CaseIterable {
    case face = "FACE"
    case region = "REGION"
}

public enum RegionShape: String, Sendable, Equatable, Codable, CaseIterable {
    case ellipse = "ELLIPSE"
    case rectangle = "RECTANGLE"
    case freehand = "FREEHAND"
}

public struct TrackCapabilities: Sendable, Equatable {
    public let supportsMaskShape: Bool
    public let usesUniformMargin: Bool
    public let isFreehandRegion: Bool

    public init(supportsMaskShape: Bool, usesUniformMargin: Bool, isFreehandRegion: Bool) {
        self.supportsMaskShape = supportsMaskShape
        self.usesUniformMargin = usesUniformMargin
        self.isFreehandRegion = isFreehandRegion
    }
}

/// Detected face or manual region geometry at a specific video timestamp.
public struct PersonFrameDetection: Sendable, Equatable, Codable, Hashable {
    public var timestampMs: Int64
    public var bounds: NormalizedRect
    public var confidence: Float
    public var brushMask: RegionBrushMask?

    public init(
        timestampMs: Int64,
        bounds: NormalizedRect,
        confidence: Float,
        brushMask: RegionBrushMask? = nil
    ) {
        self.timestampMs = timestampMs
        self.bounds = bounds
        self.confidence = confidence
        self.brushMask = brushMask
    }

    public func lerp(to other: PersonFrameDetection, t: Float, targetTimestampMs: Int64) -> PersonFrameDetection {
        let interpolatedBrush = RegionBrushMath.interpolateBrushMask(brushMask, other.brushMask, t: t)
        return PersonFrameDetection(
            timestampMs: targetTimestampMs,
            bounds: bounds.lerp(to: other.bounds, t: t),
            confidence: confidence + (other.confidence - confidence) * t,
            brushMask: interpolatedBrush
        )
    }
}

/// Tracked face or user-created region across video frames with its own `CensorConfig` and keyframes.
public struct PersonTrack: Sendable, Equatable, Codable, Hashable {
    public static let defaultDetectionSensitivity: Float = 0.70
    public static let keyframeToleranceMs: Int64 = 28

    public var personId: Int
    public var label: String
    public var detections: [PersonFrameDetection]
    public var config: CensorConfig
    public var sampleIntervalMs: Int64
    public var isManual: Bool
    public var isUserCreated: Bool
    public var kind: TrackKind
    public var frameAspectRatio: Float
    public var regionShape: RegionShape?
    public var isGapSplittingDisabled: Bool
    public var immuneToSensitivityFilter: Bool

    public init(
        personId: Int,
        label: String,
        detections: [PersonFrameDetection],
        config: CensorConfig = CensorConfig(),
        sampleIntervalMs: Int64 = 200,
        isManual: Bool = false,
        isUserCreated: Bool = false,
        kind: TrackKind = .face,
        frameAspectRatio: Float = 1,
        regionShape: RegionShape? = nil,
        isGapSplittingDisabled: Bool? = nil,
        immuneToSensitivityFilter: Bool? = nil
    ) {
        self.personId = personId
        self.label = label
        self.detections = detections
        self.config = config
        self.sampleIntervalMs = sampleIntervalMs
        self.isManual = isManual
        self.isUserCreated = isUserCreated
        self.kind = kind
        self.frameAspectRatio = frameAspectRatio
        self.regionShape = regionShape
        self.isGapSplittingDisabled = isGapSplittingDisabled ?? isUserCreated
        self.immuneToSensitivityFilter = immuneToSensitivityFilter ?? (isManual || isUserCreated || kind == .region)
    }

    public var defaultMaxGapMs: Int64 {
        isGapSplittingDisabled ? Int64.max : max(2200, sampleIntervalMs * 7)
    }

    public var capabilities: TrackCapabilities {
        TrackCapabilities(
            supportsMaskShape: kind == .face && !isUserCreated,
            usesUniformMargin: kind == .region,
            isFreehandRegion: kind == .region && (regionShape == .freehand || detections.contains { $0.brushMask != nil })
        )
    }

    /// Binary-search interpolated detection at `timestampMs`, or `nil` outside `[first ... last]` or across large gaps.
    public func detection(at timestampMs: Int64, maxGapMs: Int64? = nil) -> PersonFrameDetection? {
        guard let first = detections.first, let last = detections.last else { return nil }
        let tolerance = Self.keyframeToleranceMs
        let gapLimit = maxGapMs ?? defaultMaxGapMs

        if timestampMs < first.timestampMs - tolerance || timestampMs > last.timestampMs + tolerance {
            return nil
        }
        if timestampMs <= first.timestampMs { return first }
        if timestampMs >= last.timestampMs { return last }

        var low = 0
        var high = detections.count - 1
        while low <= high {
            let mid = low + (high - low) / 2
            let midTime = detections[mid].timestampMs
            if midTime < timestampMs {
                low = mid + 1
            } else if midTime > timestampMs {
                high = mid - 1
            } else {
                return detections[mid]
            }
        }

        let prev = detections[max(0, high)]
        let next = detections[min(detections.count - 1, low)]
        let gap = next.timestampMs - prev.timestampMs
        if gap <= 0 { return prev }
        if gap > gapLimit {
            if timestampMs - prev.timestampMs <= tolerance { return prev }
            if next.timestampMs - timestampMs <= tolerance { return next }
            return nil
        }

        let fraction = Float(timestampMs - prev.timestampMs) / Float(gap)
        return prev.lerp(to: next, t: fraction, targetTimestampMs: timestampMs)
    }

    public func activeBox(at timestampMs: Int64, maxGapMs: Int64? = nil) -> NormalizedRect? {
        guard let det = detection(at: timestampMs, maxGapMs: maxGapMs) else { return nil }
        if kind == .region {
            return det.bounds.withUniformPadding(
                config.safetyMargin * RegionBrushMath.regionPaddingScale,
                frameAspectRatio: frameAspectRatio
            )
        }
        return det.bounds.withSafetyMargin(config.safetyMargin)
    }

    public func hasKeyframe(at timestampMs: Int64, toleranceMs: Int64 = PersonTrack.keyframeToleranceMs) -> Bool {
        detections.contains { abs($0.timestampMs - timestampMs) <= toleranceMs }
    }

    public func previousKeyframeTimestamp(before timestampMs: Int64, toleranceMs: Int64 = PersonTrack.keyframeToleranceMs) -> Int64? {
        detections.last { $0.timestampMs < timestampMs - toleranceMs }?.timestampMs
    }

    public func nextKeyframeTimestamp(after timestampMs: Int64, toleranceMs: Int64 = PersonTrack.keyframeToleranceMs) -> Int64? {
        detections.first { $0.timestampMs > timestampMs + toleranceMs }?.timestampMs
    }

    public func baselineDetection(for timestampMs: Int64) -> PersonFrameDetection {
        guard let first = detections.first, let last = detections.last else {
            return PersonFrameDetection(
                timestampMs: timestampMs,
                bounds: NormalizedRect.defaultCenterFaceBox,
                confidence: 1.0
            )
        }
        if let active = detection(at: timestampMs, maxGapMs: Int64.max) {
            var copy = active
            copy.timestampMs = timestampMs
            return copy
        }
        var nearest = timestampMs < first.timestampMs ? first : last
        nearest.timestampMs = timestampMs
        return nearest
    }
}
