package com.opencensor.app.domain.detector

import com.opencensor.app.data.model.AspectMetric
import com.opencensor.app.data.model.BrushPoint
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionBrushMask
import com.opencensor.app.data.model.RegionBrushMath
import com.opencensor.app.data.model.SampleRatePreset
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure geometry, timestamp windowing, ROI crop/prompt extraction, and signed-distance-field
 * mask conversion helpers for bidirectional region object tracking ("Follow object").
 * Scribble extraction, motion advection, and prompt rasterization live in [ScribblePromptMath].
 */
internal object RegionFollowMath {

    const val FOLLOW_INTERVAL_MS = 100L

    fun intervalMsForFrameStep(frameStep: Int, videoFrameRate: Float = 30f): Long =
        SampleRatePreset.intervalMsForFrameStep(frameStep = frameStep, videoFrameRate = videoFrameRate)

    private const val ROI_PADDING_FRACTION = 0.45f
    private const val MIN_ROI_SPAN = 0.08f
    private const val MIN_ROI_PAD = 0.04f
    private const val MASK_BOUNDARY_MARGIN_CELLS = 1.75f
    private const val MIN_MASK_AREA_RATIO = 0.25f
    private const val MAX_MASK_AREA_RATIO = 2.8f
    private const val MIN_ANCHOR_FG_AREA_RATIO = 0.20f
    private const val MAX_ANCHOR_FG_AREA_RATIO = 3.8f
    private const val MAX_CENTER_DRIFT_DIAG_FRAC = 0.45f
    private const val MIN_CENTER_DRIFT_TOLERANCE = 0.04f

    data class FollowTimestampPlan(
        val anchorTimestampMs: Long,
        val lowerBoundExclusiveMs: Long?,
        val upperBoundExclusiveMs: Long?,
        val backwardTimestampsMs: List<Long>,
        val forwardTimestampsMs: List<Long>
    )

    data class NormalizedCropRoi(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val width: Float get() = (right - left).coerceAtLeast(0f)
        val height: Float get() = (bottom - top).coerceAtLeast(0f)
    }

    /**
     * Resolves the bounded `[lowerBoundExclusiveMs, upperBoundExclusiveMs]` keyframe window around
     * [anchorTimestampMs] and generates fixed `10 fps` (`100 ms`) timestamps outward in both
     * directions without crossing any existing surrounding keyframe.
     */
    fun buildTimestampPlan(
        detections: List<PersonFrameDetection>,
        anchorTimestampMs: Long,
        durationMs: Long,
        intervalMs: Long = FOLLOW_INTERVAL_MS
    ): FollowTimestampPlan {
        val tolerance = PersonTrack.KEYFRAME_TOLERANCE_MS
        val sorted = detections.sortedBy { it.timestampMs }
        val exactMatch = sorted
            .filter { abs(it.timestampMs - anchorTimestampMs) <= tolerance }
            .minByOrNull { abs(it.timestampMs - anchorTimestampMs) }
        val resolvedAnchorMs = (exactMatch?.timestampMs ?: anchorTimestampMs).coerceIn(0L, durationMs.coerceAtLeast(0L))

        val lowerBound = sorted
            .lastOrNull { it.timestampMs < resolvedAnchorMs - tolerance }
            ?.timestampMs
        val upperBound = sorted
            .firstOrNull { it.timestampMs > resolvedAnchorMs + tolerance }
            ?.timestampMs

        val minAllowedBackward = if (lowerBound != null) lowerBound + tolerance + 1L else 0L
        val maxAllowedForward = if (upperBound != null) {
            upperBound - tolerance - 1L
        } else {
            durationMs.coerceAtLeast(0L)
        }

        val backward = ArrayList<Long>()
        var ts = resolvedAnchorMs - intervalMs
        while (ts >= minAllowedBackward) {
            backward.add(ts)
            ts -= intervalMs
        }
        if (lowerBound == null && minAllowedBackward == 0L &&
            resolvedAnchorMs > 0L &&
            (backward.isEmpty() || backward.last() > 0L)
        ) {
            // Avoid an extra near-zero sample if less than half a frame away from previous sample.
            val lastTs = backward.lastOrNull() ?: resolvedAnchorMs
            if (lastTs >= intervalMs / 2L) {
                backward.add(0L)
            }
        }

        val forward = ArrayList<Long>()
        ts = resolvedAnchorMs + intervalMs
        while (ts <= maxAllowedForward) {
            forward.add(ts)
            ts += intervalMs
        }
        if (upperBound == null && durationMs > resolvedAnchorMs) {
            val lastTs = forward.lastOrNull() ?: resolvedAnchorMs
            if (durationMs - lastTs >= intervalMs / 2L && lastTs < durationMs) {
                forward.add(durationMs)
            }
        }

        return FollowTimestampPlan(
            anchorTimestampMs = resolvedAnchorMs,
            lowerBoundExclusiveMs = lowerBound,
            upperBoundExclusiveMs = upperBound,
            backwardTimestampsMs = backward,
            forwardTimestampsMs = forward
        )
    }

