package com.opencensor.app.data.model

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class BrushPoint(
    val x: Float,
    val y: Float
)

@Immutable
@Serializable
data class RegionBrushStroke(
    val points: List<BrushPoint>,
    val brushRadiusNorm: Float = RegionBrushMath.DEFAULT_BRUSH_RADIUS_NORM,
    val isEraser: Boolean = false,
    val isFilledContour: Boolean = false
)

/**
 * Resolution-independent freehand brush geometry stored in `[0f..1f]` local coordinates inside
 * its parent keyframe's [NormalizedRect].
 *
 * - Each [RegionBrushStroke] preserves its own [RegionBrushStroke.brushRadiusNorm] and
 *   [RegionBrushStroke.isEraser] flag, supporting additive brush painting and eraser subtraction.
 * - [boxAspectRatio] (`boxWidthNorm * frameAspectRatio / boxHeightNorm`) ensures circular brush caps
 *   scale cleanly inside `[0..1]^2` box-local space.
 * - When interpolating between two differently painted keyframes ([revisionId] differs),
 *   [sdfGrid] enables smooth CSG union/difference morphing via [RegionBrushMath.interpolateBrushMask].
 */
@Immutable
@Serializable
data class RegionBrushMask(
    val revisionId: Long,
    val brushRadiusNorm: Float,
    val strokes: List<RegionBrushStroke>,
    val sdfGrid: List<Float>,
    val gridSize: Int = RegionBrushMath.DEFAULT_GRID_SIZE,
    val morphedContours: List<RegionBrushStroke>? = null,
    val frameAspectRatio: Float = 1f
)

internal object RegionBrushMath {

    const val DEFAULT_BRUSH_RADIUS_NORM = 0.055f
    const val MIN_BRUSH_RADIUS_NORM = 0.015f
    const val MAX_BRUSH_RADIUS_NORM = 0.14f
    const val REGION_PADDING_SCALE = 0.10f
    const val DEFAULT_GRID_SIZE = 64
    private const val MIN_STROKE_BOX_SPAN = 0.01f
    private const val SDF_EDGE_SAFETY_SCALE = 1.08f
    private const val EDGE_CROSS_EPS = 1e-5f
    private const val MAX_CACHED_PADDED_MASKS = 64

    private data class PaddedMaskCacheKey(
        val revisionId: Long,
        val marginMilli: Int,
        val aspectMilli: Int,
        val gridSize: Int,
        val boundsLeftDeciM: Int,
        val boundsTopDeciM: Int,
        val boundsWidthDeciM: Int,
        val boundsHeightDeciM: Int,
        val rotationDeciDeg: Int
    )

    private val derivedRevisionCounter = java.util.concurrent.atomic.AtomicLong(-1L)

