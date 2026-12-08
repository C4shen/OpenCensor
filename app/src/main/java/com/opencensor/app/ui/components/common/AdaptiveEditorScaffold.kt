package com.opencensor.app.ui.components.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Adaptive two-pane container used by both the Face Detection and Censor Faces editor pages.
 * Renders a single vertical stack in portrait mode (`TopBar -> Viewport/Timeline -> Panel`)
 * and splits into a left controls column (`1f`) + right viewport column (`1.15f`) in landscape.
 */
@Composable
fun AdaptiveEditorScaffold(
    isLandscape: Boolean,
    topBar: @Composable () -> Unit,
    viewportAndTimeline: @Composable (Modifier) -> Unit,
    controlsPanel: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier
) {
    if (isLandscape) {
        Row(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            ) {
                topBar()
                controlsPanel(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            }

            Column(
                modifier = Modifier
                    .weight(1.15f)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                viewportAndTimeline(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            }
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            topBar()
            viewportAndTimeline(Modifier.fillMaxWidth())
            controlsPanel(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        }
    }
}
