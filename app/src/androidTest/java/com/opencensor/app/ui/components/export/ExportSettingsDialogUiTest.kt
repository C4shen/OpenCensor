package com.opencensor.app.ui.components.export

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.opencensor.app.R
import com.opencensor.app.domain.render.ExportImageFormat
import com.opencensor.app.domain.render.ExportOptions
import com.opencensor.app.domain.render.ExportQualityPreset
import com.opencensor.app.domain.render.ExportVideoCodec
import com.opencensor.app.domain.render.ExportVideoResolutionCap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExportSettingsDialogUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun videoExportDialog_showsThreePresetsExpandsAdvancedAndConfirms() {
        val compactLabel = context.getString(R.string.export_preset_compact)
        val balancedLabel = context.getString(R.string.export_preset_balanced)
        val highLabel = context.getString(R.string.export_preset_high)
        val advancedLabel = context.getString(R.string.export_advanced_options)
        val codecH265Label = context.getString(R.string.export_codec_h265)
        val res720Label = context.getString(R.string.export_resolution_720p)
        val includeAudioLabel = context.getString(R.string.export_keep_audio_label)
        val exportLabel = context.getString(R.string.btn_export)

        var options by mutableStateOf(ExportOptions())
        var keepAudio by mutableStateOf(true)
        var confirmed = false

        composeTestRule.setContent {
            ExportSettingsDialog(
                isImage = false,
                durationMs = 10_000L,
                keepAudio = keepAudio,
                exportOptions = options,
                onSelectQualityPreset = { preset ->
                    options = options.applyPreset(preset, isImage = false)
                },
                onSelectVideoCodec = { codec ->
                    options = options.copy(videoMimeType = codec.mimeType)
                },
                onSelectVideoResolutionCap = { cap ->
                    options = options.copy(videoResolutionCap = cap)
                },
                onChangeVideoBitrateMbps = { mbps ->
                    options = options.copy(videoBitrateBps = mbps * 1_000_000)
                },
                onChangeKeepAudio = { keepAudio = it },
                onSelectImageFormat = {},
                onSelectImageResolutionCap = {},
                onChangeImageQuality = {},
                onConfirmExport = { confirmed = true },
                onDismiss = {}
            )
        }

        // All 3 quality presets are shown immediately; Advanced options remain collapsed.
        composeTestRule.onNodeWithText(compactLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(balancedLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(highLabel).assertIsDisplayed()
        composeTestRule.onAllNodesWithText(codecH265Label).assertCountEquals(0)

        composeTestRule.onNodeWithText(balancedLabel).performClick()
        assertEquals(ExportQualityPreset.BALANCED, options.matchedPreset(isImage = false))

        // Expanding Advanced options reveals codec, resolution cap, and audio controls.
        composeTestRule.onNodeWithText(advancedLabel).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText(codecH265Label).assertIsDisplayed().performClick()
        assertEquals(ExportVideoCodec.H265, options.videoCodec)

        composeTestRule.onNodeWithText(res720Label).assertIsDisplayed().performClick()
        assertEquals(ExportVideoResolutionCap.P720, options.videoResolutionCap)

        composeTestRule.onNodeWithText(includeAudioLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(exportLabel).performClick()
        assertTrue(confirmed)
    }

    @Test
    fun imageExportDialog_allowsSelectingPngAndConfirming() {
        val compactLabel = context.getString(R.string.export_preset_compact)
        val balancedLabel = context.getString(R.string.export_preset_balanced)
        val highLabel = context.getString(R.string.export_preset_high)
        val advancedLabel = context.getString(R.string.export_advanced_options)
        val pngLabel = context.getString(R.string.export_format_png)
        val exportLabel = context.getString(R.string.btn_export)

        var options by mutableStateOf(ExportOptions())
        var confirmed = false

        composeTestRule.setContent {
            ExportSettingsDialog(
                isImage = true,
                durationMs = 1L,
                keepAudio = false,
                exportOptions = options,
                onSelectQualityPreset = { preset ->
                    options = options.applyPreset(preset, isImage = true)
                },
                onSelectVideoCodec = {},
                onSelectVideoResolutionCap = {},
                onChangeVideoBitrateMbps = {},
                onChangeKeepAudio = {},
                onSelectImageFormat = { fmt ->
                    options = options.copy(imageFormat = fmt)
                },
                onSelectImageResolutionCap = { cap ->
                    options = options.copy(imageResolutionCap = cap)
                },
                onChangeImageQuality = { q ->
                    options = options.copy(imageJpegQuality = q)
                },
                onConfirmExport = { confirmed = true },
                onDismiss = {}
            )
        }

        composeTestRule.onNodeWithText(compactLabel).assertIsDisplayed().performClick()
        assertEquals(ExportOptions.COMPACT_IMAGE_QUALITY, options.imageJpegQuality)
        composeTestRule.onNodeWithText(balancedLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(highLabel).assertIsDisplayed()

        assertFalse(confirmed)
        composeTestRule.onNodeWithText(advancedLabel).performClick()
        composeTestRule.onNodeWithText(pngLabel).assertIsDisplayed().performClick()
        assertEquals(ExportImageFormat.PNG, options.imageFormat)

        composeTestRule.onNodeWithText(exportLabel).performClick()
        assertTrue(confirmed)
    }
}