    /**
     * Computes a padded crop ROI in normalized `[0..1]` full-frame coordinates around [box].
     */
    fun computePaddedRoi(
        box: NormalizedRect,
        padFraction: Float = ROI_PADDING_FRACTION,
        frameAspectRatio: Float = 1f
    ): NormalizedCropRoi {
        val (aabbL, aabbT, aabbR, aabbB) = rotatedAabb(box, frameAspectRatio)
        val spanW = (aabbR - aabbL).coerceAtLeast(MIN_ROI_SPAN)
        val spanH = (aabbB - aabbT).coerceAtLeast(MIN_ROI_SPAN)
        val padX = max(spanW * padFraction, MIN_ROI_PAD)
        val padY = max(spanH * padFraction, MIN_ROI_PAD)
        val left = (aabbL - padX).coerceIn(0f, 0.96f)
        val top = (aabbT - padY).coerceIn(0f, 0.96f)
        val right = (aabbR + padX).coerceIn((left + 0.04f).coerceAtMost(1f), 1f)
        val bottom = (aabbB + padY).coerceIn((top + 0.04f).coerceAtMost(1f), 1f)
        return NormalizedCropRoi(left = left, top = top, right = right, bottom = bottom)
    }

    /**
     * Selects the single deepest interior foreground point of [mask] inside [anchorBox] and maps
     * it into [roi]-relative normalized coordinates `(x, y)` in `[0.05f..0.95f]`. Falls back to
     * [anchorBox]'s center when [mask] has no valid negative SDF interior cell.
     */
    fun selectBestInteriorPromptInRoi(
        anchorBox: NormalizedRect,
        mask: RegionBrushMask?,
        roi: NormalizedCropRoi,
        frameAspectRatio: Float = 1f
    ): Pair<Float, Float> {
        var bestFrameX = anchorBox.centerX
        var bestFrameY = anchorBox.centerY
        var bestSdf = -0.0005f

        val boxW = anchorBox.width.coerceAtLeast(0.005f)
        val boxH = anchorBox.height.coerceAtLeast(0.005f)
        if (mask != null && mask.gridSize >= 4 && mask.sdfGrid.size == mask.gridSize * mask.gridSize) {
            val g = mask.gridSize
            val denom = (g - 1).toFloat()
            for (iy in 1 until g - 1) {
                val ly = iy.toFloat() / denom
                for (ix in 1 until g - 1) {
                    val v = mask.sdfGrid[iy * g + ix]
                    if (v < bestSdf) {
                        val lx = ix.toFloat() / denom
                        val (rx, ry) = AspectMetric.rotatePoint(
                            nx = anchorBox.left + lx * boxW,
                            ny = anchorBox.top + ly * boxH,
                            centerX = anchorBox.centerX,
                            centerY = anchorBox.centerY,
                            rotationDegrees = anchorBox.rotationDegrees,
                            frameAspectRatio = frameAspectRatio
                        )
                        if (rx in 0f..1f && ry in 0f..1f) {
                            bestSdf = v
                            bestFrameX = rx
                            bestFrameY = ry
                        }
                    }
                }
            }
        }

        val roiW = roi.width.coerceAtLeast(1e-4f)
        val roiH = roi.height.coerceAtLeast(1e-4f)
        val relX = ((bestFrameX - roi.left) / roiW).coerceIn(0.05f, 0.95f)
        val relY = ((bestFrameY - roi.top) / roiH).coerceIn(0.05f, 0.95f)
        return relX to relY
    }

