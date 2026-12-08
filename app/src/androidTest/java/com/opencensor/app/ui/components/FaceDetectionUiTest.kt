package com.opencensor.app.ui.components

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.opencensor.app.R
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.FaceDetectionModel
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionShape
import com.opencensor.app.data.model.SampleRatePreset
import com.opencensor.app.data.model.TrackKind
import com.opencensor.app.domain.detector.FaceThumbnail
import com.opencensor.app.ui.components.censor.computeSelectionAgreementForTracks
import com.opencensor.app.ui.components.common.DeleteFaceConfirmDialog
import com.opencensor.app.ui.components.common.FacesDockSection
import com.opencensor.app.ui.components.detection.FollowObjectSettingsDialog
import com.opencensor.app.ui.components.detection.RecognizeSettingsDialog
import com.opencensor.app.ui.components.viewport.ViewportTopRightHud
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FaceDetectionUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun clickingDetectFaces_opensSettingsDialogAndStartTriggersAnalysis() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val areasHeader = context.getString(R.string.detected_areas_header)
        val addAreaLabel = context.getString(R.string.btn_add_region)
        val circleLabel = context.getString(R.string.region_shape_circle)
        val startRecognitionLabel = context.getString(R.string.btn_start_recognition)

        var analysisStarted = false
        val addedShapes = mutableListOf<RegionShape>()
        composeTestRule.setContent {
            var showRecognize by remember { mutableStateOf(false) }
            if (showRecognize) {
                RecognizeSettingsDialog(
                    durationMs = 5_000L,
                    isAnalyzing = false,
                    isImage = false,
                    videoFrameRate = 30f,
                    detectionSensitivity = 0.70f,
                    sampleFrameStep = 1,
                    onDetectionSensitivityChange = {},
                    onSampleFrameStepChange = {},
                    onStartAnalysis = { analysisStarted = true },
                    onDismiss = { showRecognize = false }
                )
            }
            Column {
                FacesDockSection(
                    personTracks = emptyList(),
                    faceThumbnails = emptyMap(),
                    selectedPersonIds = emptySet(),
                    onSelectFaceTrack = {},
                    headerActions = {
                        DetectionDockHeaderActions(
                            durationMs = 5_000L,
                            isAnalyzing = false,
                            analysisProgress = 0f,
                            onOpenRecognizeFacesDialog = { showRecognize = true },
                            onAddRegion = { addedShapes += it }
                        )
                    }
                )
                FaceDetectionBody(
                    isAnalyzing = false,
                    selectedTrack = null,
                    onTransformGestureStart = {},
                    onTransformGestureEnd = {},
                    onTransformSelectedFace = { _, _, _, _, _ -> }
                )
            }
        }

        // Areas section, Detect faces button, and Add dropdown appear from the beginning.
        val detectFacesLabel = context.getString(R.string.btn_recognize_faces)
        composeTestRule.onNodeWithText(areasHeader).assertIsDisplayed()
        composeTestRule.onNodeWithText(addAreaLabel).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText(circleLabel).assertIsDisplayed().performClick()
        assertEquals(listOf(RegionShape.ELLIPSE), addedShapes)

        composeTestRule.onNodeWithText(detectFacesLabel).assertIsDisplayed().performClick()

        // Sensitivity slider is collapsed under Extended settings until expanded.
        val sensitivityLabel = context.getString(R.string.detection_sensitivity)
        val extendedLabel = context.getString(R.string.sample_rate_extended_options)
        composeTestRule.onNodeWithText(sensitivityLabel).assertDoesNotExist()
        composeTestRule.onNodeWithText(extendedLabel).assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(sensitivityLabel).assertIsDisplayed()

        composeTestRule.onNodeWithText(startRecognitionLabel).assertIsDisplayed().performClick()

        assertTrue(analysisStarted)
    }

    @Test
    fun detectFacesButton_opensRecognizeFacesDialogDirectly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val detectFacesLabel = context.getString(R.string.btn_recognize_faces)
        val faceWarning = context.getString(R.string.recognize_faces_warning)
        val startLabel = context.getString(R.string.btn_start_recognition)

        var faceAnalysisStarted = false
        composeTestRule.setContent {
            var showFaces by remember { mutableStateOf(false) }
            if (showFaces) {
                RecognizeSettingsDialog(
                    durationMs = 5_000L,
                    isAnalyzing = false,
                    isImage = false,
                    videoFrameRate = 30f,
                    detectionSensitivity = 0.70f,
                    sampleFrameStep = 1,
                    onDetectionSensitivityChange = {},
                    onSampleFrameStepChange = {},
                    onStartAnalysis = { faceAnalysisStarted = true },
                    onDismiss = { showFaces = false }
                )
            }
            DetectionDockHeaderActions(
                durationMs = 5_000L,
                isAnalyzing = false,
                analysisProgress = 0f,
                onOpenRecognizeFacesDialog = { showFaces = true },
                onAddRegion = {}
            )
        }

        composeTestRule.onNodeWithText(detectFacesLabel).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText(faceWarning).assertIsDisplayed()
        composeTestRule.onNodeWithText(startLabel).assertIsDisplayed().performClick()
        assertTrue(faceAnalysisStarted)
    }

    @Test
    fun recognizeSettingsDialog_switchesFaceDetectionModelInExtendedSettings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val extendedLabel = context.getString(R.string.sample_rate_extended_options)
        val modelLabel = context.getString(R.string.detection_model_label)
        val centerFaceLabel = context.getString(R.string.detection_model_centerface)
        val yunetLabel = context.getString(R.string.detection_model_yunet)

        var selectedModelState = FaceDetectionModel.CENTER_FACE
        composeTestRule.setContent {
            var model by remember { mutableStateOf(FaceDetectionModel.CENTER_FACE) }
            RecognizeSettingsDialog(
                durationMs = 0L,
                isAnalyzing = false,
                isImage = true,
                videoFrameRate = 30f,
                detectionSensitivity = 0.70f,
                faceDetectionModel = model,
                sampleFrameStep = 1,
                onDetectionSensitivityChange = {},
                onSelectFaceDetectionModel = {
                    model = it
                    selectedModelState = it
                },
                onSampleFrameStepChange = {},
                onStartAnalysis = {},
                onDismiss = {}
            )
        }

        composeTestRule.onNodeWithText(modelLabel).assertDoesNotExist()
        composeTestRule.onNodeWithText(extendedLabel).assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(modelLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(centerFaceLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(yunetLabel).assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertEquals(FaceDetectionModel.YUNET, selectedModelState)
    }

    @Test
    fun facesStrip_displaysHeaderAndCircularThumbnailsAndSelectsOnTap() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val areasHeader = context.getString(R.string.detected_areas_header)

        val thumbBitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.CYAN)
        }
        val track = PersonTrack(
            personId = 101,
            label = "Face 1",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 400L,
                    bounds = NormalizedRect(0.2f, 0.2f, 0.4f, 0.4f),
                    confidence = 0.95f
                )
            )
        )
        val thumb = FaceThumbnail(
            bitmap = thumbBitmap,
            timestampMs = 400L,
            cropBox = track.detections.first().bounds
        )

        var selectedTrackId: Int? = null
        composeTestRule.setContent {
            FacesDockSection(
                personTracks = listOf(track),
                faceThumbnails = mapOf(track.personId to thumb),
                selectedPersonIds = emptySet(),
                onSelectFaceTrack = { selectedTrackId = it.personId }
            )
        }

        composeTestRule.onNodeWithText(areasHeader).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Face 1").assertIsDisplayed().performClick()
        assertEquals(101, selectedTrackId)
    }

    @Test
    fun censorPanel_displaysSharedFacesDockAndTriggersAllAndFaceSelection() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val areasHeader = context.getString(R.string.detected_areas_header)
        val inPictureLabel = context.getString(R.string.btn_select_in_picture_short)
        val selectAllLabel = context.getString(R.string.btn_select_all_short)

        val thumbBitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.MAGENTA)
        }
        val track = PersonTrack(
            personId = 202,
            label = "Face 2",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 500L,
                    bounds = NormalizedRect(0.3f, 0.2f, 0.5f, 0.4f),
                    confidence = 0.92f
                )
            )
        )
        val thumb = FaceThumbnail(
            bitmap = thumbBitmap,
            timestampMs = 500L,
            cropBox = track.detections.first().bounds
        )

        var tappedTrackId: Int? = null
        var inFrameClicked = false
        var selectAllClicked = false
        composeTestRule.setContent {
            Column {
                FacesDockSection(
                    personTracks = listOf(track),
                    faceThumbnails = mapOf(track.personId to thumb),
                    selectedPersonIds = emptySet(),
                    onSelectFaceTrack = { tappedTrackId = it.personId },
                    showMultiSelectBadges = true,
                    headerActions = {
                        CensorDockHeaderActions(
                            personTracksCount = 1,
                            selectedCount = 0,
                            framePeopleCount = 1,
                            onSelectAllInFrame = { inFrameClicked = true },
                            onSelectAllInVideo = { selectAllClicked = true },
                            onDeselectAll = {}
                        )
                    }
                )
                CensorSettingsBody(
                    agreement = computeSelectionAgreementForTracks(emptyList()),
                    onCensorEnabledChange = {},
                    onCensorTypeChange = {},
                    onMaskShapeChange = {},
                    onBlurStrengthChange = {},
                    onMosaicSizeChange = {},
                    onSolidColorChange = {},
                    onSafetyMarginChange = {}
                )
            }
        }

        composeTestRule.onNodeWithText(areasHeader).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Face 2").assertIsDisplayed().performClick()
        assertEquals(202, tappedTrackId)

        composeTestRule.onNodeWithText(inPictureLabel).assertIsDisplayed().performClick()
        assertTrue(inFrameClicked)

        composeTestRule.onNodeWithText(selectAllLabel).assertIsDisplayed().performClick()
        assertTrue(selectAllClicked)
    }

    @Test
    fun facesDock_selectedAvatarShowsDeleteBadgeAndLongPressDeletesWithConfirmation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val deleteFaceDesc = context.getString(R.string.btn_delete_region_track)
        val confirmDeleteLabel = context.getString(R.string.delete)

        val thumb1 = FaceThumbnail(
            bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) },
            timestampMs = 0L
        )
        val thumb2 = FaceThumbnail(
            bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.YELLOW) },
            timestampMs = 0L
        )
        val track1 = PersonTrack(
            personId = 1,
            label = "Face 1",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.2f, 0.2f, 0.4f, 0.4f),
                    confidence = 0.95f
                )
            )
        )
        val track2 = PersonTrack(
            personId = 2,
            label = "Face 2",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.6f, 0.2f, 0.8f, 0.4f),
                    confidence = 0.95f
                )
            )
        )

        val deletedIds = mutableListOf<Int>()
        composeTestRule.setContent {
            var pendingDelete by remember { mutableStateOf<PersonTrack?>(null) }
            pendingDelete?.let { target ->
                DeleteFaceConfirmDialog(
                    onConfirm = {
                        pendingDelete = null
                        deletedIds += target.personId
                    },
                    onDismiss = { pendingDelete = null }
                )
            }
            FacesDockSection(
                personTracks = listOf(track1, track2),
                faceThumbnails = mapOf(1 to thumb1, 2 to thumb2),
                selectedPersonIds = setOf(1),
                onSelectFaceTrack = {},
                onDeleteFaceTrack = { pendingDelete = it }
            )
        }

        // 1. Tap top-right delete badge on selected face -> confirmation dialog -> deletes Face 1
        composeTestRule.onNodeWithContentDescription(deleteFaceDesc).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText(confirmDeleteLabel).assertIsDisplayed().performClick()
        assertEquals(listOf(1), deletedIds)

        // 2. Long-press unselected Face 2 -> confirmation dialog -> deletes Face 2
        composeTestRule.onNodeWithContentDescription("Face 2")
            .assertIsDisplayed()
            .performTouchInput { longClick() }
        composeTestRule.onNodeWithText(confirmDeleteLabel).assertIsDisplayed().performClick()
        assertEquals(listOf(1, 2), deletedIds)
    }

    @Test
    fun regionsAddDropdown_offersCircleRectangleDrawAndHudShowsFinishInDrawMode() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val addRegionLabel = context.getString(R.string.btn_add_region)
        val circleLabel = context.getString(R.string.region_shape_circle)
        val rectLabel = context.getString(R.string.region_shape_rectangle)
        val drawLabel = context.getString(R.string.region_shape_draw)
        val eraserLabel = context.getString(R.string.btn_eraser)
        val brushSizeLabel = context.getString(R.string.draw_brush_size)
        val finishLabel = context.getString(R.string.btn_finish_draw)

        val pickedShapes = mutableListOf<RegionShape>()
        var eraserToggled = false
        var finishClicked = false

        composeTestRule.setContent {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                DetectionDockHeaderActions(
                    durationMs = 5_000L,
                    isAnalyzing = false,
                    analysisProgress = 0f,
                    isDrawingRegion = false,
                    onOpenRecognizeFacesDialog = {},
                    onAddRegion = { pickedShapes += it }
                )
                ViewportTopRightHud(
                    isFullscreen = false,
                    hasMedia = true,
                    applyCensorEffects = false,
                    isPipetteActive = false,
                    isDrawMode = true,
                    isDrawEraserActive = false,
                    drawBrushRadiusNorm = 0.055f,
                    onDrawBrushRadiusChange = {},
                    showOverlayControls = true,
                    zoomScale = 1f,
                    hasViewportTransform = false,
                    isTransformingViewport = false,
                    overlayPillAlpha = 1f,
                    hasSelectedPeople = false,
                    hasKeyframeHere = false,
                    canEditSelectedBrush = false,
                    isEditMode = false,
                    isSelectMode = false,
                    showBoundingBoxHighlights = true,
                    onResetZoom = {},
                    onToggleDrawEraser = { eraserToggled = true },
                    onFinishDrawMode = { finishClicked = true },
                    onStartEditDrawBrush = null,
                    onToggleKeyframeAtCurrentTime = null,
                    onRequestDeleteSelectedFace = null,
                    onToggleEditMode = null,
                    onToggleSelectMode = null,
                    onToggleHighlights = null
                )
                FaceDetectionBody(
                    isAnalyzing = false,
                    selectedTrack = null,
                    isDrawingRegion = true,
                    onTransformGestureStart = {},
                    onTransformGestureEnd = {},
                    onTransformSelectedFace = { _, _, _, _, _ -> }
                )
            }
        }

        // Open Regions Add dropdown and verify all 3 choices exist
        composeTestRule.onNodeWithContentDescription(addRegionLabel).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText(circleLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(rectLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(drawLabel).assertIsDisplayed().performClick()
        assertEquals(listOf(RegionShape.FREEHAND), pickedShapes)

        // Verify Brush size slider pill lives at the top HUD
        composeTestRule.onNodeWithContentDescription(brushSizeLabel).assertIsDisplayed()

        // Verify top-right Eraser and Finish pills trigger callbacks
        composeTestRule.onNodeWithText(eraserLabel).assertIsDisplayed().performClick()
        assertTrue(eraserToggled)
        composeTestRule.onNodeWithText(finishLabel).assertIsDisplayed().performClick()
        assertTrue(finishClicked)
    }

    @Test
    fun timelineBar_whenDisabledWhileEditingBrush_disablesPlaybackAndKeyframeControls() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val playDesc = context.getString(R.string.play_video)
        val backDesc = context.getString(R.string.seek_backward_1s)
        val forwardDesc = context.getString(R.string.seek_forward_1s)
        val keyframeSetLabel = context.getString(R.string.keyframe_set)
        val prevKfDesc = context.getString(R.string.keyframe_prev)
        val nextKfDesc = context.getString(R.string.keyframe_next)

        composeTestRule.setContent {
            VideoTimelineBar(
                currentPositionMs = 1_500L,
                durationMs = 5_000L,
                isPlaying = false,
                enabled = false,
                showKeyframeNav = true,
                prevKeyframeMs = 0L,
                nextKeyframeMs = 3_000L,
                hasKeyframeHere = false,
                onSeekTo = {},
                onTogglePlayPause = {},
                onStepBackward = {},
                onStepForward = {}
            )
        }

        composeTestRule.onNodeWithContentDescription(playDesc).assertIsNotEnabled()
        composeTestRule.onNodeWithContentDescription(backDesc).assertIsNotEnabled()
        composeTestRule.onNodeWithContentDescription(forwardDesc).assertIsNotEnabled()
        composeTestRule.onNodeWithText(keyframeSetLabel).assertIsNotEnabled()
        composeTestRule.onNodeWithContentDescription(prevKfDesc).assertIsNotEnabled()
        composeTestRule.onNodeWithContentDescription(nextKfDesc).assertIsNotEnabled()
    }

    @Test
    fun topRightHud_followObjectPill_appearsWhenEnabledAndTriggersCallback() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val followLabel = context.getString(R.string.btn_follow_object)
        var followClicked = false

        composeTestRule.setContent {
            ViewportTopRightHud(
                isFullscreen = false,
                hasMedia = true,
                applyCensorEffects = false,
                isPipetteActive = false,
                isDrawMode = false,
                isDrawEraserActive = false,
                showOverlayControls = true,
                zoomScale = 1f,
                hasViewportTransform = false,
                isTransformingViewport = false,
                overlayPillAlpha = 1f,
                hasSelectedPeople = true,
                hasKeyframeHere = true,
                canEditSelectedBrush = false,
                canFollowObject = true,
                isFollowingObject = false,
                followObjectProgress = 0f,
                isEditMode = false,
                isSelectMode = false,
                showBoundingBoxHighlights = true,
                onResetZoom = {},
                onToggleDrawEraser = {},
                onFinishDrawMode = {},
                onStartEditDrawBrush = null,
                onFollowObjectClick = { followClicked = true },
                onToggleKeyframeAtCurrentTime = null,
                onRequestDeleteSelectedFace = null,
                onToggleEditMode = null,
                onToggleSelectMode = null,
                onToggleHighlights = null
            )
        }

        composeTestRule.onNodeWithText(followLabel).assertIsDisplayed().performClick()
        assertTrue(followClicked)
    }

    @Test
    fun followObjectSettingsDialog_displaysPresetsExtendedSliderAndStartsTracking() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val followLabel = context.getString(R.string.btn_follow_object)
        val rateLabel = context.getString(R.string.follow_sample_rate)
        val lowLabel = context.getString(R.string.sample_rate_preset_low)
        val mediumLabel = context.getString(R.string.sample_rate_preset_medium)
        val maxLabel = context.getString(R.string.sample_rate_preset_max)
        val extendedLabel = context.getString(R.string.sample_rate_extended_options)
        val adaptLabel = context.getString(R.string.follow_adapt_shape_label)
        val adaptHint = context.getString(R.string.follow_adapt_shape_hint)
        val startLabel = context.getString(R.string.btn_start_recognition)
        var started = false
        var isFreehand by mutableStateOf(false)
        var adaptShape by mutableStateOf(false)
        var selectedPreset by mutableStateOf(SampleRatePreset.CUSTOM)
        var selectedFrameStep by mutableStateOf(3)

        composeTestRule.setContent {
            FollowObjectSettingsDialog(
                durationMs = 5_000L,
                isFollowingObject = false,
                videoFrameRate = 30f,
                followSampleRatePreset = selectedPreset,
                followSampleFrameStep = selectedFrameStep,
                onSelectFollowSampleRatePreset = { preset ->
                    selectedPreset = preset
                    selectedFrameStep = preset.resolveFrameStep(30f, selectedFrameStep)
                },
                onFollowSampleFrameStepChange = { step ->
                    selectedFrameStep = step
                    selectedPreset = SampleRatePreset.presetForFrameStep(step, 30f)
                },
                isFreehandRegion = isFreehand,
                adaptShape = adaptShape,
                onAdaptShapeChange = { adaptShape = it },
                onStartFollow = { started = true },
                onDismiss = {}
            )
        }

        composeTestRule.onNodeWithText(followLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(rateLabel).assertIsDisplayed()
        // 3-button preset row has plain labels without sublabels
        composeTestRule.onNodeWithText(lowLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(mediumLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(maxLabel).assertIsDisplayed()
        val step3Badge = context.getString(R.string.sample_frame_step_badge, 3)
        val step1Badge = context.getString(R.string.sample_frame_step_badge_single)
        // Fine-grained tracking interval slider is collapsed under Extended settings by default
        composeTestRule.onNodeWithText(step3Badge).assertDoesNotExist()
        composeTestRule.onNodeWithText(extendedLabel).assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(step3Badge).assertIsDisplayed()

        // Selecting Max preset switches to every frame ("Every frame" / "Jedes Bild")
        composeTestRule.onNodeWithText(maxLabel).performClick()
        composeTestRule.waitForIdle()
        assertEquals(SampleRatePreset.MAX, selectedPreset)
        assertEquals(1, selectedFrameStep)
        composeTestRule.onNodeWithText(step1Badge).assertIsDisplayed()

        // Non-freehand regions must not show the shape adaptation segmentation toggle
        composeTestRule.onNodeWithText(adaptLabel).assertDoesNotExist()

        // Switching to a freehand region reveals the toggle and performance/fps warning
        isFreehand = true
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(adaptLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(adaptHint).assertIsDisplayed()
        composeTestRule.onNodeWithTag("switch_follow_adapt_shape").assertIsDisplayed().performClick()
        assertTrue(adaptShape)

        composeTestRule.onNodeWithText(startLabel).assertIsDisplayed().performClick()
        assertTrue(started)
    }

    @Test
    fun facesAndAreasDocks_countOnlyTheirOwnSelectedTracks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val regionsHeader = context.getString(R.string.detected_areas_header)
        val face1 = PersonTrack(personId = 101, label = "Face 1", detections = emptyList())
        val face2 = PersonTrack(personId = 102, label = "Face 2", detections = emptyList())
        val region1 = PersonTrack(
            personId = 201,
            label = "Region 1",
            kind = com.opencensor.app.data.model.TrackKind.REGION,
            detections = emptyList()
        )
        val selectedAll = setOf(101, 102, 201)

        composeTestRule.setContent {
            Column {
                FacesDockSection(
                    personTracks = listOf(face1, face2),
                    faceThumbnails = emptyMap(),
                    selectedPersonIds = selectedAll,
                    onSelectFaceTrack = {},
                    showMultiSelectBadges = true
                )
                FacesDockSection(
                    title = regionsHeader,
                    personTracks = listOf(region1),
                    faceThumbnails = emptyMap(),
                    selectedPersonIds = selectedAll,
                    onSelectFaceTrack = {},
                    showMultiSelectBadges = true
                )
            }
        }

        composeTestRule.onNodeWithText("2/2").assertIsDisplayed()
        composeTestRule.onNodeWithText("1/1").assertIsDisplayed()
    }

    @Test
    fun censorPanel_showsActiveToggleForAllAndMaskShapeOnlyForDetectedFaces() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val targetActiveLabel = context.getString(R.string.target_active)
        val targetNoneLabel = context.getString(R.string.target_none)
        val maskShapeLabel = context.getString(R.string.mask_shape)
        val shapeOvalLabel = context.getString(R.string.shape_oval)
        val shapeBoxLabel = context.getString(R.string.shape_box)
        val areaSizeLabel = context.getString(R.string.safety_margin)
        val censorTypeLabel = context.getString(R.string.censor_type)

        val manualRegion = PersonTrack(
            personId = 1,
            label = "Region 1",
            detections = emptyList(),
            kind = TrackKind.REGION,
            isUserCreated = true,
            regionShape = RegionShape.RECTANGLE,
            config = CensorConfig(isCensored = true)
        )
        val detectedFace = PersonTrack(
            personId = 3,
            label = "Person 1",
            detections = emptyList(),
            kind = TrackKind.FACE,
            isUserCreated = false,
            config = CensorConfig(isCensored = true)
        )

        var selectedTrack by mutableStateOf(manualRegion)
        composeTestRule.setContent {
            CensorSettingsBody(
                agreement = computeSelectionAgreementForTracks(listOf(selectedTrack)),
                onCensorEnabledChange = {},
                onCensorTypeChange = {},
                onMaskShapeChange = {},
                onBlurStrengthChange = {},
                onMosaicSizeChange = {},
                onSolidColorChange = {},
                onSafetyMarginChange = {}
            )
        }

        // Custom shapes: None/Active only (no Oval/Box shape)
        composeTestRule.onNodeWithText(targetNoneLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(targetActiveLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(areaSizeLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(censorTypeLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(maskShapeLabel).assertDoesNotExist()
        composeTestRule.onNodeWithText(shapeOvalLabel).assertDoesNotExist()
        composeTestRule.onNodeWithText(shapeBoxLabel).assertDoesNotExist()

        // Auto-detected faces: None/Active PLUS Oval/Box Mask Shape
        selectedTrack = detectedFace
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(targetNoneLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(targetActiveLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(maskShapeLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(shapeOvalLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(shapeBoxLabel).assertIsDisplayed()
    }
}
