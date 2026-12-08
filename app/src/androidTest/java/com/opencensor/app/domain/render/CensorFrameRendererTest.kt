package com.opencensor.app.domain.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.NormalizedRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CensorFrameRendererTest {

    @Test
    fun applyCensorToRegion_solidColorFillsTargetAreaAndPreservesUntouchedBorder() {
        val bgColor = Color.BLUE
        val src = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val out = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        try {
            Canvas(src).drawColor(bgColor)
            val canvas = Canvas(out)
            canvas.drawBitmap(src, 0f, 0f, null)

            val renderer = CensorFrameRenderer()
            renderer.applyCensorToRegion(
                canvas = canvas,
                sourceBitmap = src,
                normBox = NormalizedRect(0.25f, 0.25f, 0.75f, 0.75f),
                config = CensorConfig(
                    isCensored = true,
                    censorType = CensorType.SOLID_COLOR,
                    maskShape = MaskShape.RECTANGLE,
                    solidColorArgb = Color.RED,
                    safetyMargin = 0f
                ),
                canvasWidth = 200f,
                canvasHeight = 200f
            )

            assertEquals("Center pixel must be solid red", Color.RED, out.getPixel(100, 100))
            assertEquals("Untouched corner pixel must stay blue", bgColor, out.getPixel(10, 10))
            assertEquals("Untouched bottom-right border must stay blue", bgColor, out.getPixel(190, 190))
        } finally {
            src.recycle()
            out.recycle()
        }
    }

    @Test
    fun applyCensorToRegion_blurSoftensHighContrastInteriorAndPreservesBorder() {
        val borderColor = Color.rgb(20, 40, 80)
        val src = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        val out = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        try {
            val srcCanvas = Canvas(src)
            srcCanvas.drawColor(borderColor)
            val stripePaint = Paint()
            for (x in 60 until 180 step 4) {
                stripePaint.color = if (((x - 60) / 4) % 2 == 0) Color.WHITE else Color.BLACK
                srcCanvas.drawRect(x.toFloat(), 60f, (x + 4).toFloat(), 180f, stripePaint)
            }

            val outCanvas = Canvas(out)
            outCanvas.drawBitmap(src, 0f, 0f, null)

            val renderer = CensorFrameRenderer()
            renderer.applyCensorToRegion(
                canvas = outCanvas,
                sourceBitmap = src,
                normBox = NormalizedRect(0.25f, 0.25f, 0.75f, 0.75f),
                config = CensorConfig(
                    isCensored = true,
                    censorType = CensorType.BLUR,
                    maskShape = MaskShape.ELLIPSE,
                    blurStrength = 28f,
                    safetyMargin = 0f
                ),
                canvasWidth = 240f,
                canvasHeight = 240f
            )

            // Interior black/white stripes must blend toward gray under blur
            val centerRed = Color.red(out.getPixel(120, 120))
            assertTrue("Expected blurred stripe mid-tone in center, got red=$centerRed", centerRed in 40..215)
            // Corner pixel outside the ellipse must stay untouched
            assertEquals("Border outside ellipse must stay unchanged", borderColor, out.getPixel(12, 12))
        } finally {
            src.recycle()
            out.recycle()
        }
    }
}
