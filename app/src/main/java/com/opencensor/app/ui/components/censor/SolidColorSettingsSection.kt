package com.opencensor.app.ui.components.censor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.opencensor.app.R
import java.util.Locale

private val SOLID_COLOR_SWATCHES = listOf(
    0xFF000000.toInt() to R.string.color_black,
    0xFFFFFFFF.toInt() to R.string.color_white,
    0xFF2B2930.toInt() to R.string.color_charcoal,
    0xFF9E9E9E.toInt() to R.string.color_gray,
    0xFFD32F2F.toInt() to R.string.color_crimson,
    0xFFF57C00.toInt() to R.string.color_orange,
    0xFFFBC02D.toInt() to R.string.color_amber,
    0xFF388E3C.toInt() to R.string.color_green,
    0xFF1976D2.toInt() to R.string.color_blue,
    0xFF7B1FA2.toInt() to R.string.color_purple
)

private val RAINBOW_SWEEP_BRUSH = Brush.sweepGradient(
    listOf(
        Color.Red,
        Color.Yellow,
        Color.Green,
        Color.Cyan,
        Color.Blue,
        Color.Magenta,
        Color.Red
    )
)

@Composable
internal fun SolidColorSettingsSection(
    commonColorArgb: Int?,
    enabled: Boolean,
    isPipetteActive: Boolean,
    onTogglePipette: () -> Unit,
    onOpenColorPicker: () -> Unit,
    onSolidColorChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val isCustomColorSelected = commonColorArgb != null &&
        SOLID_COLOR_SWATCHES.none { it.first == commonColorArgb }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.solid_color_fill),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                shape = CircleShape
            ) {
                Text(
                    text = if (commonColorArgb != null) {
                        String.format(Locale.US, "#%06X", commonColorArgb and 0xFFFFFF)
                    } else {
                        stringResource(R.string.mixed_values)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 2.dp)
        ) {
            // Custom Color Picker Button (shows active custom color when non-preset)
            val customSelectedColor = commonColorArgb?.takeIf { isCustomColorSelected }
            val pickerBg = if (customSelectedColor != null) {
                Color(customSelectedColor)
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            }
            val pickerIconTint = if (customSelectedColor != null) {
                if (ColorUtils.calculateLuminance(customSelectedColor) > 0.5) Color.Black else Color.White
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            val primaryColor = MaterialTheme.colorScheme.primary
            val pickerBorderBrush = remember(isCustomColorSelected, primaryColor) {
                if (isCustomColorSelected) SolidColor(primaryColor) else RAINBOW_SWEEP_BRUSH
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(pickerBg)
                    .border(
                        width = if (isCustomColorSelected) 3.dp else 2.dp,
                        brush = pickerBorderBrush,
                        shape = CircleShape
                    )
                    .clickable(enabled = enabled, onClick = onOpenColorPicker)
            ) {
                Icon(
                    imageVector = Icons.Default.Palette,
                    contentDescription = stringResource(R.string.color_picker_desc),
                    tint = pickerIconTint,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Video Frame Color Pipette (Eyedropper) Toggle Button
            FilledTonalIconButton(
                onClick = onTogglePipette,
                enabled = enabled,
                shape = CircleShape,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (isPipetteActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    contentColor = if (isPipetteActive) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    }
                ),
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Colorize,
                    contentDescription = stringResource(R.string.color_pipette_desc),
                    modifier = Modifier.size(18.dp)
                )
            }

            // Preset Color Swatches
            SOLID_COLOR_SWATCHES.forEach { (argb, nameRes) ->
                val isSelectedColor = commonColorArgb == argb
                val colorName = stringResource(nameRes)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(
                            width = if (isSelectedColor) 3.dp else 1.dp,
                            color = if (isSelectedColor) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            },
                            shape = CircleShape
                        )
                        .semantics {
                            contentDescription = colorName
                            role = Role.RadioButton
                            selected = isSelectedColor
                        }
                        .clickable(enabled = enabled) {
                            onSolidColorChange(argb)
                        }
                ) {
                    if (isSelectedColor) {
                        val checkTint = if (ColorUtils.calculateLuminance(argb) > 0.5) {
                            Color.Black
                        } else {
                            Color.White
                        }
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = checkTint,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
