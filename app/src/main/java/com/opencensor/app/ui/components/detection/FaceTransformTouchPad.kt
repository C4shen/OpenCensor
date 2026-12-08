package com.opencensor.app.ui.components.detection

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Interactive trackpad supporting single/two-finger drag translation and auto-locked two-finger
 * twist-to-rotate vs local-axis pinch scaling (width, height, or uniform).
 */
@Composable
internal fun FaceTransformTouchPad(
    selectedPersonId: Int,
    onTransformGestureStart: () -> Unit,
    onTransformGestureEnd: () -> Unit,
    onTransformSelectedFace: (
        dxNorm: Float,
        dyNorm: Float,
        scaleX: Float,
        scaleY: Float,
        dRotationDeg: Float
    ) -> Unit,
    modifier: Modifier = Modifier,
    currentRotationDegrees: Float = 0f
) {
    val latestOnTransform by rememberUpdatedState(onTransformSelectedFace)
    val latestOnTransformStart by rememberUpdatedState(onTransformGestureStart)
    val latestOnTransformEnd by rememberUpdatedState(onTransformGestureEnd)
    val latestRotationDeg by rememberUpdatedState(currentRotationDegrees)

    var activeTwoFingerMode by remember(selectedPersonId) {
        mutableStateOf(TwoFingerLockMode.UNDECIDED)
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(
            width = 1.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
        ),
        modifier = modifier
            .fillMaxHeight()
            .aspectRatio(1f, matchHeightConstraintsFirst = true)
            .pointerInput(selectedPersonId) {
                val intentTracker = TwoFingerIntentTracker()
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var gestureStarted = false
                    intentTracker.reset()
                    var activePairIds: Pair<PointerId, PointerId>? = null
                    try {
                        do {
                            val event = awaitPointerEvent()
                            val pressedChanges = event.changes.filter { it.pressed }
                            val pan = event.calculatePan()

                            var step = TransformStep(1f, 1f, 0f, TwoFingerLockMode.UNDECIDED)
                            if (pressedChanges.size >= 2) {
                                val c0 = pressedChanges[0]
                                val c1 = pressedChanges[1]
                                val pairIds = c0.id to c1.id
                                if (activePairIds != pairIds) {
                                    activePairIds = pairIds
                                    intentTracker.reset()
                                } else {
                                    step = intentTracker.step(
                                        prevP0 = c0.previousPosition,
                                        prevP1 = c1.previousPosition,
                                        currP0 = c0.position,
                                        currP1 = c1.position,
                                        boxRotationDeg = latestRotationDeg
                                    )
                                }
                                activeTwoFingerMode = step.lockedMode
                            } else {
                                if (activePairIds != null) {
                                    activePairIds = null
                                    intentTracker.reset()
                                    activeTwoFingerMode = TwoFingerLockMode.UNDECIDED
                                }
                            }

                            if (pan != Offset.Zero ||
                                step.scaleX != 1f ||
                                step.scaleY != 1f ||
                                step.dRotationDeg != 0f
                            ) {
                                if (!gestureStarted) {
                                    gestureStarted = true
                                    latestOnTransformStart()
                                }
                                val padW = size.width.coerceAtLeast(1).toFloat()
                                val padH = size.height.coerceAtLeast(1).toFloat()
                                latestOnTransform(
                                    pan.x / padW,
                                    pan.y / padH,
                                    step.scaleX,
                                    step.scaleY,
                                    step.dRotationDeg
                                )

                                event.changes.forEach { change ->
                                    if (change.positionChanged()) {
                                        change.consume()
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        activeTwoFingerMode = TwoFingerLockMode.UNDECIDED
                        intentTracker.reset()
                        if (gestureStarted) {
                            latestOnTransformEnd()
                        }
                    }
                }
            }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.OpenWith,
                    contentDescription = stringResource(R.string.transform_pad_hint),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.transform_pad_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    textAlign = TextAlign.Center
                )
            }

            // Live locked gesture badge during two-finger twist or pinch
            AnimatedVisibility(
                visible = activeTwoFingerMode != TwoFingerLockMode.UNDECIDED,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
            ) {
                val modeText = when (activeTwoFingerMode) {
                    TwoFingerLockMode.ROTATE -> stringResource(
                        R.string.transform_mode_rotate,
                        currentRotationDegrees.roundToInt()
                    )
                    TwoFingerLockMode.SCALE_WIDTH -> stringResource(R.string.transform_mode_width)
                    TwoFingerLockMode.SCALE_HEIGHT -> stringResource(R.string.transform_mode_height)
                    TwoFingerLockMode.SCALE_UNIFORM -> stringResource(R.string.transform_mode_uniform)
                    TwoFingerLockMode.UNDECIDED -> ""
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
                ) {
                    Text(
                        text = modeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Quick rotation reset chip whenever the selected box is rotated
            AnimatedVisibility(
                visible = abs(currentRotationDegrees) >= 0.5f,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f),
                    onClick = {
                        latestOnTransformStart()
                        latestOnTransform(0f, 0f, 1f, 1f, -latestRotationDeg)
                        latestOnTransformEnd()
                    }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.RotateLeft,
                            contentDescription = stringResource(R.string.transform_reset_rotation),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "${currentRotationDegrees.roundToInt()}°",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
