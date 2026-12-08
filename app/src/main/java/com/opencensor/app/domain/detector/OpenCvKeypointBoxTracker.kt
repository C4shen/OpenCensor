package com.opencensor.app.domain.detector

import android.graphics.Bitmap
import android.util.Log
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.RegionBrushMask
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfFloat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.core.TermCriteria
import org.opencv.imgproc.Imgproc
import org.opencv.video.Video

/**
 * Sparse Pyramidal Lucas-Kanade (KLT) box & foreground tracker backed by OpenCV Android.
 * Tracks an arbitrary [NormalizedRect] (and optional [RegionBrushMask] silhouette) using
 * forward-backward keypoint verification + RANSAC partial-affine similarity estimation
 * (`dx, dy, scale, rotation`), halting cleanly when the tracked object disappears or leaves
 * the frame.
 */
internal class OpenCvKeypointBoxTracker : AutoCloseable {

    data class KltTrackStep(
        val detection: PersonFrameDetection,
        val prevBoxUsed: NormalizedRect,
        val motionPairs: List<ScribblePromptMath.MotionPair>
    )

    private var prevGray: Mat? = null
    private var nextGrayScratch: Mat? = null
    private var rgbaScratch: Mat? = null
    private var prevBox: NormalizedRect? = null
    private var activeMask: RegionBrushMask? = null
    private var frameAspectRatio: Float = 1f
    private var prevTimestampMs: Long = Long.MIN_VALUE
    private var trackedPoints: Array<Point> = emptyArray()
    private var framesSinceReseed: Int = 0
    private var lastReseedTimestampMs: Long = Long.MIN_VALUE
    private var frameWidth: Int = 0
    private var frameHeight: Int = 0
    private var initialBoxMinSpanNorm: Float = 0.05f

    private var ptsBefore: MatOfPoint2f? = null
    private var ptsAfter: MatOfPoint2f? = null
    private var ptsBack: MatOfPoint2f? = null
    private var statusFwd: MatOfByte? = null
    private var statusBwd: MatOfByte? = null
    private var errFwd: MatOfFloat? = null
    private var errBwd: MatOfFloat? = null

    fun initialize(
        anchorBitmap: Bitmap,
        anchorBox: NormalizedRect,
        anchorTimestampMs: Long = 0L,
        anchorMask: RegionBrushMask? = null,
        frameAspectRatio: Float = anchorBitmap.width.coerceAtLeast(1).toFloat() /
            anchorBitmap.height.coerceAtLeast(1).toFloat()
    ): Boolean {
        ensureLoaded()
        release()
        frameWidth = anchorBitmap.width.coerceAtLeast(1)
        frameHeight = anchorBitmap.height.coerceAtLeast(1)
        this.frameAspectRatio = frameAspectRatio.coerceAtLeast(0.1f)
        initialBoxMinSpanNorm = min(anchorBox.width, anchorBox.height).coerceAtLeast(0.01f)

        val gray = Mat()
        val scratchGray = Mat()
        val rgba = Mat()
        prevGray = gray
        nextGrayScratch = scratchGray
        rgbaScratch = rgba
        ptsBefore = MatOfPoint2f()
        ptsAfter = MatOfPoint2f()
        ptsBack = MatOfPoint2f()
        statusFwd = MatOfByte()
        statusBwd = MatOfByte()
        errFwd = MatOfFloat()
        errBwd = MatOfFloat()

        bitmapToGrayMatInto(anchorBitmap, rgba, gray)
        prevBox = anchorBox
        activeMask = anchorMask
        prevTimestampMs = anchorTimestampMs
        framesSinceReseed = 0
        lastReseedTimestampMs = anchorTimestampMs
        trackedPoints = extractRegionKeypoints(gray, anchorBox, anchorMask)
        return trackedPoints.size >= MIN_POINTS_TO_START
    }

    /**
     * Tracks into [nextBitmap] at [nextTimestampMs] and returns the updated [PersonFrameDetection],
     * or `null` when visibility is lost (out-of-frame, occluded, or keypoint survival too low).
     */
    fun step(nextBitmap: Bitmap, nextTimestampMs: Long): PersonFrameDetection? =
        stepWithFlow(nextBitmap, nextTimestampMs)?.detection

