import Foundation

public struct BrushPoint: Sendable, Equatable, Codable, Hashable {
    public var x: Float
    public var y: Float

    public init(x: Float, y: Float) {
        self.x = x
        self.y = y
    }
}

public struct RegionBrushStroke: Sendable, Equatable, Codable, Hashable {
    public var points: [BrushPoint]
    public var brushRadiusNorm: Float
    public var isEraser: Bool
    public var isFilledContour: Bool

    public init(
        points: [BrushPoint],
        brushRadiusNorm: Float = RegionBrushMath.defaultBrushRadiusNorm,
        isEraser: Bool = false,
        isFilledContour: Bool = false
    ) {
        self.points = points
        self.brushRadiusNorm = brushRadiusNorm
        self.isEraser = isEraser
        self.isFilledContour = isFilledContour
    }
}

/// Resolution-independent freehand brush geometry stored in `[0...1]` local coordinates inside its parent keyframe rect.
public struct RegionBrushMask: Sendable, Equatable, Codable, Hashable {
    public var revisionId: Int64
    public var brushRadiusNorm: Float
    public var strokes: [RegionBrushStroke]
    public var sdfGrid: [Float]
    public var gridSize: Int
    public var morphedContours: [RegionBrushStroke]?
    public var frameAspectRatio: Float

    public init(
        revisionId: Int64,
        brushRadiusNorm: Float,
        strokes: [RegionBrushStroke],
        sdfGrid: [Float],
        gridSize: Int = RegionBrushMath.defaultGridSize,
        morphedContours: [RegionBrushStroke]? = nil,
        frameAspectRatio: Float = 1
    ) {
        self.revisionId = revisionId
        self.brushRadiusNorm = brushRadiusNorm
        self.strokes = strokes
        self.sdfGrid = sdfGrid
        self.gridSize = gridSize
        self.morphedContours = morphedContours
        self.frameAspectRatio = frameAspectRatio
    }
}

public enum RegionBrushMath {
    public static let defaultBrushRadiusNorm: Float = 0.055
    public static let minBrushRadiusNorm: Float = 0.015
    public static let maxBrushRadiusNorm: Float = 0.14
    public static let regionPaddingScale: Float = 0.10
    public static let defaultGridSize: Int = 64

    /// Interpolates between two brush masks; blends matching SDF grids linearly or selects the nearest revision.
    public static func interpolateBrushMask(
        _ first: RegionBrushMask?,
        _ second: RegionBrushMask?,
        t: Float
    ) -> RegionBrushMask? {
        guard let first else { return second }
        guard let second else { return first }
        if first.revisionId == second.revisionId {
            return t < 0.5 ? first : second
        }
        if !first.sdfGrid.isEmpty,
           first.sdfGrid.count == second.sdfGrid.count,
           first.gridSize == second.gridSize {
            let k = min(max(0, t), 1)
            let blendedGrid = zip(first.sdfGrid, second.sdfGrid).map { a, b in
                a + (b - a) * k
            }
            let base = k < 0.5 ? first : second
            return RegionBrushMask(
                revisionId: base.revisionId,
                brushRadiusNorm: first.brushRadiusNorm + (second.brushRadiusNorm - first.brushRadiusNorm) * k,
                strokes: base.strokes,
                sdfGrid: blendedGrid,
                gridSize: base.gridSize,
                morphedContours: base.morphedContours,
                frameAspectRatio: first.frameAspectRatio + (second.frameAspectRatio - first.frameAspectRatio) * k
            )
        }
        return t < 0.5 ? first : second
    }
}
