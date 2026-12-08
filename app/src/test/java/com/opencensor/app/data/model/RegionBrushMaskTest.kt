package com.opencensor.app.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionBrushMaskTest {

    @Test
    fun buildFromFrameStrokes_remapsStrokesAndProducesValidSdfWithOutsidePerimeter() {
        val stroke = RegionBrushStroke(
            points = listOf(BrushPoint(0.30f, 0.40f), BrushPoint(0.50f, 0.40f))
        )
        val built = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(stroke),
            brushRadiusNorm = 0.05f,
            frameAspectRatio = 16f / 9f,
            revisionId = 1L
        )
        assertNotNull(built)
        val (bounds, mask) = built!!

        assertTrue(bounds.left < 0.30f && bounds.right > 0.50f)
        assertTrue(bounds.top < 0.40f && bounds.bottom > 0.40f)
        assertEquals(RegionBrushMath.DEFAULT_GRID_SIZE * RegionBrushMath.DEFAULT_GRID_SIZE, mask.sdfGrid.size)

        val g = mask.gridSize
        // Perimeter ring is strictly > 0 so Marching Squares contours always close
        for (ix in 0 until g) {
            assertTrue(mask.sdfGrid[ix] > 0f)
            assertTrue(mask.sdfGrid[(g - 1) * g + ix] > 0f)
        }
        // Center sample inside horizontal stroke must be negative
        val centerIdx = (g / 2) * g + (g / 2)
        assertTrue(mask.sdfGrid[centerIdx] < 0f)
    }

    @Test
    fun interpolateBrushMask_morphsBetweenDifferentDrawingsWithClosedContours() {
        val (_, maskA) = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(listOf(BrushPoint(0.20f, 0.30f), BrushPoint(0.30f, 0.30f)))
            ),
            brushRadiusNorm = 0.055f,
            frameAspectRatio = 1f,
            revisionId = 1L
        )!!
        val (_, maskB) = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(listOf(BrushPoint(0.50f, 0.50f), BrushPoint(0.50f, 0.70f)))
            ),
            brushRadiusNorm = 0.055f,
            frameAspectRatio = 1f,
            revisionId = 2L
        )!!

        // Same revision keeps original vector mask without contour morphing
        val same = RegionBrushMath.interpolateBrushMask(maskA, maskA.copy(), 0.5f)!!
        assertNull(same.morphedContours)

        // Different revisions produce closed Marching Squares contours at midpoint
        val morphed = RegionBrushMath.interpolateBrushMask(maskA, maskB, 0.5f)!!
        assertNotEquals(maskA.revisionId, morphed.revisionId)
        val contours = morphed.morphedContours
        assertNotNull(contours)
        assertTrue(contours!!.isNotEmpty())
        contours.forEach { contour ->
            assertTrue(contour.points.size >= 3)
            contour.points.forEach { pt ->
                assertTrue(pt.x in 0f..1f && pt.y in 0f..1f)
            }
        }
    }

    @Test
    fun buildFromFrameStrokes_eraserStrokeSubtractsPaintedAreaAndNullsEmptyMask() {
        val paintStroke = RegionBrushStroke(
            points = listOf(BrushPoint(0.25f, 0.40f), BrushPoint(0.75f, 0.40f)),
            brushRadiusNorm = 0.08f,
            isEraser = false
        )
        val centerEraser = RegionBrushStroke(
            points = listOf(BrushPoint(0.50f, 0.40f)),
            brushRadiusNorm = 0.06f,
            isEraser = true
        )
        val partiallyErased = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(paintStroke, centerEraser),
            brushRadiusNorm = 0.08f,
            frameAspectRatio = 1f,
            revisionId = 3L
        )
        assertNotNull(partiallyErased)
        val (_, mask) = partiallyErased!!
        val g = mask.gridSize
        // Center sample was carved out by the eraser stroke so SDF must be > 0 (outside)
        val centerIdx = (g / 2) * g + (g / 2)
        assertTrue(mask.sdfGrid[centerIdx] > 0f)
        // Left arm remains painted so SDF is < 0 (inside)
        val leftIdx = (g / 2) * g + (g / 5)
        assertTrue(mask.sdfGrid[leftIdx] < 0f)

        // Erasing completely over the entire painted stroke leaves no active mask
        val hugeEraser = RegionBrushStroke(
            points = listOf(BrushPoint(0.25f, 0.40f), BrushPoint(0.75f, 0.40f)),
            brushRadiusNorm = 0.14f,
            isEraser = true
        )
        assertNull(
            RegionBrushMath.buildFromFrameStrokes(
                frameStrokes = listOf(paintStroke, hugeEraser),
                brushRadiusNorm = 0.08f,
                frameAspectRatio = 1f,
                revisionId = 4L
            )
        )
    }

    @Test
    fun appendStrokeConnected_replacesOlderMaskWhenDisconnectedAndKeepsSingleIslandOnSplit() {
        val leftStroke = RegionBrushStroke(
            points = listOf(BrushPoint(0.15f, 0.25f), BrushPoint(0.25f, 0.25f)),
            brushRadiusNorm = 0.05f
        )
        val overlappingStroke = RegionBrushStroke(
            points = listOf(BrushPoint(0.26f, 0.25f), BrushPoint(0.32f, 0.35f)),
            brushRadiusNorm = 0.05f
        )
        val connected = RegionBrushMath.appendStrokeConnected(
            existingStrokes = listOf(leftStroke),
            newStroke = overlappingStroke,
            frameAspectRatio = 1f
        )
        assertEquals(2, connected.size)

        // Painting far away discards old disconnected strokes and keeps only the new stroke
        val disconnectedRight = RegionBrushStroke(
            points = listOf(BrushPoint(0.80f, 0.80f), BrushPoint(0.90f, 0.80f)),
            brushRadiusNorm = 0.05f
        )
        val replaced = RegionBrushMath.appendStrokeConnected(
            existingStrokes = connected,
            newStroke = disconnectedRight,
            frameAspectRatio = 1f
        )
        assertEquals(listOf(disconnectedRight), replaced)

        // Cutting a painted bar into two unequal islands retains only the larger island in SDF
        val longBar = RegionBrushStroke(
            points = listOf(BrushPoint(0.15f, 0.50f), BrushPoint(0.85f, 0.50f)),
            brushRadiusNorm = 0.06f
        )
        val cuttingEraser = RegionBrushStroke(
            points = listOf(BrushPoint(0.62f, 0.30f), BrushPoint(0.62f, 0.70f)),
            brushRadiusNorm = 0.08f,
            isEraser = true
        )
        val (_, splitMask) = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(longBar, cuttingEraser),
            brushRadiusNorm = 0.06f,
            frameAspectRatio = 1f,
            revisionId = 5L
        )!!
        val contours = RegionBrushMath.extractClosedContours(
            splitMask.sdfGrid.toFloatArray(),
            splitMask.gridSize
        )
        assertEquals(1, contours.size)
        // Larger left arm stays inside while smaller right arm is cleared to > 0
        val g = splitMask.gridSize
        val leftSample = splitMask.sdfGrid[(g / 2) * g + (g / 4)]
        val rightSample = splitMask.sdfGrid[(g / 2) * g + (g - 5)]
        assertTrue(leftSample < 0f)
        assertTrue(rightSample > 0f)
    }

    @Test
    fun extractEditableFrameStrokes_fromMorphedMaskAllowsExtendingAndErasing() {
        val (boundsA, maskA) = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(listOf(BrushPoint(0.20f, 0.30f), BrushPoint(0.32f, 0.30f)), brushRadiusNorm = 0.06f)
            ),
            brushRadiusNorm = 0.06f,
            frameAspectRatio = 1f,
            revisionId = 10L
        )!!
        val (boundsB, maskB) = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(listOf(BrushPoint(0.45f, 0.30f), BrushPoint(0.58f, 0.42f)), brushRadiusNorm = 0.06f)
            ),
            brushRadiusNorm = 0.06f,
            frameAspectRatio = 1f,
            revisionId = 11L
        )!!

        val midBounds = boundsA.lerp(boundsB, 0.5f)
        val midMask = RegionBrushMath.interpolateBrushMask(maskA, maskB, 0.5f)!!
        val editable = RegionBrushMath.extractEditableFrameStrokes(midMask, midBounds, frameAspectRatio = 1f)
        assertTrue(editable.isNotEmpty())
        assertTrue(editable.all { it.isFilledContour && it.points.size >= 3 })

        // Extending overlapping the loaded morphed contour stays connected and rebuilds a valid mask
        val centerPt = BrushPoint(midBounds.centerX, midBounds.centerY)
        val extStroke = RegionBrushStroke(
            points = listOf(centerPt, BrushPoint(centerPt.x + 0.08f, centerPt.y)),
            brushRadiusNorm = 0.05f
        )
        val extended = RegionBrushMath.appendStrokeConnected(editable, extStroke, frameAspectRatio = 1f)
        assertEquals(editable.size + 1, extended.size)

        val rebuilt = RegionBrushMath.buildFromFrameStrokes(extended, 0.05f, frameAspectRatio = 1f, revisionId = 12L)
        assertNotNull(rebuilt)
    }

    @Test
    fun applyUniformPadding_dilatesOutwardAndErodesInwardWithoutScalingDistortion() {
        val (bounds, mask) = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(listOf(BrushPoint(0.50f, 0.50f)), brushRadiusNorm = 0.04f)
            ),
            brushRadiusNorm = 0.04f,
            frameAspectRatio = 1f,
            revisionId = 20L
        )!!

        // Outward padding grows bounding box and contour radius uniformly
        val dilated = RegionBrushMath.applyUniformPadding(bounds, mask, safetyMargin = 0.50f)
        assertNotNull(dilated)
        val (dilatedBounds, dilatedMask) = dilated!!
        assertTrue(dilatedBounds.width > bounds.width + 0.08f)
        assertTrue(dilatedBounds.height > bounds.height + 0.08f)
        val dilatedInsideCount = dilatedMask.sdfGrid.count { it <= 0f }
        assertTrue(dilatedInsideCount > 0)

        // Small negative padding erodes inward (fewer negative samples)
        val eroded = RegionBrushMath.applyUniformPadding(bounds, mask, safetyMargin = -0.20f)
        assertNotNull(eroded)
        val (_, erodedMask) = eroded!!
        val originalInsideCount = mask.sdfGrid.count { it <= 0f }
        val erodedInsideCount = erodedMask.sdfGrid.count { it <= 0f }
        assertTrue(erodedInsideCount in 1 until originalInsideCount)

        // Subtractive padding exceeding stroke radius erodes mask cleanly to null
        val tinyStroke = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(listOf(BrushPoint(0.50f, 0.50f)), brushRadiusNorm = 0.015f)
            ),
            brushRadiusNorm = 0.015f,
            frameAspectRatio = 1f,
            revisionId = 21L
        )!!
        assertNull(RegionBrushMath.applyUniformPadding(tinyStroke.first, tinyStroke.second, safetyMargin = -0.25f))
    }

    @Test
    fun applyUniformPadding_tracksTranslatedBoundsWithSameRevisionId() {
        val (bounds, mask) = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(listOf(BrushPoint(0.25f, 0.25f)), brushRadiusNorm = 0.05f)
            ),
            brushRadiusNorm = 0.05f,
            frameAspectRatio = 1f,
            revisionId = 99L
        )!!

        val firstPadded = RegionBrushMath.applyUniformPadding(bounds, mask, safetyMargin = 0.30f)!!
        val movedBounds = bounds.translatedAndScaled(dxNorm = 0.45f, dyNorm = 0.40f, scaleX = 1f, scaleY = 1f)
        val movedPadded = RegionBrushMath.applyUniformPadding(movedBounds, mask, safetyMargin = 0.30f)!!

        assertEquals(movedBounds.centerX, movedPadded.first.centerX, 0.01f)
        assertEquals(movedBounds.centerY, movedPadded.first.centerY, 0.01f)
        assertTrue(movedPadded.first.centerX > firstPadded.first.centerX + 0.35f)
    }

    @Test
    fun applyUniformPadding_multiStepSweepOnDenseFreehandMaskCompletesQuicklyWithConsistentContours() {
        val densePoints = (0 until 200).map { idx ->
            val t = idx / 199f
            BrushPoint(0.2f + t * 0.6f, 0.35f + 0.15f * kotlin.math.sin(t * 9f))
        }
        val (bounds, mask) = RegionBrushMath.buildFromFrameStrokes(
            frameStrokes = listOf(
                RegionBrushStroke(densePoints, brushRadiusNorm = 0.05f),
                RegionBrushStroke(listOf(BrushPoint(0.45f, 0.32f), BrushPoint(0.55f, 0.42f)), brushRadiusNorm = 0.02f, isEraser = true)
            ),
            brushRadiusNorm = 0.05f,
            frameAspectRatio = 16f / 9f,
            revisionId = 301L
        )!!

        val margins = listOf(-0.22f, -0.11f, -0.04f, 0.04f, 0.17f, 0.39f, 0.63f, 0.88f, 1.0f)
        val startNs = System.nanoTime()
        var prevPhysicalArea = 0f
        for (m in margins) {
            val padded = RegionBrushMath.applyUniformPadding(bounds, mask, safetyMargin = m, frameAspectRatio = 16f / 9f)
            assertNotNull("Expected non-empty padded mask for margin=$m", padded)
            val (paddedBounds, paddedMask) = padded!!
            val sdfArray = paddedMask.sdfGrid.toFloatArray()
            val insideCount = sdfArray.count { it <= 0f }
            val physicalArea = (insideCount.toFloat() / sdfArray.size.toFloat()) * paddedBounds.area
            assertTrue(
                "Expected monotonic physical area ($physicalArea >= $prevPhysicalArea) at m=$m",
                physicalArea >= prevPhysicalArea * 0.98f
            )
            assertTrue(RegionBrushMath.extractClosedContours(sdfArray, paddedMask.gridSize).isNotEmpty())
            prevPhysicalArea = physicalArea
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        assertTrue("Expected 9 dense uniform padding sweeps + contour extraction in < 500ms, took ${elapsedMs}ms", elapsedMs < 500L)
    }
}
