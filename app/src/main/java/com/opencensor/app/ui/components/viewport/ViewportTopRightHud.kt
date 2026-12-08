package com.opencensor.app.ui.components.viewport

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import com.opencensor.app.data.model.RegionBrushMath
import java.util.Locale

@Composable
internal fun ViewportTopRightHud(
    isFullscreen: Boolean,
    hasMedia: Boolean,
    applyCensorEffects: Boolean,
    isPipetteActive: Boolean,
    isDrawMode: Boolean,
    isDrawEraserActive: Boolean,
    showOverlayControls: Boolean,
    zoomScale: Float,
    hasViewportTransform: Boolean,
    isTransformingViewport: Boolean,
    overlayPillAlpha: Float,
    hasSelectedPeople: Boolean,
    hasKeyframeHere: Boolean,
    canEditSelectedBrush: Boolean,
    canFollowObject: Boolean = false,
    isFollowingObject: Boolean = false,
    followObjectProgress: Float = 0f,
    isEditMode: Boolean,
    isSelectMode: Boolean,
    showBoundingBoxHighlights: Boolean,
    onResetZoom: () -> Unit,
    onToggleDrawEraser: () -> Unit,
    onFinishDrawMode: () -> Unit,
    onStartEditDrawBrush: (() -> Unit)?,
    onFollowObjectClick: (() -> Unit)? = null,
    onToggleKeyframeAtCurrentTime: (() -> Unit)?,
    onRequestDeleteSelectedFace: (() -> Unit)?,
    onToggleEditMode: (() -> Unit)?,
    onToggleSelectMode: (() -> Unit)?,
    onToggleHighlights: (() -> Unit)?,
    modifier: Modifier = Modifier,
    drawBrushRadiusNorm: Float = RegionBrushMath.DEFAULT_BRUSH_RADIUS_NORM,
    onDrawBrushRadiusChange: (Float) -> Unit = {}
) {
    val canShowTrackPills = isFullscreen && !applyCensorEffects && !isPipetteActive && !isDrawMode && hasMedia
    val showEditBrushPill = !applyCensorEffects &&
        !isPipetteActive &&
        !isDrawMode &&
        hasMedia &&
        canEditSelectedBrush &&
        !isFollowingObject &&
        onStartEditDrawBrush != null &&
        (showOverlayControls || isEditMode)
    val showFollowObjectPill = !applyCensorEffects &&
        !isPipetteActive &&
        !isDrawMode &&
        hasMedia &&
        (canFollowObject || isFollowingObject) &&
        onFollowObjectClick != null &&
        (showOverlayControls || isEditMode || isFollowingObject)
    val showKeyframeTogglePill = canShowTrackPills &&
        hasSelectedPeople &&
        onToggleKeyframeAtCurrentTime != null &&
        (showOverlayControls || isEditMode)
    val showDeleteFacePill = canShowTrackPills &&
        hasSelectedPeople &&
        onRequestDeleteSelectedFace != null &&
        (showOverlayControls || isEditMode)
    val showEditButton = canShowTrackPills &&
        onToggleEditMode != null &&
        (showOverlayControls || isEditMode)
    val showSelectButton = isFullscreen &&
        applyCensorEffects &&
        !isPipetteActive &&
        !isDrawMode &&
        onToggleSelectMode != null &&
        hasMedia &&
        (showOverlayControls || isSelectMode)
    val showOutlineToggle = showOverlayControls &&
        !isPipetteActive &&
        !isDrawMode &&
        onToggleHighlights != null &&
        hasMedia

    if (!isDrawMode &&
        !hasViewportTransform &&
        !showFollowObjectPill &&
        !showEditBrushPill &&
        !showKeyframeTogglePill &&
        !showDeleteFacePill &&
        !showEditButton &&
        !showSelectButton &&
        !showOutlineToggle
    ) {
        return
    }

    if (isDrawMode) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .fillMaxWidth()
                .then(
                    if (isFullscreen) {
                        Modifier.windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                        )
                    } else {
                        Modifier
                    }
                )
                .padding(8.dp)
        ) {
            if (hasViewportTransform) {
                ZoomResetHudPill(
                    zoomScale = zoomScale,
                    isTransformingViewport = isTransformingViewport,
                    onResetZoom = onResetZoom
                )
            }
            BrushSizeSliderPill(
                brushRadiusNorm = drawBrushRadiusNorm,
                onBrushRadiusChange = onDrawBrushRadiusChange,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .widthIn(min = 112.dp, max = 180.dp)
            )
            ViewportHudPill(
                label = stringResource(R.string.btn_eraser),
                painter = painterResource(R.drawable.ic_eraser),
                containerColor = if (isDrawEraserActive) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.96f)
                } else {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.94f)
                },
                contentColor = if (isDrawEraserActive) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
                alpha = 1f,
                onClick = onToggleDrawEraser
            )
            ViewportHudPill(
                label = stringResource(R.string.btn_finish_draw),
                icon = Icons.Default.Check,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                alpha = 1f,
                onClick = onFinishDrawMode
            )
        }
        return
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .then(
                if (isFullscreen) {
                    Modifier.windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)
                    )
                } else {
                    Modifier
                }
            )
            .padding(8.dp)
            .horizontalScroll(rememberScrollState())
    ) {
        if (hasViewportTransform) {
            ZoomResetHudPill(
                zoomScale = zoomScale,
                isTransformingViewport = isTransformingViewport,
                onResetZoom = onResetZoom
            )
        }

        if (showFollowObjectPill) {
            FollowObjectHudPill(
                isFollowing = isFollowingObject,
                progress = followObjectProgress,
                alpha = if (isFollowingObject) 1f else overlayPillAlpha,
                onClick = onFollowObjectClick!!
            )
        }

        if (showEditBrushPill) {
            ViewportHudPill(
                label = stringResource(R.string.btn_edit_draw_brush),
                icon = Icons.Default.Brush,
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.94f),
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                alpha = overlayPillAlpha,
                onClick = onStartEditDrawBrush!!
            )
        }

        if (showKeyframeTogglePill) {
            ViewportHudPill(
                label = if (hasKeyframeHere) {
                    stringResource(R.string.keyframe_delete)
                } else {
                    stringResource(R.string.keyframe_set)
                },
                icon = if (hasKeyframeHere) Icons.Default.DeleteOutline else Icons.Default.AddCircleOutline,
                containerColor = if (hasKeyframeHere) {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f)
                } else {
                    Color.Black.copy(alpha = 0.56f)
                },
                contentColor = if (hasKeyframeHere) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    Color.White
                },
                alpha = overlayPillAlpha,
                onClick = onToggleKeyframeAtCurrentTime!!
            )
        }

        if (showDeleteFacePill) {
            ViewportHudPill(
                label = stringResource(R.string.btn_delete_region_track),
                icon = Icons.Default.DeleteOutline,
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                alpha = overlayPillAlpha,
                onClick = onRequestDeleteSelectedFace!!
            )
        }

        if (showEditButton) {
            ViewportModePill(
                isActive = isEditMode,
                isTransformingViewport = isTransformingViewport,
                overlayPillAlpha = overlayPillAlpha,
                onClick = onToggleEditMode!!
            )
        }

        if (showSelectButton) {
            ViewportModePill(
                isActive = isSelectMode,
                isTransformingViewport = isTransformingViewport,
                overlayPillAlpha = overlayPillAlpha,
                onClick = onToggleSelectMode!!
            )
        }

        if (showOutlineToggle) {
            ViewportHudPill(
                label = stringResource(R.string.outlines),
                icon = if (showBoundingBoxHighlights) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                containerColor = Color.Black.copy(alpha = 0.56f),
                contentColor = Color.White,
                alpha = overlayPillAlpha,
                onClick = onToggleHighlights!!
            )
        }
    }
}

