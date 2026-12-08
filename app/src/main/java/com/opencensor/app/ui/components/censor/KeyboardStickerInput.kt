package com.opencensor.app.ui.components.censor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import com.opencensor.app.R
import kotlin.math.roundToInt

/**
 * Custom EditText that advertises rich image MIME types to soft keyboards (Gboard, Samsung Keyboard),
 * unlocking the native "Sticker" and "GIF" tabs in the keyboard and delivering chosen stickers via
 * [ViewCompat.setOnReceiveContentListener] and [InputConnectionCompat].
 */
@SuppressLint("AppCompatCustomView")
internal class KeyboardStickerEditText(context: Context) : EditText(context) {
    var onStickerReceived: ((Uri) -> Unit)? = null
    var onUserTextChanged: ((String) -> Unit)? = null
    private var isApplyingExternalText = false

    init {
        ViewCompat.setOnReceiveContentListener(this, STICKER_MIME_TYPES) { _, payload ->
            val split = payload.partition { item -> item.uri != null }
            val uriContent = split.first
            val remaining = split.second
            if (uriContent != null) {
                val clipData = uriContent.clip
                for (i in 0 until clipData.itemCount) {
                    val uri = clipData.getItemAt(i).uri
                    if (uri != null) {
                        onStickerReceived?.invoke(uri)
                        break
                    }
                }
            }
            remaining
        }

        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!isApplyingExternalText) {
                    onUserTextChanged?.invoke(s?.toString() ?: "")
                }
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    fun applyExternalText(targetText: String) {
        if (text?.toString() == targetText) return
        isApplyingExternalText = true
        try {
            setText(targetText)
            setSelection(targetText.length)
        } finally {
            isApplyingExternalText = false
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val ic = super.onCreateInputConnection(outAttrs) ?: return null
        EditorInfoCompat.setContentMimeTypes(outAttrs, STICKER_MIME_TYPES)
        return InputConnectionCompat.createWrapper(ic, outAttrs) { inputContentInfo, flags, _ ->
            if ((flags and InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION) != 0) {
                try {
                    inputContentInfo.requestPermission()
                } catch (_: Exception) {
                }
            }
            onStickerReceived?.invoke(inputContentInfo.contentUri)
            true
        }
    }

    companion object {
        private val STICKER_MIME_TYPES = arrayOf("image/png", "image/gif", "image/jpeg", "image/webp")
    }
}

@Composable
internal fun CustomEmojiStickerDialog(
    emojiInput: String,
    onEmojiInputChange: (String) -> Unit,
    onConfirmEmoji: (String) -> Unit,
    onImportKeyboardSticker: (Uri) -> Unit,
    onDismiss: () -> Unit
) {
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val hintColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.toArgb()
    val strokeColor = MaterialTheme.colorScheme.outlineVariant.toArgb()
    val density = LocalDensity.current
    val horizPadPx = with(density) { 12.dp.toPx() }.roundToInt()
    val vertPadPx = with(density) { 10.dp.toPx() }.roundToInt()
    val cornerRadiusPx = with(density) { 12.dp.toPx() }
    val strokeWidthPx = with(density) { 1.dp.toPx() }.roundToInt().coerceAtLeast(1)

    val latestOnEmojiInputChange by rememberUpdatedState(onEmojiInputChange)
    val latestOnImportKeyboardSticker by rememberUpdatedState(onImportKeyboardSticker)
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(stringResource(R.string.custom_emoji_dialog_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.custom_emoji_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                AndroidView(
                    factory = { ctx ->
                        KeyboardStickerEditText(ctx).apply {
                            hint = "😀 / 👾"
                            setTextColor(textColor)
                            setHintTextColor(hintColor)
                            textSize = 20f
                            isSingleLine = true
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(horizPadPx, vertPadPx, horizPadPx, vertPadPx)
                            background = GradientDrawable().apply {
                                cornerRadius = cornerRadiusPx
                                setColor(containerColor)
                                setStroke(strokeWidthPx, strokeColor)
                            }
                            applyExternalText(emojiInput)
                            post {
                                requestFocus()
                                val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
                            }
                        }
                    },
                    update = { edit ->
                        edit.setTextColor(textColor)
                        edit.setHintTextColor(hintColor)
                        (edit.background as? GradientDrawable)?.apply {
                            setColor(containerColor)
                            setStroke(strokeWidthPx, strokeColor)
                        }
                        edit.onStickerReceived = { uri ->
                            latestOnImportKeyboardSticker(uri)
                            latestOnDismiss()
                        }
                        edit.onUserTextChanged = { updated ->
                            latestOnEmojiInputChange(updated)
                        }
                        edit.applyExternalText(emojiInput)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (emojiInput.isNotBlank()) {
                        onConfirmEmoji(emojiInput.trim())
                    }
                    onDismiss()
                }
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