    /**
     * Tracks into [nextBitmap] at [nextTimestampMs] and returns the updated box plus surviving
     * normalized KLT point correspondences `(prev -> next)` for local scribble advection.
     */
    fun stepWithFlow(nextBitmap: Bitmap, nextTimestampMs: Long): KltTrackStep? {
        val currentPrevGray = prevGray ?: return null
        val currentNextGray = nextGrayScratch ?: return null
        val currentRgba = rgbaScratch ?: return null
        val currentPrevBox = prevBox ?: return null
        val pBefore = ptsBefore ?: return null
        val pAfter = ptsAfter ?: return null
        val pBack = ptsBack ?: return null
        val sFwdMat = statusFwd ?: return null
        val sBwdMat = statusBwd ?: return null
        val eFwdMat = errFwd ?: return null
        val eBwdMat = errBwd ?: return null
        if (trackedPoints.size < MIN_SURVIVING_POINTS) return null

        bitmapToGrayMatInto(nextBitmap, currentRgba, currentNextGray)
        pBefore.fromArray(*trackedPoints)

        val w = currentNextGray.cols().coerceAtLeast(1)
        val h = currentNextGray.rows().coerceAtLeast(1)
        if (w != frameWidth || h != frameHeight) {
            return null
        }

        val criteria = TermCriteria(
            TermCriteria.COUNT + TermCriteria.EPS,
            25,
            0.03
        )
        Video.calcOpticalFlowPyrLK(
            currentPrevGray,
            currentNextGray,
            pBefore,
            pAfter,
            sFwdMat,
            eFwdMat,
            Size(21.0, 21.0),
            3,
            criteria
        )
        Video.calcOpticalFlowPyrLK(
            currentNextGray,
            currentPrevGray,
            pAfter,
            pBack,
            sBwdMat,
            eBwdMat,
            Size(21.0, 21.0),
            3,
            criteria
        )

        val prevArr = trackedPoints
        val afterArr = pAfter.toArray()
        val backArr = pBack.toArray()
        val sFwd = sFwdMat.toArray()
        val sBwd = sBwdMat.toArray()

        val dtMs = kotlin.math.abs(nextTimestampMs - prevTimestampMs).coerceAtLeast(16L)
        val dtScale = (dtMs.toFloat() / 100f).coerceIn(0.35f, 3.0f)
        val maxFbErrPx = max(3.5, min(w, h) * 0.015)
        val maxStepDispPx = hypot(w.toDouble(), h.toDouble()) * (MAX_FRAME_JUMP_FRAC * dtScale).coerceAtMost(0.55)

        val goodPrev = ArrayList<Point>(prevArr.size)
        val goodAfter = ArrayList<Point>(afterArr.size)

        for (i in prevArr.indices) {
            if (i >= sFwd.size || i >= sBwd.size || sFwd[i].toInt() != 1 || sBwd[i].toInt() != 1) continue
            val ap = afterArr[i]
            if (ap.x < 1.0 || ap.x > w - 2.0 || ap.y < 1.0 || ap.y > h - 2.0) continue
            val pp = prevArr[i]
            val bp = backArr[i]
            val fbErr = hypot(pp.x - bp.x, pp.y - bp.y)
            if (fbErr > maxFbErrPx) continue
            val stepDisp = hypot(ap.x - pp.x, ap.y - pp.y)
            if (stepDisp > maxStepDispPx) continue
            goodPrev.add(pp)
            goodAfter.add(ap)
        }

        val requiredPts = max(MIN_SURVIVING_POINTS, (prevArr.size * MIN_SURVIVAL_RATIO).toInt())
        if (goodPrev.size < requiredPts) {
            return null
        }

        val updatedBox = estimateUpdatedBox(
            prevBox = currentPrevBox,
            goodPrev = goodPrev,
            goodAfter = goodAfter,
            frameW = w,
            frameH = h
        )
        if (updatedBox == null || !isBoxVisible(updatedBox)) {
            return null
        }

        // Ping-pong grayscale Mats without native heap churn
        prevGray = currentNextGray
        nextGrayScratch = currentPrevGray
        prevBox = updatedBox
        prevTimestampMs = nextTimestampMs
        framesSinceReseed++

        val survivingFraction = goodPrev.size.toFloat() / prevArr.size.toFloat().coerceAtLeast(1f)
        val msSinceReseed = kotlin.math.abs(nextTimestampMs - lastReseedTimestampMs)
        if (msSinceReseed >= RESEED_INTERVAL_MS || framesSinceReseed >= RESEED_MAX_FRAMES || goodAfter.size < RESEED_POINT_FLOOR) {
            val reseeded = extractRegionKeypoints(currentNextGray, updatedBox, activeMask)
            trackedPoints = if (reseeded.size >= MIN_POINTS_TO_START) {
                framesSinceReseed = 0
                lastReseedTimestampMs = nextTimestampMs
                reseeded
            } else {
                goodAfter.toTypedArray()
            }
        } else {
            trackedPoints = goodAfter.toTypedArray()
        }

        val invW = 1f / w.toFloat()
        val invH = 1f / h.toFloat()
        val motionPairs = ArrayList<ScribblePromptMath.MotionPair>(goodPrev.size)
        for (i in goodPrev.indices) {
            val p0 = goodPrev[i]
            val p1 = goodAfter[i]
            motionPairs.add(
                ScribblePromptMath.MotionPair(
                    prevXNorm = (p0.x.toFloat() * invW).coerceIn(0f, 1f),
                    prevYNorm = (p0.y.toFloat() * invH).coerceIn(0f, 1f),
                    nextXNorm = (p1.x.toFloat() * invW).coerceIn(0f, 1f),
                    nextYNorm = (p1.y.toFloat() * invH).coerceIn(0f, 1f)
                )
            )
        }

        return KltTrackStep(
            detection = PersonFrameDetection(
                timestampMs = nextTimestampMs,
                bounds = updatedBox,
                confidence = survivingFraction.coerceIn(0.4f, 1.0f)
            ),
            prevBoxUsed = currentPrevBox,
            motionPairs = motionPairs
        )
    }

