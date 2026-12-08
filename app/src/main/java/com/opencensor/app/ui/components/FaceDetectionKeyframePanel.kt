package com.opencensor.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionShape
import com.opencensor.app.ui.components.common.FacesHeaderPillButton
import com.opencensor.app.ui.components.detection.FaceTransformTouchPad

private data class HeaderDropdownOption<T>(
    val value: T,
    val labelRes: Int,
    val icon: ImageVector
)

@Composable
internal fun DetectionDockHeaderActions(
    durationMs: Long,
    isAnalyzing: Boolean,
    analysisProgress: Float,
    isDrawingRegion: Boolean = false,
    onOpenRecognizeFacesDialog: () -> Unit,
    onAddRegion: (RegionShape) -> Unit
) {
    val safeAnalysisProgress by animateFloatAsState(
        targetValue = if (isAnalyzing) analysisProgress.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = if (isAnalyzing) 110 else 0, easing = LinearEasing),
        label = "detectionProgressSmooth"
    )
    val canInteract = durationMs > 0L && !isAnalyzing && !isDrawingRegion

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        FacesHeaderPillButton(
            text = if (isAnalyzing) {
                "${(safeAnalysisProgress * 100).toInt()}%"
            } else {
                stringResource(R.string.btn_recognize_faces)
            },
            icon = Icons.Default.CenterFocusStrong,
            onClick = onOpenRecognizeFacesDialog,
            enabled = canInteract,
            isLoading = isAnalyzing,
            accessibilityLabel = stringResource(R.string.btn_recognize_faces),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        )

        HeaderDropdownPillButton(
            text = stringResource(R.string.btn_add_region),
            accessibilityLabel = stringResource(R.string.btn_add_region),
            closedIcon = Icons.Default.Add,
            enabled = canInteract,
            defaultContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            defaultContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            expandedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            expandedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            options = listOf(
                HeaderDropdownOption(RegionShape.ELLIPSE, R.string.region_shape_circle, Icons.Default.Circle),
                HeaderDropdownOption(RegionShape.RECTANGLE, R.string.region_shape_rectangle, Icons.Default.CropSquare),
                HeaderDropdownOption(RegionShape.FREEHAND, R.string.region_shape_draw, Icons.Default.Brush)
            ),
            onSelectOption = onAddRegion
        )
    }
}

@Composable
private fun <T> HeaderDropdownPillButton(
    text: String,
    accessibilityLabel: String,
    closedIcon: ImageVector,
    enabled: Boolean,
    defaultContainerColor: Color,
    defaultContentColor: Color,
    expandedContainerColor: Color,
    expandedContentColor: Color,
    options: List<HeaderDropdownOption<T>>,
    onSelectOption: (T) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Box {
        FacesHeaderPillButton(
            text = text,
            icon = if (menuExpanded) Icons.Default.KeyboardArrowDown else closedIcon,
            onClick = { if (enabled) menuExpanded = !menuExpanded },
            enabled = enabled,
            isLoading = false,
            accessibilityLabel = accessibilityLabel,
            containerColor = if (menuExpanded) expandedContainerColor else defaultContainerColor,
            contentColor = if (menuExpanded) expandedContentColor else defaultContentColor
        )

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            offset = DpOffset(0.dp, 6.dp),
            shape = RoundedCornerShape(20.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 3.dp,
            shadowElevation = 6.dp
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(option.labelRes),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = option.icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    onClick = {
                        menuExpanded = false
                        onSelectOption(option.value)
                    }
                )
            }
        }
    }
}

@Composable
internal fun FaceDetectionBody(
    isAnalyzing: Boolean,
    selectedTrack: PersonTrack?,
    onTransformGestureStart: () -> Unit,
    onTransformGestureEnd: () -> Unit,
    onTransformSelectedFace: (dxNorm: Float, dyNorm: Float, scaleX: Float, scaleY: Float, dRotationDeg: Float) -> Unit,
    modifier: Modifier = Modifier,
    currentRotationDegrees: Float = 0f,
    isDrawingRegion: Boolean = false
) {
    if (isDrawingRegion) {
        Spacer(modifier = modifier)
    } else if (selectedTrack == null) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier.padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            if (!isAnalyzing) {
                Text(
                    text = stringResource(R.string.face_detection_prompt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    } else {
        Column(modifier = modifier) {
            Spacer(Modifier.height(10.dp))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
            ) {
                FaceTransformTouchPad(
                    selectedPersonId = selectedTrack.personId,
                    currentRotationDegrees = currentRotationDegrees,
                    onTransformGestureStart = onTransformGestureStart,
                    onTransformGestureEnd = onTransformGestureEnd,
                    onTransformSelectedFace = onTransformSelectedFace
                )
            }
        }
    }
}
