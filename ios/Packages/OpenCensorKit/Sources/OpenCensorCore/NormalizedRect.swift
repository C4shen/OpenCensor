import Foundation

/// Normalized bounding box in `[0...1]` frame coordinates with optional clockwise rotation around its center.
public struct NormalizedRect: Sendable, Equatable, Codable, Hashable {
    public var left: Float
    public var top: Float
    public var right: Float
    public var bottom: Float
    public var rotationDegrees: Float

    public static let defaultCenterFaceBox = NormalizedRect(
        left: 0.38,
        top: 0.32,
        right: 0.62,
        bottom: 0.68
    )

    public static let defaultRegionBox = NormalizedRect(
        left: 0.38,
        top: 0.38,
        right: 0.62,
        bottom: 0.62
    )

    private static let offscreenCenterMargin: Float = 0.20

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

    public var area: Float {
        width * height
    }

    /// Returns a copy ordered and clamped to `[0, 1]`.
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
            rotationDegrees: Self.normalizeRotationDegrees(rotationDegrees)
        )
    }

    /// Expands (`safetyMargin > 0`) or shrinks (`safetyMargin < 0`) symmetrically along width and height.
    public func withSafetyMargin(_ safetyMargin: Float) -> NormalizedRect {
        let w = width
        let h = height
        let rawLeft = left - w * safetyMargin
        let rawRight = right + w * safetyMargin
        let rawTop = top - h * safetyMargin
        let rawBottom = bottom + h * safetyMargin

        let minSpan: Float = 0.01
        return NormalizedRect(
            left: min(rawLeft, centerX - minSpan),
            top: min(rawTop, centerY - minSpan),
            right: max(rawRight, centerX + minSpan),
            bottom: max(rawBottom, centerY + minSpan),
            rotationDegrees: rotationDegrees
        )
    }

    /// Adds uniform outward or inward edge padding scaled cleanly across non-square frames.
    public func withUniformPadding(_ paddingNorm: Float, frameAspectRatio: Float = 1) -> NormalizedRect {
        if abs(paddingNorm) < 1e-5 { return self }
        let safeAspect = max(0.1, frameAspectRatio)
        let padX = safeAspect >= 1 ? paddingNorm / safeAspect : paddingNorm
        let padY = safeAspect >= 1 ? paddingNorm : paddingNorm * safeAspect

        let minHalfSpan: Float = 0.004
        return NormalizedRect(
            left: min(left - padX, centerX - minHalfSpan),
            top: min(top - padY, centerY - minHalfSpan),
            right: max(right + padX, centerX + minHalfSpan),
            bottom: max(bottom + padY, centerY + minHalfSpan),
            rotationDegrees: rotationDegrees
        )
    }

    /// Translates by `(dxNorm, dyNorm)`, scales by `(scaleX, scaleY)`, and rotates by `dRotationDeg`.
    public func translatedAndScaled(
        dxNorm: Float,
        dyNorm: Float,
        scaleX: Float,
        scaleY: Float? = nil,
        dRotationDeg: Float = 0
    ) -> NormalizedRect {
        let clampedScaleX = min(max(scaleX, 0.2), 5.0)
        let clampedScaleY = min(max(scaleY ?? scaleX, 0.2), 5.0)

        let newW = min(max(max(width, 0.02) * clampedScaleX, 0.02), 2.5)
        let newH = min(max(max(height, 0.02) * clampedScaleY, 0.02), 2.5)
        let halfW = newW * 0.5
        let halfH = newH * 0.5

        let maxOvershootX = halfW + Self.offscreenCenterMargin
        let maxOvershootY = halfH + Self.offscreenCenterMargin
        let newCx = min(max(centerX + dxNorm, -maxOvershootX), 1 + maxOvershootX)
        let newCy = min(max(centerY + dyNorm, -maxOvershootY), 1 + maxOvershootY)

        return NormalizedRect(
            left: newCx - halfW,
            top: newCy - halfH,
            right: newCx + halfW,
            bottom: newCy + halfH,
            rotationDegrees: Self.normalizeRotationDegrees(rotationDegrees + dRotationDeg)
        )
    }

    public func contains(
        normX: Float,
        normY: Float,
        padX: Float = 0,
        padY: Float = 0,
        frameAspect: Float = 1
    ) -> Bool {
        if abs(rotationDegrees) < 0.05 {
            return normX >= (left - padX) && normX <= (right + padX)
                && normY >= (top - padY) && normY <= (bottom + padY)
        }
        let (rx, ry) = AspectMetric.rotatePoint(
            nx: normX,
            ny: normY,
            centerX: centerX,
            centerY: centerY,
            rotationDegrees: -rotationDegrees,
            frameAspectRatio: frameAspect
        )
        let halfW = width * 0.5 + padX
        let halfH = height * 0.5 + padY
        return abs(rx - centerX) <= halfW && abs(ry - centerY) <= halfH
    }

    public func iou(with other: NormalizedRect) -> Float {
        let interLeft = max(left, other.left)
        let interTop = max(top, other.top)
        let interRight = min(right, other.right)
        let interBottom = min(bottom, other.bottom)
        let interW = max(0, interRight - interLeft)
        let interH = max(0, interBottom - interTop)
        let interArea = interW * interH
        let unionArea = area + other.area - interArea
        return unionArea <= 1e-6 ? 0 : interArea / unionArea
    }

    /// Linearly interpolates between `self` and `other` across the shortest angular path.
    public func lerp(to other: NormalizedRect, t: Float) -> NormalizedRect {
        let k = min(max(0, t), 1)
        let deltaAngle = Self.normalizeRotationDegrees(other.rotationDegrees - rotationDegrees)
        return NormalizedRect(
            left: left + (other.left - left) * k,
            top: top + (other.top - top) * k,
            right: right + (other.right - right) * k,
            bottom: bottom + (other.bottom - bottom) * k,
            rotationDegrees: Self.normalizeRotationDegrees(rotationDegrees + deltaAngle * k)
        )
    }

    /// Wraps any angle in degrees into `(-180, 180]`.
    public static func normalizeRotationDegrees(_ deg: Float) -> Float {
        guard deg.isFinite else { return 0 }
        var wrapped = deg.truncatingRemainder(dividingBy: 360)
        if wrapped <= -180 { wrapped += 360 }
        if wrapped > 180 { wrapped -= 360 }
        return wrapped == -0 ? 0 : wrapped
    }

    /// Centered 1:1 visual square compensated for `frameAspectRatio` (`width / height`).
    public static func defaultCenterSquare(
        frameAspectRatio: Float,
        sizeFraction: Float = 0.28
    ) -> NormalizedRect {
        let safeAspect = (frameAspectRatio.isFinite && frameAspectRatio > 0.05) ? frameAspectRatio : 1
        let (normW, normH): (Float, Float) = safeAspect >= 1
            ? (sizeFraction / safeAspect, sizeFraction)
            : (sizeFraction, sizeFraction * safeAspect)
        let halfW = min(max(normW * 0.5, 0.02), 0.45)
        let halfH = min(max(normH * 0.5, 0.02), 0.45)
        return NormalizedRect(
            left: 0.5 - halfW,
            top: 0.5 - halfH,
            right: 0.5 + halfW,
            bottom: 0.5 + halfH
        )
    }
}