    private val paddedMaskCache = object : LinkedHashMap<PaddedMaskCacheKey, Pair<NormalizedRect, RegionBrushMask>?>(
        MAX_CACHED_PADDED_MASKS,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<PaddedMaskCacheKey, Pair<NormalizedRect, RegionBrushMask>?>?
        ): Boolean = size > MAX_CACHED_PADDED_MASKS
    }

    /**
     * Appends [newStroke] to [existingStrokes] while enforcing a single contiguous painted area:
     * if [newStroke] is a paint stroke and does not overlap or connect with the currently active
     * painted region, the older strokes are discarded and only [newStroke] is kept.
     */
    fun appendStrokeConnected(
        existingStrokes: List<RegionBrushStroke>,
        newStroke: RegionBrushStroke,
        frameAspectRatio: Float
    ): List<RegionBrushStroke> {
        if (newStroke.points.isEmpty()) return existingStrokes
        if (newStroke.isEraser) {
            return if (existingStrokes.any { !it.isEraser }) {
                existingStrokes + newStroke
            } else {
                existingStrokes
            }
        }
        val hasPaintedBefore = existingStrokes.any { !it.isEraser }
        if (!hasPaintedBefore) return listOf(newStroke)

        val (sx, sy) = AspectMetric.scaleFactors(frameAspectRatio)
        val newRadius = newStroke.brushRadiusNorm.coerceIn(MIN_BRUSH_RADIUS_NORM, 0.25f)

        return if (strokeConnectsToMask(newStroke, newRadius, existingStrokes, sx, sy)) {
            existingStrokes + newStroke
        } else {
            listOf(newStroke)
        }
    }

    /**
     * Replays [frameStrokes] through [appendStrokeConnected] so disconnected older paint groups
     * are pruned down to the newest connected painted component.
     */
    fun keepLatestConnectedStrokes(
        frameStrokes: List<RegionBrushStroke>,
        frameAspectRatio: Float
    ): List<RegionBrushStroke> {
        var resolved = emptyList<RegionBrushStroke>()
        for (stroke in frameStrokes) {
            resolved = appendStrokeConnected(resolved, stroke, frameAspectRatio)
        }
        return resolved
    }

    private fun strokeConnectsToMask(
        candidate: RegionBrushStroke,
        candidateRadius: Float,
        existingStrokes: List<RegionBrushStroke>,
        sx: Float,
        sy: Float
    ): Boolean {
        val pts = candidate.points
        if (pts.isEmpty()) return false
        val stepNorm = (candidateRadius * 0.25f).coerceAtLeast(0.004f)

        fun hitsExisting(pxNorm: Float, pyNorm: Float): Boolean {
            val csgDist = csgSignedDistanceAt(
                px = pxNorm * sx,
                py = pyNorm * sy,
                strokes = existingStrokes,
                sx = sx,
                sy = sy
            )
            return csgDist <= candidateRadius
        }

        if (hitsExisting(pts[0].x, pts[0].y)) return true
        for (i in 0 until pts.size - 1) {
            val ax = pts[i].x
            val ay = pts[i].y
            val bx = pts[i + 1].x
            val by = pts[i + 1].y
            val dx = (bx - ax) * sx
            val dy = (by - ay) * sy
            val segLen = sqrt(dx * dx + dy * dy)
            val steps = (segLen / stepNorm).toInt().coerceIn(1, 64)
            for (s in 1..steps) {
                val t = s.toFloat() / steps.toFloat()
                if (hitsExisting(ax + (bx - ax) * t, ay + (by - ay) * t)) {
                    return true
                }
            }
        }
        return false
    }

    private fun csgSignedDistanceAt(
        px: Float,
        py: Float,
        strokes: List<RegionBrushStroke>,
        sx: Float,
        sy: Float
    ): Float {
        var csgDist = 1f
        for (stroke in strokes) {
            val pts = stroke.points
            if (pts.isEmpty()) continue
            val signedDist = if (stroke.isFilledContour && pts.size >= 3) {
                signedDistanceToClosedPolygon(px, py, pts, sx, sy)
            } else {
                val strokeRadius = stroke.brushRadiusNorm.coerceIn(MIN_BRUSH_RADIUS_NORM, 0.25f)
                sqrt(minDistSqToPolyline(px, py, pts, sx, sy)) - strokeRadius
            }
            csgDist = if (stroke.isEraser) {
                max(csgDist, -signedDist)
            } else {
                min(csgDist, signedDist)
            }
        }
        return csgDist
    }

    private fun minDistSqToPolyline(
        px: Float,
        py: Float,
        pts: List<BrushPoint>,
        sx: Float,
        sy: Float
    ): Float {
        if (pts.size == 1) {
            val dx = px - pts[0].x * sx
            val dy = py - pts[0].y * sy
            return dx * dx + dy * dy
        }
        var minDistSq = Float.POSITIVE_INFINITY
        for (i in 0 until pts.size - 1) {
            val dSq = pointToSegmentDistSq(
                px, py,
                pts[i].x * sx, pts[i].y * sy,
                pts[i + 1].x * sx, pts[i + 1].y * sy
            )
            if (dSq < minDistSq) minDistSq = dSq
        }
        return minDistSq
    }

    private fun signedDistanceToClosedPolygon(
        px: Float,
        py: Float,
        pts: List<BrushPoint>,
        sx: Float,
        sy: Float
    ): Float {
        var minDistSq = Float.POSITIVE_INFINITY
        var inside = false
        for (i in pts.indices) {
            val j = if (i == 0) pts.lastIndex else i - 1
            val ax = pts[j].x * sx
            val ay = pts[j].y * sy
            val bx = pts[i].x * sx
            val by = pts[i].y * sy

            val dSq = pointToSegmentDistSq(px, py, ax, ay, bx, by)
            if (dSq < minDistSq) minDistSq = dSq

            if ((ay > py) != (by > py)) {
                val intersectX = (bx - ax) * (py - ay) / (by - ay) + ax
                if (px < intersectX) {
                    inside = !inside
                }
            }
        }
        val dist = sqrt(minDistSq)
        return if (inside) -dist else dist
    }

    internal fun pointToSegmentDistSq(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float
    ): Float {
        val abx = bx - ax
        val aby = by - ay
        val abLenSq = abx * abx + aby * aby
        val proj = if (abLenSq <= 1e-8f) {
            0f
        } else {
            (((px - ax) * abx + (py - ay) * aby) / abLenSq).coerceIn(0f, 1f)
        }
        val cx = ax + abx * proj
        val cy = ay + aby * proj
        val dx = px - cx
        val dy = py - cy
        return dx * dx + dy * dy
    }

    /**
     * Converts an existing [mask] (including an interpolated `morphedContours` state inbetween
     * keyframes or a rotated box) back into frame-normalized [RegionBrushStroke] steps ready for
     * live brush editing and eraser subtraction.
     */
    fun extractEditableFrameStrokes(
        mask: RegionBrushMask,
        bounds: NormalizedRect,
        frameAspectRatio: Float
    ): List<RegionBrushStroke> {
        val boxW = bounds.width
        val boxH = bounds.height
        if (boxW <= 1e-4f || boxH <= 1e-4f) return emptyList()

        val safeAspect = frameAspectRatio.coerceAtLeast(0.1f)

        fun localToFrame(pt: BrushPoint): BrushPoint {
            val baseX = bounds.left + pt.x * boxW
            val baseY = bounds.top + pt.y * boxH
            val (rx, ry) = AspectMetric.rotatePoint(
                nx = baseX,
                ny = baseY,
                centerX = bounds.centerX,
                centerY = bounds.centerY,
                rotationDegrees = bounds.rotationDegrees,
                frameAspectRatio = safeAspect
            )
            return BrushPoint(rx, ry)
        }

        val isRotated = abs(bounds.rotationDegrees) >= 0.05f
        val useContours = mask.morphedContours != null || isRotated || mask.strokes.any { it.isFilledContour }
        if (useContours) {
            val contours = mask.morphedContours
                ?: if (mask.gridSize >= 3 && mask.sdfGrid.size == mask.gridSize * mask.gridSize) {
                    extractClosedContours(mask.sdfGrid.toFloatArray(), mask.gridSize)
                } else {
                    emptyList()
                }
            return contours.mapNotNull { contour ->
                if (contour.points.size < 3) null
                else RegionBrushStroke(
                    points = contour.points.map(::localToFrame),
                    brushRadiusNorm = mask.brushRadiusNorm,
                    isEraser = false,
                    isFilledContour = true
                )
            }
        }

        return mask.strokes.mapNotNull { stroke ->
            if (stroke.points.isEmpty()) null
            else stroke.copy(points = stroke.points.map(::localToFrame))
        }
    }

    /**
     * Converts raw video-frame normalized strokes (ordered paint + eraser steps) into:
     * 1. A tight [NormalizedRect] enclosing all painted brush pixels.
     * 2. A [RegionBrushMask] with strokes remapped into `[0f..1f]^2` local box coords and a
     *    precomputed CSG signed-distance field ([sdfGrid]) for multi-keyframe morphing.
     *
     * Enforces a single contiguous area: older disconnected paint groups are pruned, and if an
     * eraser split the region into multiple islands, only the largest island is retained.
     * Returns `null` if there are no paint strokes or everything was completely erased.
     */
    fun buildFromFrameStrokes(
        frameStrokes: List<RegionBrushStroke>,
        brushRadiusNorm: Float,
        frameAspectRatio: Float,
        revisionId: Long
    ): Pair<NormalizedRect, RegionBrushMask>? {
        val nonEmpty = keepLatestConnectedStrokes(
            frameStrokes = frameStrokes.filter { it.points.isNotEmpty() },
            frameAspectRatio = frameAspectRatio
        )
        val paintStrokes = nonEmpty.filter { !it.isEraser }
        if (paintStrokes.isEmpty()) return null

        val safeAspect = frameAspectRatio.coerceAtLeast(0.1f)
        fun rxFor(radius: Float): Float = if (safeAspect >= 1f) radius / safeAspect else radius
        fun ryFor(radius: Float): Float = if (safeAspect >= 1f) radius else radius * safeAspect

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (stroke in paintStrokes) {
            val r = stroke.brushRadiusNorm.coerceIn(MIN_BRUSH_RADIUS_NORM, 0.25f)
            val padX = if (stroke.isFilledContour) 0.002f else rxFor(r) * SDF_EDGE_SAFETY_SCALE
            val padY = if (stroke.isFilledContour) 0.002f else ryFor(r) * SDF_EDGE_SAFETY_SCALE
            for (pt in stroke.points) {
                if (pt.x - padX < minX) minX = pt.x - padX
                if (pt.y - padY < minY) minY = pt.y - padY
                if (pt.x + padX > maxX) maxX = pt.x + padX
                if (pt.y + padY > maxY) maxY = pt.y + padY
            }
        }
        if (!minX.isFinite() || !minY.isFinite()) return null

        val bounds = NormalizedRect(
            left = minX,
            top = minY,
            right = max(maxX, minX + MIN_STROKE_BOX_SPAN),
            bottom = max(maxY, minY + MIN_STROKE_BOX_SPAN)
        )
        val boxW = bounds.width.coerceAtLeast(MIN_STROKE_BOX_SPAN)
        val boxH = bounds.height.coerceAtLeast(MIN_STROKE_BOX_SPAN)

        val localStrokes = nonEmpty.map { stroke ->
            stroke.copy(
                points = stroke.points.map { pt ->
                    BrushPoint(
                        x = (pt.x - bounds.left) / boxW,
                        y = (pt.y - bounds.top) / boxH
                    )
                }
            )
        }
        val refRadius = paintStrokes.last().brushRadiusNorm.coerceIn(MIN_BRUSH_RADIUS_NORM, 0.25f)

        val sdfArray = computeSdfGrid(
            localStrokes = localStrokes,
            safeAspect = safeAspect,
            boxW = boxW,
            boxH = boxH,
            gridSize = DEFAULT_GRID_SIZE
        ).toFloatArray()
        if (!retainLargestConnectedComponent(sdfArray, DEFAULT_GRID_SIZE)) return null

        return bounds to RegionBrushMask(
            revisionId = revisionId,
            brushRadiusNorm = refRadius,
            strokes = localStrokes,
            sdfGrid = sdfArray.toList(),
            gridSize = DEFAULT_GRID_SIZE,
            frameAspectRatio = safeAspect
        )
    }

    /**
     * Applies uniform outward (`safetyMargin > 0`) or subtractive inward (`safetyMargin < 0`)
     * padding to [mask] and its [bounds] in frame-short-side units (`safetyMargin * REGION_PADDING_SCALE`).
     * Returns `null` if negative padding erodes the mask completely away.
     */
    private const val EDT_INFINITY = 1e9f

    fun applyUniformPadding(
        bounds: NormalizedRect,
        mask: RegionBrushMask,
        safetyMargin: Float,
        frameAspectRatio: Float = mask.frameAspectRatio
    ): Pair<NormalizedRect, RegionBrushMask>? {
        if (abs(safetyMargin) < 1e-3f) return bounds to mask
        val gridSize = mask.gridSize.coerceAtLeast(3)
        val total = gridSize * gridSize
        if (mask.sdfGrid.size != total) return bounds to mask

        val safeAspect = frameAspectRatio.coerceAtLeast(0.1f)
        val cacheKey = PaddedMaskCacheKey(
            revisionId = mask.revisionId,
            marginMilli = (safetyMargin * 1000f).toInt(),
            aspectMilli = (safeAspect * 1000f).toInt(),
            gridSize = gridSize,
            boundsLeftDeciM = (bounds.left * 10_000f).toInt(),
            boundsTopDeciM = (bounds.top * 10_000f).toInt(),
            boundsWidthDeciM = (bounds.width * 10_000f).toInt(),
            boundsHeightDeciM = (bounds.height * 10_000f).toInt(),
            rotationDeciDeg = (bounds.rotationDegrees * 10f).toInt()
        )
        synchronized(paddedMaskCache) {
            if (paddedMaskCache.containsKey(cacheKey)) {
                return paddedMaskCache[cacheKey]
            }
        }

        val paddingNorm = safetyMargin * REGION_PADDING_SCALE
        val outwardPad = max(paddingNorm, 0f)
        val paddedBounds: NormalizedRect
        val paddedSdf = FloatArray(total)
        var hasInside = false

        if (outwardPad <= 0f) {
            // Inward erosion preserves bounds; shifting the existing SDF grid directly is O(G^2).
            paddedBounds = bounds
            val baseGrid = mask.sdfGrid
            for (i in 0 until total) {
                val ix = i % gridSize
                val iy = i / gridSize
                val isPerimeter = ix == 0 || ix == gridSize - 1 || iy == 0 || iy == gridSize - 1
                val shifted = baseGrid[i] - paddingNorm
                val clamped = if (isPerimeter) max(shifted, 0.005f) else shifted
                paddedSdf[i] = clamped
                if (clamped <= 0f) hasInside = true
            }
        } else {
            // Outward dilation computes exact O(G^2) anisotropic EDT from the base SDF without
            // re-evaluating every stroke segment or polygon edge.
            paddedBounds = bounds.withUniformPadding(outwardPad + 0.004f, safeAspect)
            val boxW = paddedBounds.width.coerceAtLeast(MIN_STROKE_BOX_SPAN)
            val boxH = paddedBounds.height.coerceAtLeast(MIN_STROKE_BOX_SPAN)
            val baseBoxW = bounds.width.coerceAtLeast(1e-4f)
            val baseBoxH = bounds.height.coerceAtLeast(1e-4f)
            val denom = (gridSize - 1).toFloat()

            val baseSdf = FloatArray(total)
            var minBaseIdx = -1
            var minBaseVal = Float.POSITIVE_INFINITY
            for (i in 0 until total) {
                val v = mask.sdfGrid[i]
                baseSdf[i] = v
                if (v < minBaseVal) {
                    minBaseVal = v
                    minBaseIdx = i
                }
            }
            if (minBaseVal > 0f) {
                synchronized(paddedMaskCache) {
                    paddedMaskCache[cacheKey] = null
                }
                return null
            }

            val inside = BooleanArray(total)
            val sampledBase = FloatArray(total)
            var insideCount = 0
            for (iy in 0 until gridSize) {
                val py = paddedBounds.top + (iy.toFloat() / denom) * boxH
                val vNorm = (py - bounds.top) / baseBoxH
                val inV = vNorm in 0f..1f
                val rowOff = iy * gridSize
                for (ix in 0 until gridSize) {
                    val px = paddedBounds.left + (ix.toFloat() / denom) * boxW
                    val uNorm = (px - bounds.left) / baseBoxW
                    val idx = rowOff + ix
                    if (inV && uNorm in 0f..1f) {
                        val d = sampleBilinear(baseSdf, gridSize, gridSize, uNorm * denom, vNorm * denom)
                        sampledBase[idx] = d
                        if (d <= 0f) {
                            inside[idx] = true
                            insideCount++
                        }
                    } else {
                        sampledBase[idx] = 1f
                    }
                }
            }
            if (insideCount == 0 && minBaseIdx >= 0) {
                val baseIx = minBaseIdx % gridSize
                val baseIy = minBaseIdx / gridSize
                val frameX = bounds.left + (baseIx.toFloat() / denom) * baseBoxW
                val frameY = bounds.top + (baseIy.toFloat() / denom) * baseBoxH
                val mappedIx = (((frameX - paddedBounds.left) / boxW) * denom).toInt().coerceIn(1, gridSize - 2)
                val mappedIy = (((frameY - paddedBounds.top) / boxH) * denom).toInt().coerceIn(1, gridSize - 2)
                inside[mappedIy * gridSize + mappedIx] = true
            }

            val (aspectX, aspectY) = AspectMetric.scaleFactors(safeAspect)
            val sx = boxW * aspectX
            val sy = boxH * aspectY
            val stepX = (sx / denom).coerceAtLeast(1e-5f)
            val stepY = (sy / denom).coerceAtLeast(1e-5f)
            val halfCell = 0.5f * min(stepX, stepY)
            val distOut = computeAnisotropicEdt(
                gridSize = gridSize,
                inside = inside,
                targetInside = true,
                stepX = stepX,
                stepY = stepY
            )

            for (iy in 0 until gridSize) {
                val isPerimY = iy == 0 || iy == gridSize - 1
                val rowOff = iy * gridSize
                for (ix in 0 until gridSize) {
                    val isPerimX = ix == 0 || ix == gridSize - 1
                    val idx = rowOff + ix
                    val baseDist = if (inside[idx]) sampledBase[idx] else (distOut[idx] - halfCell)
                    val shifted = baseDist - paddingNorm
                    val finalVal = if (isPerimX || isPerimY) max(shifted, 0.005f) else shifted
                    paddedSdf[idx] = finalVal
                    if (finalVal <= 0f) hasInside = true
                }
            }
        }

        val computed = if (!hasInside) {
            null
        } else {
            val paddedRevision = derivedRevisionCounter.getAndDecrement()
            paddedBounds to mask.copy(
                revisionId = paddedRevision,
                sdfGrid = paddedSdf.asList(),
                morphedContours = null,
                frameAspectRatio = safeAspect
            )
        }

        synchronized(paddedMaskCache) {
            paddedMaskCache[cacheKey] = computed
        }
        return computed
    }

    internal fun sampleBilinear(
        grid: FloatArray,
        w: Int,
        h: Int,
        x: Float,
        y: Float
    ): Float {
        val cx = x.coerceIn(0f, (w - 1).toFloat())
        val cy = y.coerceIn(0f, (h - 1).toFloat())
        val x0 = floor(cx).toInt().coerceIn(0, w - 1)
        val y0 = floor(cy).toInt().coerceIn(0, h - 1)
        val x1 = ceil(cx).toInt().coerceIn(0, w - 1)
        val y1 = ceil(cy).toInt().coerceIn(0, h - 1)
        val fx = cx - x0
        val fy = cy - y0
        val v00 = grid[y0 * w + x0]
        val v10 = grid[y0 * w + x1]
        val v01 = grid[y1 * w + x0]
        val v11 = grid[y1 * w + x1]
        val top = v00 + (v10 - v00) * fx
        val bottom = v01 + (v11 - v01) * fx
        return top + (bottom - top) * fy
    }

    /**
     * Exact O(G^2) Felzenszwalb-Huttenlocher 2D Squared Euclidean Distance Transform with
     * anisotropic physical step sizes [stepX], [stepY]. Returns the distance in the same units
     * to the nearest cell where `inside[i] == targetInside`.
     */
    internal fun computeAnisotropicEdt(
        gridSize: Int,
        inside: BooleanArray,
        targetInside: Boolean,
        stepX: Float,
        stepY: Float
    ): FloatArray {
        val n = gridSize
        val total = n * n
        val pass1 = FloatArray(total)
        val out = FloatArray(total)
        val v = IntArray(n)
        val z = FloatArray(n + 1)
        val row = FloatArray(n)
        val dst = FloatArray(n)

        val wx2 = stepX * stepX
        for (y in 0 until n) {
            val rowOff = y * n
            for (x in 0 until n) {
                row[x] = if (inside[rowOff + x] == targetInside) 0f else EDT_INFINITY
            }
            edt1D(row, dst, n, wx2, v, z)
            System.arraycopy(dst, 0, pass1, rowOff, n)
        }

        val wy2 = stepY * stepY
        val col = FloatArray(n)
        for (x in 0 until n) {
            for (y in 0 until n) {
                col[y] = pass1[y * n + x]
            }
            edt1D(col, dst, n, wy2, v, z)
            for (y in 0 until n) {
                out[y * n + x] = sqrt(dst[y].coerceAtLeast(0f))
            }
        }
        return out
    }

    private fun edt1D(
        f: FloatArray,
        out: FloatArray,
        n: Int,
        weightSq: Float,
        v: IntArray,
        z: FloatArray
    ) {
        var k = 0
        v[0] = 0
        z[0] = Float.NEGATIVE_INFINITY
        z[1] = Float.POSITIVE_INFINITY
        for (q in 1 until n) {
            val fq = f[q]
            if (fq >= EDT_INFINITY * 0.5f) continue
            while (true) {
                val r = v[k]
                val s = if (f[r] >= EDT_INFINITY * 0.5f) {
                    Float.NEGATIVE_INFINITY
                } else {
                    ((fq + weightSq * q * q) - (f[r] + weightSq * r * r)) /
                        (2f * weightSq * (q - r))
                }
                if (s > z[k]) {
                    k++
                    v[k] = q
                    z[k] = s
                    z[k + 1] = Float.POSITIVE_INFINITY
                    break
                }
                if (k == 0) {
                    v[0] = q
                    z[0] = Float.NEGATIVE_INFINITY
                    z[1] = Float.POSITIVE_INFINITY
                    break
                }
                k--
            }
        }
        k = 0
        for (q in 0 until n) {
            while (z[k + 1] < q.toFloat()) k++
            val r = v[k]
            val dr = (q - r).toFloat()
            out[q] = weightSq * dr * dr + f[r]
        }
    }

    internal fun retainLargestConnectedComponent(sdf: FloatArray, gridSize: Int): Boolean {
        val total = gridSize * gridSize
        if (sdf.size != total) return false
        val labels = IntArray(total)
        val queue = IntArray(total)
        var currentLabel = 0
        var bestLabel = 0
        var bestSize = 0

        for (start in 0 until total) {
            if (sdf[start] > 0f || labels[start] != 0) continue
            currentLabel++
            var head = 0
            var tail = 0
            queue[tail++] = start
            labels[start] = currentLabel
            while (head < tail) {
                val idx = queue[head++]
                val ix = idx % gridSize
                val iy = idx / gridSize
                for (dy in -1..1) {
                    val ny = iy + dy
                    if (ny !in 0 until gridSize) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = ix + dx
                        if (nx !in 0 until gridSize) continue
                        val nIdx = ny * gridSize + nx
                        if (sdf[nIdx] <= 0f && labels[nIdx] == 0) {
                            labels[nIdx] = currentLabel
                            queue[tail++] = nIdx
                        }
                    }
                }
            }
            if (tail > bestSize) {
                bestSize = tail
                bestLabel = currentLabel
            }
        }
        if (bestLabel == 0) return false
        if (currentLabel > 1) {
            for (i in 0 until total) {
                if (labels[i] != 0 && labels[i] != bestLabel) {
                    sdf[i] = 0.02f
                }
            }
        }
        return true
    }

    /**
     * Interpolates two [RegionBrushMask] instances at normalized fraction [t] in `[0f..1f]`.
     */
    fun interpolateBrushMask(
        a: RegionBrushMask?,
        b: RegionBrushMask?,
        t: Float
    ): RegionBrushMask? {
        if (a == null) return b
        if (b == null) return a
        val frac = t.coerceIn(0f, 1f)
        if (frac <= 0.001f) return a
        if (frac >= 0.999f) return b
        if (a.revisionId == b.revisionId) return a

        val gridSize = min(a.gridSize, b.gridSize)
        if (a.sdfGrid.size != gridSize * gridSize || b.sdfGrid.size != gridSize * gridSize) {
            return if (frac < 0.5f) a else b
        }

        val blendedSdf = FloatArray(gridSize * gridSize)
        for (i in blendedSdf.indices) {
            val va = a.sdfGrid[i]
            val vb = b.sdfGrid[i]
            blendedSdf[i] = va + (vb - va) * frac
        }
        val contours = extractClosedContours(blendedSdf, gridSize)
        val blendedRevision = derivedRevisionCounter.getAndDecrement()
        return a.copy(
            revisionId = blendedRevision,
            brushRadiusNorm = a.brushRadiusNorm + (b.brushRadiusNorm - a.brushRadiusNorm) * frac,
            sdfGrid = blendedSdf.toList(),
            morphedContours = contours
        )
    }

    /**
     * Computes a CSG signed-distance grid (in normalized frame-short-side units; `< 0f` is painted)
     * across `[0..1]^2` box-local space, unioning paint strokes and subtracting eraser strokes.
     */
    internal fun computeSdfGrid(
        localStrokes: List<RegionBrushStroke>,
        safeAspect: Float,
        boxW: Float,
        boxH: Float,
        gridSize: Int = DEFAULT_GRID_SIZE
    ): List<Float> {
        val (aspectX, aspectY) = AspectMetric.scaleFactors(safeAspect)
        val sx = boxW * aspectX
        val sy = boxH * aspectY
        val grid = ArrayList<Float>(gridSize * gridSize)
        val denom = (gridSize - 1).coerceAtLeast(1).toFloat()

        for (iy in 0 until gridSize) {
            val gy = iy.toFloat() / denom
            val isPerimeterY = iy == 0 || iy == gridSize - 1
            for (ix in 0 until gridSize) {
                val gx = ix.toFloat() / denom
                val isPerimeterX = ix == 0 || ix == gridSize - 1

                val px = gx * sx
                val py = gy * sy
                val csgDist = csgSignedDistanceAt(
                    px = px,
                    py = py,
                    strokes = localStrokes,
                    sx = sx,
                    sy = sy
                )
                grid.add(if (isPerimeterX || isPerimeterY) max(csgDist, 0.005f) else csgDist)
            }
        }
        return grid
    }

    /**
     * Marching Squares contour extractor connecting zero-crossings (`sdf <= 0f`) into closed
     * [RegionBrushStroke] loops normalized to `[0f..1f] x [0f..1f]`.
     */
    internal fun extractClosedContours(
        sdf: FloatArray,
        gridSize: Int
    ): List<RegionBrushStroke> {
        if (gridSize < 3 || sdf.size != gridSize * gridSize) return emptyList()
        val denom = (gridSize - 1).toFloat()
        val totalEdges = gridSize * gridSize * 2

        val edgeX = FloatArray(totalEdges) { Float.NaN }
        val edgeY = FloatArray(totalEdges)
        val adj0 = IntArray(totalEdges) { -1 }
        val adj1 = IntArray(totalEdges) { -1 }
        val activeEdges = IntArray(totalEdges)
        var activeEdgeCount = 0

        fun interpFrac(v0: Float, v1: Float): Float {
            val diff = v1 - v0
            return if (abs(diff) < EDGE_CROSS_EPS) 0.5f else (-v0 / diff).coerceIn(0.01f, 0.99f)
        }

        fun ensureHorizPoint(ix: Int, iy: Int, v0: Float, v1: Float): Int {
            val id = (iy * gridSize + ix) shl 1
            if (edgeX[id].isNaN()) {
                val f = interpFrac(v0, v1)
                edgeX[id] = ((ix + f) / denom).coerceIn(0f, 1f)
                edgeY[id] = (iy / denom).coerceIn(0f, 1f)
                activeEdges[activeEdgeCount++] = id
            }
            return id
        }

        fun ensureVertPoint(ix: Int, iy: Int, v0: Float, v1: Float): Int {
            val id = ((iy * gridSize + ix) shl 1) or 1
            if (edgeX[id].isNaN()) {
                val f = interpFrac(v0, v1)
                edgeX[id] = (ix / denom).coerceIn(0f, 1f)
                edgeY[id] = ((iy + f) / denom).coerceIn(0f, 1f)
                activeEdges[activeEdgeCount++] = id
            }
            return id
        }

        fun addNeighbor(e: Int, n: Int) {
            if (adj0[e] == -1) adj0[e] = n
            else if (adj1[e] == -1) adj1[e] = n
        }

        fun connectEdges(e0: Int, e1: Int) {
            addNeighbor(e0, e1)
            addNeighbor(e1, e0)
        }

        for (iy in 0 until gridSize - 1) {
            val rowOff = iy * gridSize
            val nextRowOff = rowOff + gridSize
            for (ix in 0 until gridSize - 1) {
                val tl = sdf[rowOff + ix]
                val tr = sdf[rowOff + ix + 1]
                val br = sdf[nextRowOff + ix + 1]
                val bl = sdf[nextRowOff + ix]

                var mask = 0
                if (tl <= 0f) mask = mask or 8
                if (tr <= 0f) mask = mask or 4
                if (br <= 0f) mask = mask or 2
                if (bl <= 0f) mask = mask or 1
                if (mask == 0 || mask == 15) continue

                when (mask) {
                    1, 14 -> connectEdges(ensureVertPoint(ix, iy, tl, bl), ensureHorizPoint(ix, iy + 1, bl, br))
                    2, 13 -> connectEdges(ensureHorizPoint(ix, iy + 1, bl, br), ensureVertPoint(ix + 1, iy, tr, br))
                    3, 12 -> connectEdges(ensureVertPoint(ix, iy, tl, bl), ensureVertPoint(ix + 1, iy, tr, br))
                    4, 11 -> connectEdges(ensureHorizPoint(ix, iy, tl, tr), ensureVertPoint(ix + 1, iy, tr, br))
                    5 -> {
                        val center = (tl + tr + br + bl) * 0.25f
                        if (center <= 0f) {
                            connectEdges(ensureHorizPoint(ix, iy, tl, tr), ensureVertPoint(ix, iy, tl, bl))
                            connectEdges(ensureHorizPoint(ix, iy + 1, bl, br), ensureVertPoint(ix + 1, iy, tr, br))
                        } else {
                            connectEdges(ensureHorizPoint(ix, iy, tl, tr), ensureVertPoint(ix + 1, iy, tr, br))
                            connectEdges(ensureVertPoint(ix, iy, tl, bl), ensureHorizPoint(ix, iy + 1, bl, br))
                        }
                    }
                    6, 9 -> connectEdges(ensureHorizPoint(ix, iy, tl, tr), ensureHorizPoint(ix, iy + 1, bl, br))
                    7, 8 -> connectEdges(ensureHorizPoint(ix, iy, tl, tr), ensureVertPoint(ix, iy, tl, bl))
                    10 -> {
                        val center = (tl + tr + br + bl) * 0.25f
                        if (center <= 0f) {
                            connectEdges(ensureHorizPoint(ix, iy, tl, tr), ensureVertPoint(ix + 1, iy, tr, br))
                            connectEdges(ensureVertPoint(ix, iy, tl, bl), ensureHorizPoint(ix, iy + 1, bl, br))
                        } else {
                            connectEdges(ensureHorizPoint(ix, iy, tl, tr), ensureVertPoint(ix, iy, tl, bl))
                            connectEdges(ensureHorizPoint(ix, iy + 1, bl, br), ensureVertPoint(ix + 1, iy, tr, br))
                        }
                    }
                }
            }
        }

        if (activeEdgeCount == 0) return emptyList()
        val visited = BooleanArray(totalEdges)
        val contours = ArrayList<RegionBrushStroke>()
        for (i in 0 until activeEdgeCount) {
            val startEdge = activeEdges[i]
            if (visited[startEdge] || adj0[startEdge] == -1) continue

            val loop = ArrayList<BrushPoint>()
            var prev = -1
            var curr = startEdge
            while (curr != -1) {
                visited[curr] = true
                loop.add(BrushPoint(edgeX[curr], edgeY[curr]))
                val n0 = adj0[curr]
                val n1 = adj1[curr]
                val next = when {
                    n0 != -1 && n0 != prev && !visited[n0] -> n0
                    n1 != -1 && n1 != prev && !visited[n1] -> n1
                    else -> -1
                }
                prev = curr
                curr = next
            }
            if (loop.size >= 3) {
                contours.add(RegionBrushStroke(loop))
            }
        }
        return contours
    }
}
