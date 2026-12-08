package com.opencensor.app.ui

import android.content.ClipData
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opencensor.app.R
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.ui.components.DetectionDockHeaderActions
import com.opencensor.app.ui.components.FaceDetectionBody
import com.opencensor.app.ui.components.FaceDetectionTopBarActions
import com.opencensor.app.ui.components.VideoPreviewViewport
import com.opencensor.app.ui.components.VideoTimelineBar
import com.opencensor.app.ui.components.common.ContinueButton
import com.opencensor.app.ui.components.common.EditorMotion
import com.opencensor.app.ui.components.common.EditorTopBarShell
import com.opencensor.app.ui.components.common.FacesDockSection
import com.opencensor.app.ui.components.common.TopBarBackButton
import com.opencensor.app.ui.components.export.ExportSettingsDialog
import com.opencensor.app.ui.player.rememberEditorPlayerController
import com.opencensor.app.ui.player.rememberEditorTimelineController
import com.opencensor.app.ui.theme.OpenCensorTheme

@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val loadedImageBitmap by viewModel.loadedImageBitmap.collectAsStateWithLifecycle()
    val scrubThumbnails by viewModel.scrubThumbnails.collectAsStateWithLifecycle()
    val activePlayheadFrame by viewModel.activePlayheadFrame.collectAsStateWithLifecycle()
    val faceThumbnails by viewModel.faceThumbnails.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val snackbarHostState = remember { SnackbarHostState() }

    val currentPage = state.currentPage
    val isFullscreen = state.isFullscreen
    val isPipetteActive = state.isPipetteActive

    BackHandler(
        enabled = state.activeDialog != null ||
            state.isDrawingRegion ||
            isFullscreen ||
            isPipetteActive ||
            currentPage != EditorPage.LANDING
    ) {
        viewModel.onSessionAction(EditorSessionAction.HandleBackPress)
    }

    val activity = remember(context) { context.findActivity() }
    EditorKeepScreenOnEffect(keepScreenOn = state.isPlaying || state.isAnalyzing || state.isFollowingObject)
    EditorFullscreenSystemBarsEffect(
        activity = activity,
        isFullscreen = isFullscreen,
        videoWidth = state.videoWidth,
        videoHeight = state.videoHeight
    )

    val launchers = rememberEditorActivityLaunchers(
        onMediaPicked = { uri -> viewModel.loadVideo(uri) },
        onCustomImagePicked = { uri ->
            viewModel.onCensorAction(CensorAction.SetCustomImageUri(uri.toString()))
        },
        onExportDestinationSelected = { destUri ->
            viewModel.onExportAction(ExportAction.StartExport(destUri))
        }
    )

    val exoPlayer = rememberEditorPlayerController(
        mediaUri = state.playbackUri,
        isImage = state.isImage,
        keepAudio = state.keepAudio,
        isPlaying = state.isPlaying,
        isExporting = state.isExporting,
        pageKey = currentPage,
        durationMs = state.durationMs,
        personTracks = state.personTracks,
        applyCensorEffects = state.activeEditorStep == EditorPage.CENSORING,
        isPipetteActive = isPipetteActive,
        restorePositionMs = { viewModel.playbackPositionMs.value },
        pauseRequests = viewModel.pausePlayerRequests,
        onPlayingChanged = viewModel::setPlaying,
        onPlaybackPositionUpdated = viewModel::updatePlaybackPosition,
        onPlayerError = viewModel::onPlayerPlaybackError
    )

    val timelineController = rememberEditorTimelineController(
        videoUri = state.playbackUri,
        durationMs = state.durationMs,
        isImage = state.isImage,
        canPlay = !state.isBusyProcessing && !state.isDrawingRegion && !state.isImage,
        activePlayheadFrame = activePlayheadFrame,
        exoPlayer = exoPlayer,
        onUpdatePosition = viewModel::updatePlaybackPosition,
        onPrioritizeThumbnails = viewModel::prioritizeScrubThumbnailsAt,
        onClearPlayheadCache = viewModel::clearPlayheadFrameCache,
        onSchedulePlayheadPrewarm = viewModel::schedulePlayheadPrewarm,
        onStepVideoFrame = viewModel::stepVideoFrame,
        onClearActivePlayheadFrame = viewModel::clearActivePlayheadFrame
    )

    LaunchedEffect(state.error) {
        val error = state.error ?: return@LaunchedEffect
        val detail = error.detail?.takeIf { it.isNotBlank() } ?: context.getString(R.string.error_unknown)
        val message = when (error) {
            is EditorError.LoadImage -> context.getString(R.string.error_load_image, detail)
            is EditorError.LoadVideo -> context.getString(R.string.error_load_video, detail)
            is EditorError.Analysis -> context.getString(R.string.error_analysis_failed, detail)
            is EditorError.Export -> context.getString(R.string.error_export_failed, detail)
        }
        snackbarHostState.showSnackbar(message)
        viewModel.dismissError()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = if (isFullscreen) WindowInsets(0, 0, 0, 0) else WindowInsets.systemBars,
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        AnimatedContent(
            targetState = currentPage == EditorPage.LANDING,
            transitionSpec = { EditorMotion.sharedAxisX(forward = !targetState) },
            label = "landingEditorTransition",
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) { showLanding ->
            if (showLanding) {
                LandingPage(
                    hasLoadedFile = state.videoUri != null,
                    loadedFileName = state.loadedFileName,
                    isLoadedImage = state.isImage,
                    onLoadFile = launchers::pickMedia,
                    onContinue = { viewModel.onSessionAction(EditorSessionAction.NavigateToPage(EditorPage.DETECTION)) }
                )
            } else {
                EditorWorkspace(
                    activeStep = state.activeEditorStep,
                    state = state,
                    playbackPositionMsFlow = viewModel.playbackPositionMs,
                    loadedImageBitmap = loadedImageBitmap,
                    scrubThumbnails = scrubThumbnails,
                    activePlayheadFrame = activePlayheadFrame,
                    faceThumbnails = faceThumbnails,
                    exoPlayer = exoPlayer,
                    timelineController = timelineController,
                    isLandscape = isLandscape,
                    isFullscreen = isFullscreen,
                    onFullscreenChange = { enabled ->
                        viewModel.onSessionAction(EditorSessionAction.SetFullscreen(enabled))
                    },
                    isPipetteActive = isPipetteActive,
                    onPipetteActiveChange = { enabled ->
                        viewModel.onSessionAction(EditorSessionAction.SetPipetteActive(enabled))
                    },
                    onBack = { viewModel.onSessionAction(EditorSessionAction.HandleBackPress) },
                    onContinue = {
                        viewModel.onSessionAction(EditorSessionAction.NavigateToPage(EditorPage.CENSORING))
                    },
                    onExportClick = {
                        viewModel.onSessionAction(EditorSessionAction.OpenDialog(EditorDialog.ExportSettings))
                    },
                    onOpenDialog = { dialog ->
                        viewModel.onSessionAction(EditorSessionAction.OpenDialog(dialog))
                    },
                    onDismissDialog = {
                        viewModel.onSessionAction(EditorSessionAction.DismissDialog)
                    },
                    onChooseCustomImage = launchers::pickCustomImage,
                    onDetectionAction = viewModel::onDetectionAction,
                    onCensorAction = viewModel::onCensorAction
                )
            }
        }
    }

    if (state.activeDialog == EditorDialog.ExportSettings && !state.isExporting) {
        ExportSettingsDialog(
            isImage = state.isImage,
            durationMs = state.durationMs,
            sourceWidth = state.videoWidth,
            sourceHeight = state.videoHeight,
            keepAudio = state.keepAudio,
            exportOptions = state.exportOptions,
            onSelectQualityPreset = { viewModel.onExportAction(ExportAction.SelectQualityPreset(it)) },
            onSelectVideoCodec = { viewModel.onExportAction(ExportAction.SetVideoCodec(it)) },
            onSelectVideoResolutionCap = { viewModel.onExportAction(ExportAction.SetVideoResolutionCap(it)) },
            onChangeVideoBitrateMbps = { viewModel.onExportAction(ExportAction.SetVideoBitrateMbps(it)) },
            onChangeKeepAudio = { viewModel.onExportAction(ExportAction.SetKeepAudio(it)) },
            onSelectImageFormat = { viewModel.onExportAction(ExportAction.SetImageFormat(it)) },
            onSelectImageResolutionCap = { viewModel.onExportAction(ExportAction.SetImageResolutionCap(it)) },
            onChangeImageQuality = { viewModel.onExportAction(ExportAction.SetImageJpegQuality(it)) },
            onConfirmExport = {
                viewModel.onSessionAction(EditorSessionAction.DismissDialog)
                launchers.pickExportDestination(
                    loadedFileName = state.loadedFileName,
                    isImage = state.isImage,
                    imageFormat = state.exportOptions.imageFormat
                )
            },
            onDismiss = { viewModel.onSessionAction(EditorSessionAction.DismissDialog) }
        )
    }

    if (state.isExporting) {
        ExportProgressDialog(
            progress = state.exportProgress,
            isImage = state.isImage,
            onCancel = { viewModel.onExportAction(ExportAction.CancelExport) }
        )
    }

    val exportedUri = state.exportedVideoUri
    if (exportedUri != null) {
        val shareChooserTitle = context.getString(
            if (state.isImage) R.string.share_image_title else R.string.share_video_title
        )
        val effectiveMimeType = state.exportedMimeType ?: if (state.isImage) {
            state.exportOptions.imageFormat.mimeType
        } else {
            "video/mp4"
        }
        ExportSuccessDialog(
            isImage = state.isImage,
            onShare = {
                val shareUri = state.shareableVideoUri ?: exportedUri
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = effectiveMimeType
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    clipData = ClipData.newRawUri(context.getString(R.string.share_clip_label), shareUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(shareIntent, shareChooserTitle))
            },
            onDismiss = { viewModel.onExportAction(ExportAction.DismissSuccess) }
        )
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 800)
@Composable
private fun EditorScreenPreview() {
    val sampleTracks = listOf(
        PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.20f, 0.22f, 0.42f, 0.44f),
                    confidence = 0.95f
                ),
                PersonFrameDetection(
                    timestampMs = 8000L,
                    bounds = NormalizedRect(0.30f, 0.22f, 0.52f, 0.44f),
                    confidence = 0.95f
                )
            ),
            config = CensorConfig(
                isCensored = true,
                censorType = CensorType.BLUR,
                maskShape = MaskShape.ELLIPSE
            )
        )
    )

    OpenCensorTheme(darkTheme = true) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            EditorTopBarShell(
                leading = { TopBarBackButton(onClick = {}) },
                middle = {
                    FaceDetectionTopBarActions(
                        canUndo = true,
                        canRedo = false,
                        onUndo = {},
                        onRedo = {}
                    )
                },
                trailing = { ContinueButton(enabled = true, onClick = {}) }
            )

            VideoPreviewViewport(
                exoPlayer = null,
                videoWidth = 1280,
                videoHeight = 720,
                currentPositionMs = 2400L,
                isPlaying = false,
                personTracks = sampleTracks,
                selectedPersonIds = setOf(1),
                showBoundingBoxHighlights = true,
                applyCensorEffects = false,
                onTogglePersonSelection = {},
                modifier = Modifier.fillMaxWidth()
            )

            VideoTimelineBar(
                currentPositionMs = 2400L,
                durationMs = 12000L,
                isPlaying = false,
                isAnalyzing = false,
                analysisProgress = 1f,
                keyframeTimestampsMs = listOf(0L, 8000L),
                onSeekTo = {},
                onTogglePlayPause = {}
            )

            FacesDockSection(
                personTracks = sampleTracks,
                faceThumbnails = emptyMap(),
                selectedPersonIds = setOf(1),
                onSelectFaceTrack = {},
                headerActions = {
                    DetectionDockHeaderActions(
                        durationMs = 12000L,
                        isAnalyzing = false,
                        analysisProgress = 1f,
                        onOpenRecognizeFacesDialog = {},
                        onAddRegion = {}
                    )
                }
            )

            FaceDetectionBody(
                isAnalyzing = false,
                selectedTrack = sampleTracks.first(),
                onTransformGestureStart = {},
                onTransformGestureEnd = {},
                onTransformSelectedFace = { _, _, _, _, _ -> },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        }
    }
}
