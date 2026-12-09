import CoreGraphics
import CoreImage
import OpenCensorCore

/// Single source of truth converting OpenCensor top-left `NormalizedRect` values to/from Core Image bottom-left `CGRect`.
public enum CoordinateBridge {
    /// Converts top-left `[0...1]` normalized coordinates into Core Image's bottom-left pixel coordinate space.
    public static func ciRect(from rect: NormalizedRect, in extent: CGRect) -> CGRect {
        let x = extent.minX + CGFloat(rect.left) * extent.width
        let y = extent.minY + (1 - CGFloat(rect.bottom)) * extent.height
        let width = CGFloat(rect.width) * extent.width
        let height = CGFloat(rect.height) * extent.height
        return CGRect(x: x, y: y, width: max(0, width), height: max(0, height))
    }

    /// Converts top-left `[0...1]` normalized coordinates into top-left UIKit/CoreGraphics point coordinates.
    public static func topLeftRect(from rect: NormalizedRect, in size: CGSize) -> CGRect {
        CGRect(
            x: CGFloat(rect.left) * size.width,
            y: CGFloat(rect.top) * size.height,
            width: max(0, CGFloat(rect.width) * size.width),
            height: max(0, CGFloat(rect.height) * size.height)
        )
    }

    /// Converts a top-left point `(x, y)` in `[0...1]` into Core Image bottom-left pixel coordinates.
    public static func ciPoint(fromNormalized point: (x: Float, y: Float), in extent: CGRect) -> CGPoint {
        let clampedX = min(max(0, point.x), 1)
        let clampedY = min(max(0, point.y), 1)
        return CGPoint(
            x: extent.minX + CGFloat(clampedX) * extent.width,
            y: extent.minY + (1 - CGFloat(clampedY)) * extent.height
        )
    }

    /// Converts a Core Image bottom-left `CGRect` back into a clamped top-left `NormalizedRect`.
    public static func normalizedRect(from ciRect: CGRect, in extent: CGRect, rotationDegrees: Float = 0) -> NormalizedRect {
        guard extent.width > 0, extent.height > 0 else {
            return NormalizedRect(left: 0, top: 0, right: 0, bottom: 0, rotationDegrees: rotationDegrees)
        }
        let left = Float((ciRect.minX - extent.minX) / extent.width)
        let right = Float((ciRect.maxX - extent.minX) / extent.width)
        let top = Float(1 - (ciRect.maxY - extent.minY) / extent.height)
        let bottom = Float(1 - (ciRect.minY - extent.minY) / extent.height)
        return NormalizedRect(
            left: left,
            top: top,
            right: right,
            bottom: bottom,
            rotationDegrees: rotationDegrees
        ).clamped()
    }
}
