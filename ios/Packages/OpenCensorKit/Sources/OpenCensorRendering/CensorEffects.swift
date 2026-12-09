import CoreGraphics
import CoreImage
import OpenCensorCore
import UIKit

/// Composable GPU redaction strategies backed by Core Image filters.
public enum CensorEffects {
    private static func blend(_ filtered: CIImage, over source: CIImage, mask: CIImage) -> CIImage {
        let clampedFiltered = filtered.cropped(to: source.extent)
        guard let filter = CIFilter(name: "CIBlendWithAlphaMask") else { return source }
        filter.setValue(clampedFiltered, forKey: kCIInputImageKey)
        filter.setValue(source, forKey: kCIInputBackgroundImageKey)
        filter.setValue(mask, forKey: kCIInputMaskImageKey)
        return (filter.outputImage ?? source).cropped(to: source.extent)
    }

    public struct BlurEffect: CensorEffectStrategy {
        public init() {}

        public func apply(to source: CIImage, mask: CIImage, bounds: NormalizedRect, config: CensorConfig) -> CIImage {
            let clamped = source.clampedToExtent()
            guard let blur = CIFilter(name: "CIGaussianBlur") else { return source }
            blur.setValue(clamped, forKey: kCIInputImageKey)
            blur.setValue(max(1.0, Double(config.blurStrength) * 0.75), forKey: kCIInputRadiusKey)
            guard let blurred = blur.outputImage else { return source }
            return blend(blurred, over: source, mask: mask)
        }
    }

    public struct MosaicEffect: CensorEffectStrategy {
        public init() {}

        public func apply(to source: CIImage, mask: CIImage, bounds: NormalizedRect, config: CensorConfig) -> CIImage {
            let clamped = source.clampedToExtent()
            guard let pixellate = CIFilter(name: "CIPixellate") else { return source }
            pixellate.setValue(clamped, forKey: kCIInputImageKey)
            pixellate.setValue(max(4.0, Double(config.mosaicSize)), forKey: kCIInputScaleKey)
            let ciRect = CoordinateBridge.ciRect(from: bounds, in: source.extent)
            pixellate.setValue(CIVector(x: ciRect.midX, y: ciRect.midY), forKey: kCIInputCenterKey)
            guard let mosaic = pixellate.outputImage else { return source }
            return blend(mosaic, over: source, mask: mask)
        }
    }

    public struct SolidColorEffect: CensorEffectStrategy {
        public init() {}

        public func apply(to source: CIImage, mask: CIImage, bounds: NormalizedRect, config: CensorConfig) -> CIImage {
            let rgba = config.rgbaComponents
            let color = CIColor(red: rgba.r, green: rgba.g, blue: rgba.b, alpha: rgba.a)
            let fill = CIImage(color: color).cropped(to: source.extent)
            return blend(fill, over: source, mask: mask)
        }
    }

    public final class EmojiOverlayEffect: CensorEffectStrategy, @unchecked Sendable {
        private let cache = NSCache<NSString, CIImage>()

        public init() {
            cache.countLimit = 64
        }

        public func apply(to source: CIImage, mask: CIImage, bounds: NormalizedRect, config: CensorConfig) -> CIImage {
            let emoji = config.emojiChar.isEmpty ? "😷" : config.emojiChar
            let ciRect = CoordinateBridge.ciRect(from: bounds, in: source.extent)
            guard ciRect.width >= 1, ciRect.height >= 1 else { return source }

            let bucketSize = max(64, Int(ceil(max(ciRect.width, ciRect.height) / 64.0) * 64))
            guard let glyphImage = cachedEmojiImage(emoji: emoji, size: bucketSize) else { return source }

            return placeOverlay(glyphImage, in: ciRect, rotationDeg: bounds.rotationDegrees, over: source)
        }

        private func cachedEmojiImage(emoji: String, size: Int) -> CIImage? {
            let key = "\(emoji)_\(size)" as NSString
            if let existing = cache.object(forKey: key) {
                return existing
            }
            let dim = CGFloat(size)
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1.0
            format.opaque = false
            let renderer = UIGraphicsImageRenderer(size: CGSize(width: dim, height: dim), format: format)
            let uiImage = renderer.image { _ in
                let font = UIFont.systemFont(ofSize: dim * 0.84)
                let attrs: [NSAttributedString.Key: Any] = [.font: font]
                let textSize = (emoji as NSString).size(withAttributes: attrs)
                let origin = CGPoint(
                    x: (dim - textSize.width) * 0.5,
                    y: (dim - textSize.height) * 0.5
                )
                (emoji as NSString).draw(at: origin, withAttributes: attrs)
            }
            guard let ci = CIImage(image: uiImage) else { return nil }
            cache.setObject(ci, forKey: key)
            return ci
        }
    }

    public struct CustomImageOverlayEffect: CensorEffectStrategy {
        private let imageProvider: @Sendable (String) -> CIImage?

        public init(imageProvider: @escaping @Sendable (String) -> CIImage?) {
            self.imageProvider = imageProvider
        }

        public func apply(to source: CIImage, mask: CIImage, bounds: NormalizedRect, config: CensorConfig) -> CIImage {
            guard let uri = config.customImageUri,
                  let overlay = imageProvider(uri),
                  overlay.extent.width > 0,
                  overlay.extent.height > 0 else {
                return source
            }
            let ciRect = CoordinateBridge.ciRect(from: bounds, in: source.extent)
            let dest = CensorGeometry.computeStickerDestBounds(
                box: CensorGeometry.BoundsF(
                    left: Float(ciRect.minX),
                    top: Float(ciRect.minY),
                    right: Float(ciRect.maxX),
                    bottom: Float(ciRect.maxY)
                ),
                bitmapWidth: Float(overlay.extent.width),
                bitmapHeight: Float(overlay.extent.height),
                isBuiltInKey: !uri.contains("/")
            )
            let destRect = CGRect(
                x: CGFloat(dest.left),
                y: CGFloat(dest.top),
                width: CGFloat(dest.width),
                height: CGFloat(dest.height)
            )
            let placed = transformOverlay(overlay, into: destRect, rotationDeg: bounds.rotationDegrees)
            return blend(placed, over: source, mask: mask)
        }
    }

    private static func placeOverlay(_ overlay: CIImage, in ciRect: CGRect, rotationDeg: Float, over source: CIImage) -> CIImage {
        let placed = transformOverlay(overlay, into: ciRect, rotationDeg: rotationDeg)
        return placed.composited(over: source).cropped(to: source.extent)
    }

    private static func transformOverlay(_ overlay: CIImage, into ciRect: CGRect, rotationDeg: Float) -> CIImage {
        let scaleX = ciRect.width / max(1, overlay.extent.width)
        let scaleY = ciRect.height / max(1, overlay.extent.height)
        let center = CGPoint(x: ciRect.midX, y: ciRect.midY)

        // Core Image Y-axis points up, so clockwise screen rotation is -theta in CI space.
        var t = CGAffineTransform.identity
        t = t.translatedBy(x: center.x, y: center.y)
        if abs(rotationDeg) >= 0.05 {
            t = t.rotated(by: -CGFloat(rotationDeg) * .pi / 180.0)
        }
        t = t.translatedBy(x: -ciRect.width * 0.5, y: -ciRect.height * 0.5)
        t = t.scaledBy(x: scaleX, y: scaleY)
        t = t.translatedBy(x: -overlay.extent.minX, y: -overlay.extent.minY)
        return overlay.transformed(by: t)
    }
}
