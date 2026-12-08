package com.opencensor.app.ui.components

import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.exoplayer.ExoPlayer
import com.opencensor.app.data.model.BrushPoint
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionBrushMath
import com.opencensor.app.data.model.RegionBrushStroke
import com.opencensor.app.data.model.TrackKind
import com.opencensor.app.domain.media.ScrubThumbnail
import com.opencensor.app.domain.media.computeCoarseStepMs
import com.opencensor.app.domain.media.findNearestScrubThumbnail
import com.opencensor.app.ui.components.common.DeleteFaceConfirmDialog
import com.opencensor.app.ui.components.viewport.PipetteActiveHintPill
import com.opencensor.app.ui.components.viewport.PipetteMagnifierLens
import com.opencensor.app.ui.components.viewport.VideoFrameRenderLayer
import com.opencensor.app.ui.components.viewport.ViewportCoordinateMapper
import com.opencensor.app.ui.components.viewport.ViewportTopRightHud
import com.opencensor.app.ui.components.viewport.findHitPersonTrack
import com.opencensor.app.ui.components.viewport.fitVideoDimensions
import com.opencensor.app.ui.components.viewport.sampleBitmapColor
import com.opencensor.app.ui.player.ScrubSeekBridgeState
import com.opencensor.app.ui.theme.OpenCensorTheme
import kotlin.math.hypot

/**
 * Interactive Zoomable Video Frame Viewport:
 * - Supports pinch-to-zoom (`1.0x` to `5.0x`) and panning when zoomed in so overlapping faces
 *   in crowds can be easily inspected and tapped. Zooming out clamps at `1.0x` centered.
 * - Renders the current video frame via [ExoPlayer] + [TextureView] during playback and uses
 *   fast frame extraction during paused timeline scrubbing.
 * - On the "Censor faces" page (`applyCensorEffects = true`), applies real-time Censor effects
 *   (Blur, Mosaic, Solid Color, Emoji, Custom Image, Mask Shape, Safety Margin).
 * - On the "Face detection" page (`applyCensorEffects = false`), keeps faces unblurred and
 *   draws clear ellipse outlines so the user can inspect detections and position keyframes.
 */
