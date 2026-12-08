package com.opencensor.app.ui.components.viewport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.opencensor.app.R
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.testing.TestMediaFixtures
import com.opencensor.app.ui.components.VideoPreviewViewport
import com.opencensor.app.ui.components.VideoTimelineBar
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FullscreenViewportUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun embeddedOverlay_showsFullscreenEnterButtonAndTriggersCallback() {
        val enterFullscreenDesc = context.getString(R.string.fullscreen_enter)
        var fullscreenEntered = false

        composeTestRule.setContent {
            FullscreenMediaOverlay(
                visible = true,
                isFullscreen = false,
                isImage = false,
                currentPositionMs = 2_000L,
                durationMs = 10_000L,
                isPlaying = false,
                isReadyToPlay = true,
                isSeeking = false,
                isAnalyzing = false,
                analysisProgress = 0f,
                keyframeTimestampsMs = emptyList(),
                onTogglePlayPause = {},
                onStepBackward = {},
                onStepForward = {},
                onSeekTo = {},
                onScrubPositionSettled = {},
                onScrubStateChanged = { _, _ -> },
                onInteraction = {},
                onExitFullscreen = { fullscreenEntered = true }
            )
        }

        composeTestRule.onNodeWithContentDescription(enterFullscreenDesc)
            .assertIsDisplayed()
            .performClick()

        assertTrue(fullscreenEntered)
    }

    @Test
    fun fullscreenViewport_disablesPersonSelectionAndInvokesViewportTap() {
        val bitmap = TestMediaFixtures.createSyntheticBitmap(320, 240)
        val track = PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.2f, 0.2f, 0.8f, 0.8f),
                    confidence = 0.95f
                )
            )
        )
        var personToggled = false
        var viewportTapped = false

        try {
            composeTestRule.setContent {
                Box(modifier = Modifier.size(360.dp)) {
                    VideoPreviewViewport(
                        exoPlayer = null,
                        imageBitmap = bitmap,
                        videoWidth = 320,
                        videoHeight = 240,
                        currentPositionMs = 0L,
                        isPlaying = false,
                        personTracks = listOf(track),
                        selectedPersonIds = emptySet(),
                        showBoundingBoxHighlights = true,
                        onTogglePersonSelection = { personToggled = true },
                        isFullscreen = true,
                        onViewportTap = { viewportTapped = true }
                    )
                }
            }

            composeTestRule.onRootTapAtCenter()
            assertTrue(viewportTapped)
            assertFalse(personToggled)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun fullscreenOverlay_controlsPlayPauseStepSeekAndExitForVideoAndPhoto() {
        val playDesc = context.getString(R.string.play_video)
        val stepBackDesc = context.getString(R.string.seek_backward_1s)
        val stepForwardDesc = context.getString(R.string.seek_forward_1s)
        val exitDesc = context.getString(R.string.fullscreen_exit)
        var playToggled = false
        var steppedBackward = false
        var steppedForward = false
        var exitClicked = false

        composeTestRule.setContent {
            FullscreenMediaOverlay(
                visible = true,
                isImage = false,
                currentPositionMs = 2_000L,
                durationMs = 10_000L,
                isPlaying = false,
                isReadyToPlay = true,
                isSeeking = false,
                isAnalyzing = false,
                analysisProgress = 0f,
                keyframeTimestampsMs = emptyList(),
                onTogglePlayPause = { playToggled = true },
                onStepBackward = { steppedBackward = true },
                onStepForward = { steppedForward = true },
                onSeekTo = {},
                onScrubPositionSettled = {},
                onScrubStateChanged = { _, _ -> },
                onInteraction = {},
                onExitFullscreen = { exitClicked = true }
            )
        }

        composeTestRule.onNodeWithText("00:02.0 / 00:10.0").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription(stepBackDesc).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithContentDescription(playDesc).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithContentDescription(stepForwardDesc).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithContentDescription(exitDesc).assertIsDisplayed().performClick()

        assertTrue(steppedBackward)
        assertTrue(playToggled)
        assertTrue(steppedForward)
        assertTrue(exitClicked)
    }

    @Test
    fun fullscreenOverlay_photoHidesPlayPauseAndTimeline() {
        val playDesc = context.getString(R.string.play_video)
        val stepBackDesc = context.getString(R.string.seek_backward_1s)
        val stepForwardDesc = context.getString(R.string.seek_forward_1s)
        val exitDesc = context.getString(R.string.fullscreen_exit)

        composeTestRule.setContent {
            FullscreenMediaOverlay(
                visible = true,
                isImage = true,
                currentPositionMs = 0L,
                durationMs = 1L,
                isPlaying = false,
                isReadyToPlay = true,
                isSeeking = false,
                isAnalyzing = false,
                analysisProgress = 0f,
                keyframeTimestampsMs = emptyList(),
                onTogglePlayPause = {},
                onStepBackward = {},
                onStepForward = {},
                onSeekTo = {},
                onScrubPositionSettled = {},
                onScrubStateChanged = { _, _ -> },
                onInteraction = {},
                onExitFullscreen = {}
            )
        }

        composeTestRule.onAllNodesWithContentDescription(playDesc).assertCountEquals(0)
        composeTestRule.onAllNodesWithContentDescription(stepBackDesc).assertCountEquals(0)
        composeTestRule.onAllNodesWithContentDescription(stepForwardDesc).assertCountEquals(0)
        composeTestRule.onNodeWithContentDescription(exitDesc).assertIsDisplayed()
    }

    @Test
    fun embeddedViewport_showsOutlinesPillOnBothModesAndTriggersToggle() {
        val outlinesDesc = context.getString(R.string.outlines)
        val bitmap = TestMediaFixtures.createSyntheticBitmap(320, 240)
        var toggleCount = 0

        try {
            composeTestRule.setContent {
                VideoPreviewViewport(
                    exoPlayer = null,
                    imageBitmap = bitmap,
                    videoWidth = 320,
                    videoHeight = 240,
                    currentPositionMs = 0L,
                    isPlaying = false,
                    personTracks = emptyList(),
                    selectedPersonIds = emptySet(),
                    showBoundingBoxHighlights = true,
                    applyCensorEffects = false,
                    onTogglePersonSelection = {},
                    onToggleHighlights = { toggleCount++ }
                )
            }

            composeTestRule.onNodeWithText(outlinesDesc)
                .assertIsDisplayed()
                .performClick()
            assertTrue(toggleCount == 1)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun embeddedViewport_zoomingInAllowsOverscrollAndZoomingOutRecenters() {
        val resetLabel = context.getString(R.string.reset_zoom)
        val bitmap = TestMediaFixtures.createSyntheticBitmap(320, 240)

        try {
            composeTestRule.setContent {
                Box(modifier = Modifier.size(320.dp)) {
                    VideoPreviewViewport(
                        exoPlayer = null,
                        imageBitmap = bitmap,
                        videoWidth = 320,
                        videoHeight = 240,
                        currentPositionMs = 0L,
                        isPlaying = false,
                        personTracks = emptyList(),
                        selectedPersonIds = emptySet(),
                        showBoundingBoxHighlights = true,
                        onTogglePersonSelection = {},
                        onToggleHighlights = {}
                    )
                }
            }

            composeTestRule.onAllNodesWithText(resetLabel, substring = true).assertCountEquals(0)

            // Pinch out (zoom in) and pan slightly
            composeTestRule.onNode(androidx.compose.ui.test.isRoot()).performTouchInput {
                down(0, center - Offset(20f, 0f))
                down(1, center + Offset(20f, 0f))
                moveBy(0, Offset(-60f, 15f))
                moveBy(1, Offset(60f, 15f))
                up(0)
                up(1)
            }

            composeTestRule.onNodeWithText(resetLabel, substring = true).assertIsDisplayed()

            // Pinch back in (zoom out to 1.0x) -> automatically recenters and hides Reset pill
            composeTestRule.onNode(androidx.compose.ui.test.isRoot()).performTouchInput {
                down(0, center - Offset(120f, 0f))
                down(1, center + Offset(120f, 0f))
                moveBy(0, Offset(110f, 0f))
                moveBy(1, Offset(-110f, 0f))
                up(0)
                up(1)
            }

            composeTestRule.onAllNodesWithText(resetLabel, substring = true).assertCountEquals(0)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun embeddedViewport_allowsDirectFaceTapWithoutSelectButtonOnBothPages() {
        val selectLabel = context.getString(R.string.select_people)
        val bitmap = TestMediaFixtures.createSyntheticBitmap(320, 240)
        val track = PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.2f, 0.2f, 0.8f, 0.8f),
                    confidence = 0.95f
                )
            )
        )
        var toggleCount = 0
        var applyCensor by mutableStateOf(false)

        try {
            composeTestRule.setContent {
                Box(modifier = Modifier.size(320.dp)) {
                    VideoPreviewViewport(
                        exoPlayer = null,
                        imageBitmap = bitmap,
                        videoWidth = 320,
                        videoHeight = 240,
                        currentPositionMs = 0L,
                        isPlaying = false,
                        personTracks = listOf(track),
                        selectedPersonIds = emptySet(),
                        showBoundingBoxHighlights = true,
                        applyCensorEffects = applyCensor,
                        isFullscreen = false,
                        onToggleEditMode = {},
                        onToggleSelectMode = {},
                        onTogglePersonSelection = { toggleCount++ }
                    )
                }
            }

            // No Select pill on embedded preview; direct tap selects on Detection page
            composeTestRule.onAllNodesWithText(selectLabel).assertCountEquals(0)
            composeTestRule.onRootTapAtCenter()
            assertTrue(toggleCount == 1)

            // Switch to Censor mode; direct tap still selects without needing a Select button
            applyCensor = true
            composeTestRule.onAllNodesWithText(selectLabel).assertCountEquals(0)
            composeTestRule.onRootTapAtCenter()
            assertTrue(toggleCount == 2)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun editMode_shownOnDetectionPageAndDragMovesFaceContinuouslyInFullscreen() {
        val selectLabel = context.getString(R.string.select_people)
        val bitmap = TestMediaFixtures.createSyntheticBitmap(320, 240)
        val initialTrack = PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.3f, 0.3f, 0.7f, 0.7f),
                    confidence = 0.95f
                )
            )
        )
        var moveStarted = false
        var moveEnded = false
        var deltaEvents = 0

        try {
            var tracksState by mutableStateOf(listOf(initialTrack))
            composeTestRule.setContent {
                Box(modifier = Modifier.size(360.dp)) {
                    VideoPreviewViewport(
                        exoPlayer = null,
                        imageBitmap = bitmap,
                        videoWidth = 320,
                        videoHeight = 240,
                        currentPositionMs = 0L,
                        isPlaying = false,
                        personTracks = tracksState,
                        selectedPersonIds = setOf(1),
                        showBoundingBoxHighlights = true,
                        applyCensorEffects = false,
                        isFullscreen = true,
                        showOverlayControls = true,
                        isEditMode = true,
                        onToggleEditMode = {},
                        onTogglePersonSelection = {},
                        onMovePersonGestureStart = { moveStarted = true },
                        onMovePersonGestureEnd = { moveEnded = true },
                        onMovePersonDelta = { dx, dy ->
                            deltaEvents++
                            // Update personTracks on every step (matching EditorViewModel) to verify
                            // pointerInput is not cancelled mid-drag when personTracks recomposes.
                            tracksState = tracksState.map { t ->
                                t.copy(
                                    detections = t.detections.map { det ->
                                        det.copy(bounds = det.bounds.translatedAndScaled(dx, dy, 1f, 1f))
                                    }
                                )
                            }
                        }
                    )
                }
            }

            composeTestRule.onNodeWithText(selectLabel).assertIsDisplayed()
            composeTestRule.onNode(androidx.compose.ui.test.isRoot()).performTouchInput {
                down(0, center)
                moveBy(0, Offset(30f, -15f))
                moveBy(0, Offset(30f, -15f))
                moveBy(0, Offset(30f, -15f))
                up(0)
            }

            val updatedCenter = tracksState.first().detections.first().bounds
            assertTrue(moveStarted)
            assertTrue(moveEnded)
            assertTrue(deltaEvents >= 3)
            assertTrue(updatedCenter.left > 0.35f)
            assertTrue(updatedCenter.top < 0.27f)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun fullscreenCensorPage_selectPillTogglesSelectModeSoTappingFaceOnlySelectsWhenActive() {
        val selectLabel = context.getString(R.string.select_people)
        val bitmap = TestMediaFixtures.createSyntheticBitmap(320, 240)
        val track = PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.2f, 0.2f, 0.8f, 0.8f),
                    confidence = 0.95f
                )
            )
        )
        var viewportTapCount = 0
        var personToggleCount = 0

        try {
            var isSelectMode by mutableStateOf(false)
            composeTestRule.setContent {
                Box(modifier = Modifier.size(360.dp)) {
                    VideoPreviewViewport(
                        exoPlayer = null,
                        imageBitmap = bitmap,
                        videoWidth = 320,
                        videoHeight = 240,
                        currentPositionMs = 0L,
                        isPlaying = false,
                        personTracks = listOf(track),
                        selectedPersonIds = emptySet(),
                        showBoundingBoxHighlights = true,
                        applyCensorEffects = true,
                        isFullscreen = true,
                        showOverlayControls = true,
                        isSelectMode = isSelectMode,
                        onToggleSelectMode = { isSelectMode = !isSelectMode },
                        onTogglePersonSelection = { personToggleCount++ },
                        onViewportTap = { viewportTapCount++ }
                    )
                }
            }

            composeTestRule.onRootTapAtCenter()
            assertTrue(viewportTapCount == 1)
            assertTrue(personToggleCount == 0)

            // Enable "Select" pill in fullscreen: tapping the face toggles person selection cleanly
            composeTestRule.onNodeWithText(selectLabel).assertIsDisplayed().performClick()
            composeTestRule.onRootTapAtCenter()
            assertTrue(viewportTapCount == 1)
            assertTrue(personToggleCount == 1)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun timelineBarBelowPlayer_showsTimeIndicatorPlayPauseFullscreenAndKeyframeControls() {
        val playDesc = context.getString(R.string.play_video)
        val stepBackDesc = context.getString(R.string.seek_backward_1s)
        val stepForwardDesc = context.getString(R.string.seek_forward_1s)
        val fullscreenDesc = context.getString(R.string.fullscreen_enter)
        val prevKfDesc = context.getString(R.string.keyframe_prev)
        val nextKfDesc = context.getString(R.string.keyframe_next)
        val setKfLabel = context.getString(R.string.keyframe_set)
        val deleteKfLabel = context.getString(R.string.keyframe_delete)

        var playClicked = false
        var steppedBack = false
        var steppedForward = false
        var fullscreenClicked = false
        val jumpedTargets = ArrayList<Long>()
        var hasKf by mutableStateOf(false)

        composeTestRule.setContent {
            VideoTimelineBar(
                currentPositionMs = 2_000L,
                durationMs = 10_000L,
                isPlaying = false,
                keyframeTimestampsMs = listOf(1_000L, 4_000L),
                onSeekTo = {},
                onTogglePlayPause = { playClicked = true },
                onStepBackward = { steppedBack = true },
                onStepForward = { steppedForward = true },
                showKeyframeNav = true,
                prevKeyframeMs = 1_000L,
                nextKeyframeMs = 4_000L,
                hasKeyframeHere = hasKf,
                onSeekToKeyframe = { jumpedTargets.add(it) },
                onToggleKeyframeAtCurrentTime = { hasKf = !hasKf },
                onEnterFullscreen = { fullscreenClicked = true }
            )
        }

        composeTestRule.onNodeWithText("0:02 / 0:10").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription(stepBackDesc).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithContentDescription(playDesc).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithContentDescription(stepForwardDesc).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithContentDescription(fullscreenDesc).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithContentDescription(prevKfDesc).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithContentDescription(nextKfDesc).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText(setKfLabel).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText(deleteKfLabel).assertIsDisplayed()

        assertTrue(steppedBack)
        assertTrue(playClicked)
        assertTrue(steppedForward)
        assertTrue(fullscreenClicked)
        assertTrue(jumpedTargets == listOf(1_000L, 4_000L))
        assertTrue(hasKf)
    }

    @Test
    fun overlay_showsKeyframeNavigationAndTriggersCallbacks() {
        val prevKfDesc = context.getString(R.string.keyframe_prev)
        val nextKfDesc = context.getString(R.string.keyframe_next)
        val jumpedTargets = ArrayList<Long>()

        composeTestRule.setContent {
            FullscreenMediaOverlay(
                visible = true,
                isFullscreen = true,
                isImage = false,
                currentPositionMs = 2_000L,
                durationMs = 10_000L,
                isPlaying = false,
                isReadyToPlay = true,
                isSeeking = false,
                isAnalyzing = false,
                analysisProgress = 0f,
                keyframeTimestampsMs = listOf(1_000L, 4_000L),
                showKeyframeNav = true,
                prevKeyframeMs = 1_000L,
                nextKeyframeMs = 4_000L,
                onSeekToKeyframe = { jumpedTargets.add(it) },
                onTogglePlayPause = {},
                onStepBackward = {},
                onStepForward = {},
                onSeekTo = {},
                onScrubPositionSettled = {},
                onScrubStateChanged = { _, _ -> },
                onInteraction = {},
                onExitFullscreen = {}
            )
        }

        composeTestRule.onNodeWithContentDescription(prevKfDesc).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithContentDescription(nextKfDesc).assertIsDisplayed().performClick()
        assertTrue(jumpedTargets == listOf(1_000L, 4_000L))
    }

    @Test
    fun detectionViewport_hidesKeyframeAndDeletePillsInEmbedded_showsLeftOfSelectInFullscreen() {
        val selectLabel = context.getString(R.string.select_people)
        val setKfLabel = context.getString(R.string.keyframe_set)
        val deleteKfLabel = context.getString(R.string.keyframe_delete)
        val deleteFaceLabel = context.getString(R.string.btn_delete_region_track)
        val confirmDeleteLabel = context.getString(R.string.delete)
        val bitmap = TestMediaFixtures.createSyntheticBitmap(320, 240)
        val track = PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.3f, 0.3f, 0.7f, 0.7f),
                    confidence = 0.95f
                )
            )
        )
        var fullscreenState by mutableStateOf(false)
        var hasKf by mutableStateOf(false)
        var deletedCount = 0

        try {
            composeTestRule.setContent {
                Box(modifier = Modifier.size(480.dp)) {
                    VideoPreviewViewport(
                        exoPlayer = null,
                        imageBitmap = bitmap,
                        videoWidth = 320,
                        videoHeight = 240,
                        currentPositionMs = 0L,
                        isPlaying = false,
                        personTracks = listOf(track),
                        selectedPersonIds = setOf(1),
                        showBoundingBoxHighlights = true,
                        applyCensorEffects = false,
                        isFullscreen = fullscreenState,
                        showOverlayControls = true,
                        hasKeyframeHere = hasKf,
                        onToggleKeyframeAtCurrentTime = { hasKf = !hasKf },
                        onDeleteSelectedFace = { deletedCount++ },
                        onTogglePersonSelection = {},
                        onToggleEditMode = {}
                    )
                }
            }

            // Embedded preview keeps top-right clean without Set keyframe or Delete face pills
            composeTestRule.onAllNodesWithText(setKfLabel).assertCountEquals(0)
            composeTestRule.onAllNodesWithText(deleteFaceLabel).assertCountEquals(0)

            // Switching to Fullscreen shows both Set keyframe and Delete face left of Select
            fullscreenState = true
            val kfBounds = composeTestRule.onNodeWithText(setKfLabel).assertIsDisplayed()
                .fetchSemanticsNode().boundsInRoot
            val deleteBounds = composeTestRule.onNodeWithText(deleteFaceLabel).assertIsDisplayed()
                .fetchSemanticsNode().boundsInRoot
            val selectBounds = composeTestRule.onNodeWithText(selectLabel).assertIsDisplayed()
                .fetchSemanticsNode().boundsInRoot

            assertTrue(kfBounds.right <= deleteBounds.left + 1f)
            assertTrue(deleteBounds.right <= selectBounds.left + 1f)

            composeTestRule.onNodeWithText(setKfLabel).performClick()
            composeTestRule.onNodeWithText(deleteKfLabel).assertIsDisplayed()
            assertTrue(hasKf)

            composeTestRule.onNodeWithText(deleteFaceLabel).performClick()
            composeTestRule.onNodeWithText(confirmDeleteLabel).assertIsDisplayed().performClick()
            assertTrue(deletedCount == 1)
        } finally {
            bitmap.recycle()
        }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onRootTapAtCenter() {
        onNode(androidx.compose.ui.test.isRoot()).performTouchInput { click(center) }
    }
}
