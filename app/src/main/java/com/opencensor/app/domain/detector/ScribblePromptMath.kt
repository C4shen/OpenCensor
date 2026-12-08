package com.opencensor.app.domain.detector

import com.opencensor.app.data.model.AspectMetric
import com.opencensor.app.data.model.BrushPoint
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.RegionBrushMask
import com.opencensor.app.data.model.RegionBrushMath
import com.opencensor.app.domain.detector.RegionFollowMath.NormalizedCropRoi
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Interior scribble extraction, local IDW KLT advection, SDF gradient re-centering, and
 * `[0..1]` Gaussian prompt rasterization for `magic_touch.tflite` channel 4.
 */
internal object ScribblePromptMath {

    private const val DEFAULT_SCRIBBLE_MAX_SAMPLES = 28
    private const val DEFAULT_RIDGE_POINTS = 16
    private const val IDW_DAMPING_WEIGHT = 12f
    private const val IDW_MAX_BLEND = 0.85f

    /**
     * Surviving frame-normalized KLT correspondence pair from frame `t` to `t+1`.
     */
    data class MotionPair(
        val prevXNorm: Float,
        val prevYNorm: Float,
        val nextXNorm: Float,
        val nextYNorm: Float
    )

    /**
     * Estimates the actual painted/foreground area of [mask] inside [box] in `[0..1]^2`
     * full-frame units (more rotation-invariant than axis-aligned bounding-box area).
     */
    fun estimateMaskNormalizedArea(
        box: NormalizedRect,
        mask: RegionBrushMask?
    ): Float {
        val boxArea = (box.width * box.height).coerceAtLeast(0.0002f)
        if (mask == null || mask.gridSize < 4 || mask.sdfGrid.size != mask.gridSize * mask.gridSize) {
            return boxArea
        }
        var insideCount = 0
        for (v in mask.sdfGrid) {
            if (v <= 0f) insideCount++
        }
        val frac = (insideCount.toFloat() / mask.sdfGrid.size.toFloat()).coerceIn(0.04f, 1f)
        return (boxArea * frac).coerceAtLeast(0.0002f)
    }

    /**
     * Bilinearly samples [mask]'s SDF at a full-frame coordinate `(frameX, frameY)` inside [box].
     * Returns `null` when [mask] has no valid grid or `(frameX, frameY)` falls outside [box].
     */
    fun sampleMaskSdfAtFramePoint(
        box: NormalizedRect,
        mask: RegionBrushMask,
        frameX: Float,
        frameY: Float,
        frameAspectRatio: Float = 1f
    ): Float? {
        val g = mask.gridSize
        if (g < 4 || mask.sdfGrid.size != g * g) return null
        val (lx, ly) = frameToBoxLocal(box, frameX, frameY, frameAspectRatio)
        if (lx !in 0f..1f || ly !in 0f..1f) return null
        return sampleListBilinear(mask.sdfGrid, g, lx * (g - 1).toFloat(), ly * (g - 1).toFloat())
    }

