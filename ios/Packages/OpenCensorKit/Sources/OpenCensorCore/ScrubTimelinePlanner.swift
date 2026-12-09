import Foundation

/// Pure Swift scrub-timeline thumbnail sampling and bucket indexing calculations.
public enum ScrubTimelinePlanner {
    public static let scrubTargetIntervalMs: Int64 = 500
    public static let minThumbnailCount = 20
    public static let maxThumbnailCount = 500
    public static let coarseMinVideoDurationMs: Int64 = 20_000
    private static let coarseIntervalMs: Int64 = 10_000
    private static let mediumIntervalMs: Int64 = 5_000
    private static let maxCoarseSyncSamples: Int64 = 40
    private static let maxMediumSyncSamples: Int64 = 80
    public static let focusFineWindowMs: Int64 = 25_000

    public static func computeThumbnailStepMs(durationMs: Int64) -> Int64 {
        guard durationMs > 0 else { return scrubTargetIntervalMs }
        let rawCount = Int(durationMs / scrubTargetIntervalMs)
        let targetCount = min(max(rawCount, minThumbnailCount), maxThumbnailCount)
        return max(50, durationMs / Int64(max(1, targetCount - 1)))
    }

    public static func computeCoarseStepMs(durationMs: Int64) -> Int64 {
        guard durationMs > 0 else { return coarseIntervalMs }
        return max(coarseIntervalMs, durationMs / maxCoarseSyncSamples)
    }

    public static func computeMediumStepMs(durationMs: Int64) -> Int64 {
        guard durationMs > 0 else { return mediumIntervalMs }
        return max(mediumIntervalMs, durationMs / maxMediumSyncSamples)
    }

    public static func bucketIndex(for timestampMs: Int64, stepMs: Int64, totalBuckets: Int) -> Int {
        guard stepMs > 0, totalBuckets >= 0 else { return 0 }
        let idx = Int((timestampMs + stepMs / 2) / stepMs)
        return min(max(0, idx), totalBuckets)
    }
}
