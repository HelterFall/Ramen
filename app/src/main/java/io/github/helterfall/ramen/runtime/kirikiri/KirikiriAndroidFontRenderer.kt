package io.github.helterfall.ramen.runtime.kirikiri

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * Font rasterization through Android's platform Typeface/Canvas APIs.
 *
 * It deliberately avoids FreeType and native font bundles. The selected family is resolved
 * by Android, so device-provided fallback fonts (including scripts outside Latin) remain
 * available to the system text shaper.
 */
object KirikiriAndroidFontRenderer {
    private const val MAX_TEXT_CHARS = 16_384
    private const val MAX_BITMAP_SIDE = 8_192

    fun render(
        text: String,
        textSizePx: Float = 32f,
        colorArgb: Int = Color.WHITE,
        maxWidthPx: Int = 1280,
        fontFamily: String? = null,
        bold: Boolean = false,
        alignment: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL
    ): RenderedTextImage {
        require(text.length <= MAX_TEXT_CHARS) { "Text exceeds the renderer character limit." }
        require(textSizePx.isFinite() && textSizePx in 6f..192f) {
            "Font size must be between 6 and 192 pixels."
        }
        require(maxWidthPx in 1..MAX_BITMAP_SIDE) { "Text width is outside the renderer bounds." }

        val style = if (bold) Typeface.BOLD else Typeface.NORMAL
        val typeface = if (fontFamily.isNullOrBlank()) {
            Typeface.create(Typeface.DEFAULT, style)
        } else {
            Typeface.create(fontFamily, style)
        }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = colorArgb
            textSize = textSizePx
            this.typeface = typeface
            isFilterBitmap = true
        }

        val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, paint, maxWidthPx)
            .setAlignment(alignment)
            .setIncludePad(true)
            .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL)
            .build()

        val height = layout.height.coerceAtLeast(1)
        require(height <= MAX_BITMAP_SIDE) { "Rendered text height exceeds the renderer bounds." }

        val bitmap = Bitmap.createBitmap(maxWidthPx, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.TRANSPARENT)
            layout.draw(canvas)

            val argb = IntArray(maxWidthPx * height)
            bitmap.getPixels(argb, 0, maxWidthPx, 0, 0, maxWidthPx, height)
            val bgra = ByteArray(argb.size * 4)
            for (i in argb.indices) {
                val pixel = argb[i]
                val offset = i * 4
                bgra[offset] = (pixel and 0xFF).toByte()
                bgra[offset + 1] = ((pixel ushr 8) and 0xFF).toByte()
                bgra[offset + 2] = ((pixel ushr 16) and 0xFF).toByte()
                bgra[offset + 3] = ((pixel ushr 24) and 0xFF).toByte()
            }
            return RenderedTextImage(maxWidthPx, height, bgra)
        } finally {
            bitmap.recycle()
        }
    }

    fun renderToCanvas(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        textSizePx: Float,
        colorArgb: Int,
        fontFamily: String? = null,
        bold: Boolean = false
    ) {
        require(text.length <= MAX_TEXT_CHARS)
        require(x.isFinite() && y.isFinite())
        require(textSizePx.isFinite() && textSizePx in 6f..192f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = colorArgb
            textSize = textSizePx
            typeface = if (fontFamily.isNullOrBlank()) {
                Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
            } else {
                Typeface.create(fontFamily, if (bold) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        var baseline = y
        val metrics = paint.fontMetrics
        val lineAdvance = metrics.descent - metrics.ascent
        for (line in text.split('\n')) {
            canvas.drawText(line, x, baseline, paint)
            baseline += lineAdvance
        }
    }
}

data class RenderedTextImage(
    val width: Int,
    val height: Int,
    /** Tightly packed BGRA8888 pixel bytes, ready for KirikiriNativeRuntime.present(). */
    val pixelsBgra: ByteArray
)