    /**
     * Extracts eroded interior scribble polylines in `[0..1]^2` full-frame space from [mask] inside
     * [anchorBox]. Preserves contiguous user paint strokes (`!isEraser && !isFilledContour`) wherever
     * they stay inside the deep interior core, and falls back to farthest-point interior ridge samples
     * for contour-only or heavily erased masks.
     */
    fun extractInitialInteriorScribble(
        anchorBox: NormalizedRect,
        mask: RegionBrushMask?,
        frameAspectRatio: Float = 1f,
        maxSamples: Int = DEFAULT_SCRIBBLE_MAX_SAMPLES
    ): List<List<BrushPoint>> {
        val safeCenter = listOf(listOf(BrushPoint(anchorBox.centerX.coerceIn(0f, 1f), anchorBox.centerY.coerceIn(0f, 1f))))
        if (mask == null || mask.gridSize < 4 || mask.sdfGrid.size != mask.gridSize * mask.gridSize) {
            return safeCenter
        }
        val safeAspect = frameAspectRatio.coerceAtLeast(0.1f)
        val minInteriorSdf = mask.sdfGrid.minOrNull()?.takeIf { it < 0f } ?: return safeCenter
        val deepThreshold = min(minInteriorSdf * 0.20f, -0.0003f)

        val rawPaintStrokes = mask.strokes.filter { !it.isEraser && !it.isFilledContour && it.points.isNotEmpty() }
        if (rawPaintStrokes.isNotEmpty()) {
            val resampledFrameRuns = ArrayList<List<BrushPoint>>()
            for (stroke in rawPaintStrokes) {
                val framePts = stroke.points.map { pt ->
                    boxLocalToFrame(anchorBox, pt.x, pt.y, safeAspect)
                }
                val dense = resamplePolyline(framePts, maxStepNorm = 0.025f, frameAspectRatio = safeAspect)
                var currentRun = ArrayList<BrushPoint>()
                for (pt in dense) {
                    val sdf = sampleMaskSdfAtFramePoint(anchorBox, mask, pt.x, pt.y, safeAspect)
                    if (sdf != null && sdf <= deepThreshold) {
                        currentRun.add(BrushPoint(pt.x.coerceIn(0f, 1f), pt.y.coerceIn(0f, 1f)))
                    } else if (currentRun.isNotEmpty()) {
                        resampledFrameRuns.add(currentRun)
                        currentRun = ArrayList()
                    }
                }
                if (currentRun.isNotEmpty()) {
                    resampledFrameRuns.add(currentRun)
                }
            }
            val decimated = decimatePolylines(resampledFrameRuns, maxTotalPoints = maxSamples.coerceAtLeast(6))
            if (decimated.isNotEmpty()) {
                return decimated
            }
        }

        val ridge = sampleDeepInteriorPoints(
            box = anchorBox,
            mask = mask,
            frameAspectRatio = safeAspect,
            maxPoints = min(maxSamples, DEFAULT_RIDGE_POINTS)
        )
        return if (ridge.isNotEmpty()) ridge.map { listOf(it) } else safeCenter
    }

    /**
     * Advects interior scribble [polylines] from [prevBox] to [nextBox] using the global RANSAC
     * similarity transform blended with Inverse Distance Weighting (IDW) over local foreground
     * [motionPairs] residuals so curved or articulated regions deform smoothly without edge bleed.
     */
    fun advectPromptScribble(
        polylines: List<List<BrushPoint>>,
        motionPairs: List<MotionPair>,
        prevBox: NormalizedRect,
        nextBox: NormalizedRect,
        frameAspectRatio: Float = 1f
    ): List<List<BrushPoint>> {
        if (polylines.isEmpty()) return emptyList()
        val safeAspect = frameAspectRatio.coerceAtLeast(0.1f)
        val (sx, sy) = AspectMetric.scaleFactors(safeAspect)
        val boxDiag = hypot((prevBox.width * sx).toDouble(), (prevBox.height * sy).toDouble()).toFloat()
            .coerceAtLeast(0.05f)
        val localRadius = max(boxDiag * 0.45f, 0.08f)
        val localRadiusSq = localRadius * localRadius
        val maxResidualMag = max(boxDiag * 0.18f, 0.03f)

        val residualVectors = if (motionPairs.isEmpty()) {
            emptyList()
        } else {
            motionPairs.map { pair ->
                val (lx, ly) = frameToBoxLocal(prevBox, pair.prevXNorm, pair.prevYNorm, safeAspect)
                val expectedNext = boxLocalToFrame(nextBox, lx, ly, safeAspect)
                Pair(
                    pair.nextXNorm - expectedNext.x,
                    pair.nextYNorm - expectedNext.y
                )
            }
        }

        return polylines.mapNotNull { polyline ->
            if (polyline.isEmpty()) return@mapNotNull null
            polyline.map { pt ->
                val (lx, ly) = frameToBoxLocal(prevBox, pt.x, pt.y, safeAspect)
                val globalMoved = boxLocalToFrame(nextBox, lx, ly, safeAspect)
                if (motionPairs.isEmpty()) {
                    BrushPoint(globalMoved.x.coerceIn(0f, 1f), globalMoved.y.coerceIn(0f, 1f))
                } else {
                    var sumW = 0f
                    var sumResX = 0f
                    var sumResY = 0f
                    for (i in motionPairs.indices) {
                        val m = motionPairs[i]
                        val dx = (m.prevXNorm - pt.x) * sx
                        val dy = (m.prevYNorm - pt.y) * sy
                        val dSq = dx * dx + dy * dy
                        if (dSq > localRadiusSq) continue
                        val w = 1f / (dSq + 0.00025f)
                        val res = residualVectors[i]
                        sumW += w
                        sumResX += w * res.first
                        sumResY += w * res.second
                    }
                    if (sumW <= 1e-6f) {
                        BrushPoint(globalMoved.x.coerceIn(0f, 1f), globalMoved.y.coerceIn(0f, 1f))
                    } else {
                        val blend = (sumW / (sumW + IDW_DAMPING_WEIGHT)).coerceIn(0f, IDW_MAX_BLEND)
                        var resX = (sumResX / sumW) * blend
                        var resY = (sumResY / sumW) * blend
                        val resMag = hypot((resX * sx).toDouble(), (resY * sy).toDouble()).toFloat()
                        if (resMag > maxResidualMag && resMag > 1e-5f) {
                            val clampScale = maxResidualMag / resMag
                            resX *= clampScale
                            resY *= clampScale
                        }
                        BrushPoint(
                            x = (globalMoved.x + resX).coerceIn(0f, 1f),
                            y = (globalMoved.y + resY).coerceIn(0f, 1f)
                        )
                    }
                }
            }
        }
    }

