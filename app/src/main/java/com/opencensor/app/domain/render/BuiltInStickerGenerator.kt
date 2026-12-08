package com.opencensor.app.domain.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.createBitmap

/**
 * Built-in sticker catalog metadata shared between UI pickers and vector generators,
 * removing circular references between [BuiltInStickerGenerator] and [CustomCensorBitmapCache].
 */
internal object BuiltInStickerCatalog {
    const val STICKER_CENSORED = "builtin:censored"
    const val STICKER_TOP_SECRET = "builtin:top_secret"
    const val STICKER_SHADES = "builtin:shades"
    const val STICKER_SMILEY = "builtin:smiley"
    const val STICKER_CAT = "builtin:cat"
    const val STICKER_ALIEN = "builtin:alien"

    fun isBuiltIn(key: String?): Boolean = key?.startsWith("builtin:") == true
}

/**
 * Procedurally draws built-in vector stickers into `ARGB_8888` [Bitmap]s.
 */
internal object BuiltInStickerGenerator {

    fun generate(key: String): Bitmap? = when (key) {
        BuiltInStickerCatalog.STICKER_CENSORED -> renderBannerSticker(
            label = "CENSORED",
            bgColor = 0xFF1A1A1A.toInt(),
            outerStrokeColor = 0xFFE53935.toInt(),
            outerStrokeWidth = 14f,
            outerCornerRadius = 20f,
            outerInset = 12f,
            innerStrokeColor = 0xAAFFFFFF.toInt(),
            innerCornerRadius = 14f,
            innerInset = 24f,
            textColor = Color.WHITE,
            textSize = 72f,
            letterSpacing = 0.12f,
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        )
        BuiltInStickerCatalog.STICKER_TOP_SECRET -> renderBannerSticker(
            label = "★ TOP SECRET ★",
            bgColor = 0xEEB71C1C.toInt(),
            outerStrokeColor = 0xFFD32F2F.toInt(),
            outerStrokeWidth = 12f,
            outerCornerRadius = 16f,
            outerInset = 10f,
            innerStrokeColor = 0xFFFFEB3B.toInt(),
            innerCornerRadius = 10f,
            innerInset = 22f,
            textColor = 0xFFFFEB3B.toInt(),
            textSize = 58f,
            letterSpacing = 0.08f,
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        )
        BuiltInStickerCatalog.STICKER_SHADES -> renderShadesSticker()
        BuiltInStickerCatalog.STICKER_SMILEY -> renderSmileySticker()
        BuiltInStickerCatalog.STICKER_CAT -> renderCatSticker()
        BuiltInStickerCatalog.STICKER_ALIEN -> renderAlienSticker()
        else -> null
    }

