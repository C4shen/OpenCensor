import AVFoundation
import CoreGraphics
import CoreVideo
import OpenCensorCore
@testable import OpenCensorVision
import os
import UIKit
import XCTest

private struct MockFaceDetector: FaceDetector {
    let detectionsPerCall: [RawFaceDetection]

    func detectFaces(in pixelBuffer: CVPixelBuffer, orientation: CGImagePropertyOrientation) throws -> [RawFaceDetection] {
        detectionsPerCall
    }
}

final class VisionTrackingTests: XCTestCase {
    private var tempDir: URL!

    override func setUp() async throws {
        tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("OpenCensorVisionTests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
    }

    override func tearDown() async throws {
        if let tempDir, FileManager.default.fileExists(atPath: tempDir.path) {
            try? FileManager.default.removeItem(at: tempDir)
        }
    }

    func testVideoAnalysisServiceBuildsPersistentTrackFromMockDetector() async throws {
        let videoURL = tempDir.appendingPathComponent("analysis.mp4")
        try await makeSyntheticVideo(at: videoURL, width: 320, height: 240, frameCount: 12, fps: 12)

        let mock = MockFaceDetector(detectionsPerCall: [
            RawFaceDetection(
                bounds: NormalizedRect(left: 0.3, top: 0.25, right: 0.5, bottom: 0.55),
                confidence: 0.92
            )
        ])
        let service = VideoAnalysisService(detector: mock)

        let progressLock = OSAllocatedUnfairLock<Float>(initialState: 0)
        let tracks = try await service.analyzeVideo(
            asset: AVURLAsset(url: videoURL),
            sampleFrameStep: 2,
            onProgress: { p in progressLock.withLock { $0 = max($0, p) } }
        )

        XCTAssertEqual(tracks.count, 1)
        XCTAssertEqual(tracks[0].detections.count, 6)
        XCTAssertEqual(progressLock.withLock { $0 }, 1.0, accuracy: 0.01)
    }

    func testVisionObjectFollowerProducesAnchorAndValidNormalizedBounds() async throws {
        let videoURL = tempDir.appendingPathComponent("follow.mp4")
        try await makeSyntheticVideo(at: videoURL, width: 320, height: 240, frameCount: 15, fps: 15)

        let follower = VisionObjectFollower()
        let anchorBox = NormalizedRect(left: 0.25, top: 0.33, right: 0.45, bottom: 0.60)
        let progressLock = OSAllocatedUnfairLock<Float>(initialState: 0)

        let tracked = try await follower.track(
            asset: AVURLAsset(url: videoURL),
            anchorTimestampMs: 400,
            anchorBounds: anchorBox,
            options: FollowOptions(sampleFrameStep: 2, adaptShape: false),
            onProgress: { p in progressLock.withLock { $0 = max($0, p) } }
        )

        XCTAssertFalse(tracked.isEmpty)
        XCTAssertTrue(tracked.contains { $0.timestampMs == 400 })
        XCTAssertEqual(progressLock.withLock { $0 }, 1.0, accuracy: 0.01)
        for det in tracked {
            XCTAssertGreaterThanOrEqual(det.bounds.left, 0)
            XCTAssertLessThanOrEqual(det.bounds.right, 1)
        }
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
                ctx.setFillColor(UIColor.black.cgColor)
                ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))
                ctx.setFillColor(UIColor.white.cgColor)
                let x = 60 + i * 6
                ctx.fill(CGRect(x: x, y: 80, width: 64, height: 64))
            }
            CVPixelBufferUnlockBaseAddress(buffer, [])
            adaptor.append(buffer, withPresentationTime: CMTime(value: CMTimeValue(i), timescale: fps))
        }

        input.markAsFinished()
        await writer.finishWriting()
    }
}