    /**
     * Synchronizes KLT's reference box and silhouette mask after external segmentation refines
     * the current frame's shape, pruning out points that drifted onto background pixels and
     * reseeding inside [refinedMask] if surviving interior support becomes sparse.
     */
    fun updateValidatedRegion(refinedBox: NormalizedRect, refinedMask: RegionBrushMask) {
        if (!isBoxVisible(refinedBox) || frameWidth <= 0 || frameHeight <= 0) return
        val currentGray = prevGray ?: return
        prevBox = refinedBox
        activeMask = refinedMask

        val invW = 1f / frameWidth.toFloat()
        val invH = 1f / frameHeight.toFloat()
        val interiorPts = trackedPoints.filter { pt ->
            val sdf = RegionFollowMath.sampleMaskSdfAtFramePoint(
                box = refinedBox,
                mask = refinedMask,
                frameX = pt.x.toFloat() * invW,
                frameY = pt.y.toFloat() * invH,
                frameAspectRatio = frameAspectRatio
            )
            sdf != null && sdf <= 0.008f
        }
        if (interiorPts.size >= RESEED_POINT_FLOOR) {
            trackedPoints = interiorPts.toTypedArray()
        } else {
            val reseeded = extractRegionKeypoints(currentGray, refinedBox, refinedMask)
            if (reseeded.size >= MIN_POINTS_TO_START) {
                trackedPoints = reseeded
                framesSinceReseed = 0
                lastReseedTimestampMs = prevTimestampMs
            } else if (interiorPts.size >= MIN_POINTS_TO_START) {
                trackedPoints = interiorPts.toTypedArray()
            }
        }
    }

    override fun close() = release()

