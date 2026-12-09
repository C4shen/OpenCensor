import Foundation

/// Pure Swift geometric helpers for rotated bounding boxes and sticker placement.
public enum CensorGeometry {
    public struct BoundsF: Sendable, Equatable {
        public var left: Float
        public var top: Float
        public var right: Float
        public var bottom: Float

        public init(left: Float, top: Float, right: Float, bottom: Float) {
            self.left = left
            self.top = top
            self.right = right
            self.bottom = bottom
        }

        public var width: Float { right - left }
        public var height: Float { bottom - top }
        public var centerX: Float { (left + right) * 0.5 }
        public var centerY: Float { (top + bottom) * 0.5 }
    }

    /// Computes the axis-aligned bounding box enclosing `rect` rotated clockwise by `rotationDeg`, clamped to the canvas.
    public static func worldAabbForRotatedRect(
        _ rect: BoundsF,
        rotationDeg: Float,
        canvasWidth: Float,
        canvasHeight: Float
    ) -> BoundsF {
        let rawLeft: Float
        let rawTop: Float
        let rawRight: Float
        let rawBottom: Float

        if abs(rotationDeg) < 0.05 {
            rawLeft = rect.left
            rawTop = rect.top
            rawRight = rect.right
            rawBottom = rect.bottom
        } else {
            let cx = rect.centerX
            let cy = rect.centerY
            let rad = Double(rotationDeg) * .pi / 180.0
            let absCos = Float(abs(cos(rad)))
            let absSin = Float(abs(sin(rad)))
            let halfW = rect.width * 0.5 * absCos + rect.height * 0.5 * absSin
            let halfH = rect.width * 0.5 * absSin + rect.height * 0.5 * absCos
            rawLeft = cx - halfW
            rawTop = cy - halfH
            rawRight = cx + halfW
            rawBottom = cy + halfH
        }

        let left = min(max(0, rawLeft), canvasWidth)
        let top = min(max(0, rawTop), canvasHeight)
        let right = min(max(left, rawRight), canvasWidth)
        let bottom = min(max(top, rawBottom), canvasHeight)
        return BoundsF(left: left, top: top, right: right, bottom: bottom)
    }

    /// Computes sticker/custom-image destination bounds inside `box`.
    public static func computeStickerDestBounds(
        box: BoundsF,
        bitmapWidth: Float,
        bitmapHeight: Float,
        isBuiltInKey: Bool
    ) -> BoundsF {
        let boxW = box.width
        let boxH = box.height
        let safeW = max(1, bitmapWidth)
        let safeH = max(1, bitmapHeight)

        if isBuiltInKey && bitmapWidth > bitmapHeight * 1.3 {
            let scale = boxW / safeW
            let drawH = safeH * scale
            let top = box.centerY - drawH * 0.5
            return BoundsF(left: box.left, top: top, right: box.right, bottom: top + drawH)
        } else {
            let scale = max(boxW / safeW, boxH / safeH)
            let drawW = safeW * scale
            let drawH = safeH * scale
            let left = box.centerX - drawW * 0.5
            let top = box.centerY - drawH * 0.5
            return BoundsF(left: left, top: top, right: left + drawW, bottom: top + drawH)
        }
    }
}
