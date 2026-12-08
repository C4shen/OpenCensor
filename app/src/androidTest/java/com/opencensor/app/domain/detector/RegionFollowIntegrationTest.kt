package com.opencensor.app.domain.detector

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.opencensor.app.data.model.BrushPoint
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.RegionBrushMath
import com.opencensor.app.data.model.RegionBrushStroke
import kotlin.math.abs
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented tests verifying real OpenCV Android KLT keypoint tracking paired with the bundled
 * MediaPipe InteractiveSegmenter (`magic_touch.tflite`) ROI mask segmenter.
 */
@RunWith(AndroidJUnit4::class)
class RegionFollowIntegrationTest {

    private fun renderMovingTexturedObjectFrame(
        width: Int = 320,
        height: Int = 240,
        objCenterX: Float?,
        objCenterY: Float = 0.5f,
        objHalfW: Float = 0.14f,
        objHalfH: Float = 0.18f
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(24, 30, 38))
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0..8) {
            bgPaint.color = Color.rgb(32 + i * 3, 38 + i * 2, 46)
            canvas.drawRect(i * 40f, 0f, i * 40f + 12f, height.toFloat(), bgPaint)
        }
        if (objCenterX != null) {
            val l = (objCenterX - objHalfW) * width
            val t = (objCenterY - objHalfH) * height
            val r = (objCenterX + objHalfW) * width
            val b = (objCenterY + objHalfH) * height
            val objPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            objPaint.color = Color.rgb(235, 195, 65)
            canvas.drawRoundRect(l, t, r, b, 10f, 10f, objPaint)
            // High-contrast interior texture so KLT has strong corners inside the box
            objPaint.color = Color.rgb(45, 50, 140)
            canvas.drawCircle((l + r) * 0.5f, (t + b) * 0.5f, (r - l) * 0.25f, objPaint)
            objPaint.color = Color.WHITE
            canvas.drawRect(l + 8f, t + 8f, l + 18f, t + 18f, objPaint)
            canvas.drawRect(r - 18f, b - 18f, r - 8f, b - 8f, objPaint)
        }
        return bmp
    }

    @Test
    fun openCvKeypointTracker_followsMovingBoxAndStopsWhenObjectDisappears() {
        val anchorBox = NormalizedRect(0.20f, 0.32f, 0.48f, 0.68f) // centerX = 0.34
        val f0 = renderMovingTexturedObjectFrame(objCenterX = 0.34f)
        val f1 = renderMovingTexturedObjectFrame(objCenterX = 0.42f)
        val f2 = renderMovingTexturedObjectFrame(objCenterX = 0.50f)
        val fBlank = renderMovingTexturedObjectFrame(objCenterX = null)

        val tracker = OpenCvKeypointBoxTracker()
        try {
            assertTrue("OpenCV KLT should initialize", tracker.initialize(f0, anchorBox))
            val d1 = tracker.step(f1, 100L)
            assertNotNull("Frame 1 should track", d1)
            assertTrue(
                "Expected centerX near 0.42, got ${d1!!.bounds.centerX}",
                abs(d1.bounds.centerX - 0.42f) < 0.05f
            )

            val d2 = tracker.step(f2, 200L)
            assertNotNull("Frame 2 should track", d2)
            assertTrue(
                "Expected centerX near 0.50, got ${d2!!.bounds.centerX}",
                abs(d2.bounds.centerX - 0.50f) < 0.06f
            )

            // When object vanishes completely, tracker must detect loss (or center displacement collapse)
            val dLost = tracker.step(fBlank, 300L)
            assertNull("Expected tracker to stop when object disappears", dLost)
        } finally {
            tracker.release()
            f0.recycle()
            f1.recycle()
            f2.recycle()
            fBlank.recycle()
        }
    }

    @Test
    fun mediaPipeSegmenterAndKlt_followsDrawnRegionInsideRoiAcrossFrames() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val f0 = renderMovingTexturedObjectFrame(objCenterX = 0.35f)
        val f1 = renderMovingTexturedObjectFrame(objCenterX = 0.44f)
        val fBlank = renderMovingTexturedObjectFrame(objCenterX = null)

        val brushResult = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(
                    points = listOf(
                        BrushPoint(0.27f, 0.40f),
                        BrushPoint(0.35f, 0.50f),
                        BrushPoint(0.43f, 0.60f)
                    ),
                    brushRadiusNorm = 0.08f
                )
            ),
            brushRadiusNorm = 0.08f,
            frameAspectRatio = 320f / 240f,
            revisionId = 1L
        )!!
        val anchorDet = PersonFrameDetection(
            timestampMs = 0L,
            bounds = brushResult.first,
            confidence = 1f,
            brushMask = brushResult.second
        )

        val kltTracker = OpenCvKeypointBoxTracker()
        try {
            assertTrue(kltTracker.initialize(f0, anchorDet.bounds, 0L))
            val kltStep1 = kltTracker.step(f1, 100L)
            assertNotNull("KLT step should track moved region to frame 1", kltStep1)

            MediaPipeInteractiveSegmenterTracker(context).use { segmenter ->
                val segmented = segmenter.segmentInRoi(
                    frameBitmap = f1,
                    expectedBox = kltStep1!!.bounds,
                    previousMask = anchorDet.brushMask,
                    frameAspectRatio = 320f / 240f,
                    revisionId = 42L
                )
                assertNotNull("MediaPipe InteractiveSegmenter should segment moved ROI", segmented)
                val (segBox, segMask) = segmented!!
                assertTrue("Segmented mask must produce closed contours", segMask.strokes.isNotEmpty())
                assertTrue(
                    "Segmented centerX should stay near moved object at ~0.44 (got ${segBox.centerX})",
                    segBox.centerX in 0.34f..0.54f
                )
            }

            val lost = kltTracker.step(fBlank, 200L)
            assertNull("KLT tracker should stop when object disappears from frame", lost)
        } finally {
            kltTracker.release()
            f0.recycle()
            f1.recycle()
            fBlank.recycle()
        }
    }

    @Test
    fun maskedKltAndScribbleSegmenter_tracksAndAdaptsAcrossSequentialFrames() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val aspect = 320f / 240f
        val f0 = renderMovingTexturedObjectFrame(objCenterX = 0.30f)
        val f1 = renderMovingTexturedObjectFrame(objCenterX = 0.38f)
        val f2 = renderMovingTexturedObjectFrame(objCenterX = 0.46f)
        val fBlank = renderMovingTexturedObjectFrame(objCenterX = null)

        val brushResult = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(
                    points = listOf(
                        BrushPoint(0.22f, 0.38f),
                        BrushPoint(0.30f, 0.50f),
                        BrushPoint(0.38f, 0.62f)
                    ),
                    brushRadiusNorm = 0.07f
                )
            ),
            brushRadiusNorm = 0.07f,
            frameAspectRatio = aspect,
            revisionId = 100L
        )!!
        val anchorBox = brushResult.first
        val anchorMask = brushResult.second
        val anchorArea = RegionFollowMath.estimateMaskNormalizedArea(anchorBox, anchorMask)
        var polylines = RegionFollowMath.extractInitialInteriorScribble(anchorBox, anchorMask, aspect)
        var currentMask = anchorMask

        val kltTracker = OpenCvKeypointBoxTracker()
        try {
            assertTrue(kltTracker.initialize(f0, anchorBox, 0L, anchorMask = anchorMask, frameAspectRatio = aspect))
            MediaPipeInteractiveSegmenterTracker(context).use { segmenter ->
                var rev = 200L
                for ((frame, ts, expectedCx) in listOf(
                    Triple(f1, 100L, 0.38f),
                    Triple(f2, 200L, 0.46f)
                )) {
                    val step = kltTracker.stepWithFlow(frame, ts)
                    assertNotNull("Masked KLT step at $ts ms should track", step)
                    assertTrue("Surviving motion pairs should be populated", step!!.motionPairs.isNotEmpty())

                    polylines = RegionFollowMath.advectPromptScribble(
                        polylines = polylines,
                        motionPairs = step.motionPairs,
                        prevBox = step.prevBoxUsed,
                        nextBox = step.detection.bounds,
                        frameAspectRatio = aspect
                    )
                    val segmented = segmenter.segmentInRoi(
                        frameBitmap = frame,
                        expectedBox = step.detection.bounds,
                        previousMask = currentMask,
                        frameAspectRatio = aspect,
                        revisionId = rev++,
                        promptPolylines = polylines,
                        anchorForegroundArea = anchorArea
                    )
                    assertNotNull("Scribble MagicTouch segmentation at $ts ms should succeed", segmented)
                    val (segBox, segMask) = segmented!!
                    assertTrue(
                        "Segmented centerX at $ts ms should track ~$expectedCx (got ${segBox.centerX})",
                        abs(segBox.centerX - expectedCx) < 0.10f
                    )
                    currentMask = segMask
                    polylines = RegionFollowMath.recenterPromptScribbleInMask(polylines, segBox, segMask, aspect)
                    kltTracker.updateValidatedRegion(segBox, segMask)
                }
            }

            assertNull(
                "Masked KLT should halt when object leaves the frame",
                kltTracker.stepWithFlow(fBlank, 300L)
            )
        } finally {
            kltTracker.release()
            f0.recycle()
            f1.recycle()
            f2.recycle()
            fBlank.recycle()
        }
    }
}
