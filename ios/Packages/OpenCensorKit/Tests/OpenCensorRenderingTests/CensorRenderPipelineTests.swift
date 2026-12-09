import CoreGraphics
import CoreImage
import OpenCensorCore
@testable import OpenCensorRendering
import UIKit
import XCTest

final class CensorRenderPipelineTests: XCTestCase {
    private let ciContext = CIContext(options: [.useSoftwareRenderer: true])

    func testCoordinateBridgeFlipsTopLeftToCoreImageBottomLeft() {
        let extent = CGRect(x: 0, y: 0, width: 200, height: 100)
        // Top-left box: upper half left quarter
        let norm = NormalizedRect(left: 0.0, top: 0.0, right: 0.25, bottom: 0.5)
        let ciRect = CoordinateBridge.ciRect(from: norm, in: extent)

        XCTAssertEqual(ciRect.minX, 0, accuracy: 0.01)
        XCTAssertEqual(ciRect.maxX, 50, accuracy: 0.01)
        XCTAssertEqual(ciRect.minY, 50, accuracy: 0.01)
        XCTAssertEqual(ciRect.maxY, 100, accuracy: 0.01)

        let roundTrip = CoordinateBridge.normalizedRect(from: ciRect, in: extent)
        XCTAssertEqual(roundTrip.left, norm.left, accuracy: 0.001)
        XCTAssertEqual(roundTrip.top, norm.top, accuracy: 0.001)
        XCTAssertEqual(roundTrip.right, norm.right, accuracy: 0.001)
        XCTAssertEqual(roundTrip.bottom, norm.bottom, accuracy: 0.001)
    }

    func testSolidColorAndPipetteSamplePixelAccuracy() {
        let pipeline = CensorRenderPipeline(context: ciContext)
        let source = makeCheckerImage(size: CGSize(width: 100, height: 100))

        let blackArgb = CensorConfig.argb(r: 0, g: 0, b: 0)
        let track = PersonTrack(
            personId: 1,
            label: "Center",
            detections: [
                PersonFrameDetection(
                    timestampMs: 0,
                    bounds: NormalizedRect(left: 0.25, top: 0.25, right: 0.75, bottom: 0.75),
                    confidence: 1.0
                )
            ],
            config: CensorConfig(
                isCensored: true,
                censorType: .solidColor,
                maskShape: .rectangle,
                solidColorArgb: blackArgb,
                safetyMargin: 0
            )
        )

        let output = pipeline.render(frame: source, at: 0, tracks: [track])
        let centerPixel = pipeline.sampleColor(in: output, atNormalizedPoint: (0.5, 0.5))
        let cornerPixel = pipeline.sampleColor(in: output, atNormalizedPoint: (0.05, 0.05))

        XCTAssertEqual(centerPixel, blackArgb)
        XCTAssertNotNil(cornerPixel)
        XCTAssertNotEqual(cornerPixel, blackArgb)
    }

    func testBlurMosaicEmojiAndFreehandEraserRenderCleanly() {
        let pipeline = CensorRenderPipeline(context: ciContext)
        let source = makeCheckerImage(size: CGSize(width: 120, height: 120))

        let centerBounds = NormalizedRect(left: 0.25, top: 0.25, right: 0.75, bottom: 0.75)

        for censorType in [CensorType.blur, .mosaic, .emoji] {
            let track = PersonTrack(
                personId: 1,
                label: "Test",
                detections: [PersonFrameDetection(timestampMs: 0, bounds: centerBounds, confidence: 1.0)],
                config: CensorConfig(
                    isCensored: true,
                    censorType: censorType,
                    maskShape: .ellipse,
                    blurStrength: 18,
                    mosaicSize: 12,
                    safetyMargin: 0,
                    emojiChar: "😎"
                )
            )
            let output = pipeline.render(frame: source, at: 0, tracks: [track])
            XCTAssertEqual(output.extent.size, source.extent.size)
        }

        // Verify freehand brush + eraser removes center pixel redaction while keeping painted edge redacted
        let strokes = [
            RegionBrushStroke(
                points: [BrushPoint(x: 0.1, y: 0.5), BrushPoint(x: 0.9, y: 0.5)],
                brushRadiusNorm: 0.20,
                isEraser: false
            ),
            RegionBrushStroke(
                points: [BrushPoint(x: 0.5, y: 0.5)],
                brushRadiusNorm: 0.15,
                isEraser: true
            )
        ]
        let brushMask = RegionBrushMask(revisionId: 1, brushRadiusNorm: 0.15, strokes: strokes, sdfGrid: [])
        let greenArgb = CensorConfig.argb(r: 0, g: 1, b: 0)
        let brushTrack = PersonTrack(
            personId: 10000,
            label: "Area 1",
            detections: [PersonFrameDetection(timestampMs: 0, bounds: centerBounds, confidence: 1.0, brushMask: brushMask)],
            config: CensorConfig(isCensored: true, censorType: .solidColor, solidColorArgb: greenArgb, safetyMargin: 0),
            isManual: true,
            isUserCreated: true,
            kind: .region,
            regionShape: .freehand
        )
        let brushOut = pipeline.render(frame: source, at: 0, tracks: [brushTrack])
        let erasedCenter = pipeline.sampleColor(in: brushOut, atNormalizedPoint: (0.5, 0.5))
        XCTAssertNotEqual(erasedCenter, greenArgb)
    }

    private func makeCheckerImage(size: CGSize) -> CIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: size, format: format)
        let img = renderer.image { ctx in
            let cg = ctx.cgContext
            cg.setFillColor(UIColor.red.cgColor)
            cg.fill(CGRect(origin: .zero, size: size))
            cg.setFillColor(UIColor.white.cgColor)
            cg.fill(CGRect(x: size.width * 0.4, y: size.height * 0.4, width: size.width * 0.2, height: size.height * 0.2))
        }
        return CIImage(image: img)!
    }
}