    fun release() {
        prevGray?.release()
        prevGray = null
        nextGrayScratch?.release()
        nextGrayScratch = null
        rgbaScratch?.release()
        rgbaScratch = null
        ptsBefore?.release()
        ptsBefore = null
        ptsAfter?.release()
        ptsAfter = null
        ptsBack?.release()
        ptsBack = null
        statusFwd?.release()
        statusFwd = null
        statusBwd?.release()
        statusBwd = null
        errFwd?.release()
        errFwd = null
        errBwd?.release()
        errBwd = null
        prevBox = null
        activeMask = null
        trackedPoints = emptyArray()
    }

    private fun estimateUpdatedBox(
        prevBox: NormalizedRect,
        goodPrev: List<Point>,
        goodAfter: List<Point>,
        frameW: Int,
        frameH: Int
    ): NormalizedRect? {
        if (goodPrev.size >= 4) {
            val srcMat = MatOfPoint2f(*goodPrev.toTypedArray())
            val dstMat = MatOfPoint2f(*goodAfter.toTypedArray())
            val inliers = Mat()
            try {
                val affine = Calib3d.estimateAffinePartial2D(
                    srcMat,
                    dstMat,
                    inliers,
                    Calib3d.RANSAC,
                    4.0,
                    2000L,
                    0.99
                )
                try {
                    if (!affine.empty() && affine.rows() >= 2 && affine.cols() >= 3) {
                        val inlierCount = countNonZeroInliers(inliers, goodPrev.size)
                        if (inlierCount >= MIN_SURVIVING_POINTS) {
                            val a = affine.get(0, 0)[0]
                            val negB = affine.get(0, 1)[0]
                            val tx = affine.get(0, 2)[0]
                            val b = affine.get(1, 0)[0]
                            val d = affine.get(1, 1)[0]
                            val ty = affine.get(1, 2)[0]

                            val scale = hypot(a, b).toFloat()
                            if (scale in MIN_STEP_SCALE..MAX_STEP_SCALE && (a * d - negB * b) > 0.25) {
                                val prevCxPx = prevBox.centerX * frameW
                                val prevCyPx = prevBox.centerY * frameH
                                val nextCxPx = a * prevCxPx + negB * prevCyPx + tx
                                val nextCyPx = b * prevCxPx + d * prevCyPx + ty
                                val dxNorm = ((nextCxPx - prevCxPx) / frameW.toDouble()).toFloat()
                                val dyNorm = ((nextCyPx - prevCyPx) / frameH.toDouble()).toFloat()
                                val dRotDeg = (atan2(b, a) * (180.0 / PI)).toFloat()
                                    .coerceIn(-MAX_STEP_ROT_DEG, MAX_STEP_ROT_DEG)
                                return prevBox.translatedAndScaled(
                                    dxNorm = dxNorm,
                                    dyNorm = dyNorm,
                                    scaleX = scale,
                                    scaleY = scale,
                                    dRotationDeg = dRotDeg
                                )
                            }
                        }
                    }
                } finally {
                    affine.release()
                }
            } finally {
                srcMat.release()
                dstMat.release()
                inliers.release()
            }
        }

        // Median translation fallback when remaining inliers cannot constrain scale+rotation cleanly
        val dxs = DoubleArray(goodPrev.size) { goodAfter[it].x - goodPrev[it].x }.sorted()
        val dys = DoubleArray(goodPrev.size) { goodAfter[it].y - goodPrev[it].y }.sorted()
        val medDx = (dxs[dxs.size / 2] / frameW.toDouble()).toFloat()
        val medDy = (dys[dys.size / 2] / frameH.toDouble()).toFloat()
        return prevBox.translatedAndScaled(dxNorm = medDx, dyNorm = medDy, scaleX = 1f, scaleY = 1f)
    }

    private fun countNonZeroInliers(inliers: Mat, expectedRows: Int): Int {
        if (inliers.empty() || expectedRows <= 0) return 0
        var count = 0
        for (i in 0 until min(inliers.rows(), expectedRows)) {
            if (inliers.get(i, 0)[0] > 0.0) count++
        }
        return count
    }

