package com.opencensor.app.ui

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.opencensor.app.data.model.BrushPoint
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.RegionShape
import com.opencensor.app.data.model.SampleRatePreset
import com.opencensor.app.data.model.TrackKind
import com.opencensor.app.testing.TestMediaFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EditorViewModelIntegrationTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as Application

    private fun waitUntil(timeoutMs: Long = 20_000L, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            SystemClock.sleep(50)
        }
        assertTrue("Condition timed out after ${timeoutMs}ms", predicate())
    }

    @Test
    fun loadVideoThenStartAnalysis_completesWithHasAnalyzedAndNoError() {
        val videoUri = TestMediaFixtures.createSyntheticMp4(
            context = app,
            fileName = "vm_analysis_test.mp4",
            width = 320,
            height = 240,
            fps = 15,
            frameCount = 15
        )
        lateinit var viewModel: EditorViewModel
        instrumentation.runOnMainSync {
            viewModel = EditorViewModel(app)
            viewModel.loadVideo(videoUri)
        }

        waitUntil {
            val s = viewModel.uiState.value
            s.videoUri == videoUri && s.durationMs > 0L && s.videoWidth == 320
        }
        assertNull(viewModel.uiState.value.error)
        assertFalse(viewModel.uiState.value.hasAnalyzed)

        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(DetectionAction.StartAnalysis)
        }

        waitUntil(timeoutMs = 30_000L) {
            val s = viewModel.uiState.value
            s.hasAnalyzed && !s.isAnalyzing
        }

        val finalState = viewModel.uiState.value
        assertNull(finalState.error)
        assertTrue(finalState.hasAnalyzed)
        assertEquals(1f, finalState.analysisProgress, 0.01f)
    }

    @Test
    fun loadVideo_invalidUri_setsLoadVideoErrorCleanly() {
        lateinit var viewModel: EditorViewModel
        instrumentation.runOnMainSync {
            viewModel = EditorViewModel(app)
            viewModel.loadVideo(Uri.parse("file:///does/not/exist.mp4"))
        }

        waitUntil { viewModel.uiState.value.error != null }
        assertNotNull(viewModel.uiState.value.error)
    }

    @Test
    fun manualFaceThumbnail_updatesOnFirstKeyframeEditAndFallsBackToSecondOnDelete() {
        val videoUri = TestMediaFixtures.createSyntheticMp4(
            context = app,
            fileName = "vm_manual_face_thumb_test.mp4",
            width = 320,
            height = 240,
            fps = 15,
            frameCount = 20
        )
        lateinit var viewModel: EditorViewModel
        instrumentation.runOnMainSync {
            viewModel = EditorViewModel(app)
            viewModel.loadVideo(videoUri)
        }

        waitUntil {
            val s = viewModel.uiState.value
            s.videoUri == videoUri && s.durationMs > 0L
        }

        // 1. Add manual region at 0ms -> creates thumbnail from first keyframe
        instrumentation.runOnMainSync {
            viewModel.updatePlaybackPosition(0L)
            viewModel.onDetectionAction(DetectionAction.AddManualRegion(RegionShape.ELLIPSE))
        }
        val personId = viewModel.uiState.value.selectedDetectionPersonId!!
        waitUntil { viewModel.faceThumbnails.value[personId]?.timestampMs == 0L }
        val initialCropBox = viewModel.faceThumbnails.value[personId]!!.cropBox!!

        // 2. Edit manual face position at 0ms -> updates thumbnail cropBox
        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(
                DetectionAction.TransformSelectedFace(
                    dxNorm = 0.12f,
                    dyNorm = 0.05f,
                    scaleX = 1.1f,
                    scaleY = 1.1f
                )
            )
        }
        waitUntil {
            val updated = viewModel.faceThumbnails.value[personId]?.cropBox
            updated != null && updated != initialCropBox
        }
        val editedCropBox = viewModel.faceThumbnails.value[personId]!!.cropBox!!
        assertNotEquals(initialCropBox, editedCropBox)

        // 3. Add a second keyframe at 600ms, then return to 0ms and delete the first keyframe
        instrumentation.runOnMainSync {
            viewModel.updatePlaybackPosition(600L)
            viewModel.onDetectionAction(DetectionAction.ToggleKeyframeAtCurrentTime)
        }
        waitUntil {
            val track = viewModel.uiState.value.personTracks.firstOrNull { it.personId == personId }
            track != null && track.detections.size == 2
        }

        instrumentation.runOnMainSync {
            viewModel.updatePlaybackPosition(0L)
            viewModel.onDetectionAction(DetectionAction.ToggleKeyframeAtCurrentTime)
        }
        waitUntil {
            viewModel.faceThumbnails.value[personId]?.timestampMs == 600L
        }
        assertEquals(600L, viewModel.faceThumbnails.value[personId]!!.timestampMs)

        // 4. Delete the track -> thumbnail disappears; Undo -> thumbnail is restored from remaining first keyframe
        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(DetectionAction.DeleteTrack(personId))
        }
        waitUntil {
            viewModel.uiState.value.personTracks.none { it.personId == personId } &&
                viewModel.faceThumbnails.value[personId] == null
        }

        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(DetectionAction.Undo)
        }
        waitUntil {
            viewModel.uiState.value.personTracks.any { it.personId == personId } &&
                viewModel.faceThumbnails.value[personId] != null
        }
        assertEquals(600L, viewModel.faceThumbnails.value[personId]!!.timestampMs)
    }

    @Test
    fun regionTracking_addCircleDrawUndoRedoAndMorphKeyframes() {
        val videoUri = TestMediaFixtures.createSyntheticMp4(
            context = app,
            fileName = "vm_region_tracking_test.mp4",
            width = 320,
            height = 240,
            fps = 15,
            frameCount = 20
        )
        lateinit var viewModel: EditorViewModel
        instrumentation.runOnMainSync {
            viewModel = EditorViewModel(app)
            viewModel.loadVideo(videoUri)
        }
        waitUntil {
            val s = viewModel.uiState.value
            s.videoUri == videoUri && s.durationMs > 0L
        }

        // 1. Add Circle + Rectangle regions -> isolated into regionTracks with matching shapes
        instrumentation.runOnMainSync {
            viewModel.updatePlaybackPosition(0L)
            viewModel.onDetectionAction(DetectionAction.AddManualRegion(RegionShape.ELLIPSE))
        }
        val circleId = viewModel.uiState.value.selectedDetectionPersonId!!
        assertEquals(1, viewModel.uiState.value.regionTracks.size)
        assertEquals(1, viewModel.uiState.value.personTracks.size)
        assertEquals(TrackKind.REGION, viewModel.uiState.value.regionTracks.first().kind)
        assertEquals(MaskShape.ELLIPSE, viewModel.uiState.value.regionTracks.first().config.maskShape)
        waitUntil { viewModel.faceThumbnails.value[circleId] != null }

        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(DetectionAction.AddManualRegion(RegionShape.RECTANGLE))
        }
        assertEquals(2, viewModel.uiState.value.regionTracks.size)
        assertEquals(MaskShape.RECTANGLE, viewModel.uiState.value.regionTracks.last().config.maskShape)

        // 2. Enter Draw mode -> paint strokes + toggle eraser stroke -> Undo/Redo -> Finish
        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(DetectionAction.AddManualRegion(RegionShape.FREEHAND))
        }
        assertTrue(viewModel.uiState.value.isDrawingRegion)
        assertFalse(viewModel.uiState.value.isDrawEraserActive)

        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(
                DetectionAction.AddDrawStroke(listOf(BrushPoint(0.20f, 0.25f), BrushPoint(0.45f, 0.25f)))
            )
            viewModel.onDetectionAction(DetectionAction.ToggleDrawEraser)
            viewModel.onDetectionAction(
                DetectionAction.AddDrawStroke(listOf(BrushPoint(0.32f, 0.25f)))
            )
        }
        assertTrue(viewModel.uiState.value.isDrawEraserActive)
        assertEquals(2, viewModel.uiState.value.pendingDrawStrokes.size)
        assertFalse(viewModel.uiState.value.pendingDrawStrokes[0].isEraser)
        assertTrue(viewModel.uiState.value.pendingDrawStrokes[1].isEraser)
        assertTrue(viewModel.uiState.value.canUndoActiveMode)
        assertFalse(viewModel.uiState.value.canRedoActiveMode)

        // Undo and Redo freehand stroke before Finish
        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(DetectionAction.Undo)
        }
        assertEquals(1, viewModel.uiState.value.pendingDrawStrokes.size)
        assertTrue(viewModel.uiState.value.canRedoActiveMode)

        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(DetectionAction.Redo)
        }
        assertEquals(2, viewModel.uiState.value.pendingDrawStrokes.size)

        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(DetectionAction.FinishDrawMode)
        }
        assertFalse(viewModel.uiState.value.isDrawingRegion)
        assertFalse(viewModel.uiState.value.isDrawEraserActive)
        assertEquals(3, viewModel.uiState.value.regionTracks.size)
        val drawTrackId = viewModel.uiState.value.selectedDetectionPersonId!!
        val createdMask = viewModel.uiState.value.selectedDetectionTrack?.detections?.firstOrNull()?.brushMask
        assertNotNull(createdMask)
        assertTrue(createdMask!!.strokes.any { it.isEraser })
        waitUntil { viewModel.faceThumbnails.value[drawTrackId] != null }

        // 3. Edit brush at 600ms and verify midpoint 300ms interpolates contours smoothly
        instrumentation.runOnMainSync {
            viewModel.updatePlaybackPosition(600L)
            viewModel.onDetectionAction(DetectionAction.StartEditDrawRegion)
            viewModel.onDetectionAction(
                DetectionAction.AddDrawStroke(listOf(BrushPoint(0.55f, 0.55f), BrushPoint(0.70f, 0.70f)))
            )
            viewModel.onDetectionAction(DetectionAction.FinishDrawMode)
        }

        val track = viewModel.uiState.value.regionTracks.first { it.personId == drawTrackId }
        assertEquals(2, track.detections.size)
        val midDet = track.detectionAt(300L)
        assertNotNull(midDet?.brushMask?.morphedContours)
        assertTrue(midDet!!.brushMask!!.morphedContours!!.isNotEmpty())

        // 3b. Entering Edit brush at interpolated midpoint 300ms pre-loads editable mask (not empty)
        //     and preserves it for erasing or extending when Finish is pressed.
        instrumentation.runOnMainSync {
            viewModel.updatePlaybackPosition(300L)
            viewModel.onDetectionAction(DetectionAction.StartEditDrawRegion)
        }
        assertTrue(viewModel.uiState.value.isDrawingRegion)
        assertEquals(drawTrackId, viewModel.uiState.value.editingDrawTrackId)
        assertTrue(viewModel.uiState.value.pendingDrawStrokes.any { it.isFilledContour })
        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(DetectionAction.ToggleDrawEraser)
            viewModel.onDetectionAction(
                DetectionAction.AddDrawStroke(listOf(BrushPoint(midDet.bounds.centerX, midDet.bounds.centerY)))
            )
            viewModel.onDetectionAction(DetectionAction.FinishDrawMode)
        }
        val trackAfterMidEdit = viewModel.uiState.value.regionTracks.first { it.personId == drawTrackId }
        assertEquals(3, trackAfterMidEdit.detections.size)
        assertNotNull(trackAfterMidEdit.detectionAt(300L)?.brushMask)

        // 4. Painting a disconnected stroke replaces the previous mask; Undo restores it;
        //    jumping even <250ms while playing still anchors keyframe at exact playback position.
        instrumentation.runOnMainSync {
            viewModel.setPlaying(true)
            viewModel.updatePlaybackPosition(150L)
            viewModel.updatePlaybackPosition(900L)
            viewModel.onDetectionAction(DetectionAction.StartEditDrawRegion)
            viewModel.onDetectionAction(
                DetectionAction.AddDrawStroke(listOf(BrushPoint(0.15f, 0.15f), BrushPoint(0.25f, 0.20f)))
            )
            viewModel.onDetectionAction(
                DetectionAction.AddDrawStroke(listOf(BrushPoint(0.80f, 0.80f), BrushPoint(0.88f, 0.85f)))
            )
        }
        assertEquals(1, viewModel.uiState.value.pendingDrawStrokes.size)
        assertEquals(0.80f, viewModel.uiState.value.pendingDrawStrokes.first().points.first().x, 1e-4f)

        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(DetectionAction.Undo)
        }
        assertEquals(0.15f, viewModel.uiState.value.pendingDrawStrokes.first().points.first().x, 1e-4f)

        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(DetectionAction.Redo)
            viewModel.onDetectionAction(DetectionAction.FinishDrawMode)
        }
        val trackAfterJump = viewModel.uiState.value.regionTracks.first { it.personId == drawTrackId }
        assertNotNull(trackAfterJump.detectionAt(900L)?.brushMask)

        // 5. Selecting manual regions preserves per-track shapes & default 0% uniform margin
        instrumentation.runOnMainSync {
            viewModel.updatePlaybackPosition(0L)
            viewModel.onCensorAction(CensorAction.SelectAllInVideo)
        }
        val rectRegionTrack = viewModel.uiState.value.regionTracks.first {
            it.config.maskShape == MaskShape.RECTANGLE
        }
        assertFalse(rectRegionTrack.capabilities.supportsMaskShape)
        assertTrue(rectRegionTrack.capabilities.usesUniformMargin)
        assertEquals(0f, rectRegionTrack.config.safetyMargin, 1e-4f)
        assertEquals(
            rectRegionTrack.detections.first().bounds,
            rectRegionTrack.activeBoxAt(0L)
        )

        // 6. Changing shape keeps Circle/Rectangle manual regions locked to their creation geometry
        instrumentation.runOnMainSync {
            viewModel.onCensorAction(CensorAction.SetMaskShape(MaskShape.RECTANGLE))
        }
        val circleRegionLocked = viewModel.uiState.value.regionTracks.first {
            it.personId == circleId
        }
        assertEquals(MaskShape.ELLIPSE, circleRegionLocked.config.maskShape)

        instrumentation.runOnMainSync {
            viewModel.onCensorAction(CensorAction.SetMaskShape(MaskShape.ELLIPSE))
        }
        val rectRegionLocked = viewModel.uiState.value.regionTracks.first {
            it.personId == rectRegionTrack.personId
        }
        assertEquals(MaskShape.RECTANGLE, rectRegionLocked.config.maskShape)

        // 7. Running Detect faces clears only auto-detected faces while preserving manual region tracks
        instrumentation.runOnMainSync {
            viewModel.onDetectionAction(DetectionAction.StartAnalysis)
        }
        waitUntil(timeoutMs = 30_000L) { !viewModel.uiState.value.isAnalyzing && viewModel.uiState.value.hasAnalyzed }
        assertEquals(3, viewModel.uiState.value.regionTracks.size)
        assertEquals(
            MaskShape.RECTANGLE,
            viewModel.uiState.value.regionTracks.first { it.personId == rectRegionTrack.personId }.config.maskShape
        )
    }

    @Test
    fun openingAccuracyDialogs_alwaysResetsPresetToMax() {
        val videoUri = TestMediaFixtures.createSyntheticMp4(
            context = app,
            fileName = "vm_accuracy_reset_test.mp4",
            width = 320,
            height = 240,
            fps = 30,
            frameCount = 15
        )
        lateinit var viewModel: EditorViewModel
        instrumentation.runOnMainSync {
            viewModel = EditorViewModel(app)
            viewModel.loadVideo(videoUri)
        }
        waitUntil {
            val s = viewModel.uiState.value
            s.videoUri == videoUri && s.durationMs > 0L
        }

        // Open Recognize, switch to Low / custom stride, dismiss, then reopen -> reset to MAX
        instrumentation.runOnMainSync {
            viewModel.onSessionAction(EditorSessionAction.OpenDialog(EditorDialog.Recognize))
            viewModel.onDetectionAction(DetectionAction.SetSampleRatePreset(SampleRatePreset.LOW))
            viewModel.onDetectionAction(DetectionAction.SetSampleFrameStep(7))
            viewModel.onSessionAction(EditorSessionAction.DismissDialog)
            viewModel.onSessionAction(EditorSessionAction.OpenDialog(EditorDialog.Recognize))
        }
        assertEquals(SampleRatePreset.MAX, viewModel.uiState.value.sampleRatePreset)
        assertEquals(1, viewModel.uiState.value.sampleFrameStep)

        // Same for FollowObject dialog
        instrumentation.runOnMainSync {
            viewModel.onSessionAction(EditorSessionAction.DismissDialog)
            viewModel.onSessionAction(EditorSessionAction.OpenDialog(EditorDialog.FollowObject))
            viewModel.onDetectionAction(DetectionAction.SetFollowSampleRatePreset(SampleRatePreset.MEDIUM))
            viewModel.onDetectionAction(DetectionAction.SetFollowSampleFrameStep(9))
            viewModel.onSessionAction(EditorSessionAction.DismissDialog)
            viewModel.onSessionAction(EditorSessionAction.OpenDialog(EditorDialog.FollowObject))
        }
        assertEquals(SampleRatePreset.MAX, viewModel.uiState.value.followSampleRatePreset)
        assertEquals(1, viewModel.uiState.value.followSampleFrameStep)
    }
}
