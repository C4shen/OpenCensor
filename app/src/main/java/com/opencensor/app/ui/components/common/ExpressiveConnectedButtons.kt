package com.opencensor.app.ui.components.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared Material 3 Expressive connected button segment with spring-animated inner corners
 * (`4.dp` joined inner radius morphing to `20.dp` pill when checked or `2.dp` / `20.dp` on press)
 * and smooth container/content color transitions.
 */
@Composable
fun ExpressiveConnectedSegment(
    checked: Boolean,
    onClick: () -> Unit,
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isRadioRole: Boolean = true,
    animateSize: Boolean = false,
    minHeight: Dp = 38.dp,
    pressedInnerRadius: Dp = 2.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
    checkedContainerColor: Color = MaterialTheme.colorScheme.primary,
    checkedContentColor: Color = MaterialTheme.colorScheme.onPrimary,
    uncheckedContainerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    uncheckedContentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    disabledContainerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.38f),
    disabledContentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Center,
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val isLeading = index == 0
    val isTrailing = index == count - 1

    val targetStartRadius = when {
        isLeading -> 20.dp
        isPressed -> pressedInnerRadius
        checked -> 20.dp
        else -> 4.dp
    }

    val targetEndRadius = when {
        isTrailing -> 20.dp
        isPressed -> pressedInnerRadius
        checked -> 20.dp
        else -> 4.dp
    }

    val startRadius by animateDpAsState(
        targetValue = targetStartRadius,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "connected_start_radius"
    )

    val endRadius by animateDpAsState(
        targetValue = targetEndRadius,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "connected_end_radius"
    )

    val containerColor by animateColorAsState(
        targetValue = when {
            !enabled -> disabledContainerColor
            checked -> checkedContainerColor
            else -> uncheckedContainerColor
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "connected_container_color"
    )

    val contentColor by animateColorAsState(
        targetValue = when {
            !enabled -> disabledContentColor
            checked -> checkedContentColor
            else -> uncheckedContentColor
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "connected_content_color"
    )

    val semanticsModifier = if (isRadioRole) {
        Modifier.semantics {
            role = Role.RadioButton
            selected = checked
        }
    } else {
        Modifier
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(
            topStart = startRadius,
            bottomStart = startRadius,
            topEnd = endRadius,
            bottomEnd = endRadius
        ),
        color = containerColor,
        contentColor = contentColor,
        interactionSource = interactionSource,
        modifier = modifier
            .heightIn(min = minHeight)
            .then(semanticsModifier)
    ) {
        val rowModifier = Modifier
            .let { base ->
                if (animateSize) {
                    base.animateContentSize(
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                } else {
                    base
                }
            }
            .padding(contentPadding)

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = horizontalArrangement,
            modifier = rowModifier,
            content = content
        )
    }
}

/**
 * Shared labeled row of Material 3 Expressive connected option pills used in settings dialogs.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun <T> SegmentedOptionRow(
    title: String,
    options: List<Pair<T, String>>,
    selectedOption: T?,
    onSelect: (T) -> Unit,
    compact: Boolean = false,
    smallLabel: Boolean = false
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
        ) {
            options.forEachIndexed { index, (option, label) ->
                val selected = selectedOption == option
                ExpressiveConnectedSegment(
                    checked = selected,
                    onClick = { onSelect(option) },
                    index = index,
                    count = options.size,
                    contentPadding = PaddingValues(
                        horizontal = if (compact) 4.dp else 8.dp,
                        vertical = 8.dp
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = label,
                        style = if (smallLabel) {
                            MaterialTheme.typography.labelSmall
                        } else {
                            MaterialTheme.typography.labelMedium
                        },
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