    private fun isBoxVisible(box: NormalizedRect): Boolean {
        val minSpan = min(box.width, box.height)
        if (minSpan < max(0.008f, initialBoxMinSpanNorm * 0.25f)) return false
        if (max(box.width, box.height) > 1.8f) return false

        val interL = max(0f, box.left)
        val interT = max(0f, box.top)
        val interR = min(1f, box.right)
        val interB = min(1f, box.bottom)
        if (interR <= interL || interB <= interT) return false
        val interArea = (interR - interL) * (interB - interT)
        val boxArea = (box.width * box.height).coerceAtLeast(1e-5f)
        return (interArea / boxArea) >= MIN_IN_FRAME_AREA_RATIO
    }

    private fun extractRegionKeypoints(
        gray: Mat,
        box: NormalizedRect,
        maskRegion: RegionBrushMask?
    ): Array<Point> {
        val w = gray.cols()
        val h = gray.rows()
        val cx = box.centerX * w
        val cy = box.centerY * h
        val halfW = max(8f, box.width * w * 0.45f)
        val halfH = max(8f, box.height * h * 0.45f)
        val rotRad = box.rotationDegrees * (PI / 180.0)
        val cosR = cos(rotRad)
        val sinR = sin(rotRad)

        val mask = Mat.zeros(h, w, CvType.CV_8UC1)
        val corners = MatOfPoint()
        val polyPts = MatOfPoint(
            rotatedCorner(cx, cy, -halfW, -halfH, cosR, sinR, w, h),
            rotatedCorner(cx, cy, halfW, -halfH, cosR, sinR, w, h),
            rotatedCorner(cx, cy, halfW, halfH, cosR, sinR, w, h),
            rotatedCorner(cx, cy, -halfW, halfH, cosR, sinR, w, h)
        )
        try {
            val usedSilhouetteMask = maskRegion != null && fillSilhouetteMask(mask, box, maskRegion, w, h)
            if (!usedSilhouetteMask) {
                Imgproc.fillConvexPoly(mask, polyPts, Scalar(255.0))
            }

            Imgproc.goodFeaturesToTrack(
                gray,
                corners,
                MAX_CORNERS,
                0.01,
                4.0,
                mask,
                3,
                false,
                0.04
            )
            var found = corners.toArray()
            if (found.size < MIN_POINTS_TO_START) {
                val softer = MatOfPoint()
                try {
                    Imgproc.goodFeaturesToTrack(gray, softer, MAX_CORNERS, 0.002, 3.0, mask)
                    found = softer.toArray()
                } finally {
                    softer.release()
                }
            }

            if (found.size >= MIN_POINTS_TO_START) {
                return found
            }

            // Add interior anchor points so even low-texture solid objects still track cleanly.
            val grid = ArrayList<Point>(found.size + 25)
            grid.addAll(found)
            if (usedSilhouetteMask) {
                val interiorSeeds = RegionFollowMath.extractInitialInteriorScribble(
                    anchorBox = box,
                    mask = maskRegion,
                    frameAspectRatio = frameAspectRatio,
                    maxSamples = 25
                ).flatten()
                for (pt in interiorSeeds) {
                    val px = (pt.x * w).toDouble().coerceIn(1.0, (w - 2).toDouble())
                    val py = (pt.y * h).toDouble().coerceIn(1.0, (h - 2).toDouble())
                    grid.add(Point(px, py))
                }
            }
            if (grid.size < MIN_POINTS_TO_START) {
                for (gy in -2..2) {
                    for (gx in -2..2) {
                        val lx = gx * 0.35f * halfW
                        val ly = gy * 0.35f * halfH
                        val px = (cx + lx * cosR - ly * sinR).coerceIn(1.0, (w - 2).toDouble())
                        val py = (cy + lx * sinR + ly * cosR).coerceIn(1.0, (h - 2).toDouble())
                        grid.add(Point(px, py))
                    }
                }
            }
            return grid.toTypedArray()
        } finally {
            polyPts.release()
            mask.release()
            corners.release()
        }
    }

