import AVFoundation
import CoreGraphics
import Foundation
import OpenCensorCore
import UIKit

public struct FilmstripThumbnail: Sendable {
    public let timestampMs: Int64
    public let image: UIImage

    public init(timestampMs: Int64, image: UIImage) {
        self.timestampMs = timestampMs
        self.image = image
    }
}

/// Generates and caches timeline filmstrip thumbnails using `ScrubTimelinePlanner`.
public actor FilmstripThumbnailStore {
    private let cache = NSCache<NSNumber, UIImage>()

    public init() {
        cache.countLimit = 512
    }

    public func generateFilmstrip(
        for asset: AVAsset,
        maxThumbnailHeight: CGFloat = 96
    ) async throws -> [FilmstripThumbnail] {
        let duration = try await asset.load(.duration)
        let durationMs = max(0, Int64((duration.seconds * 1000).rounded()))
        guard durationMs > 0 else { return [] }

        let stepMs = ScrubTimelinePlanner.computeThumbnailStepMs(durationMs: durationMs)
        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.maximumSize = CGSize(width: maxThumbnailHeight * 2, height: maxThumbnailHeight)
        generator.requestedTimeToleranceBefore = CMTime(value: stepMs / 2, timescale: 1000)
        generator.requestedTimeToleranceAfter = CMTime(value: stepMs / 2, timescale: 1000)

        var thumbnails: [FilmstripThumbnail] = []
        var tsMs: Int64 = 0
        while tsMs <= durationMs {
            try Task.checkCancellation()
            let key = NSNumber(value: tsMs)
            if let cached = cache.object(forKey: key) {
                thumbnails.append(FilmstripThumbnail(timestampMs: tsMs, image: cached))
            } else {
                let time = CMTime(value: tsMs, timescale: 1000)
                if let (cg, _) = try? await generator.image(at: time) {
                    let ui = UIImage(cgImage: cg)
                    cache.setObject(ui, forKey: key)
                    thumbnails.append(FilmstripThumbnail(timestampMs: tsMs, image: ui))
                }
            }
            tsMs += stepMs
        }
        return thumbnails
    }

    public func clearCache() {
        cache.removeAllObjects()
    }
}
