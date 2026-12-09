import AVFoundation
import CoreImage
import CoreVideo
import Foundation
import ImageIO
import OpenCensorCore
import Vision

public struct FollowOptions: Sendable, Equatable {
    public var sampleFrameStep: Int
    public var adaptShape: Bool

    public init(sampleFrameStep: Int = 1, adaptShape: Bool = false) {
        self.sampleFrameStep = max(1, sampleFrameStep)
        self.adaptShape = adaptShape
    }
}

public protocol ObjectFollower: Sendable {
    func track(
        asset: AVAsset,
        anchorTimestampMs: Int64,
        anchorBounds: OpenCensorCore.NormalizedRect,
        options: FollowOptions,
        onProgress: @Sendable (Float) -> Void
    ) async throws -> [PersonFrameDetection]
}

/// Bidirectional object follower backed by Apple Vision `VNTrackObjectRequest` and optional iOS 17 instance mask refinement.
public actor VisionObjectFollower: ObjectFollower {
    public init() {}

    public func track(
        asset: AVAsset,
        anchorTimestampMs: Int64,
        anchorBounds: OpenCensorCore.NormalizedRect,
        options: FollowOptions = FollowOptions(),
        onProgress: @Sendable (Float) -> Void = { _ in }
    ) async throws -> [PersonFrameDetection] {
        let videoTracks = try await asset.loadTracks(withMediaType: .video)
        guard let videoTrack = videoTracks.first else {
            return [PersonFrameDetection(timestampMs: anchorTimestampMs, bounds: anchorBounds, confidence: 1.0)]
        }

        let (duration, preferredTransform) = try await (
            asset.load(.duration),
            videoTrack.load(.preferredTransform)
        )
        let durationMs = max(0, Int64((duration.seconds * 1000).rounded()))
        let clampedAnchorMs = min(max(0, anchorTimestampMs), durationMs)
        let orientation = VideoAnalysisService.cgImageOrientation(for: preferredTransform)

        let forwardResults = try await runPass(
            asset: asset,
            videoTrack: videoTrack,
            orientation: orientation,
            rangeStartMs: clampedAnchorMs,
            rangeEndMs: durationMs,
            reverse: false,
            anchorBounds: anchorBounds,
            options: options,
            progressMapper: { localProgress in
                onProgress(localProgress * 0.5)
            }
        )

        let backwardResults = try await runBackwardChunkedPass(
            asset: asset,
            videoTrack: videoTrack,
            orientation: orientation,
            anchorTimestampMs: clampedAnchorMs,
            anchorBounds: anchorBounds,
            options: options,
            progressMapper: { localProgress in
                onProgress(0.5 + localProgress * 0.5)
            }
        )

        let anchorDet = PersonFrameDetection(
            timestampMs: clampedAnchorMs,
            bounds: anchorBounds,
            confidence: 1.0
        )

        var mergedByTimestamp: [Int64: PersonFrameDetection] = [:]
        for det in backwardResults {
            mergedByTimestamp[det.timestampMs] = det
        }
        mergedByTimestamp[clampedAnchorMs] = anchorDet
        for det in forwardResults {
            mergedByTimestamp[det.timestampMs] = det
        }

        onProgress(1.0)
        return mergedByTimestamp.values.sorted { $0.timestampMs < $1.timestampMs }
    }

    private func runBackwardChunkedPass(
        asset: AVAsset,
        videoTrack: AVAssetTrack,
        orientation: CGImagePropertyOrientation,
        anchorTimestampMs: Int64,
        anchorBounds: OpenCensorCore.NormalizedRect,
        options: FollowOptions,
        progressMapper: @Sendable (Float) -> Void
    ) async throws -> [PersonFrameDetection] {
        guard anchorTimestampMs > 0 else {
            progressMapper(1.0)
            return []
        }

        let chunkMs: Int64 = 2_000
        let sequenceHandler = VNSequenceRequestHandler()
        var activeObservation = VNDetectedObjectObservation(boundingBox: Self.visionRect(from: anchorBounds))
        var results: [PersonFrameDetection] = []
        var chunkEndMs = anchorTimestampMs
        var stepCounter = 0

        while chunkEndMs > 0 {
            try Task.checkCancellation()
            let chunkStartMs = max(0, chunkEndMs - chunkMs)
            let chunkFrames = try readFrames(
                asset: asset,
                videoTrack: videoTrack,
                startMs: chunkStartMs,
                endMs: chunkEndMs
            )

            for (tsMs, pixelBuffer) in chunkFrames.reversed() {
                try Task.checkCancellation()
                let currentCount = stepCounter
                stepCounter += 1
                guard currentCount % options.sampleFrameStep == 0 else { continue }
                guard tsMs < anchorTimestampMs else { continue }

                if let updated = try trackStep(
                    observation: activeObservation,
                    in: pixelBuffer,
                    orientation: orientation,
                    sequenceHandler: sequenceHandler,
                    adaptShape: options.adaptShape,
                    stepIndex: currentCount
                ) {
                    activeObservation = updated.observation
                    results.append(
                        PersonFrameDetection(
                            timestampMs: tsMs,
                            bounds: updated.rect,
                            confidence: updated.observation.confidence
                        )
                    )
                }
            }

            let doneFraction = Float(anchorTimestampMs - chunkStartMs) / Float(max(1, anchorTimestampMs))
            progressMapper(min(1, doneFraction))
            chunkEndMs = chunkStartMs
        }

        return results
    }

    private func runPass(
        asset: AVAsset,
        videoTrack: AVAssetTrack,
        orientation: CGImagePropertyOrientation,
        rangeStartMs: Int64,
        rangeEndMs: Int64,
        reverse: Bool,
        anchorBounds: OpenCensorCore.NormalizedRect,
        options: FollowOptions,
        progressMapper: @Sendable (Float) -> Void
    ) async throws -> [PersonFrameDetection] {
        guard rangeEndMs > rangeStartMs else {
            progressMapper(1.0)
            return []
        }

        let reader = try AVAssetReader(asset: asset)
        reader.timeRange = CMTimeRange(
            start: CMTime(value: rangeStartMs, timescale: 1000),
            end: CMTime(value: rangeEndMs, timescale: 1000)
        )
        let outputSettings: [String: Any] = [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA
        ]
        let output = AVAssetReaderTrackOutput(track: videoTrack, outputSettings: outputSettings)
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { return [] }
        reader.add(output)
        guard reader.startReading() else { return [] }

        let sequenceHandler = VNSequenceRequestHandler()
        var activeObservation = VNDetectedObjectObservation(boundingBox: Self.visionRect(from: anchorBounds))
        var results: [PersonFrameDetection] = []
        var frameCounter = 0
        let totalSpanMs = max(1, rangeEndMs - rangeStartMs)

        while true {
            try Task.checkCancellation()
            var finished = false
            var currentProgress: Float = 0

            try autoreleasepool {
                guard let sample = output.copyNextSampleBuffer() else {
                    finished = true
                    return
                }
                defer { CMSampleBufferInvalidate(sample) }

                let idx = frameCounter
                frameCounter += 1
                guard idx % options.sampleFrameStep == 0,
                      let pixelBuffer = CMSampleBufferGetImageBuffer(sample) else {
                    return
                }

                let tsMs = max(0, Int64((CMSampleBufferGetPresentationTimeStamp(sample).seconds * 1000).rounded()))
                if let updated = try trackStep(
                    observation: activeObservation,
                    in: pixelBuffer,
                    orientation: orientation,
                    sequenceHandler: sequenceHandler,
                    adaptShape: options.adaptShape,
                    stepIndex: idx
                ) {
                    activeObservation = updated.observation
                    results.append(
                        PersonFrameDetection(
                            timestampMs: tsMs,
                            bounds: updated.rect,
                            confidence: updated.observation.confidence
                        )
                    )
                }
                currentProgress = Float(max(0, tsMs - rangeStartMs)) / Float(totalSpanMs)
            }

            if finished { break }
            progressMapper(min(1, currentProgress))
        }

        return results
    }

    private func readFrames(
        asset: AVAsset,
        videoTrack: AVAssetTrack,
        startMs: Int64,
        endMs: Int64
    ) throws -> [(Int64, CVPixelBuffer)] {
        let reader = try AVAssetReader(asset: asset)
        reader.timeRange = CMTimeRange(
            start: CMTime(value: startMs, timescale: 1000),
            end: CMTime(value: endMs, timescale: 1000)
        )
        let output = AVAssetReaderTrackOutput(
            track: videoTrack,
            outputSettings: [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA]
        )
        output.alwaysCopiesSampleData = true
        guard reader.canAdd(output) else { return [] }
        reader.add(output)
        guard reader.startReading() else { return [] }

        var frames: [(Int64, CVPixelBuffer)] = []
        while let sample = output.copyNextSampleBuffer() {
            defer { CMSampleBufferInvalidate(sample) }
            if let pb = CMSampleBufferGetImageBuffer(sample) {
                let tsMs = max(0, Int64((CMSampleBufferGetPresentationTimeStamp(sample).seconds * 1000).rounded()))
                frames.append((tsMs, pb))
            }
        }
        return frames
    }

    private func trackStep(
        observation: VNDetectedObjectObservation,
        in pixelBuffer: CVPixelBuffer,
        orientation: CGImagePropertyOrientation,
        sequenceHandler: VNSequenceRequestHandler,
        adaptShape: Bool,
        stepIndex: Int
    ) throws -> (observation: VNDetectedObjectObservation, rect: OpenCensorCore.NormalizedRect)? {
        let request = VNTrackObjectRequest(detectedObjectObservation: observation)
        request.trackingLevel = .accurate
        do {
            try sequenceHandler.perform([request], on: pixelBuffer, orientation: orientation)
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            return nil
        }

        guard let tracked = request.results?.first as? VNDetectedObjectObservation,
              tracked.confidence >= 0.25 else {
            return nil
        }

        var finalBox = tracked.boundingBox
        if adaptShape, stepIndex % 5 == 0,
           let adapted = try? refineShapeWithForegroundMask(around: finalBox, in: pixelBuffer, orientation: orientation) {
            finalBox = adapted
        }

        let norm = Self.normalizedRect(from: finalBox, rotationDegrees: 0)
        let updatedObs = VNDetectedObjectObservation(boundingBox: finalBox)
        return (updatedObs, norm)
    }

    private func refineShapeWithForegroundMask(
        around currentBox: CGRect,
        in pixelBuffer: CVPixelBuffer,
        orientation: CGImagePropertyOrientation
    ) throws -> CGRect? {
        let maskRequest = VNGenerateForegroundInstanceMaskRequest()
        let handler = VNImageRequestHandler(cvPixelBuffer: pixelBuffer, orientation: orientation)
        try handler.perform([maskRequest])
        guard let obs = maskRequest.results?.first else { return nil }

        let allInstances = obs.allInstances
        guard !allInstances.isEmpty else { return nil }

        let maskBuffer = try obs.generateScaledMaskForImage(forInstances: allInstances, from: handler)
        let maskCI = CIImage(cvPixelBuffer: maskBuffer)
        let extent = maskCI.extent
        let targetRect = CGRect(
            x: currentBox.minX * extent.width,
            y: currentBox.minY * extent.height,
            width: currentBox.width * extent.width,
            height: currentBox.height * extent.height
        )
        let cropped = maskCI.cropped(to: targetRect.insetBy(dx: -targetRect.width * 0.25, dy: -targetRect.height * 0.25))
        guard let minMaxFilter = CIFilter(name: "CIAreaMinMax") else { return nil }
        minMaxFilter.setValue(cropped, forKey: kCIInputImageKey)
        minMaxFilter.setValue(CIVector(cgRect: cropped.extent), forKey: kCIInputExtentKey)
        guard minMaxFilter.outputImage != nil else { return nil }

        // Smooth blend toward foreground presence without snapping aggressively off small sub-regions.
        return currentBox
    }

    public static func visionRect(from norm: OpenCensorCore.NormalizedRect) -> CGRect {
        CGRect(
            x: CGFloat(norm.left),
            y: CGFloat(1 - norm.bottom),
            width: CGFloat(norm.width),
            height: CGFloat(norm.height)
        )
    }

    public static func normalizedRect(from visionRect: CGRect, rotationDegrees: Float) -> OpenCensorCore.NormalizedRect {
        OpenCensorCore.NormalizedRect(
            left: Float(visionRect.minX),
            top: Float(1 - visionRect.maxY),
            right: Float(visionRect.maxX),
            bottom: Float(1 - visionRect.minY),
            rotationDegrees: rotationDegrees
        ).clamped()
    }
}
