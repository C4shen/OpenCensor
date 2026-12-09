import CoreGraphics
import CoreVideo
import ImageIO
import OpenCensorCore

/// Single face detection produced by an on-device detector.
public struct RawFaceDetection: Sendable, Equatable {
    public let bounds: NormalizedRect
    public let confidence: Float

    public init(bounds: NormalizedRect, confidence: Float) {
        self.bounds = bounds
        self.confidence = confidence
    }
}

/// Protocol decoupling face detection backends (Apple Vision or future CoreML detectors) from tracking logic.
public protocol FaceDetector: Sendable {
    func detectFaces(in pixelBuffer: CVPixelBuffer, orientation: CGImagePropertyOrientation) throws -> [RawFaceDetection]
}
