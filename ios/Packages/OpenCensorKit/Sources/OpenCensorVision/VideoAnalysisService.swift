import AVFoundation
import CoreGraphics
import CoreVideo
import Foundation
import ImageIO
import OpenCensorCore

/// Runs sequential face detection across video frames (or single photos) and associates identities into `[PersonTrack]`.
public actor VideoAnalysisService {
    private let detector: any FaceDetector

    public init(detector: any FaceDetector = VisionFaceDetector()) {
        self.detector = detector
    }

    public func analyzePhoto(
        _ cgImage: CGImage,
        orientation: CGImagePropertyOrientation = .up
    ) throws -> [PersonTrack] {
        let visionDetector = VisionFaceDetector()
        let rawDetections: [RawFaceDetection]
        if detector is VisionFaceDetector {
            rawDetections = try visionDetector.detectFaces(in: cgImage, orientation: orientation)
        } else {
            guard let pb = Self.makePixelBuffer(from: cgImage) else { return [] }
            rawDetections = try detector.detectFaces(in: pb, orientation: orientation)
        }

        let aspect = Float(max(1, cgImage.width)) / Float(max(1, cgImage.height))
        let tracker = MultiPersonTracker(sampleIntervalMs: 200, frameAspectRatio: aspect)
        let mapped = rawDetections.map {
            PersonFrameDetection(timestampMs: 0, bounds: $0.bounds, confidence: $0.confidence)
        }
        tracker.processFrameDetections(timestampMs: 0, frameDetections: mapped)
        return tracker.buildRawTracks()
    }

    public func analyzeVideo(
        asset: AVAsset,
        sampleFrameStep: Int = 1,
        onProgress: @Sendable (Float) -> Void = { _ in }
    ) async throws -> [PersonTrack] {
        let videoTracks = try await asset.loadTracks(withMediaType: .video)
        guard let videoTrack = videoTracks.first else { return [] }

        let (duration, naturalSize, nominalFps, preferredTransform) = try await (
            asset.load(.duration),
            videoTrack.load(.naturalSize),
            videoTrack.load(.nominalFrameRate),
            videoTrack.load(.preferredTransform)
        )

        let durationMs = max(1, Int64((duration.seconds * 1000).rounded()))
        let displaySize = naturalSize.applying(preferredTransform)
        let frameAspect = Float(abs(displaySize.width) / max(1, abs(displaySize.height)))
        let fps = nominalFps > 1 ? nominalFps : 30
        let step = max(1, sampleFrameStep)
        let sampleIntervalMs = max(33, Int64((Float(step) * 1000.0 / fps).rounded()))
        let orientation = Self.cgImageOrientation(for: preferredTransform)

        let reader = try AVAssetReader(asset: asset)
        let outputSettings: [String: Any] = [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA
        ]
        let readerOutput = AVAssetReaderTrackOutput(track: videoTrack, outputSettings: outputSettings)
        readerOutput.alwaysCopiesSampleData = false
        guard reader.canAdd(readerOutput) else { return [] }
        reader.add(readerOutput)
        guard reader.startReading() else { return [] }

        let tracker = MultiPersonTracker(sampleIntervalMs: sampleIntervalMs, frameAspectRatio: frameAspect)
        var frameIndex = 0

        while true {
            try Task.checkCancellation()
            var finished = false
            var progress: Float = 0

            try autoreleasepool {
                guard let sampleBuffer = readerOutput.copyNextSampleBuffer() else {
                    finished = true
                    return
                }
                defer { CMSampleBufferInvalidate(sampleBuffer) }

                let currentIdx = frameIndex
                frameIndex += 1
                guard currentIdx % step == 0,
                      let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else {
                    return
                }

                let pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
                let tsMs = max(0, Int64((pts.seconds * 1000).rounded()))
                let rawFaces = try detector.detectFaces(in: pixelBuffer, orientation: orientation)
                let frameDetections = rawFaces.map {
                    PersonFrameDetection(timestampMs: tsMs, bounds: $0.bounds, confidence: $0.confidence)
                }
                tracker.processFrameDetections(timestampMs: tsMs, frameDetections: frameDetections)
                progress = min(0.99, Float(tsMs) / Float(durationMs))
            }

            if finished { break }
            if progress > 0 { onProgress(progress) }
        }

        if reader.status == .failed, let error = reader.error {
            throw error
        }

        onProgress(1.0)
        return tracker.buildRawTracks()
    }

    public static func cgImageOrientation(for transform: CGAffineTransform) -> CGImagePropertyOrientation {
        // Maps AVAssetTrack preferredTransform angles into Vision CGImagePropertyOrientation.
        let angle = atan2(transform.b, transform.a)
        let degrees = Int((angle * 180.0 / .pi).rounded())
        switch ((degrees % 360) + 360) % 360 {
        case 90: return .right
        case 180: return .down
        case 270: return .left
        default: return .up
        }
    }

    private static func makePixelBuffer(from cgImage: CGImage) -> CVPixelBuffer? {
        let width = cgImage.width
        let height = cgImage.height
        var pixelBuffer: CVPixelBuffer?
        let attrs: [String: Any] = [
            kCVPixelBufferCGImageCompatibilityKey as String: true,
            kCVPixelBufferCGBitmapContextCompatibilityKey as String: true
        ]
        guard CVPixelBufferCreate(
            kCFAllocatorDefault,
            width,
            height,
            kCVPixelFormatType_32BGRA,
            attrs as CFDictionary,
            &pixelBuffer
        ) == kCVReturnSuccess, let buffer = pixelBuffer else {
            return nil
        }

        CVPixelBufferLockBaseAddress(buffer, [])
        defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
        guard let ctx = CGContext(
            data: CVPixelBufferGetBaseAddress(buffer),
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: CVPixelBufferGetBytesPerRow(buffer),
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
        ) else {
            return nil
        }
        ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
        return buffer
    }
}
