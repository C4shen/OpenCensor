package com.opencensor.app.domain.detector

import com.opencensor.app.data.model.BrushPoint
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionBrushMath
import com.opencensor.app.data.model.RegionBrushStroke
import com.opencensor.app.data.model.TrackKind
import com.opencensor.app.ui.KeyframeTrackEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionFollowMathTest {

    private fun detAt(tsMs: Long, xCenter: Float = 0.5f): PersonFrameDetection {
        val box = NormalizedRect(xCenter - 0.1f, 0.3f, xCenter + 0.1f, 0.5f)
        return PersonFrameDetection(
            timestampMs = tsMs,
            bounds = box,
            confidence = 1.0f
        )
    }

    @Test
    fun buildTimestampPlan_usesFixed10FpsAndRespectsSurroundingKeyframes() {
        val detections = listOf(
            detAt(500L),
            detAt(1_000L),
            detAt(1_500L),
            detAt(2_100L),
            detAt(3_000L)
        )

        val plan = RegionFollowMath.buildTimestampPlan(
            detections = detections,
            anchorTimestampMs = 1_500L,
            durationMs = 5_000L
        )

        assertEquals(1_500L, plan.anchorTimestampMs)
        assertEquals(1_000L, plan.lowerBoundExclusiveMs)
        assertEquals(2_100L, plan.upperBoundExclusiveMs)
        // Must strictly stop before 1000ms (backward) and strictly before 2100ms (forward)
        assertEquals(listOf(1_400L, 1_300L, 1_200L, 1_100L), plan.backwardTimestampsMs)
        assertEquals(listOf(1_600L, 1_700L, 1_800L, 1_900L, 2_000L), plan.forwardTimestampsMs)
    }

    @Test
    fun buildTimestampPlan_unboundedReachesVideoEdgesAt10Fps() {
        val detections = listOf(detAt(350L))
        val plan = RegionFollowMath.buildTimestampPlan(
            detections = detections,
            anchorTimestampMs = 350L,
            durationMs = 600L
        )

        assertNull(plan.lowerBoundExclusiveMs)
        assertNull(plan.upperBoundExclusiveMs)
        assertEquals(listOf(250L, 150L, 50L, 0L), plan.backwardTimestampsMs)
        assertEquals(listOf(450L, 550L, 600L), plan.forwardTimestampsMs)
    }

    @Test
    fun mergeTrackedRegionWindow_preservesKeyframesOutsideBounds() {
        val kf0 = detAt(200L, xCenter = 0.2f)
        val kfPrev = detAt(1_000L, xCenter = 0.3f)
        val staleInside = detAt(1_300L, xCenter = 0.99f)
        val anchor = detAt(1_500L, xCenter = 0.5f)
        val kfNext = detAt(2_000L, xCenter = 0.7f)
        val kfTail = detAt(4_000L, xCenter = 0.8f)

        val track = PersonTrack(
            personId = 10_001,
            label = "Region 1",
            detections = listOf(kf0, kfPrev, staleInside, anchor, kfNext, kfTail),
            kind = TrackKind.REGION,
            isManual = true,
            isUserCreated = true
        )

        val merged = KeyframeTrackEditor.mergeTrackedRegionWindow(
            rawTracks = listOf(track),
            targetPersonId = 10_001,
            anchorDetection = anchor,
            trackedDetections = listOf(detAt(1_200L), detAt(1_600L), detAt(999L), detAt(2_100L)),
            lowerBoundExclusiveMs = 1_000L,
            upperBoundExclusiveMs = 2_000L
        )!!.single().detections

        val timestamps = merged.map { it.timestampMs }
        // Outer & boundary keyframes preserved; 999 and 2100 outside window rejected; staleInside removed
        assertEquals(listOf(200L, 1_000L, 1_200L, 1_500L, 1_600L, 2_000L, 4_000L), timestamps)
        assertEquals(0.3f, merged.first { it.timestampMs == 1_000L }.bounds.centerX, 1e-4f)
        assertEquals(0.7f, merged.first { it.timestampMs == 2_000L }.bounds.centerX, 1e-4f)
    }

    @Test
    fun computePaddedRoi_and_selectBestInteriorPromptInRoi_roundTripCleanly() {
        val maskResult = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(
                    points = listOf(
                        BrushPoint(0.35f, 0.35f),
                        BrushPoint(0.55f, 0.45f)
                    ),
                    brushRadiusNorm = 0.06f
                )
            ),
            brushRadiusNorm = 0.06f,
            frameAspectRatio = 16f / 9f,
            revisionId = 1L
        )!!
        val anchorBox = maskResult.first
        val roi = RegionFollowMath.computePaddedRoi(anchorBox, frameAspectRatio = 16f / 9f)
        assertTrue(roi.left <= anchorBox.left)
        assertTrue(roi.top <= anchorBox.top)
        assertTrue(roi.right >= anchorBox.right)
        assertTrue(roi.bottom >= anchorBox.bottom)

        val (px, py) = RegionFollowMath.selectBestInteriorPromptInRoi(
            anchorBox = anchorBox,
            mask = maskResult.second,
            roi = roi,
            frameAspectRatio = 16f / 9f
        )
        assertTrue("Prompt x should lie inside ROI interior: $px", px in 0.05f..0.95f)
        assertTrue("Prompt y should lie inside ROI interior: $py", py in 0.05f..0.95f)
    }

    @Test
    fun maskConfidenceCropToRegionBrush_mapsCropToFrameAndEnforcesDriftGuard() {
        val roi = RegionFollowMath.NormalizedCropRoi(left = 0.40f, top = 0.30f, right = 0.90f, bottom = 0.80f)
        val expectedBox = NormalizedRect(left = 0.53f, top = 0.41f, right = 0.77f, bottom = 0.69f)
        // Synthesize 128x128 crop confidence map centered at (0.65, 0.55) in full-frame space -> (0.50, 0.50) in ROI.
        val w = 128
        val h = 128
        val confidences = FloatArray(w * h) { 0.05f }
        for (y in 0 until h) {
            val cy = y.toFloat() / (h - 1).toFloat()
            for (x in 0 until w) {
                val cx = x.toFloat() / (w - 1).toFloat()
                val dx = (cx - 0.50f) / 0.22f
                val dy = (cy - 0.50f) / 0.26f
                if (dx * dx + dy * dy <= 1f) {
                    confidences[y * w + x] = 0.92f
                }
            }
        }

        val converted = RegionFollowMath.maskConfidenceCropToRegionBrush(
            confidences = confidences,
            maskWidth = w,
            maskHeight = h,
            roi = roi,
            expectedBox = expectedBox,
            frameAspectRatio = 16f / 9f,
            revisionId = 42L
        )
        assertNotNull(converted)
        val (bounds, brushMask) = converted!!
        assertEquals(0.65f, bounds.centerX, 0.03f)
        assertEquals(0.55f, bounds.centerY, 0.03f)
        assertTrue(brushMask.strokes.isNotEmpty())
        assertTrue(brushMask.strokes.all { it.isFilledContour })
        val g = brushMask.gridSize
        assertTrue(brushMask.sdfGrid[0] > 0f)
        assertTrue(brushMask.sdfGrid[(g / 2) * g + (g / 2)] < 0f)
        assertNotNull(RegionBrushMath.applyUniformPadding(bounds, brushMask, 0.4f))

        // Drift guard must reject masks whose expectedBox is tiny compared to the segmented blob (explosion).
        val explodedRejected = RegionFollowMath.maskConfidenceCropToRegionBrush(
            confidences = confidences,
            maskWidth = w,
            maskHeight = h,
            roi = roi,
            expectedBox = NormalizedRect(left = 0.63f, top = 0.53f, right = 0.67f, bottom = 0.57f),
            frameAspectRatio = 16f / 9f,
            revisionId = 43L
        )
        assertNull(explodedRejected)

        // Drift guard must also reject masks shifted far away from expectedBox center.
        val driftedRejected = RegionFollowMath.maskConfidenceCropToRegionBrush(
            confidences = confidences,
            maskWidth = w,
            maskHeight = h,
            roi = roi,
            expectedBox = NormalizedRect(left = 0.05f, top = 0.05f, right = 0.29f, bottom = 0.33f),
            frameAspectRatio = 16f / 9f,
            revisionId = 44L
        )
        assertNull(driftedRejected)
    }

    @Test
    fun maskConfidenceCropToRegionBrush_returnsNullWhenObjectMissing() {
        val roi = RegionFollowMath.NormalizedCropRoi(left = 0.2f, top = 0.2f, right = 0.6f, bottom = 0.6f)
        val expectedBox = NormalizedRect(left = 0.3f, top = 0.3f, right = 0.5f, bottom = 0.5f)
        val emptyConf = FloatArray(128 * 128) { 0.10f }
        val result = RegionFollowMath.maskConfidenceCropToRegionBrush(
            confidences = emptyConf,
            maskWidth = 128,
            maskHeight = 128,
            roi = roi,
            expectedBox = expectedBox,
            frameAspectRatio = 1f,
            revisionId = 7L
        )
        assertNull(result)
        assertFalse(emptyConf.any { it > 0.5f })
    }

    @Test
    fun intervalMsForFrameStep_andCustomRateTimestampPlan_produceEvenFrameSpacing() {
        assertEquals(200L, RegionFollowMath.intervalMsForFrameStep(frameStep = 6, videoFrameRate = 30f))
        assertEquals(100L, RegionFollowMath.intervalMsForFrameStep(frameStep = 3, videoFrameRate = 30f))
        assertEquals(33L, RegionFollowMath.intervalMsForFrameStep(frameStep = 1, videoFrameRate = 30f))

        val intervalMs = RegionFollowMath.intervalMsForFrameStep(frameStep = 6, videoFrameRate = 30f)
        val plan = RegionFollowMath.buildTimestampPlan(
            detections = listOf(detAt(500L)),
            anchorTimestampMs = 500L,
            durationMs = 950L,
            intervalMs = intervalMs
        )
        assertEquals(listOf(300L, 100L, 0L), plan.backwardTimestampsMs)
        assertEquals(listOf(700L, 900L), plan.forwardTimestampsMs)
    }

    @Test
    fun extractInitialInteriorScribble_followsBentLStrokeCoreAndExcludesErasedTip() {
        val brushResult = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(
                    points = listOf(
                        BrushPoint(0.25f, 0.25f),
                        BrushPoint(0.25f, 0.65f),
                        BrushPoint(0.70f, 0.65f)
                    ),
                    brushRadiusNorm = 0.07f
                ),
                RegionBrushStroke(
                    points = listOf(BrushPoint(0.70f, 0.65f)),
                    brushRadiusNorm = 0.08f,
                    isEraser = true
                )
            ),
            brushRadiusNorm = 0.07f,
            frameAspectRatio = 1f,
            revisionId = 10L
        )!!

        val polylines = RegionFollowMath.extractInitialInteriorScribble(
            anchorBox = brushResult.first,
            mask = brushResult.second,
            frameAspectRatio = 1f
        )
        assertTrue(polylines.isNotEmpty())
        val flat = polylines.flatten()
        assertTrue("Top arm should remain prompted", flat.any { it.x < 0.30f && it.y < 0.32f })
        assertTrue("Bottom arm before erased tip should remain prompted", flat.any { it.x > 0.45f && it.y > 0.58f })
        assertTrue("Erased end tip must not be prompted", flat.none { it.x > 0.65f && it.y > 0.60f })
    }

    @Test
    fun advectPromptScribble_appliesGlobalSimilarityAndLocalIdwDeformation() {
        val prevBox = NormalizedRect(0.20f, 0.20f, 0.50f, 0.60f)
        val nextBox = NormalizedRect(0.25f, 0.20f, 0.55f, 0.60f) // +0.05 X shift globally
        val topPt = BrushPoint(0.35f, 0.25f)
        val bottomPt = BrushPoint(0.35f, 0.55f)

        val motionPairs = listOf(
            // Top anchor stays horizontally shifted (+0.05) plus moves up (-0.04 Y)
            ScribblePromptMath.MotionPair(0.35f, 0.25f, 0.40f, 0.21f),
            ScribblePromptMath.MotionPair(0.36f, 0.26f, 0.41f, 0.22f),
            ScribblePromptMath.MotionPair(0.34f, 0.26f, 0.39f, 0.22f),
            // Bottom anchor shifts further right (+0.09 X total)
            ScribblePromptMath.MotionPair(0.35f, 0.55f, 0.44f, 0.55f),
            ScribblePromptMath.MotionPair(0.36f, 0.54f, 0.45f, 0.54f),
            ScribblePromptMath.MotionPair(0.34f, 0.54f, 0.43f, 0.54f)
        )

        val advected = RegionFollowMath.advectPromptScribble(
            polylines = listOf(listOf(topPt, bottomPt)),
            motionPairs = motionPairs,
            prevBox = prevBox,
            nextBox = nextBox,
            frameAspectRatio = 1f
        ).single()

        assertTrue("Top vertex should move upward from local flow (got ${advected[0].y})", advected[0].y < 0.24f)
        assertTrue("Bottom vertex should lead rightward past global +0.05 (got ${advected[1].x})", advected[1].x > 0.41f)
    }

    @Test
    fun recenterPromptScribbleInMask_pullsOutliersInsideAndPrunesFarStrayPoints() {
        val segResult = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(
                    points = listOf(BrushPoint(0.40f, 0.50f), BrushPoint(0.60f, 0.50f)),
                    brushRadiusNorm = 0.08f
                )
            ),
            brushRadiusNorm = 0.08f,
            frameAspectRatio = 1f,
            revisionId = 99L
        )!!
        val (segBox, segMask) = segResult
        val insidePt = BrushPoint(0.50f, 0.50f)
        val farOutsidePt = BrushPoint(0.95f, 0.95f)

        val recentered = RegionFollowMath.recenterPromptScribbleInMask(
            polylines = listOf(listOf(insidePt, farOutsidePt)),
            segBox = segBox,
            segMask = segMask,
            frameAspectRatio = 1f
        ).flatten()

        assertTrue("Should keep interior anchor", recentered.any { it.x in 0.45f..0.55f })
        assertTrue("Should drop far outside stray point", recentered.none { it.x > 0.85f || it.y > 0.85f })
    }

    @Test
    fun rasterizeScribblePromptInRoi_drawsNormalizedStrokeAndFallsBackWhenOutOfRoi() {
        val roi = RegionFollowMath.NormalizedCropRoi(left = 0.2f, top = 0.2f, right = 0.8f, bottom = 0.8f)
        val out = FloatArray(64 * 64)

        RegionFollowMath.rasterizeScribblePromptInRoi(
            polylines = listOf(listOf(BrushPoint(0.35f, 0.50f), BrushPoint(0.65f, 0.50f))),
            fallbackCenterInRoi = 0.5f to 0.5f,
            roi = roi,
            width = 64,
            height = 64,
            outPrompt = out,
            sigmaPx = 3f
        )

        val midRow = 31 * 64
        assertTrue("Left scribble endpoint should peak near x=16", out[midRow + 16] > 0.8f)
        assertTrue("Right scribble endpoint should peak near x=47", out[midRow + 47] > 0.8f)
        assertTrue("Midpoint along stroke segment must also be hot", out[midRow + 32] > 0.8f)
        assertTrue("Corner far from stroke should stay zero", out[0] < 0.01f)
        assertTrue("Values must never exceed 1.0", out.all { it in 0f..1f })

        // Out-of-ROI stroke triggers single-point fallback cleanly
        RegionFollowMath.rasterizeScribblePromptInRoi(
            polylines = listOf(listOf(BrushPoint(0.02f, 0.02f))),
            fallbackCenterInRoi = 0.5f to 0.5f,
            roi = roi,
            width = 64,
            height = 64,
            outPrompt = out,
            sigmaPx = 3f,
            fallbackSigmaPx = 4f
        )
        assertTrue("Fallback should activate ROI center", out[31 * 64 + 31] > 0.8f)
    }

    @Test
    fun maskConfidenceCropToRegionBrush_rejectsAnchorAreaExplosion() {
        val roi = RegionFollowMath.NormalizedCropRoi(left = 0.30f, top = 0.30f, right = 0.80f, bottom = 0.80f)
        val expectedBox = NormalizedRect(left = 0.40f, top = 0.40f, right = 0.70f, bottom = 0.70f)
        val w = 64
        val h = 64
        val confidences = FloatArray(w * h) { 0.05f }
        for (y in 12..52) {
            for (x in 12..52) {
                confidences[y * w + x] = 0.90f
            }
        }
        // Step ratio matches expectedBox, but anchor foreground area was 8x smaller -> rejected!
        val rejected = RegionFollowMath.maskConfidenceCropToRegionBrush(
            confidences = confidences,
            maskWidth = w,
            maskHeight = h,
            roi = roi,
            expectedBox = expectedBox,
            frameAspectRatio = 1f,
            revisionId = 77L,
            anchorForegroundArea = 0.012f
        )
        assertNull(rejected)
    }
}