    /**
     * Validates and gently pulls advected scribble [polylines] back inside the deep interior of
     * [segMask] (in [segBox] coordinates), dropping background-stray points and replenishing
     * coverage on newly uncovered foreground limbs if needed.
     */
    fun recenterPromptScribbleInMask(
        polylines: List<List<BrushPoint>>,
        segBox: NormalizedRect,
        segMask: RegionBrushMask,
        frameAspectRatio: Float = 1f,
        targetPoints: Int = DEFAULT_RIDGE_POINTS
    ): List<List<BrushPoint>> {
        val safeAspect = frameAspectRatio.coerceAtLeast(0.1f)
        val g = segMask.gridSize
        if (g < 4 || segMask.sdfGrid.size != g * g) return polylines
        val minInteriorSdf = segMask.sdfGrid.minOrNull()?.takeIf { it < 0f } ?: return polylines
        val deepTarget = min(minInteriorSdf * 0.22f, -0.0003f)
        val maxOutsideTol = abs(minInteriorSdf) * 0.20f
        val denom = (g - 1).toFloat()

        val recentered = ArrayList<List<BrushPoint>>()
        val keptAll = ArrayList<BrushPoint>()

        for (polyline in polylines) {
            var currentRun = ArrayList<BrushPoint>()
            for (pt in polyline) {
                var (lx, ly) = frameToBoxLocal(segBox, pt.x, pt.y, safeAspect)
                if (lx !in 0f..1f || ly !in 0f..1f) {
                    if (currentRun.isNotEmpty()) {
                        recentered.add(currentRun)
                        currentRun = ArrayList()
                    }
                    continue
                }
                var sdf = sampleListBilinear(segMask.sdfGrid, g, lx * denom, ly * denom)
                if (sdf > maxOutsideTol) {
                    if (currentRun.isNotEmpty()) {
                        recentered.add(currentRun)
                        currentRun = ArrayList()
                    }
                    continue
                }
                var iter = 0
                while (sdf > deepTarget && iter < 4) {
                    val gx = lx * denom
                    val gy = ly * denom
                    val eps = 0.75f
                    val dx = sampleListBilinear(segMask.sdfGrid, g, gx + eps, gy) -
                        sampleListBilinear(segMask.sdfGrid, g, gx - eps, gy)
                    val dy = sampleListBilinear(segMask.sdfGrid, g, gx, gy + eps) -
                        sampleListBilinear(segMask.sdfGrid, g, gx, gy - eps)
                    val gradMag = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                    if (gradMag < 1e-6f) break
                    val step = 1.25f / denom
                    lx = (lx - (dx / gradMag) * step).coerceIn(0.03f, 0.97f)
                    ly = (ly - (dy / gradMag) * step).coerceIn(0.03f, 0.97f)
                    sdf = sampleListBilinear(segMask.sdfGrid, g, lx * denom, ly * denom)
                    iter++
                }
                if (sdf <= 0f) {
                    val adj = boxLocalToFrame(segBox, lx, ly, safeAspect)
                    val clamped = BrushPoint(adj.x.coerceIn(0f, 1f), adj.y.coerceIn(0f, 1f))
                    currentRun.add(clamped)
                    keptAll.add(clamped)
                } else if (currentRun.isNotEmpty()) {
                    recentered.add(currentRun)
                    currentRun = ArrayList()
                }
            }
            if (currentRun.isNotEmpty()) {
                recentered.add(currentRun)
            }
        }

        val minCoverDist = max(min(segBox.width, segBox.height) * 0.35f, 0.04f)
        val ridgeCandidates = sampleDeepInteriorPoints(segBox, segMask, safeAspect, maxPoints = targetPoints)
        if (keptAll.size < 4) {
            for (cand in ridgeCandidates) {
                if (keptAll.size >= targetPoints) break
                val tooClose = keptAll.any {
                    AspectMetric.distance(it.x, it.y, cand.x, cand.y, safeAspect) < minCoverDist * 0.5f
                }
                if (!tooClose) {
                    recentered.add(listOf(cand))
                    keptAll.add(cand)
                }
            }
        } else {
            for (cand in ridgeCandidates) {
                if (keptAll.size >= DEFAULT_SCRIBBLE_MAX_SAMPLES) break
                val nearest = keptAll.minOf {
                    AspectMetric.distance(it.x, it.y, cand.x, cand.y, safeAspect)
                }
                if (nearest > minCoverDist) {
                    recentered.add(listOf(cand))
                    keptAll.add(cand)
                }
            }
        }

        if (recentered.isEmpty()) {
            return ridgeCandidates.takeIf { it.isNotEmpty() }?.map { listOf(it) }
                ?: listOf(listOf(BrushPoint(segBox.centerX.coerceIn(0f, 1f), segBox.centerY.coerceIn(0f, 1f))))
        }
        return recentered
    }

