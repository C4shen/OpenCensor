import AVFoundation
import CoreGraphics
import Foundation
import OpenCensorCore
import UIKit

/// Extracts and caches square cropped thumbnails for detected faces and manual regions.
public actor FaceThumbnailService {
    private let cache = NSCache<NSString, UIImage>()

    public init() {
        cache.countLimit = 128
    }

    public func thumbnail(
        for track: PersonTrack,
        from asset: AVAsset,
        targetSize: CGSize = CGSize(width: 120, height: 120)
    ) async -> UIImage? {
        let key = "asset_\(track.personId)_\(track.detections.first?.timestampMs ?? 0)" as NSString
        if let cached = cache.object(forKey: key) {
            return cached
        }
        guard let firstDet = track.detections.first else { return nil }

        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.requestedTimeToleranceBefore = CMTime(value: 100, timescale: 1000)
        generator.requestedTimeToleranceAfter = CMTime(value: 100, timescale: 1000)

        let time = CMTime(value: firstDet.timestampMs, timescale: 1000)
        guard let (cgImage, _) = try? await generator.image(at: time),
              let cropped = Self.crop(cgImage: cgImage, normRect: firstDet.bounds, targetSize: targetSize) else {
            return nil
        }
        cache.setObject(cropped, forKey: key)
        return cropped
    }

    public func thumbnail(
        for track: PersonTrack,
        from image: UIImage,
        targetSize: CGSize = CGSize(width: 120, height: 120)
    ) -> UIImage? {
        guard let firstDet = track.detections.first,
              let cgImage = image.cgImage else {
            return nil
        }
        return Self.crop(cgImage: cgImage, normRect: firstDet.bounds, targetSize: targetSize)
    }

    public func clearCache() {
        cache.removeAllObjects()
    }

    private static func crop(cgImage: CGImage, normRect: NormalizedRect, targetSize: CGSize) -> UIImage? {
        let imgW = CGFloat(cgImage.width)
        let imgH = CGFloat(cgImage.height)
        let padded = normRect.withSafetyMargin(0.20).clamped()
        let cropRect = CGRect(
            x: CGFloat(padded.left) * imgW,
            y: CGFloat(padded.top) * imgH,
            width: max(8, CGFloat(padded.width) * imgW),
            height: max(8, CGFloat(padded.height) * imgH)
        ).intersection(CGRect(x: 0, y: 0, width: imgW, height: imgH))

        guard !cropRect.isEmpty, let croppedCg = cgImage.cropping(to: cropRect) else { return nil }
        let renderer = UIGraphicsImageRenderer(size: targetSize)
        return renderer.image { _ in
            UIImage(cgImage: croppedCg).draw(in: CGRect(origin: .zero, size: targetSize))
        }
    }
}
