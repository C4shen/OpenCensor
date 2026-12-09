import Foundation

/// Shared aspect-ratio scaling and coordinate metric helpers across geometry, trackers, and masks.
public enum AspectMetric {
    public static func scaleFactors(frameAspectRatio: Float) -> (sx: Float, sy: Float) {
        let safe = max(0.1, frameAspectRatio)
        return safe >= 1 ? (safe, 1) : (1, 1 / safe)
    }

    public static func distance(
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        frameAspectRatio: Float
    ) -> Float {
        let (sx, sy) = scaleFactors(frameAspectRatio: frameAspectRatio)
        return hypot((bx - ax) * sx, (by - ay) * sy)
    }

    public static func rotatePoint(
        nx: Float,
        ny: Float,
        centerX: Float,
        centerY: Float,
        rotationDegrees: Float,
        frameAspectRatio: Float
    ) -> (x: Float, y: Float) {
        if abs(rotationDegrees) < 0.05 { return (nx, ny) }
        let safeAspect = max(0.1, frameAspectRatio)
        let rad = Double(rotationDegrees) * .pi / 180.0
        let cosA = Float(cos(rad))
        let sinA = Float(sin(rad))
        let dx = (nx - centerX) * safeAspect
        let dy = ny - centerY
        let rx = centerX + (dx * cosA - dy * sinA) / safeAspect
        let ry = centerY + (dx * sinA + dy * cosA)
        return (rx, ry)
    }
}
