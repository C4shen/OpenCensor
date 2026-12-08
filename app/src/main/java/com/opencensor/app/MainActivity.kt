package com.opencensor.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.opencensor.app.ui.EditorScreen
import com.opencensor.app.ui.EditorViewModel
import com.opencensor.app.ui.theme.OpenCensorTheme

class MainActivity : ComponentActivity() {

    private val viewModel: EditorViewModel by viewModels {
        (application as OpenCensorApplication).container.editorViewModelFactory()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Support opening media directly from Android's Share sheet
        if (savedInstanceState == null) {
            handleIncomingMediaIntent(intent)
        }

        setContent {
            OpenCensorTheme {
                EditorScreen(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingMediaIntent(intent)
    }

    private fun handleIncomingMediaIntent(intent: Intent?) {
        extractSharedMediaUri(intent)?.let { sharedUri ->
            viewModel.loadVideo(sharedUri)
        }
    }
}

internal fun extractSharedMediaUri(intent: Intent?): Uri? {
    val type = intent?.type
    if (intent?.action != Intent.ACTION_SEND ||
        (type?.startsWith("video/") != true && type?.startsWith("image/") != true)
    ) {
        return null
    }
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
    } else {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra(Intent.EXTRA_STREAM)
    } ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
}
