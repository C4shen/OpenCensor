package com.opencensor.app.data.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
enum class CensorType {
    SOLID_COLOR,
    BLUR,
    MOSAIC,
    EMOJI,
    CUSTOM_PNG
}

@Serializable
enum class MaskShape {
    ELLIPSE,
    RECTANGLE
}

/**
 * Per-area (or preset) anonymization configuration:
 * - `isCensored`: Explicit Censor ON/OFF toggle.
 * - `censorType`: Solid Color, Blur, Mosaic, Emoji, or Custom PNG.
 * - `maskShape`: Ellipse or Rectangle (for auto-detected faces).
 * - `blurStrength`: Gaussian/Box blur intensity (px radius/divisor).
 * - `mosaicSize`: Pixel block width (default 20).
 * - `solidColorArgb`: ARGB fill color for `SOLID_COLOR` mode.
 * - `safetyMargin`: Area expansion/contraction factor around the bounding box (`-0.25f..+1.0f`).
 * - `emojiChar`: Selected emoji character (e.g., 😷, 😎) for `EMOJI` censor type.
 * - `customImageUri`: Content/file URI or built-in sticker key for `CUSTOM_PNG` or stickers.
 */
@Immutable
@Serializable
data class CensorConfig(
    val isCensored: Boolean = false,
    val censorType: CensorType = CensorType.SOLID_COLOR,
    val maskShape: MaskShape = MaskShape.ELLIPSE,
    val blurStrength: Float = 28f,
    val mosaicSize: Int = 20,
    val solidColorArgb: Int = 0xFF000000.toInt(),
    val safetyMargin: Float = 0.30f,
    val emojiChar: String = "😷",
    val customImageUri: String? = null
)

@Immutable
@Serializable
data class FacePresetDefaults(
    val maskShape: MaskShape = MaskShape.ELLIPSE,
    val safetyMargin: Float = 0.30f
)

@Immutable
@Serializable
data class CensorPreset(
    val id: String,
    val name: String,
    val config: CensorConfig,
    val isBuiltIn: Boolean = false,
    val faceDefaults: FacePresetDefaults? = null
) {
    /**
     * Applies this preset's visual censor style to [track], and applies optional face defaults
     * ([faceDefaults], or legacy [config] geometry) only when `track.capabilities.supportsMaskShape` is true.
     * Manual additions keep their chosen shape and custom regions preserve their own padding.
     */
    fun appliedTo(track: PersonTrack, currentConfig: CensorConfig): CensorConfig {
        val styled = currentConfig.copy(
            isCensored = true,
            censorType = config.censorType,
            blurStrength = config.blurStrength,
            mosaicSize = config.mosaicSize,
            solidColorArgb = config.solidColorArgb,
            emojiChar = config.emojiChar,
            customImageUri = config.customImageUri
        )
        val resolvedFace = faceDefaults ?: FacePresetDefaults(
            maskShape = config.maskShape,
            safetyMargin = config.safetyMargin
        )
        if (!track.capabilities.supportsMaskShape) {
            return styled.copy(
                maskShape = currentConfig.maskShape,
                safetyMargin = if (track.capabilities.usesUniformMargin) {
                    currentConfig.safetyMargin
                } else {
                    resolvedFace.safetyMargin
                }
            )
        }
        return styled.copy(
            maskShape = resolvedFace.maskShape,
            safetyMargin = resolvedFace.safetyMargin
        )
    }

    companion object {
        val BUILT_IN_PRESETS = listOf(
            CensorPreset(
                id = "builtin_default_blur",
                name = "OpenCensor Classic Blur",
                config = CensorConfig(
                    isCensored = true,
                    censorType = CensorType.BLUR,
                    maskShape = MaskShape.ELLIPSE,
                    blurStrength = 28f,
                    safetyMargin = 0.30f
                ),
                isBuiltIn = true,
                faceDefaults = FacePresetDefaults(MaskShape.ELLIPSE, 0.30f)
            ),
            CensorPreset(
                id = "builtin_face_mosaic",
                name = "Face Pixelate",
                config = CensorConfig(
                    isCensored = true,
                    censorType = CensorType.MOSAIC,
                    maskShape = MaskShape.ELLIPSE,
                    mosaicSize = 18,
                    safetyMargin = 0.35f
                ),
                isBuiltIn = true,
                faceDefaults = FacePresetDefaults(MaskShape.ELLIPSE, 0.35f)
            ),
            CensorPreset(
                id = "builtin_black_box",
                name = "Solid Blackout Box",
                config = CensorConfig(
                    isCensored = true,
                    censorType = CensorType.SOLID_COLOR,
                    maskShape = MaskShape.RECTANGLE,
                    solidColorArgb = 0xFF000000.toInt(),
                    safetyMargin = 0.25f
                ),
                isBuiltIn = true,
                faceDefaults = FacePresetDefaults(MaskShape.RECTANGLE, 0.25f)
            ),
            CensorPreset(
                id = "builtin_mask_emoji",
                name = "Mask Emoji",
                config = CensorConfig(
                    isCensored = true,
                    censorType = CensorType.EMOJI,
                    maskShape = MaskShape.ELLIPSE,
                    emojiChar = "😷",
                    safetyMargin = 0.20f
                ),
                isBuiltIn = true,
                faceDefaults = FacePresetDefaults(MaskShape.ELLIPSE, 0.20f)
            )
        )
    }
}
