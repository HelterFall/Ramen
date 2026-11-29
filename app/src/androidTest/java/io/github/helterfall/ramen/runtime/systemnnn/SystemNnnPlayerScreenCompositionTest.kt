package io.github.helterfall.ramen.runtime.systemnnn

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SystemNnnPlayerScreenCompositionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun film18Frame70ComposesEv0601aUnderTransWithFadeComplete() {
        composeRule.mainClock.autoAdvance = false

        val ev0601a = Bitmap.createBitmap(900, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.BLACK)
            for (y in 130 until 171) {
                for (x in 200 until 281) setPixel(x, y, AndroidColor.rgb(246, 245, 245))
            }
            setHasAlpha(true)
        }
        val keBitmap = Bitmap.createBitmap(320, 160, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.TRANSPARENT)
            setHasAlpha(true)
        }
        val taoppt01 = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.rgb(184, 138, 54))
            setHasAlpha(true)
        }
        val taopmes01 = Bitmap.createBitmap(800, 89, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.TRANSPARENT)
            setHasAlpha(true)
        }

        val sprites = mapOf(
            1 to SystemNnnSpriteBitmap(
                resourceId = "ev0601a",
                bitmap = ev0601a,
                layerIndex = 1,
                nativeRect = SystemNnnNativeRect(-50, 0, 900, 600),
                nativeEffectId = 65,
                nativeEffectParameters = listOf(300, 0, 0, 101, 101, 101, 101, 5, 2, 0, 100, 100, 0, 0)
            ),
            7 to SystemNnnSpriteBitmap(
                resourceId = "ta_sys_ke1",
                bitmap = keBitmap,
                layerIndex = 7,
                nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
                nativeEffectId = 27,
                nativeEffectParameters = listOf(1, 32, 32, 0, 0, 10, 5, 1, 12, 81, 4, 120)
            ),
            9 to SystemNnnSpriteBitmap(
                resourceId = "taoppt01",
                bitmap = taoppt01,
                layerIndex = 9,
                nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
                nativeEffectId = 8,
                nativeEffectParameters = listOf(20, 56)
            ),
            12 to SystemNnnSpriteBitmap(
                resourceId = "taopmes01",
                bitmap = taopmes01,
                layerIndex = 12,
                nativeRect = SystemNnnNativeRect(1, 250, 800, 89),
                nativeEffectId = 0
            )
        )
        val effects = listOf(
            SystemNnnActiveLayerEffect(0, 54, emptyList()),
            SystemNnnActiveLayerEffect(
                6, 55, listOf(20, 0, 0, 800, 600, 5, 1, 21, 19, 9, 200, 80, 30), 0xB24L
            ),
            SystemNnnActiveLayerEffect(
                8, 29, listOf(0, 1, 10, 30, 5, 60, 0, 0, 800, 600), 0xC14L
            ),
            SystemNnnActiveLayerEffect(
                10, 100, listOf(9_999, 2, 1, 7, 26, 1, 0, 0, 0, 0, 0, 1, 4, 0)
            ),
            SystemNnnActiveLayerEffect(11, 10, listOf(60, 0, 0, 0, 0))
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val logicalAspectRatio = 800f / 600f
                    val sceneWidth = if (maxWidth.value / maxHeight.value > logicalAspectRatio) {
                        maxHeight * logicalAspectRatio
                    } else {
                        maxWidth
                    }
                    val sceneHeight = if (maxWidth.value / maxHeight.value > logicalAspectRatio) {
                        maxHeight
                    } else {
                        maxWidth / logicalAspectRatio
                    }
                    Box(Modifier.size(sceneWidth, sceneHeight).align(Alignment.Center).testTag("scene")) {
                        SystemNnnNativeLayerStack(
                        orderedLayers = listOf(0, 1, 6, 7, 8, 9, 10, 11, 12),
                        spritesByLayer = sprites,
                        hiddenPartnerLayers = emptySet(),
                        changePartners = emptyMap(),
                        standaloneLayerEffects = effects,
                        stepNumber = 131L,
                        viewportWidth = sceneWidth,
                        viewportHeight = sceneHeight,
                        referenceWidth = 800f,
                        referenceHeight = 600f,
                        frameTimeMillis = 60_000,
                        onBitmapDisposed = {},
                        inlineHaikeiYure = true,
                        screenEffectLayerIndex = 10,
                        inlineHaikeiYureParameters = listOf(9_999, 2, 1, 7, 26, 1, 0, 0, 0, 0, 0, 1, 4, 0),
                        drawDrivenEffectFrame = 70
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val pixels = composeRule.onNodeWithTag("scene").captureToImage().toPixelMap()
        var visiblePixelCount = 0
        val sampleLeft = (100f / 800f * pixels.width).toInt()
        val sampleRight = (172f / 800f * pixels.width).toInt()
        val sampleTop = (132f / 600f * pixels.height).toInt()
        val sampleBottom = (168f / 600f * pixels.height).toInt()
        for (y in sampleTop until sampleBottom) {
            for (x in sampleLeft until sampleRight) {
                val color = pixels[x, y]
                if (color.red > 0.58f && color.green > 0.46f && color.blue > 0.25f) {
                    visiblePixelCount++
                }
            }
        }
        assertTrue(
            "ev0601a should remain visible under TRANS(56%) when FADEIN frame 70 is complete; " +
                "bright composed pixels=$visiblePixelCount",
            visiblePixelCount >= 100
        )
    }

    @Test
    fun step157FlashLayer13RemainsAboveTextWithDrawDrivenFadeIn() {
        composeRule.mainClock.autoAdvance = false

        val textBitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.WHITE)
            setHasAlpha(true)
        }
        val sprites = mapOf(
            12 to SystemNnnSpriteBitmap(
                resourceId = "taopmes01",
                bitmap = textBitmap,
                layerIndex = 12,
                nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
                nativeEffectId = 0
            )
        )
        val effects = listOf(
            SystemNnnActiveLayerEffect(0, 54, emptyList()),
            SystemNnnActiveLayerEffect(
                10, 100, listOf(9_999, 2, 1, 7, 26, 1, 0, 0, 0, 0, 0, 1, 4, 0)
            ),
            SystemNnnActiveLayerEffect(11, 10, listOf(60, 0, 0, 0, 0)),
            SystemNnnActiveLayerEffect(13, 17, listOf(40, 2, 21, 0, 0, 0))
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val logicalAspectRatio = 800f / 600f
                    val sceneWidth = if (maxWidth.value / maxHeight.value > logicalAspectRatio) {
                        maxHeight * logicalAspectRatio
                    } else {
                        maxWidth
                    }
                    val sceneHeight = if (maxWidth.value / maxHeight.value > logicalAspectRatio) {
                        maxHeight
                    } else {
                        maxWidth / logicalAspectRatio
                    }
                    Box(Modifier.size(sceneWidth, sceneHeight).align(Alignment.Center).testTag("flash-scene")) {
                        SystemNnnNativeLayerStack(
                        orderedLayers = listOf(0, 10, 11, 12, 13),
                        spritesByLayer = sprites,
                        hiddenPartnerLayers = emptySet(),
                        changePartners = emptyMap(),
                        standaloneLayerEffects = effects,
                        stepNumber = 157L,
                        viewportWidth = sceneWidth,
                        viewportHeight = sceneHeight,
                        referenceWidth = 800f,
                        referenceHeight = 600f,
                        frameTimeMillis = 10,
                        onBitmapDisposed = {},
                        inlineHaikeiYure = true,
                        screenEffectLayerIndex = 10,
                        inlineHaikeiYureParameters = listOf(9_999, 2, 1, 7, 26, 1, 0, 0, 0, 0, 0, 1, 4, 0),
                        drawDrivenEffectFrame = 70
                        )
                    }
                }
            }
        }

        fun centerPixelRed(): Float {
            val pixels = composeRule.onNodeWithTag("flash-scene").captureToImage().toPixelMap()
            return pixels[pixels.width / 2, pixels.height / 2].red
        }

        composeRule.waitForIdle()
        assertTrue("First FLASH pulse should cover taopmes01", centerPixelRed() < 0.05f)

        composeRule.mainClock.advanceTimeBy(20L)
        composeRule.waitForIdle()
        assertTrue("Text returns during the first off interval", centerPixelRed() > 0.95f)

        composeRule.mainClock.advanceTimeBy(210L)
        composeRule.waitForIdle()
        assertTrue("Second FLASH pulse should cover taopmes01", centerPixelRed() < 0.05f)

        composeRule.mainClock.advanceTimeBy(20L)
        composeRule.waitForIdle()
        assertTrue("Text returns during the second off interval", centerPixelRed() > 0.95f)

        composeRule.mainClock.advanceTimeBy(150L)
        composeRule.waitForIdle()
        assertTrue("Final FLASH fill should cover taopmes01 after CountMax", centerPixelRed() < 0.05f)
    }
}