    /**
     * Rasterizes advected [polylines] into [outPrompt] (`width * height` row-major `[0f..1f]`) as a
     * Gaussian scribble map for `magic_touch.tflite` channel 4, using `max` compositing so strokes
     * never saturate past `1.0f`. Falls back to [fallbackCenterInRoi] if no scribble vertex lands inside
     * [roi].
     */
    fun rasterizeScribblePromptInRoi(
        polylines: List<List<BrushPoint>>,
        fallbackCenterInRoi: Pair<Float, Float>,
        roi: NormalizedCropRoi,
        width: Int,
        height: Int,
        outPrompt: FloatArray,
        sigmaPx: Float = 7.5f,
        fallbackSigmaPx: Float = 10f
    ) {
        val total = width * height
        if (width <= 1 || height <= 1 || outPrompt.size < total) return
        outPrompt.fill(0f, 0, total)

        val roiW = roi.width.coerceAtLeast(1e-4f)
        val roiH = roi.height.coerceAtLeast(1e-4f)
        val scaleX = (width - 1).toFloat()
        val scaleY = (height - 1).toFloat()
        val invTwoSigmaSq = -1.0f / (2.0f * sigmaPx * sigmaPx)
        val cutoffRadius = sigmaPx * 3.5f
        val cutoffDistSq = cutoffRadius * cutoffRadius
        var maxPromptVal = 0f

        fun stampSegment(ax: Float, ay: Float, bx: Float, by: Float) {
            val minX = floor(min(ax, bx) - cutoffRadius).toInt().coerceIn(0, width - 1)
            val maxX = ceil(max(ax, bx) + cutoffRadius).toInt().coerceIn(0, width - 1)
            val minY = floor(min(ay, by) - cutoffRadius).toInt().coerceIn(0, height - 1)
            val maxY = ceil(max(ay, by) + cutoffRadius).toInt().coerceIn(0, height - 1)
            if (minX > maxX || minY > maxY) return

            for (y in minY..maxY) {
                val py = y.toFloat()
                val rowOff = y * width
                for (x in minX..maxX) {
                    val dSq = RegionBrushMath.pointToSegmentDistSq(x.toFloat(), py, ax, ay, bx, by)
                    if (dSq <= cutoffDistSq) {
                        val v = exp((dSq * invTwoSigmaSq).toDouble()).toFloat()
                        val idx = rowOff + x
                        if (v > outPrompt[idx]) {
                            outPrompt[idx] = v
                            if (v > maxPromptVal) maxPromptVal = v
                        }
                    }
                }
            }
        }

        for (polyline in polylines) {
            if (polyline.isEmpty()) continue
            if (polyline.size == 1) {
                val p = polyline[0]
                val px = ((p.x - roi.left) / roiW) * scaleX
                val py = ((p.y - roi.top) / roiH) * scaleY
                stampSegment(px, py, px, py)
            } else {
                for (i in 0 until polyline.size - 1) {
                    val a = polyline[i]
                    val b = polyline[i + 1]
                    val ax = ((a.x - roi.left) / roiW) * scaleX
                    val ay = ((a.y - roi.top) / roiH) * scaleY
                    val bx = ((b.x - roi.left) / roiW) * scaleX
                    val by = ((b.y - roi.top) / roiH) * scaleY
                    stampSegment(ax, ay, bx, by)
                }
            }
        }

        if (maxPromptVal < 0.25f) {
            rasterizeSinglePointPrompt(
                normX = fallbackCenterInRoi.first,
                normY = fallbackCenterInRoi.second,
                width = width,
                height = height,
                outPrompt = outPrompt,
                sigmaPx = fallbackSigmaPx
            )
        }
    }

