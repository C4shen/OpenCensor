import CoreImage
import Foundation
import ImageIO
import OpenCensorCore
import OpenCensorRendering
import UIKit

/// Renders single photos through `CensorRenderPipeline` and encodes JPEG or lossless PNG output.
public struct PhotoExporter: Sendable {
    private let pipeline: CensorRenderPipeline

    public init(pipeline: CensorRenderPipeline = CensorRenderPipeline()) {
        self.pipeline = pipeline
    }

    public func exportPhoto(
        _ sourceImage: UIImage,
        tracks: [PersonTrack],
        options: ExportOptions
    ) throws -> Data {
        guard let baseCI = makeOrientedCIImage(from: sourceImage) else {
            throw CocoaError(.fileReadCorruptFile)
        }

        let working = baseCI
        let srcW = Int(working.extent.width.rounded())
        let srcH = Int(working.extent.height.rounded())
        let (targetW, targetH) = ExportOptions.scaledImageDimensions(
            width: srcW,
            height: srcH,
            maxDimensionPx: options.imageResolutionCap.maxDimensionPx
        )

        var rendered = pipeline.render(frame: working, at: 0, tracks: tracks)
        if targetW != srcW || targetH != srcH {
            let sx = CGFloat(targetW) / max(1, rendered.extent.width)
            let sy = CGFloat(targetH) / max(1, rendered.extent.height)
            rendered = rendered.transformed(by: CGAffineTransform(scaleX: sx, y: sy))
        }

        let colorSpace = CGColorSpaceCreateDeviceRGB()
        switch options.imageFormat {
        case .jpeg:
            let quality = CGFloat(min(max(options.imageJpegQuality, ExportOptions.minImageQuality), ExportOptions.maxImageQuality)) / 100.0
            guard let data = pipeline.context.jpegRepresentation(
                of: rendered,
                colorSpace: colorSpace,
                options: [CIImageRepresentationOption(rawValue: kCGImageDestinationLossyCompressionQuality as String): quality]
            ) else {
                throw CocoaError(.fileWriteUnknown)
            }
            return data

        case .png:
            guard let data = pipeline.context.pngRepresentation(
                of: rendered,
                format: .RGBA8,
                colorSpace: colorSpace
            ) else {
                throw CocoaError(.fileWriteUnknown)
            }
            return data
        }
    }

    private func makeOrientedCIImage(from image: UIImage) -> CIImage? {
        guard let cg = image.cgImage else { return nil }
        var ci = CIImage(cgImage: cg)
        let exif = Self.exifOrientation(from: image.imageOrientation)
        if exif != .up {
            ci = ci.oriented(exif)
        }
        if ci.extent.origin != .zero {
            ci = ci.transformed(by: CGAffineTransform(translationX: -ci.extent.minX, y: -ci.extent.minY))
        }
        return ci
    }

    private static func exifOrientation(from orientation: UIImage.Orientation) -> CGImagePropertyOrientation {
        switch orientation {
        case .up: return .up
        case .down: return .down
        case .left: return .left
        case .right: return .right
        case .upMirrored: return .upMirrored
        case .downMirrored: return .downMirrored
        case .leftMirrored: return .leftMirrored
        case .rightMirrored: return .rightMirrored
        @unknown default: return .up
        }
    }
}
