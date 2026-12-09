import AVFoundation
import CoreImage
import CoreVideo
import Foundation
import ImageIO
import OpenCensorCore
import OpenCensorRendering

/// Hardware-accelerated offline video exporter powered by `AVAssetReader` + `CensorRenderPipeline` + `AVAssetWriter`.
public actor HardwareVideoExporter {
    private let pipeline: CensorRenderPipeline

    public init(pipeline: CensorRenderPipeline = CensorRenderPipeline()) {
        self.pipeline = pipeline
    }

    public func exportVideo(
        asset: AVAsset,
        to outputURL: URL,
        tracks: [PersonTrack],
        options: ExportOptions,
        keepAudio: Bool = true,
        onProgress: @Sendable (Float) -> Void = { _ in }
    ) async throws -> URL {
        if FileManager.default.fileExists(atPath: outputURL.path) {
            try FileManager.default.removeItem(at: outputURL)
        }

        let videoTracks = try await asset.loadTracks(withMediaType: .video)
        guard let videoTrack = videoTracks.first else {
            throw CocoaError(.fileReadCorruptFile)
        }

        let (duration, naturalSize, preferredTransform) = try await (
            asset.load(.duration),
            videoTrack.load(.naturalSize),
            videoTrack.load(.preferredTransform)
        )
        let durationMs = max(1, Int64((duration.seconds * 1000).rounded()))

        // Normalize into upright display dimensions so masks match preview & detection 1:1.
        let transformed = naturalSize.applying(preferredTransform)
        let srcDisplayW = max(2, (Int(abs(transformed.width).rounded()) / 2) * 2)
        let srcDisplayH = max(2, (Int(abs(transformed.height).rounded()) / 2) * 2)
        let targetDims = ExportOptions.exportVideoTargetSize(
            width: srcDisplayW,
            height: srcDisplayH,
            maxShortSidePx: options.videoResolutionCap.shortSidePx
        )
        let outW = targetDims?.width ?? srcDisplayW
        let outH = targetDims?.height ?? srcDisplayH

        let reader = try AVAssetReader(asset: asset)
        let videoOutput = AVAssetReaderTrackOutput(
            track: videoTrack,
            outputSettings: [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA]
        )
        videoOutput.alwaysCopiesSampleData = false
        guard reader.canAdd(videoOutput) else { throw CocoaError(.fileWriteUnknown) }
        reader.add(videoOutput)

        var audioOutput: AVAssetReaderTrackOutput?
        var audioInput: AVAssetWriterInput?
        if keepAudio, let audioTrack = try await asset.loadTracks(withMediaType: .audio).first {
            let aOut = AVAssetReaderTrackOutput(track: audioTrack, outputSettings: nil)
            aOut.alwaysCopiesSampleData = false
            if reader.canAdd(aOut) {
                reader.add(aOut)
                audioOutput = aOut
            }
        }

        let writer = try AVAssetWriter(outputURL: outputURL, fileType: .mp4)
        let codec: AVVideoCodecType = options.videoCodec == .hevc ? .hevc : .h264
        let videoSettings: [String: Any] = [
            AVVideoCodecKey: codec,
            AVVideoWidthKey: outW,
            AVVideoHeightKey: outH,
            AVVideoCompressionPropertiesKey: [
                AVVideoAverageBitRateKey: options.videoBitrateBps
            ]
        ]
        let videoInput = AVAssetWriterInput(mediaType: .video, outputSettings: videoSettings)
        videoInput.expectsMediaDataInRealTime = false
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(
            assetWriterInput: videoInput,
            sourcePixelBufferAttributes: [
                kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
                kCVPixelBufferWidthKey as String: outW,
                kCVPixelBufferHeightKey as String: outH
            ]
        )
        guard writer.canAdd(videoInput) else { throw CocoaError(.fileWriteUnknown) }
        writer.add(videoInput)

        if audioOutput != nil {
            let aIn = AVAssetWriterInput(mediaType: .audio, outputSettings: nil)
            aIn.expectsMediaDataInRealTime = false
            if writer.canAdd(aIn) {
                writer.add(aIn)
                audioInput = aIn
            }
        }

        guard reader.startReading(), writer.startWriting() else {
            throw reader.error ?? writer.error ?? CocoaError(.fileWriteUnknown)
        }
        writer.startSession(atSourceTime: .zero)

        let ciOrientation = Self.cgImageOrientation(for: preferredTransform)

        do {
            while true {
                try Task.checkCancellation()
                var isDone = false
                var progress: Float = 0

                if videoInput.isReadyForMoreMediaData {
                    autoreleasepool {
                        guard let sample = videoOutput.copyNextSampleBuffer() else {
                            isDone = true
                            return
                        }
                        defer { CMSampleBufferInvalidate(sample) }
                        guard let srcPB = CMSampleBufferGetImageBuffer(sample) else { return }
                        let pts = CMSampleBufferGetPresentationTimeStamp(sample)
                        let tsMs = max(0, Int64((pts.seconds * 1000).rounded()))

                        var ciFrame = CIImage(cvPixelBuffer: srcPB)
                        if ciOrientation != .up {
                            ciFrame = ciFrame.oriented(ciOrientation)
                        }
                        if ciFrame.extent.origin != .zero {
                            ciFrame = ciFrame.transformed(
                                by: CGAffineTransform(translationX: -ciFrame.extent.minX, y: -ciFrame.extent.minY)
                            )
                        }
                        if Int(ciFrame.extent.width) != outW || Int(ciFrame.extent.height) != outH {
                            let sx = CGFloat(outW) / max(1, ciFrame.extent.width)
                            let sy = CGFloat(outH) / max(1, ciFrame.extent.height)
                            ciFrame = ciFrame.transformed(by: CGAffineTransform(scaleX: sx, y: sy))
                        }

                        let censored = pipeline.render(frame: ciFrame, at: tsMs, tracks: tracks)

                        guard let pool = adaptor.pixelBufferPool else { return }
                        var outPB: CVPixelBuffer?
                        guard CVPixelBufferPoolCreatePixelBuffer(kCFAllocatorDefault, pool, &outPB) == kCVReturnSuccess,
                              let dstPB = outPB else {
                            return
                        }
                        pipeline.context.render(censored, to: dstPB)
                        adaptor.append(dstPB, withPresentationTime: pts)
                        progress = min(0.95, Float(tsMs) / Float(durationMs))
                    }
                    if isDone { break }
                    if progress > 0 { onProgress(progress) }
                } else {
                    try await Task.sleep(for: .milliseconds(5))
                }
            }
            videoInput.markAsFinished()

            if let aOut = audioOutput, let aIn = audioInput {
                while true {
                    try Task.checkCancellation()
                    if aIn.isReadyForMoreMediaData {
                        guard let sample = aOut.copyNextSampleBuffer() else { break }
                        aIn.append(sample)
                        CMSampleBufferInvalidate(sample)
                    } else {
                        try await Task.sleep(for: .milliseconds(5))
                    }
                }
                aIn.markAsFinished()
            }

            await writer.finishWriting()
            if writer.status == .failed {
                throw writer.error ?? CocoaError(.fileWriteUnknown)
            }
            onProgress(1.0)
            return outputURL
        } catch {
            reader.cancelReading()
            writer.cancelWriting()
            try? FileManager.default.removeItem(at: outputURL)
            throw error
        }
    }

    private static func cgImageOrientation(for transform: CGAffineTransform) -> CGImagePropertyOrientation {
        let angle = atan2(transform.b, transform.a)
        let degrees = Int((angle * 180.0 / .pi).rounded())
        switch ((degrees % 360) + 360) % 360 {
        case 90: return .right
        case 180: return .down
        case 270: return .left
        default: return .up
        }
    }
}
