package io.github.helterfall.ramen.runtime.kirikiri

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KirikiriAndroidFontRendererTest {
    @Test
    fun systemTypefaceRendersMultilingualTextIntoBoundedBgraPixels() {
        val image = KirikiriAndroidFontRenderer.render(
            text = "KAG3 — Visual Novel\n日本語の文章",
            textSizePx = 28f,
            colorArgb = Color.WHITE,
            maxWidthPx = 640
        )

        assertEquals(640, image.width)
        assertTrue(image.height > 0)
        assertTrue(image.height <= 8192)
        assertEquals(image.width * image.height * 4, image.pixelsBgra.size)
        assertTrue(image.pixelsBgra.any { it.toInt() != 0 })
    }
}
