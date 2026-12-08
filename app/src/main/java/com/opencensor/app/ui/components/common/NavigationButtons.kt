package com.opencensor.app.ui.components.common

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import kotlin.math.roundToInt

/**
 * Unified top bar metrics aligned on the Material 3 8dp/4dp spacing grid so every page
 * shares identical outer margins, bar height, control heights, and slot gaps.
 */
object TopBarDefaults {
    val BarHeight = 56.dp
    val HorizontalPadding = 12.dp
    val SlotGap = 8.dp
    val ActionHeight = 38.dp
    val PillContentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
}

/**
 * Material 3 motion easing curves and horizontal shared-axis transition builder for
 * sequential editor steps (`Landing -> Face Detection -> Censor & Export`).
 */
object EditorMotion {
    val Emphasized = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

    fun sharedAxisX(
        forward: Boolean,
        slideFraction: Float = 0.14f,
        slideDurationMs: Int = 340,
        clip: Boolean = true
    ): ContentTransform {
        val dir = if (forward) 1 else -1
        val enter = slideInHorizontally(
            animationSpec = tween(durationMillis = slideDurationMs, easing = Emphasized),
            initialOffsetX = { fullWidth -> (fullWidth * slideFraction * dir).roundToInt() }
        ) + fadeIn(
            animationSpec = tween(
                durationMillis = 240,
                delayMillis = 70,
                easing = EmphasizedDecelerate
            )
        )
        val exit = slideOutHorizontally(
            animationSpec = tween(durationMillis = slideDurationMs, easing = Emphasized),
            targetOffsetX = { fullWidth -> -(fullWidth * slideFraction * dir).roundToInt() }
        ) + fadeOut(
            animationSpec = tween(
                durationMillis = 100,
                easing = EmphasizedAccelerate
            )
        )
        return ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            sizeTransform = SizeTransform(clip = clip)
        )
    }
}

/**
 * Shared top bar container enforcing consistent height (`56.dp`), horizontal margins (`12.dp`),
 * and `8.dp` spacing between leading, middle, and trailing slots across all editor pages.
 */
@Composable
fun EditorTopBarShell(
    leading: @Composable () -> Unit,
    middle: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(TopBarDefaults.BarHeight)
                .padding(horizontal = TopBarDefaults.HorizontalPadding)
        ) {
            leading()
            Spacer(Modifier.width(TopBarDefaults.SlotGap))
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f)
            ) {
                middle()
            }
            Spacer(Modifier.width(TopBarDefaults.SlotGap))
            trailing()
        }
    }
}

/**
 * Shared top-bar circular back button used across editor pages for consistent navigation.
 */
@Composable
internal fun TopBarBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilledTonalIconButton(
        onClick = onClick,
        shape = CircleShape,
        modifier = modifier.size(TopBarDefaults.ActionHeight)
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.nav_back),
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * Shared Material 3 pill action button used across top bars ("Load file", "Continue", "Export").
 */
@Composable
fun TopBarPrimaryActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    colors: ButtonColors? = null
) {
    val resolvedColors = colors ?: ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    )

    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        contentPadding = TopBarDefaults.PillContentPadding,
        colors = resolvedColors,
        modifier = modifier.heightIn(min = TopBarDefaults.ActionHeight)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (trailingIcon != null) {
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/**
 * Shared primary "Continue ->" pill button kept consistent across the Landing and
 * Face Detection pages.
 */
@Composable
fun ContinueButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TopBarPrimaryActionButton(
        text = stringResource(R.string.btn_continue),
        onClick = onClick,
        enabled = enabled,
        trailingIcon = Icons.AutoMirrored.Filled.ArrowForward,
        modifier = modifier
    )
}

/**
 * Shared primary "Export" pill button reusing [TopBarPrimaryActionButton] on the Censoring step.
 */
@Composable
fun ExportTopBarButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TopBarPrimaryActionButton(
        text = stringResource(R.string.btn_export),
        onClick = onClick,
        enabled = enabled,
        leadingIcon = Icons.Default.Download,
        modifier = modifier
    )
}
