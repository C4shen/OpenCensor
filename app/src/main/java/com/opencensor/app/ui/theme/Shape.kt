package com.opencensor.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Material 3 Expressive Shape scale for OpenCensor.
 * - extraSmall: 4dp (menus, subtle tags)
 * - small: 8dp (cards, text fields, chips)
 * - medium: 12dp (dialogs, cards)
 * - large: 16dp (menus, modal sheets)
 * - extraLarge: 28dp (dialogs, bottom panels)
 */
val OpenCensorShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp)
)