    fun estimateMaskNormalizedArea(
        box: NormalizedRect,
        mask: RegionBrushMask?
    ): Float = ScribblePromptMath.estimateMaskNormalizedArea(box, mask)

    fun sampleMaskSdfAtFramePoint(
        box: NormalizedRect,
        mask: RegionBrushMask,
        frameX: Float,
        frameY: Float,
        frameAspectRatio: Float = 1f
    ): Float? = ScribblePromptMath.sampleMaskSdfAtFramePoint(box, mask, frameX, frameY, frameAspectRatio)

    fun extractInitialInteriorScribble(
        anchorBox: NormalizedRect,
        mask: RegionBrushMask?,
        frameAspectRatio: Float = 1f,
        maxSamples: Int = 28
    ): List<List<BrushPoint>> = ScribblePromptMath.extractInitialInteriorScribble(anchorBox, mask, frameAspectRatio, maxSamples)

    fun advectPromptScribble(
        polylines: List<List<BrushPoint>>,
        motionPairs: List<ScribblePromptMath.MotionPair>,
        prevBox: NormalizedRect,
        nextBox: NormalizedRect,
        frameAspectRatio: Float = 1f
    ): List<List<BrushPoint>> = ScribblePromptMath.advectPromptScribble(polylines, motionPairs, prevBox, nextBox, frameAspectRatio)

    fun recenterPromptScribbleInMask(
        polylines: List<List<BrushPoint>>,
        segBox: NormalizedRect,
        segMask: RegionBrushMask,
        frameAspectRatio: Float = 1f,
        targetPoints: Int = 16
    ): List<List<BrushPoint>> = ScribblePromptMath.recenterPromptScribbleInMask(polylines, segBox, segMask, frameAspectRatio, targetPoints)

    fun rasterizeScribblePromptInRoi(
        polylines: List<List<BrushPoint>>,
        fallbackCenterInRoi: Pair<Float, Float>,
        roi: NormalizedCropRoi,
        width: Int,
        height: Int,
        outPrompt: FloatArray,
        sigmaPx: Float = 7.5f,
        fallbackSigmaPx: Float = 10f
    ) = ScribblePromptMath.rasterizeScribblePromptInRoi(polylines, fallbackCenterInRoi, roi, width, height, outPrompt, sigmaPx, fallbackSigmaPx)

    fun rasterizeSinglePointPrompt(
        normX: Float,
        normY: Float,
        width: Int,
        height: Int,
        outPrompt: FloatArray,
        sigmaPx: Float = 10f
    ) = ScribblePromptMath.rasterizeSinglePointPrompt(normX, normY, width, height, outPrompt, sigmaPx)