    /**
     * Rasterizes a single normalized `(normX, normY)` Gaussian point prompt into [outPrompt].
     */
    fun rasterizeSinglePointPrompt(
        normX: Float,
        normY: Float,
        width: Int,
        height: Int,
        outPrompt: FloatArray,
        sigmaPx: Float = 10f
    ) {
        val total = width * height
        if (width <= 1 || height <= 1 || outPrompt.size < total) return
        outPrompt.fill(0f, 0, total)
        val cx = normX * (width - 1).toFloat()
        val cy = normY * (height - 1).toFloat()
        val invTwoSigmaSq = -1.0f / (2.0f * sigmaPx * sigmaPx)
        val cutoffRadius = sigmaPx * 3.5f
        val cutoffDistSq = cutoffRadius * cutoffRadius
        val minX = floor(cx - cutoffRadius).toInt().coerceIn(0, width - 1)
        val maxX = ceil(cx + cutoffRadius).toInt().coerceIn(0, width - 1)
        val minY = floor(cy - cutoffRadius).toInt().coerceIn(0, height - 1)
        val maxY = ceil(cy + cutoffRadius).toInt().coerceIn(0, height - 1)
        for (y in minY..maxY) {
            val dy = y.toFloat() - cy
            val dySq = dy * dy
            val rowOff = y * width
            for (x in minX..maxX) {
                val dx = x.toFloat() - cx
                val dSq = dx * dx + dySq
                if (dSq <= cutoffDistSq) {
                    outPrompt[rowOff + x] = exp((dSq * invTwoSigmaSq).toDouble()).toFloat()
                }
            }
        }
    }

    private fun sampleDeepInteriorPoints(
        box: NormalizedRect,
        mask: RegionBrushMask,
        frameAspectRatio: Float,
        maxPoints: Int
    ): List<BrushPoint> {
        val g = mask.gridSize
        if (g < 4 || mask.sdfGrid.size != g * g || maxPoints <= 0) return emptyList()
        val minSdf = mask.sdfGrid.minOrNull()?.takeIf { it < 0f } ?: return emptyList()
        val ridgeLimit = min(minSdf * 0.35f, -0.0003f)
        val denom = (g - 1).toFloat()

        data class SdfCell(val pt: BrushPoint, val sdf: Float)
        val candidates = ArrayList<SdfCell>()
        for (iy in 1 until g - 1) {
            val ly = iy.toFloat() / denom
            for (ix in 1 until g - 1) {
                val v = mask.sdfGrid[iy * g + ix]
                if (v <= ridgeLimit) {
                    val fp = boxLocalToFrame(box, ix.toFloat() / denom, ly, frameAspectRatio)
                    candidates.add(SdfCell(BrushPoint(fp.x.coerceIn(0f, 1f), fp.y.coerceIn(0f, 1f)), v))
                }
            }
        }
        if (candidates.isEmpty()) {
            for (iy in 1 until g - 1) {
                val ly = iy.toFloat() / denom
                for (ix in 1 until g - 1) {
                    val v = mask.sdfGrid[iy * g + ix]
                    if (v < 0f) {
                        val fp = boxLocalToFrame(box, ix.toFloat() / denom, ly, frameAspectRatio)
                        candidates.add(SdfCell(BrushPoint(fp.x.coerceIn(0f, 1f), fp.y.coerceIn(0f, 1f)), v))
                    }
                }
            }
        }
        if (candidates.isEmpty()) return emptyList()

        val chosen = ArrayList<BrushPoint>(min(maxPoints, candidates.size))
        val first = candidates.minByOrNull { it.sdf } ?: return emptyList()
        chosen.add(first.pt)
        val minDists = FloatArray(candidates.size) { idx ->
            AspectMetric.distance(first.pt.x, first.pt.y, candidates[idx].pt.x, candidates[idx].pt.y, frameAspectRatio)
        }
        val minStep = max(min(box.width, box.height) * 0.14f, 0.015f)
        while (chosen.size < maxPoints && chosen.size < candidates.size) {
            var bestIdx = -1
            var bestDist = minStep
            for (i in candidates.indices) {
                if (minDists[i] > bestDist) {
                    bestDist = minDists[i]
                    bestIdx = i
                }
            }
            if (bestIdx < 0) break
            val nextPt = candidates[bestIdx].pt
            chosen.add(nextPt)
            for (i in candidates.indices) {
                val d = AspectMetric.distance(nextPt.x, nextPt.y, candidates[i].pt.x, candidates[i].pt.y, frameAspectRatio)
                if (d < minDists[i]) minDists[i] = d
            }
        }
        return chosen
    }

