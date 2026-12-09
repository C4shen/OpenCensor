import CoreImage
import OpenCensorCore

/// Protocol implemented by modular GPU redaction strategies (blur, mosaic, solid fill, emoji, image).
public protocol CensorEffectStrategy: Sendable {
    func apply(to source: CIImage, mask: CIImage, bounds: NormalizedRect, config: CensorConfig) -> CIImage
}

/// Shared Metal-backed Core Image rendering pipeline used by preview and export.
public final class CensorRenderPipeline: @unchecked Sendable {
    public let context: CIContext

    public init(context: CIContext = CIContext(options: [.useSoftwareRenderer: false])) {
        self.context = context
    }

    public func render(frame: CIImage) -> CIImage {
        frame
    }
}
