package com.opencensor.app.domain.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.annotation.OptIn
import androidx.core.graphics.createBitmap
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionBrushMask
import com.opencensor.app.domain.gl.GlShaderUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Hardware OpenGL ES 2.0 [GlEffect] shared by both Media3 video export and live [ExoPlayer]
 * playback preview. Runs 100% on the GPU (multi-pass downsampled separable Gaussian blur FBO
 * pyramid, analytic ellipse/rounded-rect & uploaded SDF [RegionBrushMask] masks, pixel mosaic,
 * solid fills, and cached emoji/sticker quads) without CPU frame readback.
 */
@OptIn(UnstableApi::class)
class CensorGlEffect(
    private val shouldApplyEffects: () -> Boolean = { true },
    private val resolveTimestampMs: (presentationTimeUs: Long) -> Long = { it / 1000L },
    private val tracksProvider: () -> List<PersonTrack>
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return CensorGlShaderProgram(context, useHdr, tracksProvider, shouldApplyEffects, resolveTimestampMs)
    }
}

@OptIn(UnstableApi::class)
private class CensorGlShaderProgram(
    private val context: Context,
    useHdr: Boolean,
    private val tracksProvider: () -> List<PersonTrack>,
    private val shouldApplyEffects: () -> Boolean,
    private val resolveTimestampMs: (Long) -> Long
) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {

    private var passthroughProgram: Int = 0
    private var pPosLoc: Int = -1
    private var pTexLoc: Int = -1
    private var pSamplerLoc: Int = -1

    private var blurProgram: Int = 0
    private var bPosLoc: Int = -1
    private var bTexLoc: Int = -1
    private var bSamplerLoc: Int = -1
    private var bDirectionLoc: Int = -1

    private var regionProgram: Int = 0
    private var rPosLoc: Int = -1
    private var rFrameUvLoc: Int = -1
    private var rLocalUvLoc: Int = -1
    private var rInputTexLoc: Int = -1
    private var rBlurTexLoc: Int = -1
    private var rSdfTexLoc: Int = -1
    private var rStickerTexLoc: Int = -1
    private var rMaskModeLoc: Int = -1
    private var rFillModeLoc: Int = -1
    private var rSolidColorLoc: Int = -1
    private var rBoxSizePxLoc: Int = -1
    private var rResolutionLoc: Int = -1
    private var rParamLoc: Int = -1

    private var blurTexA: Int = 0
    private var blurTexB: Int = 0
    private var blurFboA: Int = 0
    private var blurFboB: Int = 0
    private var fallbackDummyTex: Int = 0
    private var blurWidth: Int = 0
    private var blurHeight: Int = 0

    private var inputWidth: Int = 0
    private var inputHeight: Int = 0
    private val prevFbo = IntArray(1)

    private data class StickerTextureEntry(
        val texId: Int,
        val width: Int,
        val height: Int
    )

    // Reusable per-quad dynamic vertex buffers (4 vertices x 2 floats)
    private val quadPosFloats = FloatArray(8)
    private val quadFrameUvFloats = FloatArray(8)
    private val quadLocalUvFloats = FloatArray(8)
    private val cornersLocalScratch = FloatArray(8)
    private val dynamicPosBuf: FloatBuffer = GlShaderUtils.createFloatBuffer(FloatArray(8))
    private val dynamicFrameUvBuf: FloatBuffer = GlShaderUtils.createFloatBuffer(FloatArray(8))
    private val dynamicLocalUvBuf: FloatBuffer = GlShaderUtils.createFloatBuffer(FloatArray(8))

    private val fullPosBuffer: FloatBuffer = GlShaderUtils.createFloatBuffer(GlShaderUtils.QUAD_POSITIONS)
    private val fullUprightTexBuffer: FloatBuffer = GlShaderUtils.createFloatBuffer(GlShaderUtils.TEX_COORDS_UPRIGHT)

    // Cached 1-channel SDF textures keyed by brush mask revisionId, bounded LRU
    private val sdfTextures = object : LinkedHashMap<Long, Int>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Int>): Boolean {
            if (size > MAX_CACHED_SDF_TEXTURES) {
                GLES20.glDeleteTextures(1, intArrayOf(eldest.value), 0)
                return true
            }
            return false
        }
    }

    // Cached emoji & sticker GPU textures keyed by asset key or "emoji:<char>"
    private val stickerTextures = object : LinkedHashMap<String, StickerTextureEntry>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StickerTextureEntry>): Boolean {
            if (size > MAX_CACHED_STICKER_TEXTURES) {
                GLES20.glDeleteTextures(1, intArrayOf(eldest.value.texId), 0)
                return true
            }
            return false
        }
    }

    private var sdfUploadBytes: ByteBuffer? = null
    private val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    init {
        try {
            passthroughProgram = GlShaderUtils.linkProgram(
                vertexShaderSource = FULL_VERTEX_SHADER,
                fragmentShaderSource = PASSTHROUGH_FRAGMENT_SHADER,
                onCompileError = { log -> VideoFrameProcessingException("Passthrough shader failed: $log") },
                onLinkError = { log -> VideoFrameProcessingException("Passthrough link failed: $log") }
            )
            pPosLoc = GLES20.glGetAttribLocation(passthroughProgram, "aPosition")
            pTexLoc = GLES20.glGetAttribLocation(passthroughProgram, "aTexCoord")
            pSamplerLoc = GLES20.glGetUniformLocation(passthroughProgram, "uTexSampler")

            blurProgram = GlShaderUtils.linkProgram(
                vertexShaderSource = FULL_VERTEX_SHADER,
                fragmentShaderSource = BLUR_FRAGMENT_SHADER,
                onCompileError = { log -> VideoFrameProcessingException("Blur shader failed: $log") },
                onLinkError = { log -> VideoFrameProcessingException("Blur link failed: $log") }
            )
            bPosLoc = GLES20.glGetAttribLocation(blurProgram, "aPosition")
            bTexLoc = GLES20.glGetAttribLocation(blurProgram, "aTexCoord")
            bSamplerLoc = GLES20.glGetUniformLocation(blurProgram, "uTexSampler")
            bDirectionLoc = GLES20.glGetUniformLocation(blurProgram, "uDirection")

            regionProgram = GlShaderUtils.linkProgram(
                vertexShaderSource = REGION_VERTEX_SHADER,
                fragmentShaderSource = REGION_FRAGMENT_SHADER,
                onCompileError = { log -> VideoFrameProcessingException("Region shader failed: $log") },
                onLinkError = { log -> VideoFrameProcessingException("Region link failed: $log") }
            )
        } catch (t: Throwable) {
            if (passthroughProgram != 0) {
                GLES20.glDeleteProgram(passthroughProgram)
                passthroughProgram = 0
            }
            if (blurProgram != 0) {
                GLES20.glDeleteProgram(blurProgram)
                blurProgram = 0
            }
            if (regionProgram != 0) {
                GLES20.glDeleteProgram(regionProgram)
                regionProgram = 0
            }
            throw t
        }
        rPosLoc = GLES20.glGetAttribLocation(regionProgram, "aPosition")
        rFrameUvLoc = GLES20.glGetAttribLocation(regionProgram, "aFrameUv")
        rLocalUvLoc = GLES20.glGetAttribLocation(regionProgram, "aLocalUv")
        rInputTexLoc = GLES20.glGetUniformLocation(regionProgram, "uInputTex")
        rBlurTexLoc = GLES20.glGetUniformLocation(regionProgram, "uBlurTex")
        rSdfTexLoc = GLES20.glGetUniformLocation(regionProgram, "uSdfTex")
        rStickerTexLoc = GLES20.glGetUniformLocation(regionProgram, "uStickerTex")
        rMaskModeLoc = GLES20.glGetUniformLocation(regionProgram, "uMaskMode")
        rFillModeLoc = GLES20.glGetUniformLocation(regionProgram, "uFillMode")
        rSolidColorLoc = GLES20.glGetUniformLocation(regionProgram, "uSolidColor")
        rBoxSizePxLoc = GLES20.glGetUniformLocation(regionProgram, "uBoxSizePx")
        rResolutionLoc = GLES20.glGetUniformLocation(regionProgram, "uResolution")
        rParamLoc = GLES20.glGetUniformLocation(regionProgram, "uParam")

        val dummyArr = IntArray(1)
        GLES20.glGenTextures(1, dummyArr, 0)
        fallbackDummyTex = dummyArr[0]
        GlShaderUtils.configureLinearClampTexture(GLES20.GL_TEXTURE_2D, fallbackDummyTex)
        val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).apply {
            put(0.toByte()).put(0.toByte()).put(0.toByte()).put(0.toByte())
            position(0)
        }
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        val w = max(1, inputWidth)
        val h = max(1, inputHeight)
        if (w != this.inputWidth || h != this.inputHeight) {
            this.inputWidth = w
            this.inputHeight = h
            reallocateBlurFbos(w, h)
        }
        return Size(w, h)
    }

    private fun reallocateBlurFbos(w: Int, h: Int) {
        releaseBlurFbos()
        blurWidth = max(16, w / BLUR_DOWNSAMPLE_FACTOR)
        blurHeight = max(16, h / BLUR_DOWNSAMPLE_FACTOR)

        val texIds = IntArray(2)
        GLES20.glGenTextures(2, texIds, 0)
        blurTexA = texIds[0]
        blurTexB = texIds[1]

        GlShaderUtils.configureLinearClampTexture(GLES20.GL_TEXTURE_2D, blurTexA)
        GlShaderUtils.allocateRgbaTextureStorage(blurTexA, blurWidth, blurHeight)
        blurFboA = GlShaderUtils.createFboForTexture2D(blurTexA)

        GlShaderUtils.configureLinearClampTexture(GLES20.GL_TEXTURE_2D, blurTexB)
        GlShaderUtils.allocateRgbaTextureStorage(blurTexB, blurWidth, blurHeight)
        blurFboB = GlShaderUtils.createFboForTexture2D(blurTexB)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val apply = shouldApplyEffects()
        val tracks = if (apply) tracksProvider() else emptyList()
        val timestampMs = resolveTimestampMs(presentationTimeUs)

        val activeTracks = if (tracks.isEmpty()) {
            emptyList()
        } else {
            tracks.mapNotNull { track ->
                val cfg = track.config
                if (!cfg.isCensored) null
                else track.activeFrameAndBoxAt(timestampMs)?.let { (det, box) -> Triple(cfg, det.brushMask, box) }
            }
        }

        if (activeTracks.isEmpty()) {
            drawFullscreenPassthrough(inputTexId)
            return
        }

        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prevFbo, 0)

        val needsBlur = activeTracks.any { it.first.censorType == CensorType.BLUR }
        if (needsBlur && blurFboA != 0 && blurFboB != 0) {
            renderBlurPyramid(inputTexId)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFbo[0])
            GLES20.glViewport(0, 0, inputWidth, inputHeight)
        }

        // Base video frame
        drawFullscreenPassthrough(inputTexId)

        // Alpha-blend masked regions onto Media3 output FBO
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        val resScale = max(inputWidth, inputHeight).toFloat() / 640f
        for ((cfg, brushMask, normBox) in activeTracks) {
            val boxWpx = normBox.width * inputWidth
            val boxHpx = normBox.height * inputHeight
            if (boxWpx <= 1f || boxHpx <= 1f) continue

            val rawBounds = CensorGeometry.BoundsF(
                left = normBox.left * inputWidth,
                top = normBox.top * inputHeight,
                right = normBox.right * inputWidth,
                bottom = normBox.bottom * inputHeight
            )

            var stickerTexId = fallbackDummyTex
            val fillMode: Int
            var drawBounds = rawBounds
            var param = 0f

            when (cfg.censorType) {
                CensorType.SOLID_COLOR -> fillMode = FILL_SOLID
                CensorType.BLUR -> {
                    fillMode = FILL_BLUR
                    param = cfg.blurStrength.coerceIn(4f, 64f)
                }
                CensorType.MOSAIC -> {
                    fillMode = FILL_MOSAIC
                    param = max(3f, cfg.mosaicSize.coerceIn(4, 96) * 0.6f * resScale)
                }
                CensorType.EMOJI, CensorType.CUSTOM_PNG -> {
                    val texInfo = resolveStickerTextureAndBounds(cfg, rawBounds)
                    if (texInfo != null) {
                        fillMode = FILL_STICKER
                        stickerTexId = texInfo.first
                        drawBounds = texInfo.second
                    } else {
                        fillMode = FILL_SOLID
                    }
                }
            }

            val isStickerQuad = fillMode == FILL_STICKER
            val maskMode = when {
                isStickerQuad -> MASK_RECT_CLIP
                brushMask != null -> MASK_BRUSH_SDF
                cfg.maskShape == MaskShape.ELLIPSE -> MASK_ELLIPSE
                else -> MASK_ROUND_RECT
            }
            val sdfTexId = if (!isStickerQuad && brushMask != null) {
                getOrUploadSdfTexture(brushMask)
            } else {
                fallbackDummyTex
            }

            drawMaskedRegionQuad(
                inputTexId = inputTexId,
                blurTexId = if (blurTexA != 0) blurTexA else inputTexId,
                sdfTexId = sdfTexId,
                stickerTexId = stickerTexId,
                boundsPx = drawBounds,
                rotationDegrees = normBox.rotationDegrees,
                maskMode = maskMode,
                fillMode = fillMode,
                solidColorArgb = cfg.solidColorArgb,
                param = param
            )
        }

        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    private fun resolveStickerTextureAndBounds(
        cfg: com.opencensor.app.data.model.CensorConfig,
        rawBounds: CensorGeometry.BoundsF
    ): Pair<Int, CensorGeometry.BoundsF>? {
        val customKey = cfg.customImageUri?.takeIf { it.isNotBlank() }
        if (customKey != null) {
            val entry = stickerTextures[customKey] ?: run {
                val bmp = CustomCensorBitmapCache.getBitmap(
                    context = context,
                    uriOrKey = customKey,
                    targetWidth = 512,
                    targetHeight = 512
                ) ?: return null
                uploadStickerBitmapTexture(customKey, bmp, recycleAfterUpload = false)
            }
            val destBounds = CensorGeometry.computeStickerDestBounds(
                box = rawBounds,
                bitmapWidth = entry.width.toFloat(),
                bitmapHeight = entry.height.toFloat(),
                isBuiltInKey = BuiltInStickerCatalog.isBuiltIn(customKey)
            )
            return entry.texId to destBounds
        }

        if (cfg.censorType == CensorType.EMOJI) {
            val emoji = cfg.emojiChar.ifBlank { "😷" }
            val cacheKey = "emoji:$emoji"
            val entry = stickerTextures[cacheKey] ?: run {
                val bmp = renderEmojiBitmap(emoji, sizePx = 256)
                uploadStickerBitmapTexture(cacheKey, bmp, recycleAfterUpload = true)
            }
            val squareSize = max(rawBounds.width, rawBounds.height) * 1.15f
            val squareBounds = CensorGeometry.BoundsF(
                left = rawBounds.centerX - squareSize * 0.5f,
                top = rawBounds.centerY - squareSize * 0.5f,
                right = rawBounds.centerX + squareSize * 0.5f,
                bottom = rawBounds.centerY + squareSize * 0.5f
            )
            return entry.texId to squareBounds
        }
        return null
    }

    private fun renderEmojiBitmap(emoji: String, sizePx: Int): Bitmap {
        val bmp = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        emojiPaint.textSize = sizePx * 0.78f
        val fm = emojiPaint.fontMetrics
        val cy = sizePx * 0.5f - (fm.descent + fm.ascent) * 0.5f
        canvas.drawText(emoji, sizePx * 0.5f, cy, emojiPaint)
        return bmp
    }

    private fun uploadStickerBitmapTexture(
        cacheKey: String,
        bitmap: Bitmap,
        recycleAfterUpload: Boolean
    ): StickerTextureEntry {
        val width = bitmap.width.coerceAtLeast(1)
        val height = bitmap.height.coerceAtLeast(1)
        val arr = IntArray(1)
        GLES20.glGenTextures(1, arr, 0)
        val texId = arr[0]
        GlShaderUtils.configureLinearClampTexture(GLES20.GL_TEXTURE_2D, texId)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        if (recycleAfterUpload && !bitmap.isRecycled) {
            bitmap.recycle()
        }
        val entry = StickerTextureEntry(texId = texId, width = width, height = height)
        stickerTextures[cacheKey] = entry
        return entry
    }

    private fun getOrUploadSdfTexture(mask: RegionBrushMask): Int {
        sdfTextures[mask.revisionId]?.let { return it }

        val n = mask.gridSize.coerceAtLeast(2)
        val required = n * n
        val existingBuf = sdfUploadBytes
        val byteBuf = if (existingBuf != null && existingBuf.capacity() >= required) {
            existingBuf.clear()
            existingBuf
        } else {
            ByteBuffer.allocateDirect(required).order(ByteOrder.nativeOrder()).also {
                sdfUploadBytes = it
            }
        }

        val grid = mask.sdfGrid
        for (i in 0 until required) {
            val sdf = if (i < grid.size) grid[i] else 1f
            // Encode signed distance around 0.5 so hardware linear filter smoothly interpolates edge
            val encoded = ((0.5f + (sdf * 4f).coerceIn(-0.5f, 0.5f)) * 255f)
                .roundToInt()
                .coerceIn(0, 255)
            byteBuf.put(encoded.toByte())
        }
        byteBuf.flip()

        val arr = IntArray(1)
        GLES20.glGenTextures(1, arr, 0)
        val texId = arr[0]
        GlShaderUtils.configureLinearClampTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_LUMINANCE,
            n,
            n,
            0,
            GLES20.GL_LUMINANCE,
            GLES20.GL_UNSIGNED_BYTE,
            byteBuf
        )
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)
        sdfTextures[mask.revisionId] = texId
        return texId
    }

    private fun renderBlurPyramid(inputTexId: Int) {
        GLES20.glViewport(0, 0, blurWidth, blurHeight)

        // 1. Downsample inputTexId into blurFboA
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, blurFboA)
        drawFullscreenPassthrough(inputTexId)

        // 2. Two separable horizontal/vertical passes at 1/4 resolution for wide creamy blur
        val invW = 1f / blurWidth.toFloat()
        val invH = 1f / blurHeight.toFloat()
        runBlurPass(srcTex = blurTexA, dstFbo = blurFboB, dx = invW * 1.5f, dy = 0f)
        runBlurPass(srcTex = blurTexB, dstFbo = blurFboA, dx = 0f, dy = invH * 1.5f)
        runBlurPass(srcTex = blurTexA, dstFbo = blurFboB, dx = invW * 3.0f, dy = 0f)
        runBlurPass(srcTex = blurTexB, dstFbo = blurFboA, dx = 0f, dy = invH * 3.0f)
    }

    private fun runBlurPass(srcTex: Int, dstFbo: Int, dx: Float, dy: Float) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dstFbo)
        GLES20.glUseProgram(blurProgram)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTex)
        GLES20.glUniform1i(bSamplerLoc, 0)
        GLES20.glUniform2f(bDirectionLoc, dx, dy)

        fullPosBuffer.position(0)
        GLES20.glEnableVertexAttribArray(bPosLoc)
        GLES20.glVertexAttribPointer(bPosLoc, 2, GLES20.GL_FLOAT, false, 0, fullPosBuffer)

        fullUprightTexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(bTexLoc)
        GLES20.glVertexAttribPointer(bTexLoc, 2, GLES20.GL_FLOAT, false, 0, fullUprightTexBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(bPosLoc)
        GLES20.glDisableVertexAttribArray(bTexLoc)
    }

    private fun drawFullscreenPassthrough(texId: Int) {
        GLES20.glUseProgram(passthroughProgram)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glUniform1i(pSamplerLoc, 0)

        fullPosBuffer.position(0)
        GLES20.glEnableVertexAttribArray(pPosLoc)
        GLES20.glVertexAttribPointer(pPosLoc, 2, GLES20.GL_FLOAT, false, 0, fullPosBuffer)

        fullUprightTexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(pTexLoc)
        GLES20.glVertexAttribPointer(pTexLoc, 2, GLES20.GL_FLOAT, false, 0, fullUprightTexBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(pPosLoc)
        GLES20.glDisableVertexAttribArray(pTexLoc)
    }

    private fun drawMaskedRegionQuad(
        inputTexId: Int,
        blurTexId: Int,
        sdfTexId: Int,
        stickerTexId: Int,
        boundsPx: CensorGeometry.BoundsF,
        rotationDegrees: Float,
        maskMode: Int,
        fillMode: Int,
        solidColorArgb: Int,
        param: Float
    ) {
        val boxW = boundsPx.width.coerceAtLeast(1f)
        val boxH = boundsPx.height.coerceAtLeast(1f)
        val cx = boundsPx.centerX
        val cy = boundsPx.centerY
        val wF = inputWidth.toFloat()
        val hF = inputHeight.toFloat()
        val rad = rotationDegrees * PI / 180.0
        val cosR = cos(rad).toFloat()
        val sinR = sin(rad).toFloat()

        // Slight outer padding in local UV [-pad..1+pad] gives clean AA feather at edges without clipping
        val padX = 2f / boxW
        val padY = 2f / boxH
        val cornersLocal = cornersLocalScratch
        cornersLocal[0] = -padX; cornersLocal[1] = 1f + padY
        cornersLocal[2] = 1f + padX; cornersLocal[3] = 1f + padY
        cornersLocal[4] = -padX; cornersLocal[5] = -padY
        cornersLocal[6] = 1f + padX; cornersLocal[7] = -padY

        for (i in 0 until 4) {
            val lx = cornersLocal[i * 2]
            val ly = cornersLocal[i * 2 + 1]
            val dxPx = (lx - 0.5f) * boxW
            val dyPx = (ly - 0.5f) * boxH
            val rxPx = cx + dxPx * cosR - dyPx * sinR
            val ryPx = cy + dxPx * sinR + dyPx * cosR

            val xNorm = rxPx / wF
            val yNorm = ryPx / hF
            quadPosFloats[i * 2] = xNorm * 2f - 1f
            quadPosFloats[i * 2 + 1] = 1f - yNorm * 2f
            quadFrameUvFloats[i * 2] = xNorm
            quadFrameUvFloats[i * 2 + 1] = 1f - yNorm
            quadLocalUvFloats[i * 2] = lx
            quadLocalUvFloats[i * 2 + 1] = ly
        }

        dynamicPosBuf.clear(); dynamicPosBuf.put(quadPosFloats); dynamicPosBuf.position(0)
        dynamicFrameUvBuf.clear(); dynamicFrameUvBuf.put(quadFrameUvFloats); dynamicFrameUvBuf.position(0)
        dynamicLocalUvBuf.clear(); dynamicLocalUvBuf.put(quadLocalUvFloats); dynamicLocalUvBuf.position(0)

        GLES20.glUseProgram(regionProgram)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, inputTexId)
        GLES20.glUniform1i(rInputTexLoc, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurTexId)
        GLES20.glUniform1i(rBlurTexLoc, 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sdfTexId)
        GLES20.glUniform1i(rSdfTexLoc, 2)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, stickerTexId)
        GLES20.glUniform1i(rStickerTexLoc, 3)

        GLES20.glUniform1i(rMaskModeLoc, maskMode)
        GLES20.glUniform1i(rFillModeLoc, fillMode)
        GLES20.glUniform4f(
            rSolidColorLoc,
            Color.red(solidColorArgb) / 255f,
            Color.green(solidColorArgb) / 255f,
            Color.blue(solidColorArgb) / 255f,
            Color.alpha(solidColorArgb) / 255f
        )
        GLES20.glUniform2f(rBoxSizePxLoc, boxW, boxH)
        GLES20.glUniform2f(rResolutionLoc, wF, hF)
        GLES20.glUniform1f(rParamLoc, param)

        GLES20.glEnableVertexAttribArray(rPosLoc)
        GLES20.glVertexAttribPointer(rPosLoc, 2, GLES20.GL_FLOAT, false, 0, dynamicPosBuf)

        GLES20.glEnableVertexAttribArray(rFrameUvLoc)
        GLES20.glVertexAttribPointer(rFrameUvLoc, 2, GLES20.GL_FLOAT, false, 0, dynamicFrameUvBuf)

        GLES20.glEnableVertexAttribArray(rLocalUvLoc)
        GLES20.glVertexAttribPointer(rLocalUvLoc, 2, GLES20.GL_FLOAT, false, 0, dynamicLocalUvBuf)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(rPosLoc)
        GLES20.glDisableVertexAttribArray(rFrameUvLoc)
        GLES20.glDisableVertexAttribArray(rLocalUvLoc)
    }

    private fun releaseBlurFbos() {
        if (blurFboA != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(blurFboA), 0)
            blurFboA = 0
        }
        if (blurFboB != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(blurFboB), 0)
            blurFboB = 0
        }
        if (blurTexA != 0 || blurTexB != 0) {
            GLES20.glDeleteTextures(2, intArrayOf(blurTexA, blurTexB), 0)
            blurTexA = 0
            blurTexB = 0
        }
    }

    override fun release() {
        releaseBlurFbos()
        if (fallbackDummyTex != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(fallbackDummyTex), 0)
            fallbackDummyTex = 0
        }
        if (sdfTextures.isNotEmpty()) {
            GLES20.glDeleteTextures(sdfTextures.size, sdfTextures.values.toIntArray(), 0)
            sdfTextures.clear()
        }
        if (stickerTextures.isNotEmpty()) {
            val texIds = IntArray(stickerTextures.size)
            var idx = 0
            for (entry in stickerTextures.values) {
                texIds[idx++] = entry.texId
            }
            GLES20.glDeleteTextures(texIds.size, texIds, 0)
            stickerTextures.clear()
        }
        if (passthroughProgram != 0) {
            GLES20.glDeleteProgram(passthroughProgram)
            passthroughProgram = 0
        }
        if (blurProgram != 0) {
            GLES20.glDeleteProgram(blurProgram)
            blurProgram = 0
        }
        if (regionProgram != 0) {
            GLES20.glDeleteProgram(regionProgram)
            regionProgram = 0
        }
        sdfUploadBytes = null
        super.release()
    }

    private companion object {
        const val BLUR_DOWNSAMPLE_FACTOR = 4
        const val MAX_CACHED_SDF_TEXTURES = 32
        const val MAX_CACHED_STICKER_TEXTURES = 24

        const val MASK_ELLIPSE = 0
        const val MASK_ROUND_RECT = 1
        const val MASK_BRUSH_SDF = 2
        const val MASK_RECT_CLIP = 3

        const val FILL_SOLID = 0
        const val FILL_BLUR = 1
        const val FILL_MOSAIC = 2
        const val FILL_STICKER = 3

        const val FULL_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vTexCoord = aTexCoord;
            }
        """

        const val PASSTHROUGH_FRAGMENT_SHADER = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vTexCoord;
            uniform sampler2D uTexSampler;
            void main() {
                gl_FragColor = texture2D(uTexSampler, vTexCoord);
            }
        """

        const val BLUR_FRAGMENT_SHADER = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vTexCoord;
            uniform sampler2D uTexSampler;
            uniform vec2 uDirection;
            void main() {
                vec4 sum = texture2D(uTexSampler, vTexCoord) * 0.227027;
                sum += texture2D(uTexSampler, clamp(vTexCoord + uDirection * 1.384615, 0.001, 0.999)) * 0.316216;
                sum += texture2D(uTexSampler, clamp(vTexCoord - uDirection * 1.384615, 0.001, 0.999)) * 0.316216;
                sum += texture2D(uTexSampler, clamp(vTexCoord + uDirection * 3.230769, 0.001, 0.999)) * 0.070270;
                sum += texture2D(uTexSampler, clamp(vTexCoord - uDirection * 3.230769, 0.001, 0.999)) * 0.070270;
                gl_FragColor = sum;
            }
        """

        const val REGION_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aFrameUv;
            attribute vec2 aLocalUv;
            varying vec2 vFrameUv;
            varying vec2 vLocalUv;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vFrameUv = aFrameUv;
                vLocalUv = aLocalUv;
            }
        """

        const val REGION_FRAGMENT_SHADER = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vFrameUv;
            varying vec2 vLocalUv;
            uniform sampler2D uInputTex;
            uniform sampler2D uBlurTex;
            uniform sampler2D uSdfTex;
            uniform sampler2D uStickerTex;
            uniform int uMaskMode;
            uniform int uFillMode;
            uniform vec4 uSolidColor;
            uniform vec2 uBoxSizePx;
            uniform vec2 uResolution;
            uniform float uParam;

            void main() {
                if (vLocalUv.x < 0.0 || vLocalUv.x > 1.0 || vLocalUv.y < 0.0 || vLocalUv.y > 1.0) {
                    discard;
                }

                float edge = 1.0;
                if (uMaskMode == 0) {
                    vec2 e = (vLocalUv - 0.5) * 2.0;
                    float r = length(e);
                    float feather = max(2.0 / max(uBoxSizePx.x, 1.0), 2.0 / max(uBoxSizePx.y, 1.0));
                    edge = 1.0 - smoothstep(1.0 - feather, 1.0 + feather, r);
                } else if (uMaskMode == 1) {
                    vec2 pPx = (vLocalUv - 0.5) * uBoxSizePx;
                    vec2 halfPx = uBoxSizePx * 0.5;
                    float radius = clamp(min(uBoxSizePx.x, uBoxSizePx.y) * 0.06, 4.0, min(halfPx.x, halfPx.y) * 0.45);
                    vec2 q = abs(pPx) - (halfPx - vec2(radius));
                    float dist = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
                    edge = 1.0 - smoothstep(-0.75, 0.75, dist);
                } else if (uMaskMode == 2) {
                    float sdfSample = texture2D(uSdfTex, vLocalUv).r;
                    edge = 1.0 - smoothstep(0.485, 0.515, sdfSample);
                }

                if (edge <= 0.005) {
                    discard;
                }

                vec2 safeFrameUv = clamp(vFrameUv, 0.0005, 0.9995);
                if (uFillMode == 0) {
                    gl_FragColor = vec4(uSolidColor.rgb, uSolidColor.a * edge);
                } else if (uFillMode == 1) {
                    vec3 sharp = texture2D(uInputTex, safeFrameUv).rgb;
                    vec3 blurred = texture2D(uBlurTex, safeFrameUv).rgb;
                    float strength = clamp(uParam / 22.0, 0.45, 1.0);
                    gl_FragColor = vec4(mix(sharp, blurred, strength), edge);
                } else if (uFillMode == 2) {
                    vec2 framePx = safeFrameUv * uResolution;
                    vec2 cellCenterPx = floor(framePx / uParam) * uParam + 0.5 * uParam;
                    vec2 mosaicUv = clamp(cellCenterPx / uResolution, 0.0005, 0.9995);
                    vec3 mosaicRgb = texture2D(uInputTex, mosaicUv).rgb;
                    gl_FragColor = vec4(mosaicRgb, edge);
                } else {
                    vec4 sticker = texture2D(uStickerTex, vLocalUv);
                    gl_FragColor = vec4(sticker.rgb, sticker.a * edge);
                }
            }
        """
    }
}
