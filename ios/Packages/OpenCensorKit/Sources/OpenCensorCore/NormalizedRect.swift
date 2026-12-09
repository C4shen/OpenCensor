import Foundation

/// Normalized `[0...1]` bounding box in frame coordinates with optional rotation in degrees.
public struct NormalizedRect: Sendable, Equatable, Codable, Hashable {
    public var left: Float
    public var top: Float
    public var right: Float
    public var bottom: Float
    public var rotationDegrees: Float

    public init(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        rotationDegrees: Float = 0
    ) {
        self.left = left
        self.top = top
        self.right = right
        self.bottom = bottom
        self.rotationDegrees = rotationDegrees
    }

    public var width: Float {
        max(0, right - left)
    }

    public var height: Float {
        max(0, bottom - top)
    }

    public var centerX: Float {
        (left + right) * 0.5
    }

    public var centerY: Float {
        (top + bottom) * 0.5
    }

    /// Returns a normalized copy ordered and clamped to `[0, 1]`.
    public func clamped() -> NormalizedRect {
        let minX = min(max(0, min(left, right)), 1)
        let maxX = min(max(0, max(left, right)), 1)
        let minY = min(max(0, min(top, bottom)), 1)
        let maxY = min(max(0, max(top, bottom)), 1)
        return NormalizedRect(
            left: minX,
            top: minY,
            right: maxX,
            bottom: maxY,
            rotationDegrees: rotationDegrees
        )
    }

    /// Linearly interpolates between `self` and `other` for `t` clamped to `[0, 1]`.
    public func lerp(to other: NormalizedRect, t: Float) -> NormalizedRect {
        let k = min(max(0, t), 1)
        let shortestAngle = ((other.rotationDegrees - rotationDegrees + 540).truncatingRemainder(dividingBy: 360)) - 180
        return NormalizedRect(
            left: left + (other.left - left) * k,
            top: top + (other.top - top) * k,
            right: right + (other.right - right) * k,
            bottom: bottom + (other.bottom - bottom) * k,
            rotationDegrees: rotationDegrees + shortestAngle * k
        )
    }
}
