package com.opencensor.app.ui.components.viewport

import android.graphics.Bitmap
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import androidx.media3.exoplayer.ExoPlayer
import com.opencensor.app.data.model.BrushPoint
import com.opencensor.app.data.model.RegionBrushMath
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionBrushStroke
import com.opencensor.app.data.model.TrackKind
import com.opencensor.app.domain.media.ScrubThumbnail
import com.opencensor.app.domain.render.BrushPathBuilder
import com.opencensor.app.domain.render.CensorFrameRenderer
import com.opencensor.app.ui.player.ScrubSeekBridgeState
import kotlin.math.min

private val frameBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

/**
 * Hosts the preview [TextureView] + [VideoTextureBridgeEffect] + isolated [Canvas] redraw layer so
 * per-frame `frameRefreshTick` invalidations never recompose outer HUD pills or overlays.
 */
@Composable
internal fun VideoFrameRenderLayer(
    exoPlayer: ExoPlayer?,
    videoUri: Uri?,
    imageBitmap: Bitmap?,
    playheadFrameBitmap: Bitmap?,
    capturedFrameBitmap: Bitmap?,
    onCapturedBitmapUpdated: (Bitmap) -> Unit,
    currentPositionMs: Long,
    isPlaying: Boolean,
    scrubPreviewThumbnail: ScrubThumbnail?,
    isBridgeActive: Boolean,
    scrubSeekBridge: ScrubSeekBridgeState?,
    personTracks: List<PersonTrack>,
    selectedPersonIds: Set<Int>,
    showBoundingBoxHighlights: Boolean,
    applyCensorEffects: Boolean,
    isPipetteActive: Boolean,
    isDrawMode: Boolean = false,
    editingDrawTrackId: Int? = null,
    isDrawEraserActive: Boolean = false,
    pendingDrawStrokes: List<RegionBrushStroke> = emptyList(),
    activeDrawStrokePoints: List<BrushPoint> = emptyList(),
    drawBrushRadiusNorm: Float = RegionBrushMath.DEFAULT_BRUSH_RADIUS_NORM,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isPreviewMode = LocalInspectionMode.current
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    var frameRefreshTick by remember(videoUri) { mutableIntStateOf(0) }
    val frameRenderer = remember { CensorFrameRenderer() }
    val brushPathBuilder = remember { BrushPathBuilder() }
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.tertiary
    val latestCapturedBitmap by rememberUpdatedState(capturedFrameBitmap)
    val latestOnCapturedBitmapUpdated by rememberUpdatedState(onCapturedBitmapUpdated)

    val srcRect = remember { Rect() }
    val dstRect = remember { RectF() }
    val brushMaskPath = remember { Path() }
    val liveStrokePath = remember { Path() }
    val dashedEffect = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f) }
    val nativeDashedEffect = remember { DashPathEffect(floatArrayOf(12f, 10f), 0f) }
    val density = LocalDensity.current
    val selectedStroke = remember(density) {
        Stroke(width = with(density) { 2.6.dp.toPx() })
    }
    val unselectedDashedStroke = remember(density) {
        Stroke(width = with(density) { 1.6.dp.toPx() }, pathEffect = dashedEffect)
    }
    val rectCornerRadius = remember(density) {
        CornerRadius(with(density) { 8.dp.toPx() })
    }
    val solidFallbackPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }
    val resolvedTracksScratch = remember {
        ArrayList<Triple<PersonTrack, PersonFrameDetection, NormalizedRect>>()
    }
    val outlineNativePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE } }
    val liveBrushFillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    }
    val liveLayerAlphaPaint = remember { Paint().apply { alpha = 128 } }
    val srcXfermode = remember { PorterDuffXfermode(PorterDuff.Mode.SRC) }
    val clearXfermode = remember { PorterDuffXfermode(PorterDuff.Mode.CLEAR) }

    val sampleFromTextureView = remember {
        { tv: TextureView ->
            if (tv.isAvailable && tv.width > 0 && tv.height > 0) {
                val scale = min(1f, 640f / maxOf(tv.width, tv.height).toFloat())
                val targetW = (tv.width * scale).toInt().coerceAtLeast(64)
                val targetH = (tv.height * scale).toInt().coerceAtLeast(64)
                val existing = latestCapturedBitmap
                val bmp = if (existing != null && existing.width == targetW && existing.height == targetH) {
                    existing
                } else {
                    createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                }
                tv.getBitmap(bmp)
                if (existing !== bmp) {
                    latestOnCapturedBitmapUpdated(bmp)
                }
                frameRefreshTick++
            }
        }
    }

    if (!isPreviewMode && exoPlayer != null && imageBitmap == null) {
        VideoTextureBridgeEffect(
            videoUri = videoUri,
            exoPlayer = exoPlayer,
            textureView = textureViewRef,
            isPlaying = isPlaying,
            applyCensorEffects = applyCensorEffects,
            isPipetteActive = isPipetteActive,
            scrubSeekBridge = scrubSeekBridge,
            onSampleTextureView = sampleFromTextureView
        )
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
    ) {
        if (!isPreviewMode && imageBitmap == null) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        textureViewRef = this
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        } else if (isPreviewMode) {
            val surfaceTop = MaterialTheme.colorScheme.surfaceContainerHigh
            val surfaceBottom = MaterialTheme.colorScheme.surfaceContainerLowest
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(surfaceTop, surfaceBottom)))
            )
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val tick = frameRefreshTick
            val scrubBmp = scrubPreviewThumbnail?.bitmap?.takeIf { isBridgeActive && !it.isRecycled }
            val steppedBmp = playheadFrameBitmap?.takeIf { !isPlaying && !it.isRecycled }
            val canUseCapturedPaused = !isPlaying && imageBitmap == null && scrubBmp == null && steppedBmp == null
            val frameBmp = imageBitmap ?: scrubBmp ?: steppedBmp ?: if (canUseCapturedPaused && tick >= 0) capturedFrameBitmap else null

            // Resolve track boxes once per frame so censor fill and outline passes share padded results.
            resolvedTracksScratch.clear()
            val needsTrackBoxes = showBoundingBoxHighlights || (applyCensorEffects && !isPipetteActive)
            if (needsTrackBoxes) {
                for (track in personTracks) {
                    val resolved = track.resolveViewportDetectionAndBoxAt(currentPositionMs, applyCensorEffects) ?: continue
                    resolvedTracksScratch.add(Triple(track, resolved.first, resolved.second))
                }
            }

            // A. Render still image, active scrub/stepped/paused frame bitmap, and paused Censor Filters
            //    (During active video playback, ExoPlayer's GPU CensorGlEffect renders all censors natively.)
            if (frameBmp != null && !frameBmp.isRecycled) {
                val nativeCanvas = drawContext.canvas.nativeCanvas

                if (imageBitmap != null || scrubBmp != null || steppedBmp != null) {
                    srcRect.set(0, 0, frameBmp.width, frameBmp.height)
                    dstRect.set(0f, 0f, size.width, size.height)
                    nativeCanvas.drawBitmap(frameBmp, srcRect, dstRect, frameBitmapPaint)
                }

                if (applyCensorEffects && !isPipetteActive) {
                    for ((track, det, activeBox) in resolvedTracksScratch) {
                        val cfg = track.config
                        if (!cfg.isCensored) continue
                        frameRenderer.applyCensorToRegion(
                            canvas = nativeCanvas,
                            sourceBitmap = frameBmp,
                            normBox = activeBox,
                            config = cfg,
                            canvasWidth = size.width,
                            canvasHeight = size.height,
                            context = context,
                            brushMask = det.brushMask
                        )
                    }
                }
            } else if (applyCensorEffects && !isPipetteActive && (!isPlaying || isPreviewMode)) {
                clipRect(left = 0f, top = 0f, right = size.width, bottom = size.height) {
                    val nativeCanvas = drawContext.canvas.nativeCanvas
                    for ((track, det, activeBox) in resolvedTracksScratch) {
                        val cfg = track.config
                        if (!cfg.isCensored) continue
                        val brushMask = det.brushMask
                        if (brushMask != null && brushPathBuilder.buildClosedMaskPath(
                                mask = brushMask,
                                left = activeBox.left * size.width,
                                top = activeBox.top * size.height,
                                right = activeBox.right * size.width,
                                bottom = activeBox.bottom * size.height,
                                rotationDegrees = activeBox.rotationDegrees,
                                outFillPath = brushMaskPath
                            )
                        ) {
                            solidFallbackPaint.color = cfg.solidColorArgb
                            nativeCanvas.drawPath(brushMaskPath, solidFallbackPaint)
                        } else {
                            val topLeft = Offset(activeBox.left * size.width, activeBox.top * size.height)
                            val rectSize = Size(activeBox.width * size.width, activeBox.height * size.height)
                            val rectCenter = Offset(
                                topLeft.x + rectSize.width * 0.5f,
                                topLeft.y + rectSize.height * 0.5f
                            )
                            withTransform({
                                if (activeBox.rotationDegrees != 0f) {
                                    rotate(degrees = activeBox.rotationDegrees, pivot = rectCenter)
                                }
                            }) {
                                if (cfg.maskShape == MaskShape.ELLIPSE) {
                                    drawOval(
                                        color = Color(cfg.solidColorArgb),
                                        topLeft = topLeft,
                                        size = rectSize
                                    )
                                } else {
                                    drawRoundRect(
                                        color = Color(cfg.solidColorArgb),
                                        topLeft = topLeft,
                                        size = rectSize,
                                        cornerRadius = rectCornerRadius
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // B. Draw Interactive Person Recognition & Region Selection Highlights (Outline Only)
            if (showBoundingBoxHighlights) {
                val stemLen = 8.dp.toPx()
                val stemStrokeWidth = 2.dp.toPx()
                val stemCapRadius = 3.dp.toPx()
                val nativeCanvas = drawContext.canvas.nativeCanvas

                for ((track, det, activeBox) in resolvedTracksScratch) {
                    if (isDrawMode && editingDrawTrackId == track.personId) continue
                    val isSelected = track.personId in selectedPersonIds
                    val cfg = track.config

                    val boxTopLeft = Offset(activeBox.left * size.width, activeBox.top * size.height)
                    val boxSize = Size(activeBox.width * size.width, activeBox.height * size.height)
                    val boxCenter = Offset(
                        boxTopLeft.x + boxSize.width * 0.5f,
                        boxTopLeft.y + boxSize.height * 0.5f
                    )
                    val borderColor = when {
                        isSelected -> primaryColor
                        !applyCensorEffects -> Color.White.copy(alpha = 0.78f)
                        cfg.isCensored -> secondaryColor.copy(alpha = 0.85f)
                        else -> Color.White.copy(alpha = 0.55f)
                    }
                    val strokeStyle = if (isSelected) selectedStroke else unselectedDashedStroke

                    val brushMask = det.brushMask
                    val drewBrushOutline = brushMask != null && brushPathBuilder.buildClosedMaskPath(
                        mask = brushMask,
                        left = boxTopLeft.x,
                        top = boxTopLeft.y,
                        right = boxTopLeft.x + boxSize.width,
                        bottom = boxTopLeft.y + boxSize.height,
                        rotationDegrees = activeBox.rotationDegrees,
                        outFillPath = brushMaskPath
                    )

                    if (drewBrushOutline) {
                        outlineNativePaint.color = borderColor.toArgb()
                        outlineNativePaint.strokeWidth = strokeStyle.width
                        outlineNativePaint.pathEffect = if (isSelected) null else nativeDashedEffect
                        nativeCanvas.drawPath(brushMaskPath, outlineNativePaint)
                    }

                    val drawAsEllipse = if (track.kind == TrackKind.REGION) {
                        cfg.maskShape == MaskShape.ELLIPSE
                    } else {
                        !applyCensorEffects || !cfg.isCensored || cfg.maskShape == MaskShape.ELLIPSE
                    }
                    withTransform({
                        if (activeBox.rotationDegrees != 0f) {
                            rotate(degrees = activeBox.rotationDegrees, pivot = boxCenter)
                        }
                    }) {
                        if (!drewBrushOutline) {
                            if (drawAsEllipse) {
                                drawOval(
                                    color = borderColor,
                                    topLeft = boxTopLeft,
                                    size = boxSize,
                                    style = strokeStyle
                                )
                            } else {
                                drawRoundRect(
                                    color = borderColor,
                                    topLeft = boxTopLeft,
                                    size = boxSize,
                                    cornerRadius = rectCornerRadius,
                                    style = strokeStyle
                                )
                            }
                        }

                        if (isSelected && !applyCensorEffects) {
                            val stemStart = Offset(boxCenter.x, boxTopLeft.y)
                            val stemEnd = Offset(boxCenter.x, boxTopLeft.y - stemLen)
                            drawLine(
                                color = borderColor,
                                start = stemStart,
                                end = stemEnd,
                                strokeWidth = stemStrokeWidth
                            )
                            drawCircle(
                                color = borderColor,
                                radius = stemCapRadius,
                                center = stemEnd
                            )
                        }
                    }
                }
            }

            // C. Live Freehand Brush Painting Overlay (flat translucent area fill, no centerline)
            if (isDrawMode && (pendingDrawStrokes.isNotEmpty() || activeDrawStrokePoints.isNotEmpty())) {
                val combinedStrokes = buildList(pendingDrawStrokes.size + 1) {
                    addAll(pendingDrawStrokes)
                    if (activeDrawStrokePoints.isNotEmpty()) {
                        add(
                            RegionBrushStroke(
                                points = activeDrawStrokePoints,
                                brushRadiusNorm = drawBrushRadiusNorm,
                                isEraser = isDrawEraserActive
                            )
                        )
                    }
                }
                val nativeCanvas = drawContext.canvas.nativeCanvas
                val layerCount = nativeCanvas.saveLayer(
                    0f,
                    0f,
                    size.width,
                    size.height,
                    liveLayerAlphaPaint
                )
                try {
                    val opaquePrimary = primaryColor.toArgb()
                    for (stroke in combinedStrokes) {
                        if (stroke.isFilledContour) {
                            if (!brushPathBuilder.buildSingleFrameContourPath(
                                    points = stroke.points,
                                    canvasWidth = size.width,
                                    canvasHeight = size.height,
                                    outFillPath = liveStrokePath
                                )
                            ) {
                                continue
                            }
                            liveBrushFillPaint.style = Paint.Style.FILL
                            liveBrushFillPaint.xfermode = srcXfermode
                            liveBrushFillPaint.color = opaquePrimary
                            nativeCanvas.drawPath(liveStrokePath, liveBrushFillPaint)
                        } else {
                            if (!brushPathBuilder.buildSingleFrameStrokePath(
                                    points = stroke.points,
                                    canvasWidth = size.width,
                                    canvasHeight = size.height,
                                    outStrokePath = liveStrokePath
                                )
                            ) {
                                continue
                            }
                            liveBrushFillPaint.style = Paint.Style.STROKE
                            liveBrushFillPaint.strokeWidth = brushPathBuilder.strokeDiameterPx(
                                brushRadiusNorm = stroke.brushRadiusNorm,
                                canvasWidth = size.width,
                                canvasHeight = size.height
                            )
                            if (stroke.isEraser) {
                                liveBrushFillPaint.xfermode = clearXfermode
                                liveBrushFillPaint.color = android.graphics.Color.TRANSPARENT
                            } else {
                                liveBrushFillPaint.xfermode = srcXfermode
                                liveBrushFillPaint.color = opaquePrimary
                            }
                            nativeCanvas.drawPath(liveStrokePath, liveBrushFillPaint)
                        }
                    }
                } finally {
                    liveBrushFillPaint.style = Paint.Style.STROKE
                    liveBrushFillPaint.xfermode = null
                    nativeCanvas.restoreToCount(layerCount)
                }
            }
        }
    }
}