@Composable
private fun BrushSizeSliderPill(
    brushRadiusNorm: Float,
    onBrushRadiusChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val brushSizeLabel = stringResource(R.string.draw_brush_size)
    val fraction = ((brushRadiusNorm - RegionBrushMath.MIN_BRUSH_RADIUS_NORM) /
        (RegionBrushMath.MAX_BRUSH_RADIUS_NORM - RegionBrushMath.MIN_BRUSH_RADIUS_NORM))
        .coerceIn(0f, 1f)
    val tipSize = 5.dp + (11.dp * fraction)

    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shadowElevation = 2.dp,
        modifier = modifier.height(30.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(start = 7.dp, end = 8.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                Box(
                    modifier = Modifier
                        .size(tipSize)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 24.dp) {
                Slider(
                    value = brushRadiusNorm,
                    onValueChange = onBrushRadiusChange,
                    valueRange = RegionBrushMath.MIN_BRUSH_RADIUS_NORM..RegionBrushMath.MAX_BRUSH_RADIUS_NORM,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.25f)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .semantics { contentDescription = brushSizeLabel }
                )
            }
        }
    }
}

@Composable
private fun ViewportModePill(
    isActive: Boolean,
    isTransformingViewport: Boolean,
    overlayPillAlpha: Float,
    onClick: () -> Unit
) {
    ViewportHudPill(
        label = stringResource(R.string.select_people),
        icon = Icons.Default.TouchApp,
        containerColor = if (isActive) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f)
        } else {
            Color.Black.copy(alpha = 0.56f)
        },
        contentColor = if (isActive) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            Color.White
        },
        alpha = if (isActive) {
            if (isTransformingViewport) 0.15f else 1f
        } else {
            overlayPillAlpha
        },
        onClick = onClick
    )
}

@Composable
private fun FollowObjectHudPill(
    isFollowing: Boolean,
    progress: Float,
    alpha: Float,
    onClick: () -> Unit
) {
    val pct = (progress.coerceIn(0f, 1f) * 100f).toInt()
    val containerColor = if (isFollowing) {
        MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.96f)
    } else {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f)
    }
    val contentColor = if (isFollowing) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val label = if (isFollowing) {
        stringResource(R.string.btn_follow_object_progress, pct)
    } else {
        stringResource(R.string.btn_follow_object)
    }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier.graphicsLayer { this.alpha = alpha }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            if (isFollowing) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = contentColor,
                    modifier = Modifier.size(13.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Default.CenterFocusStrong,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ZoomResetHudPill(
    zoomScale: Float,
    isTransformingViewport: Boolean,
    onResetZoom: () -> Unit
) {
    Surface(
        onClick = onResetZoom,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f),
        shape = CircleShape,
        shadowElevation = 4.dp,
        modifier = Modifier.graphicsLayer {
            alpha = if (isTransformingViewport) 0.25f else 1f
        }
    ) {
        Text(
            text = String.format(Locale.US, "%.1fx • %s", zoomScale, stringResource(R.string.reset_zoom)),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun ViewportHudPill(
    label: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    alpha: Float,
    onClick: () -> Unit
) {
    ViewportHudPill(
        label = label,
        painter = rememberVectorPainter(icon),
        containerColor = containerColor,
        contentColor = contentColor,
        alpha = alpha,
        onClick = onClick
    )
}

@Composable
private fun ViewportHudPill(
    label: String,
    painter: Painter,
    containerColor: Color,
    contentColor: Color,
    alpha: Float,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier.graphicsLayer { this.alpha = alpha }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Icon(
                painter = painter,
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