    /**
     * Converts a crop-space foreground confidence grid (`maskWidth x maskHeight`, row-major) inside
     * [roi] back into a frame-space [NormalizedRect] and self-contained [RegionBrushMask].
     *
     * Enforces an area and center drift guard against the KLT-predicted [expectedBox] so
     * background bleed or collapsed masks return `null` instead of corrupting the track.
     */
    fun maskConfidenceCropToRegionBrush(
        confidences: FloatArray,
        maskWidth: Int,
        maskHeight: Int,
        roi: NormalizedCropRoi,
        expectedBox: NormalizedRect,
        frameAspectRatio: Float,
        revisionId: Long,
        threshold: Float = 0.50f,
        gridSize: Int = RegionBrushMath.DEFAULT_GRID_SIZE,
        anchorForegroundArea: Float? = null
    ): Pair<NormalizedRect, RegionBrushMask>? {
        if (maskWidth <= 1 || maskHeight <= 1 || confidences.size < maskWidth * maskHeight) return null
        if (roi.width < 1e-4f || roi.height < 1e-4f) return null

        var minX = maskWidth
        var maxX = -1
        var minY = maskHeight
        var maxY = -1
        var fgCount = 0

        for (y in 0 until maskHeight) {
            val rowOffset = y * maskWidth
            for (x in 0 until maskWidth) {
                if (confidences[rowOffset + x] > threshold) {
                    fgCount++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (fgCount < 4 || maxX < minX || maxY < minY) return null

        val rawLeft = roi.left + (minX.toFloat() / (maskWidth - 1).toFloat()) * roi.width
        val rawRight = roi.left + (maxX.toFloat() / (maskWidth - 1).toFloat()) * roi.width
        val rawTop = roi.top + (minY.toFloat() / (maskHeight - 1).toFloat()) * roi.height
        val rawBottom = roi.top + (maxY.toFloat() / (maskHeight - 1).toFloat()) * roi.height
        val rawSpanX = (rawRight - rawLeft).coerceAtLeast(roi.width / maskWidth)
        val rawSpanY = (rawBottom - rawTop).coerceAtLeast(roi.height / maskHeight)

        // Drift/collapse/explosion guard anchored on the KLT box prediction and anchor foreground area.
        val rawArea = rawSpanX * rawSpanY
        val expectedArea = (expectedBox.width * expectedBox.height).coerceAtLeast(0.0002f)
        if (rawArea < expectedArea * MIN_MASK_AREA_RATIO || rawArea > expectedArea * MAX_MASK_AREA_RATIO) {
            return null
        }
        if (anchorForegroundArea != null) {
            val safeAnchorArea = anchorForegroundArea.coerceAtLeast(0.0002f)
            val rawFgArea = (fgCount.toFloat() / (maskWidth * maskHeight).toFloat()) * roi.width * roi.height
            if (rawFgArea < safeAnchorArea * MIN_ANCHOR_FG_AREA_RATIO ||
                rawFgArea > safeAnchorArea * MAX_ANCHOR_FG_AREA_RATIO
            ) {
                return null
            }
        }
        val rawCenterX = 0.5f * (rawLeft + rawRight)
        val rawCenterY = 0.5f * (rawTop + rawBottom)
        val expectedDiag = hypot(expectedBox.width.toDouble(), expectedBox.height.toDouble()).toFloat()
        val maxDrift = max(expectedDiag * MAX_CENTER_DRIFT_DIAG_FRAC, MIN_CENTER_DRIFT_TOLERANCE)
        val centerDist = hypot((rawCenterX - expectedBox.centerX).toDouble(), (rawCenterY - expectedBox.centerY).toDouble()).toFloat()
        if (centerDist > maxDrift) {
            return null
        }

        // Pad box slightly so Marching Squares perimeter cells remain strictly outside (sdf > 0f).
        val marginFrac = MASK_BOUNDARY_MARGIN_CELLS / (gridSize - 3).coerceAtLeast(1).toFloat()
        val padX = max(rawSpanX * marginFrac, (1.5f * roi.width) / maskWidth)
        val padY = max(rawSpanY * marginFrac, (1.5f * roi.height) / maskHeight)
        val boxL = (rawLeft - padX).coerceIn(0f, 1f)
        val boxT = (rawTop - padY).coerceIn(0f, 1f)
        val boxR = (rawRight + padX).coerceIn(0f, 1f)
        val boxB = (rawBottom + padY).coerceIn(0f, 1f)
        val bounds = NormalizedRect(
            left = min(boxL, boxR),
            top = min(boxT, boxB),
            right = max(boxL, boxR),
            bottom = max(boxT, boxB)
        )
        if (bounds.width < 0.008f || bounds.height < 0.008f) return null

        val totalCells = gridSize * gridSize
        val inside = BooleanArray(totalCells)
        val denom = (gridSize - 1).toFloat()
        var insideCount = 0
        for (iy in 1 until gridSize - 1) {
            val normY = bounds.top + (iy.toFloat() / denom) * bounds.height
            val relY = (normY - roi.top) / roi.height
            if (relY !in 0f..1f) continue
            val my = relY * (maskHeight - 1).toFloat()
            for (ix in 1 until gridSize - 1) {
                val normX = bounds.left + (ix.toFloat() / denom) * bounds.width
                val relX = (normX - roi.left) / roi.width
                if (relX !in 0f..1f) continue
                val mx = relX * (maskWidth - 1).toFloat()
                if (RegionBrushMath.sampleBilinear(confidences, maskWidth, maskHeight, mx, my) > threshold) {
                    inside[iy * gridSize + ix] = true
                    insideCount++
                }
            }
        }
        if (insideCount == 0) return null

        val safeAspect = frameAspectRatio.coerceAtLeast(0.1f)
        val (ax, ay) = AspectMetric.scaleFactors(safeAspect)
        val sx = bounds.width * ax
        val sy = bounds.height * ay
        val stepX = (sx / denom).coerceAtLeast(1e-5f)
        val stepY = (sy / denom).coerceAtLeast(1e-5f)
        val halfCell = 0.5f * min(stepX, stepY)

        val distOut = RegionBrushMath.computeAnisotropicEdt(
            gridSize = gridSize,
            inside = inside,
            targetInside = true,
            stepX = stepX,
            stepY = stepY
        )
        val distIn = RegionBrushMath.computeAnisotropicEdt(
            gridSize = gridSize,
            inside = inside,
            targetInside = false,
            stepX = stepX,
            stepY = stepY
        )

        val sdf = FloatArray(totalCells)
        var minInteriorSdf = 0f
        for (i in 0 until totalCells) {
            val ix = i % gridSize
            val iy = i / gridSize
            if (ix == 0 || ix == gridSize - 1 || iy == 0 || iy == gridSize - 1) {
                sdf[i] = max(distOut[i], 0.005f)
            } else if (inside[i]) {
                val v = -(distIn[i] - halfCell).coerceAtLeast(min(stepX, stepY) * 0.25f)
                sdf[i] = v
                if (v < minInteriorSdf) minInteriorSdf = v
            } else {
                sdf[i] = (distOut[i] - halfCell).coerceAtLeast(min(stepX, stepY) * 0.25f)
            }
        }

        if (!RegionBrushMath.retainLargestConnectedComponent(sdf, gridSize)) return null
        val contours = RegionBrushMath.extractClosedContours(sdf, gridSize)
        if (contours.isEmpty()) return null

        val estBrushRadius = (-minInteriorSdf * 0.45f)
            .coerceIn(RegionBrushMath.MIN_BRUSH_RADIUS_NORM, RegionBrushMath.MAX_BRUSH_RADIUS_NORM)
        val filledContours = contours.map {
            it.copy(brushRadiusNorm = estBrushRadius, isFilledContour = true)
        }

        val mask = RegionBrushMask(
            revisionId = revisionId,
            brushRadiusNorm = estBrushRadius,
            strokes = filledContours,
            sdfGrid = sdf.asList(),
            gridSize = gridSize,
            morphedContours = null,
            frameAspectRatio = safeAspect
        )
        return bounds to mask
    }

    internal fun rotatedAabb(
        box: NormalizedRect,
        frameAspectRatio: Float
    ): FloatArray {
        if (abs(box.rotationDegrees) <= 0.01f) {
            return floatArrayOf(box.left, box.top, box.right, box.bottom)
        }
        val corners = arrayOf(
            AspectMetric.rotatePoint(box.left, box.top, box.centerX, box.centerY, box.rotationDegrees, frameAspectRatio),
            AspectMetric.rotatePoint(box.right, box.top, box.centerX, box.centerY, box.rotationDegrees, frameAspectRatio),
            AspectMetric.rotatePoint(box.right, box.bottom, box.centerX, box.centerY, box.rotationDegrees, frameAspectRatio),
            AspectMetric.rotatePoint(box.left, box.bottom, box.centerX, box.centerY, box.rotationDegrees, frameAspectRatio)
        )
        return floatArrayOf(
            corners.minOf { it.first }.coerceIn(0f, 1f),
            corners.minOf { it.second }.coerceIn(0f, 1f),
            corners.maxOf { it.first }.coerceIn(0f, 1f),
            corners.maxOf { it.second }.coerceIn(0f, 1f)
        )
    }
}
