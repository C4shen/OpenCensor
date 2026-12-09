import CoreGraphics
import CoreVideo
import ImageIO
import OpenCensorCore
import Vision

/// On-device Apple Neural Engine face detector using `VNDetectFaceRectanglesRequest`.
public struct VisionFaceDetector: FaceDetector {
    public init() {}

    public func detectFaces(
        in pixelBuffer: CVPixelBuffer,
        orientation: CGImagePropertyOrientation = .up
    ) throws -> [RawFaceDetection] {
        let request = VNDetectFaceRectanglesRequest()
        let handler = VNImageRequestHandler(cvPixelBuffer: pixelBuffer, orientation: orientation)
        try handler.perform([request])
        return Self.mapObservations(request.results ?? [])
    }

    public func detectFaces(
        in cgImage: CGImage,
        orientation: CGImagePropertyOrientation = .up
    ) throws -> [RawFaceDetection] {
        let request = VNDetectFaceRectanglesRequest()
        let handler = VNImageRequestHandler(cgImage: cgImage, orientation: orientation)
        try handler.perform([request])
        return Self.mapObservations(request.results ?? [])
    }

    /// Maps Vision bottom-left `[0...1]` bounding boxes into top-left `NormalizedRect` coordinates.
    public static func mapObservations(_ observations: [VNFaceObservation]) -> [RawFaceDetection] {
        observations.compactMap { obs in
            let box = obs.boundingBox
            guard box.width > 0.002, box.height > 0.002 else { return nil }
            let rollDeg = obs.roll.map { Float($0.doubleValue * 180.0 / .pi) } ?? 0
            let norm = OpenCensorCore.NormalizedRect(
                left: Float(box.minX),
                top: Float(1 - box.maxY),
                right: Float(box.maxX),
                bottom: Float(1 - box.minY),
                rotationDegrees: OpenCensorCore.NormalizedRect.normalizeRotationDegrees(rollDeg)
            ).clamped()
            return RawFaceDetection(bounds: norm, confidence: obs.confidence)
        }
    }
}
