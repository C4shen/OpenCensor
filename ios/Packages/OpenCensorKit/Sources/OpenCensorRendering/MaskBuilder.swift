import CoreGraphics
import CoreImage
import OpenCensorCore
import UIKit

/// Builds resolution-independent alpha mask `CIImage`s for faces, geometric regions, and freehand brush masks.
public enum MaskBuilder {
    /// Generates an alpha mask `CIImage` matching `extent` in Core Image coordinates (white opaque inside, transparent outside).
    public static func buildMask(
        for track: PersonTrack,
        detection: PersonFrameDetection,
        box: NormalizedRect,
        in extent: CGRect
    ) -> CIImage? {
        guard extent.width >= 1, extent.height >= 1 else { return nil }

        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = false

        let renderer = UIGraphicsImageRenderer(size: extent.size, format: format)
        let uiImage = renderer.image { ctx in
            let cg = ctx.cgContext
            let drawRect = CoordinateBridge.topLeftRect(from: box, in: extent.size)
            guard drawRect.width >= 0.5, drawRect.height >= 0.5 else { return }

            cg.saveGState()
            let center = CGPoint(x: drawRect.midX, y: drawRect.midY)
            cg.translateBy(x: center.x, y: center.y)
            if abs(box.rotationDegrees) >= 0.05 {
                cg.rotate(by: CGFloat(box.rotationDegrees) * .pi / 180.0)
            }
            let localRect = CGRect(
                x: -drawRect.width * 0.5,
                y: -drawRect.height * 0.5,
                width: drawRect.width,
                height: drawRect.height
            )

            if let brushMask = detection.brushMask, !brushMask.strokes.isEmpty {
                drawBrushStrokes(brushMask, in: localRect, frameSize: extent.size, context: cg)
            } else {
                cg.setFillColor(UIColor.white.cgColor)
                switch resolvedShape(for: track) {
                case .ellipse:
                    cg.fillEllipse(in: localRect)
                case .rectangle:
                    cg.fill(localRect)
                }
            }
            cg.restoreGState()
        }

        guard let ciMask = CIImage(image: uiImage) else { return nil }
        if extent.origin != .zero {
            return ciMask.transformed(by: CGAffineTransform(translationX: extent.minX, y: extent.minY))
        }
        return ciMask
    }

    private static func resolvedShape(for track: PersonTrack) -> MaskShape {
        if track.kind == .region, let regionShape = track.regionShape {
            return regionShape == .rectangle ? .rectangle : .ellipse
        }
        return track.config.maskShape
    }

    private static func drawBrushStrokes(
        _ mask: RegionBrushMask,
        in localRect: CGRect,
        frameSize: CGSize,
        context cg: CGContext
    ) {
        let minFrameDim = min(frameSize.width, frameSize.height)
        for stroke in mask.strokes where !stroke.points.isEmpty {
            let radiusPx = max(2, CGFloat(stroke.brushRadiusNorm) * minFrameDim)
            cg.saveGState()
            cg.setBlendMode(stroke.isEraser ? .clear : .normal)
            cg.setStrokeColor(UIColor.white.cgColor)
            cg.setFillColor(UIColor.white.cgColor)
            cg.setLineCap(.round)
            cg.setLineJoin(.round)
            cg.setLineWidth(radiusPx * 2)

            if stroke.points.count == 1 {
                let p = stroke.points[0]
                let px = localRect.minX + CGFloat(p.x) * localRect.width
                let py = localRect.minY + CGFloat(p.y) * localRect.height
                cg.fillEllipse(in: CGRect(x: px - radiusPx, y: py - radiusPx, width: radiusPx * 2, height: radiusPx * 2))
            } else {
                cg.beginPath()
                for (idx, pt) in stroke.points.enumerated() {
                    let px = localRect.minX + CGFloat(pt.x) * localRect.width
                    let py = localRect.minY + CGFloat(pt.y) * localRect.height
                    if idx == 0 {
                        cg.move(to: CGPoint(x: px, y: py))
                    } else {
                        cg.addLine(to: CGPoint(x: px, y: py))
                    }
                }
                if stroke.isFilledContour {
                    cg.closePath()
                    cg.drawPath(using: .fillStroke)
                } else {
                    cg.strokePath()
                }
            }
            cg.restoreGState()
        }
    }
}