    private fun fillSilhouetteMask(
        mask: Mat,
        box: NormalizedRect,
        maskRegion: RegionBrushMask,
        frameW: Int,
        frameH: Int
    ): Boolean {
        val g = maskRegion.gridSize
        if (g < 4 || maskRegion.sdfGrid.size != g * g || frameW <= 4 || frameH <= 4) return false

        val aabb = RegionFollowMath.rotatedAabb(box, frameAspectRatio)
        val minPx = (aabb[0] * frameW).toInt().coerceIn(0, frameW - 1)
        val minPy = (aabb[1] * frameH).toInt().coerceIn(0, frameH - 1)
        val maxPx = (aabb[2] * frameW).roundToInt().coerceIn(minPx, frameW - 1)
        val maxPy = (aabb[3] * frameH).roundToInt().coerceIn(minPy, frameH - 1)
        val subW = maxPx - minPx + 1
        val subH = maxPy - minPy + 1
        if (subW < 4 || subH < 4) return false

        val patch = ByteArray(subW * subH)
        var filledCount = 0
        val invW = 1f / frameW.toFloat()
        val invH = 1f / frameH.toFloat()
        for (py in minPy..maxPy) {
            val fy = (py + 0.5f) * invH
            val rowOff = (py - minPy) * subW
            for (px in minPx..maxPx) {
                val fx = (px + 0.5f) * invW
                val sdf = RegionFollowMath.sampleMaskSdfAtFramePoint(
                    box = box,
                    mask = maskRegion,
                    frameX = fx,
                    frameY = fy,
                    frameAspectRatio = frameAspectRatio
                )
                if (sdf != null && sdf <= 0f) {
                    patch[rowOff + (px - minPx)] = 255.toByte()
                    filledCount++
                }
            }
        }
        if (filledCount < MIN_MASK_PIXELS_FOR_KLT) return false

        val submat = mask.submat(minPy, maxPy + 1, minPx, maxPx + 1)
        try {
            submat.put(0, 0, patch)
        } finally {
            submat.release()
        }
        return true
    }

    private fun rotatedCorner(
        cx: Float,
        cy: Float,
        lx: Float,
        ly: Float,
        cosR: Double,
        sinR: Double,
        frameW: Int,
        frameH: Int
    ): Point {
        val x = (cx + lx * cosR - ly * sinR).roundToInt().coerceIn(0, frameW - 1)
        val y = (cy + lx * sinR + ly * cosR).roundToInt().coerceIn(0, frameH - 1)
        return Point(x.toDouble(), y.toDouble())
    }

    private fun bitmapToGrayMatInto(bitmap: Bitmap, rgbaOut: Mat, grayOut: Mat) {
        val safeBmp = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }
        try {
            Utils.bitmapToMat(safeBmp, rgbaOut)
            Imgproc.cvtColor(rgbaOut, grayOut, Imgproc.COLOR_RGBA2GRAY)
        } finally {
            if (safeBmp !== bitmap && !safeBmp.isRecycled) safeBmp.recycle()
        }
    }

    companion object {
        private const val TAG = "OpenCvKltTracker"
        private const val MAX_CORNERS = 80
        private const val MIN_POINTS_TO_START = 6
        private const val MIN_SURVIVING_POINTS = 5
        private const val MIN_MASK_PIXELS_FOR_KLT = 24
        private const val MIN_SURVIVAL_RATIO = 0.25f
        private const val MAX_FRAME_JUMP_FRAC = 0.28
        private const val MIN_STEP_SCALE = 0.78f
        private const val MAX_STEP_SCALE = 1.28f
        private const val MAX_STEP_ROT_DEG = 25f
        private const val MIN_IN_FRAME_AREA_RATIO = 0.20f
        private const val RESEED_INTERVAL_MS = 380L
        private const val RESEED_MAX_FRAMES = 6
        private const val RESEED_POINT_FLOOR = 18

        @Volatile
        private var loaded = false

        fun ensureLoaded() {
            if (loaded) return
            synchronized(this) {
                if (loaded) return
                val ok = OpenCVLoader.initLocal()
                if (!ok) {
                    Log.e(TAG, "OpenCVLoader.initLocal() returned false")
                    throw IllegalStateException("OpenCV native library could not be initialized")
                }
                loaded = true
            }
        }
    }
}