@Composable
fun VideoPreviewViewport(
    exoPlayer: ExoPlayer?,
    videoWidth: Int,
    videoHeight: Int,
    currentPositionMs: Long,
    isPlaying: Boolean,
    personTracks: List<PersonTrack>,
    selectedPersonIds: Set<Int>,
    showBoundingBoxHighlights: Boolean,
    onTogglePersonSelection: (Int) -> Unit,
    modifier: Modifier = Modifier,
    videoUri: Uri? = null,
    imageBitmap: Bitmap? = null,
    playheadFrameBitmap: Bitmap? = null,
    durationMs: Long = 0L,
    scrubThumbnails: List<ScrubThumbnail> = emptyList(),
    scrubSeekBridge: ScrubSeekBridgeState? = null,
    applyCensorEffects: Boolean = true,
    isPipetteActive: Boolean = false,
    onPipetteColorPicked: (Int) -> Unit = {},
    onCancelPipette: () -> Unit = {},
    isDrawMode: Boolean = false,
    editingDrawTrackId: Int? = null,
    isDrawEraserActive: Boolean = false,
    pendingDrawStrokes: List<RegionBrushStroke> = emptyList(),
    drawBrushRadiusNorm: Float = RegionBrushMath.DEFAULT_BRUSH_RADIUS_NORM,
    onAddDrawStroke: (List<BrushPoint>) -> Unit = {},
    onDrawBrushRadiusChange: (Float) -> Unit = {},
    onToggleDrawEraser: () -> Unit = {},
    onFinishDrawMode: () -> Unit = {},
    canEditSelectedBrush: Boolean = false,
    onStartEditDrawBrush: (() -> Unit)? = null,
    canFollowObject: Boolean = false,
    isFollowingObject: Boolean = false,
    followObjectProgress: Float = 0f,
    onFollowObjectClick: (() -> Unit)? = null,
    isFullscreen: Boolean = false,
    showOverlayControls: Boolean = !isFullscreen,
    isMediaControlsVisible: Boolean = true,
    isEditMode: Boolean = false,
    onToggleEditMode: (() -> Unit)? = null,
    isSelectMode: Boolean = false,
    onToggleSelectMode: (() -> Unit)? = null,
    onSelectPersonForEdit: (Int) -> Unit = onTogglePersonSelection,
    onMovePersonGestureStart: () -> Unit = {},
    onMovePersonGestureEnd: () -> Unit = {},
    onMovePersonDelta: (dxNorm: Float, dyNorm: Float) -> Unit = { _, _ -> },
    hasKeyframeHere: Boolean = false,
    onToggleKeyframeAtCurrentTime: (() -> Unit)? = null,
    onDeleteSelectedFace: (() -> Unit)? = null,
    onToggleHighlights: (() -> Unit)? = null,
    onViewportTap: (() -> Unit)? = null
) {
    var capturedFrameBitmap by remember(videoUri) { mutableStateOf<Bitmap?>(null) }
    var showDeleteFaceConfirmDialog by remember { mutableStateOf(false) }

    if (showDeleteFaceConfirmDialog) {
        val selectedTrackKind = personTracks
            .firstOrNull { it.personId in selectedPersonIds }
            ?.kind
            ?: TrackKind.FACE
        DeleteFaceConfirmDialog(
            onConfirm = {
                showDeleteFaceConfirmDialog = false
                onDeleteSelectedFace?.invoke()
            },
            onDismiss = { showDeleteFaceConfirmDialog = false },
            trackKind = selectedTrackKind
        )
    }

    val isScrubbing = scrubSeekBridge?.isScrubbing == true
    val scrubPositionMs = scrubSeekBridge?.scrubPositionMs ?: 0L
    val pendingSeekTargetMs = scrubSeekBridge?.pendingSeekTargetMs
    val isBridgeActive = imageBitmap == null && (isScrubbing || pendingSeekTargetMs != null)
    val bridgeTargetMs = when {
        isScrubbing -> scrubPositionMs
        pendingSeekTargetMs != null -> pendingSeekTargetMs
        else -> currentPositionMs
    }
    val coarseMaxDistanceMs = remember(durationMs) {
        (computeCoarseStepMs(durationMs) * 6L) / 5L
    }
    val scrubPreviewThumb = if (isBridgeActive && durationMs > 0L) {
        findNearestScrubThumbnail(scrubThumbnails, bridgeTargetMs, maxDistanceMs = coarseMaxDistanceMs)
    } else {
        null
    }

    var pipetteTouchPos by remember { mutableStateOf<Offset?>(null) }
    var pipetteNormPos by remember { mutableStateOf<Offset?>(null) }
    var pipettePreviewArgb by remember { mutableStateOf<Int?>(null) }
    var activeDrawStroke by remember { mutableStateOf<List<BrushPoint>>(emptyList()) }
    val activeSourceBitmap = imageBitmap ?: playheadFrameBitmap ?: capturedFrameBitmap
    val currentSourceBitmap by rememberUpdatedState(activeSourceBitmap)
    val currentOnPipetteColorPicked by rememberUpdatedState(onPipetteColorPicked)
    val currentOnAddDrawStroke by rememberUpdatedState(onAddDrawStroke)
    val currentIsDrawMode by rememberUpdatedState(isDrawMode)
    val currentOnViewportTap by rememberUpdatedState(onViewportTap)
    val currentIsEditMode by rememberUpdatedState(!isFullscreen || isEditMode)
    val currentIsSelectMode by rememberUpdatedState(!isFullscreen || isSelectMode)
    val currentApplyCensorEffects by rememberUpdatedState(applyCensorEffects)
    val currentPersonTracks by rememberUpdatedState(personTracks)
    val currentSelectedPersonIds by rememberUpdatedState(selectedPersonIds)
    val currentOnTogglePersonSelection by rememberUpdatedState(onTogglePersonSelection)
    val currentOnSelectPersonForEdit by rememberUpdatedState(onSelectPersonForEdit)
    val currentOnMovePersonGestureStart by rememberUpdatedState(onMovePersonGestureStart)
    val currentOnMovePersonGestureEnd by rememberUpdatedState(onMovePersonGestureEnd)
    val currentOnMovePersonDelta by rememberUpdatedState(onMovePersonDelta)
    val latestPositionMs by rememberUpdatedState(bridgeTargetMs)

    LaunchedEffect(isPipetteActive) {
        if (!isPipetteActive) {
            pipetteTouchPos = null
            pipetteNormPos = null
            pipettePreviewArgb = null
        }
    }

    LaunchedEffect(isDrawMode) {
        if (!isDrawMode) {
            activeDrawStroke = emptyList()
        }
    }

    // Pinch-to-zoom & pan state (min zoom = 1.0f centered, max zoom = 5.0f; edge overscroll while zoomed)
    var zoomScale by remember(videoUri) { mutableFloatStateOf(1f) }
    var panOffset by remember(videoUri) { mutableStateOf(Offset.Zero) }
    var isTransformingViewport by remember(videoUri) { mutableStateOf(false) }

    fun applyPinchZoomAndPan(
        zoomChange: Float,
        panChange: Offset,
        centroid: Offset,
        viewportW: Float,
        viewportH: Float,
        edgeOverscrollPx: Float
    ) {
        isTransformingViewport = true
        val oldScale = zoomScale
        val newScale = (oldScale * zoomChange).coerceIn(1f, 5f)
        if (newScale <= 1.001f) {
            zoomScale = 1f
            panOffset = Offset.Zero
        } else {
            val center = Offset(viewportW * 0.5f, viewportH * 0.5f)
            val scaleRatio = newScale / oldScale
            val centroidOffset = if (centroid != Offset.Unspecified) {
                centroid - center
            } else {
                Offset.Zero
            }
            val rawPan = (panOffset - centroidOffset) * scaleRatio + centroidOffset + panChange
            val maxPanX = ((newScale - 1f) * viewportW) * 0.5f + edgeOverscrollPx
            val maxPanY = ((newScale - 1f) * viewportH) * 0.5f + edgeOverscrollPx
            zoomScale = newScale
            panOffset = Offset(
                x = rawPan.x.coerceIn(-maxPanX, maxPanX),
                y = rawPan.y.coerceIn(-maxPanY, maxPanY)
            )
        }
    }

    val displayZoomScale by animateFloatAsState(
        targetValue = zoomScale,
        animationSpec = tween(durationMillis = if (zoomScale <= 1.001f) 160 else 0),
        label = "viewportZoomScale"
    )
    val displayPanOffset by animateOffsetAsState(
        targetValue = panOffset,
        animationSpec = tween(durationMillis = if (panOffset == Offset.Zero) 160 else 0),
        label = "viewportPanOffset"
    )

    val hasViewportTransform = zoomScale > 1.02f
    val overlayPillAlpha by animateFloatAsState(
        targetValue = when {
            isTransformingViewport -> 0.15f
            hasViewportTransform -> 0.60f
            else -> 1f
        },
        animationSpec = tween(durationMillis = 150),
        label = "viewportOverlayPillAlpha"
    )

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .background(if (isFullscreen) Color.Black else MaterialTheme.colorScheme.surfaceContainerLowest)
            .clip(RectangleShape)
    ) {
        val configuration = LocalConfiguration.current
        val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val safeVideoW = videoWidth.coerceAtLeast(1).toFloat()
        val safeVideoH = videoHeight.coerceAtLeast(1).toFloat()
        val videoAspect = safeVideoW / safeVideoH

        val containerW = maxWidth
        // Standard height for video: 16:9 equivalent for the current container width (~190-240dp)
        val standardVideoH = (containerW * 9f / 16f).coerceIn(190.dp, 240.dp)
        val containerH = if (
            (isFullscreen || isLandscape) &&
            maxHeight != Dp.Infinity &&
            maxHeight > 0.dp
        ) {
            maxHeight
        } else {
            standardVideoH
        }

        val (fittedW, fittedH) = fitVideoDimensions(containerW, containerH, videoAspect)

        Box(
            modifier = Modifier
                .width(containerW)
                .height(containerH)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isPipetteActive, isDrawMode, isFullscreen, fittedW, fittedH, applyCensorEffects) {
                        val mapper = ViewportCoordinateMapper(
                            viewportWidthPx = size.width.toFloat(),
                            viewportHeightPx = size.height.toFloat(),
                            frameWidthPx = fittedW.toPx().coerceAtLeast(1f),
                            frameHeightPx = fittedH.toPx().coerceAtLeast(1f)
                        )

                        if (isPipetteActive) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()

                                fun updatePipetteSample(pos: Offset) {
                                    val norm = mapper.toNormalizedFramePos(pos, zoomScale, panOffset)
                                    if (norm.x in 0f..1f && norm.y in 0f..1f) {
                                        pipetteTouchPos = pos
                                        pipetteNormPos = norm
                                        pipettePreviewArgb = currentSourceBitmap?.let { bmp ->
                                            sampleBitmapColor(bmp, norm.x, norm.y)
                                        }
                                    } else {
                                        pipetteTouchPos = null
                                        pipetteNormPos = null
                                        pipettePreviewArgb = null
                                    }
                                }

                                updatePipetteSample(down.position)

                                do {
                                    val event = awaitPointerEvent()
                                    val activeChange = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                    if (activeChange != null && activeChange.pressed) {
                                        updatePipetteSample(activeChange.position)
                                        activeChange.consume()
                                    }
                                } while (event.changes.any { it.pressed })

                                val pickedColor = pipettePreviewArgb
                                pipetteTouchPos = null
                                pipetteNormPos = null
                                pipettePreviewArgb = null
                                if (pickedColor != null) {
                                    currentOnPipetteColorPicked(pickedColor)
                                }
                            }
                            return@pointerInput
                        }

                        if (currentIsDrawMode) {
                            val edgeOverscrollPx = 64.dp.toPx()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = true)

                                fun Offset.toClampedBrushPoint(): BrushPoint {
                                    val norm = mapper.toNormalizedFramePos(this, zoomScale, panOffset)
                                    return BrushPoint(
                                        x = norm.x.coerceIn(-0.18f, 1.18f),
                                        y = norm.y.coerceIn(-0.18f, 1.18f)
                                    )
                                }

                                val currentStroke = ArrayList<BrushPoint>(32).apply {
                                    add(down.position.toClampedBrushPoint())
                                }
                                activeDrawStroke = currentStroke.toList()
                                var switchedToPinch = false
                                down.consume()

                                try {
                                    do {
                                        val event = awaitPointerEvent()
                                        val pressedChanges = event.changes.filter { it.pressed }
                                        if (pressedChanges.size > 1) {
                                            if (!switchedToPinch) {
                                                switchedToPinch = true
                                                if (currentStroke.size <= 3) {
                                                    currentStroke.clear()
                                                    activeDrawStroke = emptyList()
                                                }
                                            }
                                            val zoomChange = event.calculateZoom()
                                            val panChange = event.calculatePan()
                                            val centroid = event.calculateCentroid(useCurrent = false)
                                            if (zoomChange != 1f || panChange != Offset.Zero) {
                                                applyPinchZoomAndPan(
                                                    zoomChange = zoomChange,
                                                    panChange = panChange,
                                                    centroid = centroid,
                                                    viewportW = size.width.toFloat(),
                                                    viewportH = size.height.toFloat(),
                                                    edgeOverscrollPx = edgeOverscrollPx
                                                )
                                                event.changes.forEach { change ->
                                                    if (change.positionChanged()) change.consume()
                                                }
                                            }
                                        } else if (!switchedToPinch && pressedChanges.size == 1) {
                                            val active = pressedChanges[0]
                                            val nextPt = active.position.toClampedBrushPoint()
                                            val prev = currentStroke.lastOrNull()
                                            if (prev == null || hypot(nextPt.x - prev.x, nextPt.y - prev.y) >= 0.004f) {
                                                currentStroke.add(nextPt)
                                                activeDrawStroke = currentStroke.toList()
                                            }
                                            if (active.positionChanged()) active.consume()
                                        }
                                    } while (event.changes.any { it.pressed })
                                } finally {
                                    isTransformingViewport = false
                                    val committed = currentStroke.toList()
                                    activeDrawStroke = emptyList()
                                    if (committed.isNotEmpty() && (!switchedToPinch || committed.size > 3)) {
                                        currentOnAddDrawStroke(committed)
                                    }
                                }
                            }
                            return@pointerInput
                        }

                        val touchSlop = viewConfiguration.touchSlop
                        val edgeOverscrollPx = 64.dp.toPx()
                        val editGrabPaddingPx = 14.dp.toPx()
                        val frameW = fittedW.toPx().coerceAtLeast(1f)
                        val frameH = fittedH.toPx().coerceAtLeast(1f)

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val downPos = down.position
                            var isTapCandidate = true
                            var consumedByChild = down.isConsumed
                            var draggedPersonTrackId: Int? = null
                            var moveGestureStarted = false

                            val editGrabHit = if (currentIsEditMode && !applyCensorEffects) {
                                val normDown = mapper.toNormalizedFramePos(downPos, zoomScale, panOffset)
                                findHitPersonTrack(
                                    personTracks = currentPersonTracks,
                                    normX = normDown.x,
                                    normY = normDown.y,
                                    currentPositionMs = latestPositionMs,
                                    applyCensorEffects = false,
                                    hitPaddingNormX = editGrabPaddingPx / (frameW * zoomScale).coerceAtLeast(1f),
                                    hitPaddingNormY = editGrabPaddingPx / (frameH * zoomScale).coerceAtLeast(1f),
                                    frameAspect = videoAspect
                                )
                            } else {
                                null
                            }

                            try {
                                do {
                                    val event = awaitPointerEvent()
                                    if (event.changes.any { it.isConsumed }) {
                                        consumedByChild = true
                                    }
                                    val pressedCount = event.changes.count { it.pressed }
                                    if (pressedCount > 1) {
                                        isTapCandidate = false
                                        draggedPersonTrackId = null
                                    }

                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    val centroid = event.calculateCentroid(useCurrent = false)

                                    if (isTapCandidate) {
                                        val primaryChange = event.changes.firstOrNull { it.id == down.id }
                                            ?: event.changes.firstOrNull()
                                        val movedDist = if (primaryChange != null) {
                                            (primaryChange.position - downPos).getDistance()
                                        } else {
                                            0f
                                        }
                                        if (movedDist > touchSlop) {
                                            isTapCandidate = false
                                            if (pressedCount == 1 && editGrabHit != null && currentIsEditMode && !applyCensorEffects) {
                                                draggedPersonTrackId = editGrabHit.personId
                                            }
                                        }
                                    }

                                    val activeDragId = draggedPersonTrackId
                                    if (!isTapCandidate && activeDragId != null && pressedCount == 1) {
                                        if (panChange != Offset.Zero) {
                                            if (!moveGestureStarted) {
                                                if (activeDragId !in currentSelectedPersonIds) {
                                                    currentOnSelectPersonForEdit(activeDragId)
                                                }
                                                currentOnMovePersonGestureStart()
                                                moveGestureStarted = true
                                            }
                                            val dxNorm = panChange.x / (frameW * zoomScale).coerceAtLeast(1f)
                                            val dyNorm = panChange.y / (frameH * zoomScale).coerceAtLeast(1f)
                                            currentOnMovePersonDelta(dxNorm, dyNorm)

                                            event.changes.forEach { change ->
                                                if (change.positionChanged()) {
                                                    change.consume()
                                                }
                                            }
                                        }
                                    } else if (!isTapCandidate && (zoomChange != 1f || panChange != Offset.Zero)) {
                                        if (pressedCount > 1 || zoomScale > 1.001f) {
                                            applyPinchZoomAndPan(
                                                zoomChange = zoomChange,
                                                panChange = panChange,
                                                centroid = centroid,
                                                viewportW = size.width.toFloat(),
                                                viewportH = size.height.toFloat(),
                                                edgeOverscrollPx = edgeOverscrollPx
                                            )

                                            event.changes.forEach { change ->
                                                if (change.positionChanged()) {
                                                    change.consume()
                                                }
                                            }
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                            } finally {
                                isTransformingViewport = false
                                if (moveGestureStarted) {
                                    currentOnMovePersonGestureEnd()
                                }
                            }

                            if (isTapCandidate && !consumedByChild) {
                                val canSelectOnTap = (currentIsEditMode && !currentApplyCensorEffects) ||
                                    (currentIsSelectMode && currentApplyCensorEffects)
                                if (canSelectOnTap) {
                                    val normPos = mapper.toNormalizedFramePos(downPos, zoomScale, panOffset)
                                    val hitPad = if (currentIsEditMode) editGrabPaddingPx else 0f
                                    val hitTrack = findHitPersonTrack(
                                        personTracks = currentPersonTracks,
                                        normX = normPos.x,
                                        normY = normPos.y,
                                        currentPositionMs = latestPositionMs,
                                        applyCensorEffects = currentApplyCensorEffects,
                                        hitPaddingNormX = hitPad / (frameW * zoomScale).coerceAtLeast(1f),
                                        hitPaddingNormY = hitPad / (frameH * zoomScale).coerceAtLeast(1f),
                                        frameAspect = videoAspect
                                    )
                                    if (hitTrack != null) {
                                        currentOnTogglePersonSelection(hitTrack.personId)
                                    } else {
                                        currentOnViewportTap?.invoke()
                                    }
                                } else {
                                    currentOnViewportTap?.invoke()
                                }
                            }
                        }
                    }
            ) {
                VideoFrameRenderLayer(
                    exoPlayer = exoPlayer,
                    videoUri = videoUri,
                    imageBitmap = imageBitmap,
                    playheadFrameBitmap = playheadFrameBitmap,
                    capturedFrameBitmap = capturedFrameBitmap,
                    onCapturedBitmapUpdated = { capturedFrameBitmap = it },
                    currentPositionMs = bridgeTargetMs,
                    isPlaying = isPlaying,
                    scrubPreviewThumbnail = scrubPreviewThumb,
                    isBridgeActive = isBridgeActive,
                    scrubSeekBridge = scrubSeekBridge,
                    personTracks = personTracks,
                    selectedPersonIds = selectedPersonIds,
                    showBoundingBoxHighlights = showBoundingBoxHighlights,
                    applyCensorEffects = applyCensorEffects,
                    isPipetteActive = isPipetteActive,
                    isDrawMode = isDrawMode,
                    editingDrawTrackId = editingDrawTrackId,
                    isDrawEraserActive = isDrawEraserActive,
                    pendingDrawStrokes = pendingDrawStrokes,
                    activeDrawStrokePoints = activeDrawStroke,
                    drawBrushRadiusNorm = drawBrushRadiusNorm,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .width(fittedW)
                        .height(fittedH)
                        .graphicsLayer {
                            scaleX = displayZoomScale
                            scaleY = displayZoomScale
                            translationX = displayPanOffset.x
                            translationY = displayPanOffset.y
                        }
                )

                // Waiting backdrop + loading spinner only while coarse thumbnail isn't ready and not live-drawing
                if (isBridgeActive && scrubPreviewThumb == null && !isDrawMode) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .width(fittedW)
                            .height(fittedH)
                            .background(Color.Black.copy(alpha = 0.72f))
                    ) {
                        ExpressiveStarLoadingIndicator(
                            size = 40.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // Live scrub / seek-bridge timecode pill shown only when the bottom HUD is hidden
            if (isBridgeActive && !isMediaControlsVisible) {
                Surface(
                    color = Color.Black.copy(alpha = 0.74f),
                    shape = CircleShape,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .then(
                            if (isFullscreen) {
                                Modifier.windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
                                )
                            } else {
                                Modifier
                            }
                        )
                        .padding(bottom = 10.dp)
                ) {
                    Text(
                        text = formatTimelineTimecode(bridgeTargetMs),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            // Magnifying preview color lens while holding/dragging in pipette mode
            val touchPos = pipetteTouchPos
            val normPos = pipetteNormPos
            val previewColor = pipettePreviewArgb
            if (isPipetteActive && touchPos != null && normPos != null && previewColor != null) {
                PipetteMagnifierLens(
                    touchPos = touchPos,
                    normPos = normPos,
                    previewColor = previewColor,
                    sourceBitmap = activeSourceBitmap
                )
            }

            // Active pipette mode indicator chip
            if (isPipetteActive) {
                PipetteActiveHintPill(
                    onCancelPipette = onCancelPipette,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                )
            }

            ViewportTopRightHud(
                isFullscreen = isFullscreen,
                hasMedia = videoUri != null || imageBitmap != null,
                applyCensorEffects = applyCensorEffects,
                isPipetteActive = isPipetteActive,
                isDrawMode = isDrawMode,
                isDrawEraserActive = isDrawEraserActive,
                showOverlayControls = showOverlayControls,
                zoomScale = zoomScale,
                hasViewportTransform = hasViewportTransform,
                isTransformingViewport = isTransformingViewport,
                overlayPillAlpha = overlayPillAlpha,
                hasSelectedPeople = selectedPersonIds.isNotEmpty(),
                hasKeyframeHere = hasKeyframeHere,
                canEditSelectedBrush = canEditSelectedBrush,
                canFollowObject = canFollowObject,
                isFollowingObject = isFollowingObject,
                followObjectProgress = followObjectProgress,
                isEditMode = isEditMode,
                isSelectMode = isSelectMode,
                showBoundingBoxHighlights = showBoundingBoxHighlights,
                onResetZoom = {
                    zoomScale = 1f
                    panOffset = Offset.Zero
                },
                drawBrushRadiusNorm = drawBrushRadiusNorm,
                onDrawBrushRadiusChange = onDrawBrushRadiusChange,
                onToggleDrawEraser = onToggleDrawEraser,
                onFinishDrawMode = onFinishDrawMode,
                onStartEditDrawBrush = onStartEditDrawBrush,
                onFollowObjectClick = onFollowObjectClick,
                onToggleKeyframeAtCurrentTime = onToggleKeyframeAtCurrentTime,
                onRequestDeleteSelectedFace = onDeleteSelectedFace?.let { { showDeleteFaceConfirmDialog = true } },
                onToggleEditMode = onToggleEditMode,
                onToggleSelectMode = onToggleSelectMode,
                onToggleHighlights = onToggleHighlights,
                modifier = Modifier.align(Alignment.TopEnd)
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 360)
@Composable
private fun VideoPreviewViewportPreview() {
    val sampleTracks = listOf(
        PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.20f, 0.22f, 0.42f, 0.44f),
                    confidence = 0.95f
                )
            ),
            config = CensorConfig(
                isCensored = true,
                censorType = CensorType.BLUR,
                maskShape = MaskShape.ELLIPSE
            )
        ),
        PersonTrack(
            personId = 2,
            label = "Person 2",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.58f, 0.28f, 0.78f, 0.48f),
                    confidence = 0.88f
                )
            ),
            config = CensorConfig(
                isCensored = true,
                censorType = CensorType.SOLID_COLOR,
                maskShape = MaskShape.RECTANGLE,
                solidColorArgb = 0xFF2B2930.toInt()
            )
        )
    )

    OpenCensorTheme(darkTheme = true) {
        VideoPreviewViewport(
            exoPlayer = null,
            videoUri = null,
            videoWidth = 1280,
            videoHeight = 720,
            currentPositionMs = 2400L,
            isPlaying = false,
            personTracks = sampleTracks,
            selectedPersonIds = setOf(1),
            showBoundingBoxHighlights = true,
            onTogglePersonSelection = {}
        )
    }
}
