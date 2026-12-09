import AVFoundation
import CoreGraphics
import CoreImage
import CoreVideo
import OpenCensorCore
@testable import OpenCensorMedia
import OpenCensorRendering
import os
import UIKit
import XCTest

final class MediaExportIntegrationTests: XCTestCase {
    private var tempDir: URL!

    override func setUp() async throws {
        tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("OpenCensorMediaTests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
    }

    override func tearDown() async throws {
        if let tempDir, FileManager.default.fileExists(atPath: tempDir.path) {
            try? FileManager.default.removeItem(at: tempDir)
        }
    }

    func testHardwareVideoExporterProducesValidCensoredMP4() async throws {
        let inputURL = tempDir.appendingPathComponent("input.mp4")
        let outputURL = tempDir.appendingPathComponent("output.mp4")
        try await makeSyntheticVideo(at: inputURL, width: 320, height: 240, frameCount: 15, fps: 15)

        let pipeline = CensorRenderPipeline(context: CIContext(options: [.useSoftwareRenderer: true]))
        let exporter = HardwareVideoExporter(pipeline: pipeline)

        let track = PersonTrack(
            personId: 1,
            label: "Center",
            detections: [
                PersonFrameDetection(
                    timestampMs: 0,
                    bounds: NormalizedRect(left: 0.25, top: 0.25, right: 0.75, bottom: 0.75),
                    confidence: 1.0
                ),
                PersonFrameDetection(
                    timestampMs: 1000,
                    bounds: NormalizedRect(left: 0.25, top: 0.25, right: 0.75, bottom: 0.75),
                    confidence: 1.0
                )
            ],
            config: CensorConfig(isCensored: true, censorType: .solidColor, maskShape: .rectangle, safetyMargin: 0),
            isGapSplittingDisabled: true
        )

        let progressLock = OSAllocatedUnfairLock<Float>(initialState: 0)
        let exportedURL = try await exporter.exportVideo(
            asset: AVURLAsset(url: inputURL),
            to: outputURL,
            tracks: [track],
            options: ExportOptions(videoBitrateBps: 2_000_000, videoCodec: .h264, videoResolutionCap: .original),
            keepAudio: false,
            onProgress: { p in progressLock.withLock { $0 = max($0, p) } }
        )

        XCTAssertTrue(FileManager.default.fileExists(atPath: exportedURL.path))
        XCTAssertEqual(progressLock.withLock { $0 }, 1.0, accuracy: 0.01)

        let outAsset = AVURLAsset(url: exportedURL)
        let outDuration = try await outAsset.load(.duration)
        XCTAssertGreaterThan(outDuration.seconds, 0.8)
    }

    func testPhotoExporterJpegAndPngWithResolutionCap() throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = true
        let img = UIGraphicsImageRenderer(size: CGSize(width: 2400, height: 1200), format: format).image { ctx in
            ctx.cgContext.setFillColor(UIColor.blue.cgColor)
            ctx.cgContext.fill(CGRect(x: 0, y: 0, width: 2400, height: 1200))
        }

        let pipeline = CensorRenderPipeline(context: CIContext(options: [.useSoftwareRenderer: true]))
        let exporter = PhotoExporter(pipeline: pipeline)

        let track = PersonTrack(
            personId: 1,
            label: "Box",
            detections: [PersonFrameDetection(timestampMs: 0, bounds: .defaultCenterFaceBox, confidence: 1.0)],
            config: CensorConfig(isCensored: true, censorType: .solidColor, maskShape: .rectangle)
        )

        let jpegData = try exporter.exportPhoto(
            img,
            tracks: [track],
            options: ExportOptions(imageJpegQuality: 80, imageFormat: .jpeg, imageResolutionCap: .p1080)
        )
        let decodedJpeg = UIImage(data: jpegData)
        XCTAssertNotNil(decodedJpeg)
        XCTAssertEqual(Int(decodedJpeg?.size.width ?? 0), 1080)
        XCTAssertEqual(Int(decodedJpeg?.size.height ?? 0), 540)

        let pngData = try exporter.exportPhoto(
            img,
            tracks: [track],
            options: ExportOptions(imageFormat: .png, imageResolutionCap: .p1080)
        )
        XCTAssertFalse(pngData.isEmpty)
        XCTAssertNotNil(UIImage(data: pngData))
    }

    private func makeSyntheticVideo(
        at url: URL,
        width: Int,
        height: Int,
        frameCount: Int,
        fps: Int32
    ) async throws {
        let writer = try AVAssetWriter(outputURL: url, fileType: .mp4)
        let input = AVAssetWriterInput(
            mediaType: .video,
            outputSettings: [
                AVVideoCodecKey: AVVideoCodecType.h264,
                AVVideoWidthKey: width,
                AVVideoHeightKey: height
            ]
        )
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(
            assetWriterInput: input,
            sourcePixelBufferAttributes: [
                kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
                kCVPixelBufferWidthKey as String: width,
                kCVPixelBufferHeightKey as String: height
            ]
        )
        guard writer.canAdd(input) else { throw CocoaError(.fileWriteUnknown) }
        writer.add(input)
        guard writer.startWriting() else {
            throw writer.error ?? CocoaError(.fileWriteUnknown)
        }
        writer.startSession(atSourceTime: .zero)

        for i in 0..<frameCount {
            while !input.isReadyForMoreMediaData {
                try await Task.sleep(for: .milliseconds(5))
            }
            guard let pool = adaptor.pixelBufferPool else {
                throw XCTSkip("AVAssetWriter pixelBufferPool unavailable in this Simulator environment")
            }
            var pb: CVPixelBuffer?
            CVPixelBufferPoolCreatePixelBuffer(kCFAllocatorDefault, pool, &pb)
            guard let buffer = pb else { continue }
            CVPixelBufferLockBaseAddress(buffer, [])
            if let ctx = CGContext(
                data: CVPixelBufferGetBaseAddress(buffer),
                width: width,
                height: height,
                bitsPerComponent: 8,
                bytesPerRow: CVPixelBufferGetBytesPerRow(buffer),
                space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
            ) {
                ctx.setFillColor(UIColor.darkGray.cgColor)
                ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))
                ctx.setFillColor(UIColor.white.cgColor)
                let x = 40 + i * 8
                ctx.fill(CGRect(x: x, y: 80, width: 64, height: 64))
            }
            CVPixelBufferUnlockBaseAddress(buffer, [])
            adaptor.append(buffer, withPresentationTime: CMTime(value: CMTimeValue(i), timescale: fps))
        }

        input.markAsFinished()
        await writer.finishWriting()
    }
}
