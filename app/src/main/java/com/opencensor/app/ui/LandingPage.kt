package com.opencensor.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FaceRetouchingNatural
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import com.opencensor.app.ui.components.common.ContinueButton
import com.opencensor.app.ui.components.common.EditorTopBarShell
import com.opencensor.app.ui.components.common.TopBarDefaults
import com.opencensor.app.ui.components.common.TopBarPrimaryActionButton
import com.opencensor.app.ui.theme.OpenCensorTheme

private data class TutorialStep(
    val number: Int,
    val title: String,
    val description: String,
    val icon: ImageVector,
    val tip: String? = null
)

/**
 * First-screen landing page with no app logo:
 * - Header holds the "Load file" CTA on the left, the loaded filename pill alongside it (if a
 *   file is loaded), and the shared "Continue →" button on the right.
 * - Scrollable 5-step walkthrough underneath explains the full workflow and privacy tip.
 */
@Composable
internal fun LandingPage(
    hasLoadedFile: Boolean,
    loadedFileName: String?,
    isLoadedImage: Boolean,
    onLoadFile: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier
) {
    val steps = listOf(
        TutorialStep(
            number = 1,
            title = stringResource(R.string.landing_step_1_title),
            description = stringResource(R.string.landing_step_1_desc),
            icon = Icons.Default.FolderOpen
        ),
        TutorialStep(
            number = 2,
            title = stringResource(R.string.landing_step_2_title),
            description = stringResource(R.string.landing_step_2_desc),
            icon = Icons.Default.FaceRetouchingNatural
        ),
        TutorialStep(
            number = 3,
            title = stringResource(R.string.landing_step_3_title),
            description = stringResource(R.string.landing_step_3_desc),
            icon = Icons.Default.OpenWith
        ),
        TutorialStep(
            number = 4,
            title = stringResource(R.string.landing_step_4_title),
            description = stringResource(R.string.landing_step_4_desc),
            icon = Icons.Default.Tune,
            tip = stringResource(R.string.landing_step_4_privacy_tip)
        ),
        TutorialStep(
            number = 5,
            title = stringResource(R.string.landing_step_5_title),
            description = stringResource(R.string.landing_step_5_desc),
            icon = Icons.Default.FileDownload
        )
    )

    Column(modifier = modifier.fillMaxSize()) {
        LandingTopBar(
            hasLoadedFile = hasLoadedFile,
            loadedFileName = loadedFileName,
            isLoadedImage = isLoadedImage,
            onLoadFile = onLoadFile,
            onContinue = onContinue
        )

        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Column(
                modifier = Modifier.widthIn(max = 560.dp)
            ) {
                Text(
                    text = stringResource(R.string.landing_tutorial_heading),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 6.dp)
                )

                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    steps.forEach { step ->
                        TutorialStepCard(step = step)
                    }
                }
            }
        }
    }
}

@Composable
private fun LandingTopBar(
    hasLoadedFile: Boolean,
    loadedFileName: String?,
    isLoadedImage: Boolean,
    onLoadFile: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier
) {
    EditorTopBarShell(
        modifier = modifier,
        leading = {
            TopBarPrimaryActionButton(
                text = stringResource(R.string.btn_load_file),
                onClick = onLoadFile,
                leadingIcon = Icons.Default.FolderOpen,
                colors = if (hasLoadedFile) {
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                } else {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                }
            )
        },
        middle = {
            if (hasLoadedFile && !loadedFileName.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(TopBarDefaults.ActionHeight)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Icon(
                            imageVector = if (isLoadedImage) {
                                Icons.Default.Image
                            } else {
                                Icons.Default.VideoFile
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = loadedFileName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        trailing = {
            ContinueButton(
                enabled = hasLoadedFile,
                onClick = onContinue
            )
        }
    )
}

@Composable
private fun TutorialStepCard(
    step: TutorialStep,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 1.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(30.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = step.number.toString(),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = step.icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = step.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Spacer(Modifier.height(4.dp))

                    Text(
                        text = step.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (step.tip != null) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PrivacyTip,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = step.tip,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 800)
@Composable
private fun LandingPagePreview() {
    OpenCensorTheme(darkTheme = true) {
        LandingPage(
            hasLoadedFile = true,
            loadedFileName = "street_interview_04.mp4",
            isLoadedImage = false,
            onLoadFile = {},
            onContinue = {}
        )
    }
}