    private fun resamplePolyline(
        pts: List<BrushPoint>,
        maxStepNorm: Float,
        frameAspectRatio: Float
    ): List<BrushPoint> {
        if (pts.size <= 1) return pts
        val out = ArrayList<BrushPoint>(pts.size)
        out.add(pts[0])
        for (i in 0 until pts.size - 1) {
            val a = pts[i]
            val b = pts[i + 1]
            val dist = AspectMetric.distance(a.x, a.y, b.x, b.y, frameAspectRatio)
            val steps = ceil((dist / maxStepNorm).toDouble()).toInt().coerceIn(1, 24)
            for (s in 1..steps) {
                val t = s.toFloat() / steps.toFloat()
                out.add(BrushPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
            }
        }
        return out
    }

    private fun decimatePolylines(
        polylines: List<List<BrushPoint>>,
        maxTotalPoints: Int
    ): List<List<BrushPoint>> {
        val total = polylines.sumOf { it.size }
        if (total <= maxTotalPoints) return polylines
        val ratio = maxTotalPoints.toFloat() / total.toFloat()
        return polylines.mapNotNull { pts ->
            if (pts.isEmpty()) return@mapNotNull null
            if (pts.size <= 2) return@mapNotNull pts
            val targetCount = (pts.size * ratio).roundToInt().coerceIn(2, pts.size)
            val reduced = ArrayList<BrushPoint>(targetCount)
            for (k in 0 until targetCount) {
                val idx = ((k.toFloat() / (targetCount - 1).toFloat()) * (pts.size - 1)).roundToInt()
                    .coerceIn(0, pts.size - 1)
                reduced.add(pts[idx])
            }
            reduced
        }
    }

    private fun boxLocalToFrame(
        box: NormalizedRect,
        lx: Float,
        ly: Float,
        frameAspectRatio: Float
    ): BrushPoint {
        val ux = box.left + lx * box.width.coerceAtLeast(1e-4f)
        val uy = box.top + ly * box.height.coerceAtLeast(1e-4f)
        val (rx, ry) = AspectMetric.rotatePoint(
            nx = ux,
            ny = uy,
            centerX = box.centerX,
            centerY = box.centerY,
            rotationDegrees = box.rotationDegrees,
            frameAspectRatio = frameAspectRatio
        )
        return BrushPoint(rx, ry)
    }

    private fun frameToBoxLocal(
        box: NormalizedRect,
        frameX: Float,
        frameY: Float,
        frameAspectRatio: Float
    ): Pair<Float, Float> {
        val (ux, uy) = AspectMetric.rotatePoint(
            nx = frameX,
            ny = frameY,
            centerX = box.centerX,
            centerY = box.centerY,
            rotationDegrees = -box.rotationDegrees,
            frameAspectRatio = frameAspectRatio
        )
        val lx = (ux - box.left) / box.width.coerceAtLeast(1e-4f)
        val ly = (uy - box.top) / box.height.coerceAtLeast(1e-4f)
        return lx to ly
    }

    private fun sampleListBilinear(
        grid: List<Float>,
        size: Int,
        x: Float,
        y: Float
    ): Float {
        val maxIdx = (size - 1).toFloat()
        val cx = x.coerceIn(0f, maxIdx)
        val cy = y.coerceIn(0f, maxIdx)
        val x0 = floor(cx).toInt().coerceIn(0, size - 1)
        val y0 = floor(cy).toInt().coerceIn(0, size - 1)
        val x1 = ceil(cx).toInt().coerceIn(0, size - 1)
        val y1 = ceil(cy).toInt().coerceIn(0, size - 1)
        val fx = cx - x0
        val fy = cy - y0
        val v00 = grid[y0 * size + x0]
        val v10 = grid[y0 * size + x1]
        val v01 = grid[y1 * size + x0]
        val v11 = grid[y1 * size + x1]
        val top = v00 + (v10 - v00) * fx
        val bottom = v01 + (v11 - v01) * fx
        return top + (bottom - top) * fy
    }
}
