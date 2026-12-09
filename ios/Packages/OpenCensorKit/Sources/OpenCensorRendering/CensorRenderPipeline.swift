import CoreGraphics
import CoreImage
import Foundation
import Metal
import OpenCensorCore

/// Protocol implemented by modular GPU redaction strategies.
public protocol CensorEffectStrategy: Sendable {
    func apply(to source: CIImage, mask: CIImage, bounds: NormalizedRect, config: CensorConfig) -> CIImage
}

/// Shared Metal-backed Core Image rendering pipeline used identically by live preview, scrubbing, and export.
public final class CensorRenderPipeline: @unchecked Sendable {
    public let context: CIContext
    private let blurEffect = CensorEffects.BlurEffect()
    private let mosaicEffect = CensorEffects.MosaicEffect()
    private let solidEffect = CensorEffects.SolidColorEffect()
    private let emojiEffect = CensorEffects.EmojiOverlayEffect()
    private let customImageLoader: @Sendable (String) -> CIImage?

    public init(
        context: CIContext? = nil,
        customImageLoader: @escaping @Sendable (String) -> CIImage? = { uri in
            let url = URL(fileURLWithPath: uri)
            return CIImage(contentsOf: url)
        }
    ) {
        if let context {
            self.context = context
        } else if let device = MTLCreateSystemDefaultDevice() {
            self.context = CIContext(mtlDevice: device, options: [.cacheIntermediates: false])
        } else {
            self.context = CIContext(options: [.useSoftwareRenderer: false])
        }
        self.customImageLoader = customImageLoader
    }

    public func render(
        frame: CIImage,
        at timestampMs: Int64,
        tracks: [PersonTrack]
    ) -> CIImage {
        var current = frame
        let customOverlay = CensorEffects.CustomImageOverlayEffect(imageProvider: customImageLoader)

        for track in tracks where track.config.isCensored {
            guard let det = track.detection(at: timestampMs),
                  let activeBox = track.activeBox(at: timestampMs),
                  let mask = MaskBuilder.buildMask(
                      for: track,
                      detection: det,
                      box: activeBox,
                      in: current.extent
                  ) else {
                continue
            }

            let strategy: any CensorEffectStrategy
            switch track.config.censorType {
            case .blur:
                strategy = blurEffect
            case .mosaic:
                strategy = mosaicEffect
            case .solidColor:
                strategy = solidEffect
            case .emoji:
                strategy = emojiEffect
            case .customImage:
                strategy = customOverlay
            }
            current = strategy.apply(to: current, mask: mask, bounds: activeBox, config: track.config)
        }

        return current
    }

    /// Samples a single pixel ARGB color from `frame` at normalized top-left coordinates `(x, y)` for the pipette tool.
    public func sampleColor(in frame: CIImage, atNormalizedPoint point: (x: Float, y: Float)) -> Int32? {
        let extent = frame.extent
        guard extent.width > 0, extent.height > 0 else { return nil }
        let ciPt = CoordinateBridge.ciPoint(fromNormalized: point, in: extent)
        let sampleX = min(max(extent.minX, floor(ciPt.x)), extent.maxX - 1)
        let sampleY = min(max(extent.minY, floor(ciPt.y)), extent.maxY - 1)
        let sampleRect = CGRect(x: sampleX, y: sampleY, width: 1, height: 1)

        var pixel = [UInt8](repeating: 0, count: 4)
        context.render(
            frame,
            toBitmap: &pixel,
            rowBytes: 4,
            bounds: sampleRect,
            format: .RGBA8,
            colorSpace: CGColorSpaceCreateDeviceRGB()
        )
        return CensorConfig.argb(
            r: Double(pixel[0]) / 255.0,
            g: Double(pixel[1]) / 255.0,
            b: Double(pixel[2]) / 255.0,
            a: 1.0
        )
    }
}
