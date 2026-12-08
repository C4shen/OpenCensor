package com.opencensor.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.opencensor.app.R
import com.opencensor.app.ui.components.common.TopBarDefaults

@Composable
internal fun FaceDetectionTopBarActions(
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
    ) {
        FilledTonalIconButton(
            onClick = onUndo,
            enabled = canUndo,
            shape = CircleShape,
            modifier = Modifier.size(TopBarDefaults.ActionHeight)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Undo,
                contentDescription = stringResource(R.string.undo),
                modifier = Modifier.size(18.dp)
            )
        }

        FilledTonalIconButton(
            onClick = onRedo,
            enabled = canRedo,
            shape = CircleShape,
            modifier = Modifier.size(TopBarDefaults.ActionHeight)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Redo,
                contentDescription = stringResource(R.string.redo),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
