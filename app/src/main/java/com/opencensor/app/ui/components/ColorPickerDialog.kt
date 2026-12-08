package com.opencensor.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import java.util.Locale

private val HUE_SPECTRUM_COLORS = listOf(
    Color.Red,
    Color.Yellow,
    Color.Green,
    Color.Cyan,
    Color.Blue,
    Color.Magenta,
    Color.Red
)

@Stable
private class ColorPickerState(initialColorArgb: Int) {
    private val hsvBuffer = FloatArray(3).also {
        android.graphics.Color.colorToHSV(initialColorArgb, it)
    }

    var hue by mutableFloatStateOf(hsvBuffer[0])
        private set
    var saturation by mutableFloatStateOf(hsvBuffer[1])
        private set
    var value by mutableFloatStateOf(hsvBuffer[2])
        private set
    var hexInput by mutableStateOf(String.format(Locale.US, "%06X", initialColorArgb and 0xFFFFFF))
        private set

    val currentArgb: Int
        get() {
            hsvBuffer[0] = hue
            hsvBuffer[1] = saturation
            hsvBuffer[2] = value
            return android.graphics.Color.HSVToColor(hsvBuffer)
        }

    fun updateSv(newSaturation: Float, newValue: Float) {
        saturation = newSaturation.coerceIn(0f, 1f)
        value = newValue.coerceIn(0f, 1f)
        syncHexFromHsv()
    }

    fun updateHue(newHue: Float) {
        hue = newHue.coerceIn(0f, 360f)
        syncHexFromHsv()
    }

    fun updateHex(raw: String) {
        val filtered = raw.uppercase(Locale.US)
            .filter { it in '0'..'9' || it in 'A'..'F' }
            .take(6)
        hexInput = filtered
        if (filtered.length == 6) {
            val parsedRgb = filtered.toIntOrNull(16) ?: return
            val fullArgb = 0xFF000000.toInt() or parsedRgb
            android.graphics.Color.colorToHSV(fullArgb, hsvBuffer)
            hue = hsvBuffer[0]
            saturation = hsvBuffer[1]
            value = hsvBuffer[2]
        }
    }

    private fun syncHexFromHsv() {
        hexInput = String.format(Locale.US, "%06X", currentArgb and 0xFFFFFF)
    }
}

/**
 * Material 3 exact HSV + Hex color picker dialog.
 * Allows selecting any 24-bit color via an interactive Saturation/Value plane,
 * Hue spectrum bar, or direct 6-digit `#RRGGBB` hex input.
 */
@Composable
fun ColorPickerDialog(
    initialColorArgb: Int,
    onDismiss: () -> Unit,
    onColorSelected: (Int) -> Unit
) {
    val state = remember(initialColorArgb) { ColorPickerState(initialColorArgb) }
    val focusManager = LocalFocusManager.current

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.color_picker_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                SaturationValuePlane(
                    hue = state.hue,
                    saturation = state.saturation,
                    value = state.value,
                    currentArgb = state.currentArgb,
                    onUpdateSv = state::updateSv
                )

                HueSpectrumBar(
                    hue = state.hue,
                    onUpdateHue = state::updateHue
                )

                // Live Color Preview + Editable Hex Field
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color(state.currentArgb))
                            .border(
                                width = 2.dp,
                                color = MaterialTheme.colorScheme.outline,
                                shape = CircleShape
                            )
                    )

                    OutlinedTextField(
                        value = state.hexInput,
                        onValueChange = state::updateHex,
                        label = { Text(stringResource(R.string.hex_color_label)) },
                        prefix = {
                            Text(
                                text = "#",
                                style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace)
                            )
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        ),
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { focusManager.clearFocus() }
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(2.dp))
            }
        },
        confirmButton = {
            Button(
                shape = CircleShape,
                onClick = { onColorSelected(state.currentArgb) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun SaturationValuePlane(
    hue: Float,
    saturation: Float,
    value: Float,
    currentArgb: Int,
    onUpdateSv: (Float, Float) -> Unit
) {
    val latestOnUpdateSv by rememberUpdatedState(onUpdateSv)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(176.dp)
            .clip(MaterialTheme.shapes.medium)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = MaterialTheme.shapes.medium
            )
            .pointerDragPosition { pos, bounds ->
                val w = bounds.width.toFloat().coerceAtLeast(1f)
                val h = bounds.height.toFloat().coerceAtLeast(1f)
                latestOnUpdateSv(
                    (pos.x / w).coerceIn(0f, 1f),
                    (1f - (pos.y / h)).coerceIn(0f, 1f)
                )
            }
            .drawWithCache {
                val whiteBrush = Brush.horizontalGradient(
                    colors = listOf(Color.White, Color.Transparent),
                    endX = size.width
                )
                val blackBrush = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black),
                    endY = size.height
                )
                val outerStroke = Stroke(width = 1.dp.toPx())
                val innerStroke = Stroke(width = 2.5.dp.toPx())
                val radius = 10.dp.toPx()
                val outerRadius = radius + 1.5.dp.toPx()

                onDrawBehind {
                    drawRect(color = Color.hsv(hue, 1f, 1f))
                    drawRect(brush = whiteBrush)
                    drawRect(brush = blackBrush)

                    val center = Offset(saturation * size.width, (1f - value) * size.height)
                    drawCircle(color = Color(currentArgb), radius = radius, center = center)
                    drawCircle(color = Color.White, radius = radius, center = center, style = innerStroke)
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.55f),
                        radius = outerRadius,
                        center = center,
                        style = outerStroke
                    )
                }
            }
    )
}

@Composable
private fun HueSpectrumBar(
    hue: Float,
    onUpdateHue: (Float) -> Unit
) {
    val latestOnUpdateHue by rememberUpdatedState(onUpdateHue)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .clip(CircleShape)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = CircleShape
            )
            .pointerDragPosition { pos, bounds ->
                val w = bounds.width.toFloat().coerceAtLeast(1f)
                latestOnUpdateHue(((pos.x / w).coerceIn(0f, 1f) * 360f).coerceIn(0f, 360f))
            }
            .drawWithCache {
                val hueBrush = Brush.horizontalGradient(
                    colors = HUE_SPECTRUM_COLORS,
                    endX = size.width
                )
                val outerStroke = Stroke(width = 1.dp.toPx())
                val innerStroke = Stroke(width = 2.5.dp.toPx())
                val thumbRadius = size.height * 0.42f
                val usableWidth = (size.width - thumbRadius * 2f).coerceAtLeast(1f)
                val thumbY = size.height * 0.5f

                onDrawBehind {
                    drawRect(brush = hueBrush)

                    val thumbX = thumbRadius + (hue / 360f).coerceIn(0f, 1f) * usableWidth
                    val center = Offset(thumbX, thumbY)
                    drawCircle(color = Color.hsv(hue, 1f, 1f), radius = thumbRadius, center = center)
                    drawCircle(color = Color.White, radius = thumbRadius, center = center, style = innerStroke)
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.45f),
                        radius = thumbRadius + 1.dp.toPx(),
                        center = center,
                        style = outerStroke
                    )
                }
            }
    )
}

private fun Modifier.pointerDragPosition(
    onDragPosition: (Offset, IntSize) -> Unit
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        onDragPosition(down.position, size)
        do {
            val event = awaitPointerEvent()
            val active = event.changes.firstOrNull { it.pressed }
            if (active != null) {
                active.consume()
                onDragPosition(active.position, size)
            }
        } while (event.changes.any { it.pressed })
    }
}