    private fun renderBannerSticker(
        label: String,
        bgColor: Int,
        outerStrokeColor: Int,
        outerStrokeWidth: Float,
        outerCornerRadius: Float,
        outerInset: Float,
        innerStrokeColor: Int,
        innerCornerRadius: Float,
        innerInset: Float,
        textColor: Int,
        textSize: Float,
        letterSpacing: Float,
        typeface: Typeface
    ): Bitmap {
        val w = 512
        val h = 180
        val bmp = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bgColor
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = outerStrokeColor
            strokeWidth = outerStrokeWidth
            style = Paint.Style.STROKE
        }
        val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = innerStrokeColor
            strokeWidth = 3f
            style = Paint.Style.STROKE
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            this.textSize = textSize
            this.typeface = typeface
            textAlign = Paint.Align.CENTER
            this.letterSpacing = letterSpacing
        }

        val outerRect = RectF(outerInset, outerInset, w - outerInset, h - outerInset)
        canvas.drawRoundRect(outerRect, outerCornerRadius, outerCornerRadius, bgPaint)
        canvas.drawRoundRect(outerRect, outerCornerRadius, outerCornerRadius, borderPaint)

        val innerRect = RectF(innerInset, innerInset, w - innerInset, h - innerInset)
        canvas.drawRoundRect(innerRect, innerCornerRadius, innerCornerRadius, innerPaint)

        val fm = textPaint.fontMetrics
        val textY = h / 2f - (fm.descent + fm.ascent) / 2f
        canvas.drawText(label, w / 2f, textY, textPaint)
        return bmp
    }

    private fun renderShadesSticker(): Bitmap {
        val w = 512
        val h = 200
        val bmp = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF111111.toInt()
            style = Paint.Style.FILL
        }
        val glarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xEEFFFFFF.toInt()
            style = Paint.Style.FILL
        }

        val leftLens = Path().apply {
            moveTo(40f, 50f)
            lineTo(225f, 50f)
            lineTo(205f, 155f)
            lineTo(65f, 155f)
            close()
        }
        canvas.drawPath(leftLens, shadePaint)

        val rightLens = Path().apply {
            moveTo(287f, 50f)
            lineTo(472f, 50f)
            lineTo(447f, 155f)
            lineTo(307f, 155f)
            close()
        }
        canvas.drawPath(rightLens, shadePaint)

        canvas.drawRect(215f, 58f, 297f, 78f, shadePaint)
        canvas.drawRect(20f, 50f, 50f, 70f, shadePaint)
        canvas.drawRect(462f, 50f, 492f, 70f, shadePaint)

        canvas.drawRect(75f, 65f, 95f, 85f, glarePaint)
        canvas.drawRect(95f, 85f, 115f, 105f, glarePaint)
        canvas.drawRect(317f, 65f, 337f, 85f, glarePaint)
        canvas.drawRect(337f, 85f, 357f, 105f, glarePaint)
        return bmp
    }

    private fun renderSmileySticker(): Bitmap {
        val size = 512
        val bmp = createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val yellowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFD600.toInt()
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF57F17.toInt()
            strokeWidth = 14f
            style = Paint.Style.STROKE
        }
        val featurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF212121.toInt()
            style = Paint.Style.FILL
        }

        val cx = size / 2f
        val cy = size / 2f
        val radius = 230f
        canvas.drawCircle(cx, cy, radius, yellowPaint)
        canvas.drawCircle(cx, cy, radius, borderPaint)

        canvas.drawOval(RectF(145f, 140f, 195f, 235f), featurePaint)
        canvas.drawOval(RectF(317f, 140f, 367f, 235f), featurePaint)

        val smilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF212121.toInt()
            strokeWidth = 20f
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }
        canvas.drawArc(RectF(140f, 190f, 372f, 390f), 25f, 130f, false, smilePaint)
        return bmp
    }

    private fun renderCatSticker(): Bitmap {
        val size = 512
        val bmp = createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFCC80.toInt()
            style = Paint.Style.FILL
        }
        val innerEarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFF80AB.toInt()
            style = Paint.Style.FILL
        }
        val darkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF3E2723.toInt()
            strokeWidth = 12f
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }

        val leftEar = Path().apply { moveTo(110f, 230f); lineTo(80f, 80f); lineTo(220f, 160f); close() }
        canvas.drawPath(leftEar, headPaint)
        val leftInnerEar = Path().apply { moveTo(125f, 200f); lineTo(105f, 110f); lineTo(195f, 165f); close() }
        canvas.drawPath(leftInnerEar, innerEarPaint)

        val rightEar = Path().apply { moveTo(402f, 230f); lineTo(432f, 80f); lineTo(292f, 160f); close() }
        canvas.drawPath(rightEar, headPaint)
        val rightInnerEar = Path().apply { moveTo(387f, 200f); lineTo(407f, 110f); lineTo(317f, 165f); close() }
        canvas.drawPath(rightInnerEar, innerEarPaint)

        canvas.drawCircle(256f, 280f, 185f, headPaint)
        canvas.drawArc(RectF(150f, 230f, 215f, 290f), 200f, 140f, false, darkPaint)
        canvas.drawArc(RectF(297f, 230f, 362f, 290f), 200f, 140f, false, darkPaint)

        val nosePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFF4081.toInt()
            style = Paint.Style.FILL
        }
        val nosePath = Path().apply { moveTo(240f, 315f); lineTo(272f, 315f); lineTo(256f, 335f); close() }
        canvas.drawPath(nosePath, nosePaint)

        canvas.drawLine(80f, 320f, 170f, 330f, darkPaint)
        canvas.drawLine(70f, 355f, 165f, 355f, darkPaint)
        canvas.drawLine(432f, 320f, 342f, 330f, darkPaint)
        canvas.drawLine(442f, 355f, 347f, 355f, darkPaint)
        return bmp
    }

    private fun renderAlienSticker(): Bitmap {
        val size = 512
        val bmp = createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val greenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF66BB6A.toInt()
            style = Paint.Style.FILL
        }
        val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1B1B1B.toInt()
            style = Paint.Style.FILL
        }
        val eyeHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xDDFFFFFF.toInt()
            style = Paint.Style.FILL
        }

        val headPath = Path().apply {
            moveTo(256f, 50f)
            cubicTo(410f, 50f, 440f, 190f, 390f, 310f)
            cubicTo(350f, 400f, 290f, 460f, 256f, 460f)
            cubicTo(222f, 460f, 162f, 400f, 122f, 310f)
            cubicTo(72f, 190f, 102f, 50f, 256f, 50f)
            close()
        }
        canvas.drawPath(headPath, greenPaint)

        canvas.save()
        canvas.rotate(24f, 180f, 250f)
        canvas.drawOval(RectF(135f, 190f, 225f, 310f), eyePaint)
        canvas.drawCircle(175f, 230f, 12f, eyeHighlight)
        canvas.restore()

        canvas.save()
        canvas.rotate(-24f, 332f, 250f)
        canvas.drawOval(RectF(287f, 190f, 377f, 310f), eyePaint)
        canvas.drawCircle(327f, 230f, 12f, eyeHighlight)
        canvas.restore()

        canvas.drawCircle(246f, 385f, 3f, eyePaint)
        canvas.drawCircle(266f, 385f, 3f, eyePaint)
        return bmp
    }
}
