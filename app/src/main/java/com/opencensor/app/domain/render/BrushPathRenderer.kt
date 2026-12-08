package com.opencensor.app.domain.render

import android.graphics.Matrix
import android.graphics.Path
import com.opencensor.app.data.model.BrushPoint
import com.opencensor.app.data.model.RegionBrushMask
import com.opencensor.app.data.model.RegionBrushMath
import com.opencensor.app.data.model.RegionBrushStroke
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Converts [RegionBrushMask] SDF silhouettes and live freehand [BrushPoint] strokes into smooth
 * Android [Path] geometry for both live Compose preview and hardware video/image export.
 *
 * Building [buildClosedMaskPath] directly from Marching Squares contours on `sdfGrid` guarantees
 * that Detection outlines, Censor fills/clips, keyframe morphs, and Export all share the exact
 * same single outer boundary without any internal stroke-expansion cusps or centerlines.
 */
internal class BrushPathBuilder {

    private val transformMatrix = Matrix()
    private val contourCache = object : LinkedHashMap<Long, List<RegionBrushStroke>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<RegionBrushStroke>>?): Boolean =
            size > MAX_CACHED_CONTOURS
    }

    /**
     * Populates [outFillPath] with the smooth closed CSG silhouette of [mask] positioned inside
     * `[left, top, right, bottom]` and rotated clockwise by [rotationDegrees].
     */
    fun buildClosedMaskPath(
        mask: RegionBrushMask,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        rotationDegrees: Float,
        outFillPath: Path
    ): Boolean {
        val boxW = right - left
        val boxH = bottom - top
        if (boxW <= 1f || boxH <= 1f) return false

        val contours = mask.morphedContours ?: getOrExtractContours(mask)
        if (contours.isEmpty()) return false

        outFillPath.reset()
        outFillPath.fillType = Path.FillType.EVEN_ODD
        for (contour in contours) {
            appendClosedSmoothContour(contour.points, left, top, boxW, boxH, outFillPath)
        }
        if (outFillPath.isEmpty) return false

        if (abs(rotationDegrees) >= 0.05f) {
            val cx = (left + right) * 0.5f
            val cy = (top + bottom) * 0.5f
            synchronized(transformMatrix) {
                transformMatrix.reset()
                transformMatrix.setRotate(rotationDegrees, cx, cy)
                outFillPath.transform(transformMatrix)
            }
        }
        return true
    }

    /**
     * Populates [outFillPath] with a single closed smooth contour in frame pixels for live
     * editable morphed/contour base shapes inside `[0, 0, canvasWidth, canvasHeight]`.
     */
    fun buildSingleFrameContourPath(
        points: List<BrushPoint>,
        canvasWidth: Float,
        canvasHeight: Float,
        outFillPath: Path
    ): Boolean {
        if (canvasWidth <= 1f || canvasHeight <= 1f || points.size < 3) return false
        outFillPath.reset()
        outFillPath.fillType = Path.FillType.EVEN_ODD
        appendClosedSmoothContour(points, 0f, 0f, canvasWidth, canvasHeight, outFillPath)
        return !outFillPath.isEmpty
    }

    /**
     * Populates [outStrokePath] with a single smoothed Bézier polyline in frame pixels for live
     * offscreen-layer painting.
     */
    fun buildSingleFrameStrokePath(
        points: List<BrushPoint>,
        canvasWidth: Float,
        canvasHeight: Float,
        outStrokePath: Path
    ): Boolean {
        if (canvasWidth <= 1f || canvasHeight <= 1f) return false
        outStrokePath.reset()
        return appendSmoothStroke(points, canvasWidth, canvasHeight, outStrokePath)
    }

    fun strokeDiameterPx(brushRadiusNorm: Float, canvasWidth: Float, canvasHeight: Float): Float =
        (brushRadiusNorm * min(canvasWidth, canvasHeight) * 2f).coerceAtLeast(4f)

    private fun getOrExtractContours(mask: RegionBrushMask): List<RegionBrushStroke> {
        val expected = mask.gridSize * mask.gridSize
        if (mask.gridSize < 3 || mask.sdfGrid.size != expected) return emptyList()
        synchronized(contourCache) {
            contourCache[mask.revisionId]?.let { return it }
        }
        val sdf = FloatArray(expected)
        val grid = mask.sdfGrid
        for (i in 0 until expected) {
            sdf[i] = grid[i]
        }
        val extracted = RegionBrushMath.extractClosedContours(sdf, mask.gridSize)
        synchronized(contourCache) {
            return contourCache.getOrPut(mask.revisionId) { extracted }
        }
    }

    private fun appendClosedSmoothContour(
        pts: List<BrushPoint>,
        left: Float,
        top: Float,
        boxW: Float,
        boxH: Float,
        outPath: Path
    ) {
        if (pts.size < 3) return
        val firstPxX = left + pts[0].x * boxW
        val firstPxY = top + pts[0].y * boxH
        val lastPxX = left + pts.last().x * boxW
        val lastPxY = top + pts.last().y * boxH
        outPath.moveTo((lastPxX + firstPxX) * 0.5f, (lastPxY + firstPxY) * 0.5f)
        for (i in pts.indices) {
            val currX = left + pts[i].x * boxW
            val currY = top + pts[i].y * boxH
            val next = pts[(i + 1) % pts.size]
            val nextX = left + next.x * boxW
            val nextY = top + next.y * boxH
            outPath.quadTo(currX, currY, (currX + nextX) * 0.5f, (currY + nextY) * 0.5f)
        }
        outPath.close()
    }

    private fun appendSmoothStroke(
        points: List<BrushPoint>,
        scaleW: Float,
        scaleH: Float,
        outPath: Path
    ): Boolean {
        if (points.isEmpty()) return false
        val firstX = points[0].x * scaleW
        val firstY = points[0].y * scaleH
        outPath.moveTo(firstX, firstY)
        if (points.size == 1) {
            outPath.lineTo(firstX + 0.1f, firstY + 0.1f)
            return true
        }
        var prevX = firstX
        var prevY = firstY
        var addedSegment = false
        for (i in 1 until points.size) {
            val currX = points[i].x * scaleW
            val currY = points[i].y * scaleH
            if (hypot(currX - prevX, currY - prevY) < 0.25f) continue
            val midX = (prevX + currX) * 0.5f
            val midY = (prevY + currY) * 0.5f
            outPath.quadTo(prevX, prevY, midX, midY)
            prevX = currX
            prevY = currY
            addedSegment = true
        }
        if (!addedSegment) {
            outPath.lineTo(firstX + 0.1f, firstY + 0.1f)
        } else {
            outPath.lineTo(prevX, prevY)
        }
        return true
    }

    companion object {
        private const val MAX_CACHED_CONTOURS = 64
    }
}
