package com.opencensor.app.ui.components.common

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.domain.detector.FaceThumbnail
import com.opencensor.app.ui.components.ExpressiveStarLoadingIndicator

/**
 * Shared borderless Material 3 Expressive dock rendered directly on top of editor bottom sheets
 * (`FaceDetectionKeyframePanel` and `CensorSettingsPanel`):
 * - Compact `32.dp` header row: `"Faces"` + count badge on the left, step-specific action pills on the right.
 * - Full-width `44.dp` circular avatar carousel (or dashed placeholder when empty) directly beneath.
 *   When [onDeleteFaceTrack] is provided, selected avatars show a corner delete badge and long-pressing
 *   any avatar invokes [onDeleteFaceTrack].
 */
@Composable
fun FacesDockSection(
    personTracks: List<PersonTrack>,
    faceThumbnails: Map<Int, FaceThumbnail>,
    selectedPersonIds: Set<Int>,
    onSelectFaceTrack: (PersonTrack) -> Unit,
    modifier: Modifier = Modifier,
    onDeleteFaceTrack: ((PersonTrack) -> Unit)? = null,
    showMultiSelectBadges: Boolean = false,
    emptyHintText: String = stringResource(R.string.no_areas_tracked_inline),
    title: String = stringResource(R.string.detected_areas_header),
    emptyIcon: ImageVector = Icons.Default.CropFree,
    deleteAccessibilityLabel: String = stringResource(R.string.btn_delete_region_track),
    compactEmptyPlaceholder: Boolean = true,
    headerActions: @Composable RowScope.() -> Unit = {}
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                val selectedInDockCount = remember(personTracks, selectedPersonIds) {
                    personTracks.count { it.personId in selectedPersonIds }
                }
                val countLabel = if (showMultiSelectBadges && personTracks.isNotEmpty()) {
                    "$selectedInDockCount/${personTracks.size}"
                } else {
                    personTracks.size.toString()
                }
                Surface(
                    shape = CircleShape,
                    color = if (showMultiSelectBadges && selectedInDockCount > 0) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    contentColor = if (showMultiSelectBadges && selectedInDockCount > 0) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    }
                ) {
                    Text(
                        text = countLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.End),
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                content = headerActions
            )
        }

        Spacer(Modifier.height(8.dp))

        if (personTracks.isEmpty()) {
            EmptyFacesPlaceholderRow(
                hintText = emptyHintText,
                emptyIcon = emptyIcon,
                compact = compactEmptyPlaceholder
            )
        } else {
            LazyRow(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .selectableGroup()
            ) {
                items(personTracks, key = { it.personId }) { track ->
                    val isSelected = track.personId in selectedPersonIds
                    FaceAvatarCircleItem(
                        track = track,
                        thumbnail = faceThumbnails[track.personId],
                        isSelected = isSelected,
                        showCheckBadge = showMultiSelectBadges && isSelected,
                        deleteAccessibilityLabel = deleteAccessibilityLabel,
                        onClick = { onSelectFaceTrack(track) },
                        onDelete = onDeleteFaceTrack?.let { deleteHandler -> { deleteHandler(track) } }
                    )
                }
            }
        }
    }
}

/**
 * Compact `32.dp` pill button for the [FacesDockSection] header, matching the viewport overlay
 * pill proportions used across the editor.
 */
@Composable
fun FacesHeaderPillButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    accessibilityLabel: String? = null,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer
) {
    val resolvedContainer = if (enabled || isLoading) {
        containerColor
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f)
    }
    val resolvedContent = if (enabled || isLoading) {
        contentColor
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = resolvedContainer,
        contentColor = resolvedContent,
        modifier = modifier
            .height(32.dp)
            .let { base ->
                if (accessibilityLabel != null) {
                    base.semantics { contentDescription = accessibilityLabel }
                } else {
                    base
                }
            }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            if (isLoading) {
                ExpressiveStarLoadingIndicator(
                    size = 14.dp,
                    color = resolvedContent
                )
            } else {
                AnimatedContent(
                    targetState = icon,
                    transitionSpec = {
                        (fadeIn(tween(160)) + scaleIn(initialScale = 0.72f, animationSpec = tween(180)))
                            .togetherWith(
                                fadeOut(tween(120)) + scaleOut(targetScale = 0.72f, animationSpec = tween(120))
                            )
                    },
                    label = "pillIcon"
                ) { targetIcon ->
                    Icon(
                        imageVector = targetIcon,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            Spacer(Modifier.width(5.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isLoading) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun EmptyFacesPlaceholderRow(
    hintText: String,
    emptyIcon: ImageVector = Icons.Default.Face,
    compact: Boolean = false
) {
    val strokeColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    val rowHeight = if (compact) 34.dp else 48.dp
    val avatarSize = if (compact) 30.dp else 44.dp
    val iconSize = if (compact) 15.dp else 20.dp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(avatarSize)
        ) {
            val dashedEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f) }
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    color = strokeColor,
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = dashedEffect
                    )
                )
            }
            Icon(
                imageVector = emptyIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(iconSize)
            )
        }

        Text(
            text = hintText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FaceAvatarCircleItem(
    track: PersonTrack,
    thumbnail: FaceThumbnail?,
    isSelected: Boolean,
    showCheckBadge: Boolean,
    deleteAccessibilityLabel: String,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val haptics = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        targetValue = if (isSelected) 1.06f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "faceAvatarScale"
    )
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }
    val borderWidth = if (isSelected) 2.5.dp else 1.dp

    Box(
        modifier = Modifier
            .size(44.dp)
            .semantics { selected = isSelected }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .border(width = borderWidth, color = borderColor, shape = CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onDelete?.let { deleteAction ->
                        {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            deleteAction()
                        }
                    }
                )
        ) {
            val bmp = thumbnail?.bitmap
            if (bmp != null && !bmp.isRecycled) {
                val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                Image(
                    bitmap = imageBitmap,
                    contentDescription = track.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = track.label,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        if (showCheckBadge) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .border(1.5.dp, MaterialTheme.colorScheme.surfaceContainer, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(10.dp)
                )
            }
        } else if (isSelected && onDelete != null) {
            Box(
                contentAlignment = Alignment.TopEnd,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDelete)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error)
                        .border(1.5.dp, MaterialTheme.colorScheme.surfaceContainer, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = deleteAccessibilityLabel,
                        tint = MaterialTheme.colorScheme.onError,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
        }
    }
}
