package io.github.helterfall.ramen.runtime.systemnnn

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SystemNnnPlayerScreenCompositionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun step131MeasuresCenterAndBrightEv0601aPixelsAfterEachNativeLayer() {
        composeRule.mainClock.autoAdvance = false

        // The game bitmap is not included in the repository or trace attachment.
        // This full-size deterministic fixture places a bright triangle at source
        // (225,150), and preserves the trace's dark center sample.
        val ev0601a = Bitmap.createBitmap(900, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.rgb(29, 21, 21))
            for (y in 30 until 430) {
                val left = (20 + (y - 30) * 1.04f).toInt()
                val right = (880 - (y - 30) * 1.04f).toInt()
                for (x in left.coerceAtLeast(0)..right.coerceAtMost(899)) {
                    setPixel(x, y, AndroidColor.rgb(246, 245, 245))
                }
            }
            for (y in 185 until 325) {
                for (x in 405 until 492) {
                    val dx = x - 448
                    val dy = y - 210
                    if ((dx * dx + (dy * 2 / 3) * (dy * 2 / 3) <= 28 * 28) ||
                        (x in 432..464 && y in 218..310)
                    ) setPixel(x, y, AndroidColor.rgb(28, 22, 20))
                }
            }
            setHasAlpha(true)
        }
        val keBitmap = Bitmap.createBitmap(320, 160, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.TRANSPARENT)
            setHasAlpha(true)
        }
        val taoppt01 = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val band = ((x / 17 + y / 11) % 5) * 5
                    setPixel(x, y, AndroidColor.rgb(174 + band, 124 + band, 48 + band))
                }
            }
            setHasAlpha(false)
        }
        val sprites = mapOf(
            1 to SystemNnnSpriteBitmap(
                resourceId = "ev0601a",
                bitmap = ev0601a,
                layerIndex = 1,
                nativeRect = SystemNnnNativeRect(0, 0, 900, 600),
                nativeDestinationRectFrom = SystemNnnNativeRect(-85, 0, 900, 600),
                nativeEffectId = 65,
                nativeEffectParameters = listOf(300, 0, 0, 100, 100, 101, 101, 5, 2, 0, 100, 100, 0, 0)
            ),
            7 to SystemNnnSpriteBitmap(
                resourceId = "ta_sys_ke1",
                bitmap = keBitmap,
                layerIndex = 7,
                nativeRect = SystemNnnNativeRect(0, 0, 320, 160),
                nativeEffectId = 27,
                nativeEffectParameters = listOf(1, 32, 32, 16, 0, 10, 5, 1, 12, 81, 4, 120)
            ),
            9 to SystemNnnSpriteBitmap(
                resourceId = "taoppt01",
                bitmap = taoppt01,
                layerIndex = 9,
                nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
                nativeEffectId = 8,
                nativeEffectParameters = listOf(20, 56)
            )
        )
        val effects = listOf(
            SystemNnnActiveLayerEffect(0, 54, emptyList()),
            SystemNnnActiveLayerEffect(
                6, 55, listOf(20, 0, 0, 800, 600, 5, 1, 21, 19, 9, 200, 80, 30), 0xB10L
            ),
            SystemNnnActiveLayerEffect(
                8, 29, listOf(0, 1, 10, 30, 5, 60, 0, 0, 800, 600), 0xCBCL
            ),
            SystemNnnActiveLayerEffect(
                10, 100, listOf(9_999, 2, 1, 7, 26, 1, 0, 0, 0, 0, 0, 1, 4, 0)
            ),
            SystemNnnActiveLayerEffect(11, 10, listOf(60, 0, 0, 0, 0), 0xD20L)
        )
        val layerPrefixes = listOf(
            listOf(0, 1),
            listOf(0, 1, 6),
            listOf(0, 1, 6, 7),
            listOf(0, 1, 6, 7, 8),
            listOf(0, 1, 6, 7, 8, 9),
            listOf(0, 1, 6, 7, 8, 9, 10),
            listOf(0, 1, 6, 7, 8, 9, 10, 11)
        )
        val orderedLayers = mutableStateOf(layerPrefixes.first())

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
                    Box(Modifier.size(sceneWidth, sceneHeight).align(Alignment.Center).testTag("step131-scene")) {
                        SystemNnnNativeLayerStack(
                            orderedLayers = orderedLayers.value,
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
                            inlineHaikeiYure = orderedLayers.value.contains(10),
                            screenEffectLayerIndex = 10,
                            inlineHaikeiYureParameters = listOf(9_999, 2, 1, 7, 26, 1, 0, 0, 0, 0, 0, 1, 4, 0),
                            drawDrivenEffectFrame = 60
                        )
                    }
                }
            }
        }

        val measured = mutableListOf<String>()
        layerPrefixes.forEachIndexed { index, prefix ->
            composeRule.runOnIdle { orderedLayers.value = prefix }
            composeRule.waitForIdle()
            val pixels = composeRule.onNodeWithTag("step131-scene").captureToImage().toPixelMap()
            val center = pixels[pixels.width / 2, pixels.height / 2]
            // STRETCHBLT now scales around dstRectFrom's center: source
            // (225,150) lands near logical (138,149), before HAIKEYIYURE jitter.
            val expectedX = (138f / 800f * pixels.width).toInt()
            val expectedY = (149f / 600f * pixels.height).toInt()
            var brightest = 0f
            for (dy in -4..4) for (dx in -4..4) {
                val x = (expectedX + dx).coerceIn(0, pixels.width - 1)
                val y = (expectedY + dy).coerceIn(0, pixels.height - 1)
                val color = pixels[x, y]
                brightest = maxOf(brightest, (color.red + color.green + color.blue) / 3f)
            }
            var globalBrightest = 0f
            var globalBrightestX = -1
            var globalBrightestY = -1
            for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                val color = pixels[x, y]
                val value = (color.red + color.green + color.blue) / 3f
                if (value > globalBrightest) {
                    globalBrightest = value
                    globalBrightestX = x
                    globalBrightestY = y
                }
            }
            val record = "after=${prefix.last()} center=#%08X brightProbe=%.3f globalBrightest=%.3f@%d,%d source=#%08X".format(
                center.toArgb(), brightest, globalBrightest, globalBrightestX, globalBrightestY,
                ev0601a.getPixel(225, 150)
            )
            measured += record
            android.util.Log.i("SystemNnnStep131Probe", record)
            assertTrue(
                "Step 131 bright ev0601a sample was lost at layer ${prefix.last()}: $measured",
                brightest > 0.52f
            )
        }
    }

    @Test
    fun step157FlashLayer13PulsesAboveNativeTextAtDrawDrivenFrames() {
        composeRule.mainClock.autoAdvance = false

        val textBitmap = Bitmap.createBitmap(800, 89, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.WHITE)
            setHasAlpha(true)
        }
        val sprites = mapOf(
            12 to SystemNnnSpriteBitmap(
                resourceId = "taopmes01",
                bitmap = textBitmap,
                layerIndex = 12,
                nativeRect = SystemNnnNativeRect(1, 250, 800, 89),
                nativeEffectId = 0
            )
        )
        val effects = listOf(
            SystemNnnActiveLayerEffect(0, 54, emptyList()),
            SystemNnnActiveLayerEffect(
                10, 100, listOf(9_999, 2, 1, 7, 26, 1, 0, 0, 0, 0, 0, 1, 4, 0)
            ),
            SystemNnnActiveLayerEffect(13, 17, listOf(40, 2, 21, 0, 0, 0))
        )
        val drawFrame = mutableIntStateOf(0)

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
                        drawDrivenEffectFrame = drawFrame.intValue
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
        assertTrue("First FLASH pulse should cover taopmes01 at native frame 0", centerPixelRed() < 0.05f)

        composeRule.runOnIdle { drawFrame.intValue = 2 }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertTrue("Text returns at native FLASH frame 2 (first off interval)", centerPixelRed() > 0.95f)

        composeRule.runOnIdle { drawFrame.intValue = 23 }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertTrue("Second FLASH pulse should cover taopmes01 at frame 23", centerPixelRed() < 0.05f)

        composeRule.runOnIdle { drawFrame.intValue = 25 }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertTrue("Text returns at native FLASH frame 25 (second off interval)", centerPixelRed() > 0.95f)

        composeRule.runOnIdle { drawFrame.intValue = 40 }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertTrue(
            "Native FLASH CountMax changes the effect to a persistent black FILL",
            centerPixelRed() < 0.05f
        )
    }

    @Test
    fun fadeInStaysAtNativeLayerPositionBelowHigherTextAndRevealsBackground() {
        composeRule.mainClock.autoAdvance = false

        val backgroundBitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.WHITE)
            setHasAlpha(false)
        }
        val textBitmap = Bitmap.createBitmap(800, 89, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.WHITE)
            setHasAlpha(true)
        }
        val sprites = mapOf(
            0 to SystemNnnSpriteBitmap(
                resourceId = "white-background",
                bitmap = backgroundBitmap,
                layerIndex = 0,
                nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
                nativeEffectId = 0
            ),
            12 to SystemNnnSpriteBitmap(
                resourceId = "taopmes01",
                bitmap = textBitmap,
                layerIndex = 12,
                nativeRect = SystemNnnNativeRect(1, 250, 800, 89),
                nativeEffectId = 0
            )
        )
        val drawFrame = mutableIntStateOf(0)
        val effects = listOf(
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
                    Box(
                        Modifier.size(sceneWidth, sceneHeight)
                            .align(Alignment.Center)
                            .testTag("fade-in-scene")
                    ) {
                        SystemNnnNativeLayerStack(
                            orderedLayers = listOf(0, 11, 12),
                            spritesByLayer = sprites,
                            hiddenPartnerLayers = emptySet(),
                            changePartners = emptyMap(),
                            standaloneLayerEffects = effects,
                            stepNumber = 18L,
                            viewportWidth = sceneWidth,
                            viewportHeight = sceneHeight,
                            referenceWidth = 800f,
                            referenceHeight = 600f,
                            frameTimeMillis = 10,
                            onBitmapDisposed = {},
                            inlineHaikeiYure = false,
                            screenEffectLayerIndex = 10,
                            inlineHaikeiYureParameters = emptyList(),
                            drawDrivenEffectFrame = drawFrame.intValue
                        )
                    }
                }
            }
        }

        fun redAtFraction(yFraction: Float): Float {
            val pixels = composeRule.onNodeWithTag("fade-in-scene").captureToImage().toPixelMap()
            return pixels[pixels.width / 2, (pixels.height * yFraction).toInt()].red
        }

        composeRule.waitForIdle()
        assertTrue(
            "FADEIN at layer 11 darkens lower background at frame 0",
            redAtFraction(0.25f) < 0.05f
        )
        assertTrue(
            "Higher native text layer 12 is drawn after FADEIN layer 11",
            redAtFraction(0.5f) > 0.95f
        )

        composeRule.runOnIdle { drawFrame.intValue = 30 }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val midpointBackground = redAtFraction(0.25f)
        assertTrue(
            "FADEIN reveals the lower background smoothly at frame 30; red=$midpointBackground",
            midpointBackground in 0.35f..0.65f
        )
        assertTrue("Higher text remains above FADEIN", redAtFraction(0.5f) > 0.95f)

        composeRule.runOnIdle { drawFrame.intValue = 60 }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertTrue("The background is fully visible at FADEIN CountMax",
            redAtFraction(0.25f) > 0.95f)
        assertTrue("Higher text remains visible at FADEIN CountMax",
            redAtFraction(0.5f) > 0.95f)
    }

    @Test
    fun gradationCaptureCollectorSurvivesAFrameChangeDuringAnInFlightCapture() {
        composeRule.mainClock.autoAdvance = false
        val requestedFrame = mutableIntStateOf(0)
        val captured = mutableListOf<Pair<Int, Int>>()
        val captureFailures = mutableListOf<Throwable>()

        composeRule.setContent {
            val prefixCapture = rememberGraphicsLayer()
            LaunchedEffect(prefixCapture) {
                collectSystemNnnScreenEffectPrefixFrames(
                    layer = prefixCapture,
                    frames = snapshotFlow { requestedFrame.intValue }
                ) { frame, bitmap, failure ->
                    failure?.let(captureFailures::add)
                    bitmap?.let {
                        captured += (frame to it.getPixel(0, 0))
                        it.recycle()
                    }
                }
            }
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    prefixCapture.record {
                        drawRect(if (requestedFrame.intValue == 0) Color.Red else Color.Blue)
                    }
                    drawContent()
                }
            )
        }

        // The capture helper suspends for two frame callbacks. Change the
        // effect frame after the first callback, while that capture is in flight.
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.runOnIdle { requestedFrame.intValue = 1 }
        repeat(8) { composeRule.mainClock.advanceTimeByFrame() }
        composeRule.waitForIdle()

        assertTrue("The in-flight capture should complete without composition cancellation", captureFailures.isEmpty())
        assertTrue("The initial request should be serviced", captured.any { it.first == 0 })
        assertTrue(
            "The newer frame request must be captured after the in-flight request",
            captured.any { it.first == 1 && it.second == AndroidColor.BLUE }
        )
    }

    @Test
    fun gradation50UsesTheRecordedPrefixAndRemainsBelowTheNextNativeLayer() {
        val sourceBitmap = mutableStateOf<Bitmap?>(null)
        val parameters = listOf(
            120, -133, -147, -161, -229, -237, -247, 0, 0,
            -133, -147, -161, -229, -237, -247
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                val prefixCapture = rememberGraphicsLayer()
                LaunchedEffect(prefixCapture) {
                    sourceBitmap.value = captureSystemNnnScreenEffectPrefix(
                        prefixCapture,
                        targetWidth = 80,
                        targetHeight = 60
                    )
                }
                Box(Modifier.fillMaxSize().testTag("gradation-scene")) {
                    Box(
                        Modifier.fillMaxSize().drawWithContent {
                            prefixCapture.record { this@drawWithContent.drawContent() }
                            drawContent()
                        }
                    ) {
                        Box(Modifier.fillMaxSize().background(Color(0xFFF0F0F0)))
                    }
                    sourceBitmap.value?.let { captured ->
                        SystemNnnScreenEffectOverlay(
                            effectId = 50,
                            parameters = parameters,
                            frame = 0,
                            referenceWidth = 800f,
                            referenceHeight = 600f,
                            sourceBitmap = captured,
                            savedGetBufferBitmap = null,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    // Native layers with an index greater than GRADATION's
                    // layer are painted after the screen-buffer effect.
                    Box(Modifier.fillMaxSize().background(Color.Blue.copy(alpha = 0.5f)))
                }
            }
        }

        composeRule.waitUntil(10_000L) { sourceBitmap.value != null }
        composeRule.waitForIdle()
        assertTrue(
            "Screen-buffer CPU effects should receive the logical-resolution capture",
            sourceBitmap.value?.width == 80 && sourceBitmap.value?.height == 60
        )
        val pixels = composeRule.onNodeWithTag("gradation-scene").captureToImage().toPixelMap()
        val center = pixels[pixels.width / 2, pixels.height / 2]
        assertTrue(
            "The upper native layer must remain visible above the GRADATION result; center=$center",
            center.blue > 0.40f && center.red < 0.20f
        )
    }


    @Test
    fun gradationKeepsCapturingLiveCloudPixelsAfterItsColorClockCompletes() {
        composeRule.mainClock.autoAdvance = false
        val gradationFrame = mutableIntStateOf(120)
        val cloudFrame = mutableIntStateOf(0)
        val captureTick = mutableIntStateOf(0)
        val capturedPixels = mutableListOf<Pair<Int, Int>>()
        val captureFailures = mutableListOf<Throwable>()

        composeRule.setContent {
            val prefixCapture = rememberGraphicsLayer()
            LaunchedEffect(prefixCapture) {
                collectSystemNnnScreenEffectPrefixFrames(
                    layer = prefixCapture,
                    frames = snapshotFlow { captureTick.intValue },
                    targetWidth = 1,
                    targetHeight = 1
                ) { _, bitmap, failure ->
                    failure?.let(captureFailures::add)
                    bitmap?.let {
                        capturedPixels += gradationFrame.intValue to it.getPixel(0, 0)
                        it.recycle()
                    }
                }
            }
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    prefixCapture.record {
                        drawRect(if (cloudFrame.intValue == 0) Color.Red else Color.Blue)
                    }
                    drawContent()
                }
            )
        }

        composeRule.mainClock.advanceTimeByFrame()
        repeat(6) { composeRule.mainClock.advanceTimeByFrame() }
        composeRule.waitForIdle()
        assertTrue("The last GRADATION color frame should be captured initially",
            capturedPixels.any { it.first == 120 && it.second == AndroidColor.RED })

        // GRADATION is already at CountMax=120. Only the animated CLOUD source
        // changes; a live screen-buffer effect must still refresh its prefix.
        composeRule.runOnIdle {
            cloudFrame.intValue = 1
            captureTick.intValue = 1
        }
        repeat(8) { composeRule.mainClock.advanceTimeByFrame() }
        composeRule.waitForIdle()

        assertTrue("A new capture must contain the moved CLOUD even after GRADATION stops",
            capturedPixels.any { it.first == 120 && it.second == AndroidColor.BLUE })
        assertTrue("Screen-prefix captures should not fail", captureFailures.isEmpty())
    }

    @Test
    fun colorAddSubUsesFullByteOffsetsForTheRoadSceneCharacter() {
        composeRule.mainClock.autoAdvance = false
        val parameters = listOf(60, -130, -255, -255, -130, -255, -255, 1, 0, 0)
        val characterBitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.WHITE)
            setHasAlpha(false)
        }
        val sprites = mapOf(
            7 to SystemNnnSpriteBitmap(
                resourceId = "road-scene-character",
                bitmap = characterBitmap,
                layerIndex = 7,
                nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
                nativeEffectId = 99,
                nativeEffectParameters = parameters
            )
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(Modifier.size(800.dp, 600.dp).testTag("color-add-sub-character")) {
                    SystemNnnNativeLayerStack(
                        orderedLayers = listOf(7),
                        spritesByLayer = sprites,
                        hiddenPartnerLayers = emptySet(),
                        changePartners = emptyMap(),
                        standaloneLayerEffects = emptyList(),
                        stepNumber = 1_018L,
                        viewportWidth = 800.dp,
                        viewportHeight = 600.dp,
                        referenceWidth = 800f,
                        referenceHeight = 600f,
                        frameTimeMillis = 60_000,
                        onBitmapDisposed = {},
                        inlineHaikeiYure = false,
                        screenEffectLayerIndex = 5,
                        inlineHaikeiYureParameters = emptyList()
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val center = composeRule.onNodeWithTag("color-add-sub-character")
            .captureToImage().toPixelMap()[400, 300]
        val actual = center.toArgb()
        assertTrue(
            "Native COLORADDSUB must produce the expected saturated red tint; actual=" + actual,
            AndroidColor.red(actual) in 124..126
        )
        assertTrue(
            "Green must be fully subtracted (within one rasterization unit)",
            AndroidColor.green(actual) in 0..1
        )
        assertTrue(
            "Blue must be fully subtracted (within one rasterization unit)",
            AndroidColor.blue(actual) in 0..1
        )
    }

    @Test
    fun layerTwoFillClearsTheFramebufferBeforeSubsequentImageLayerReplay() {
        val redBitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.RED)
            setHasAlpha(false)
        }
        val greenBitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.GREEN)
            setHasAlpha(false)
        }
        val sprites = mapOf(
            0 to SystemNnnSpriteBitmap(
                resourceId = "lower-layer-zero",
                bitmap = redBitmap,
                layerIndex = 0,
                nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
                nativeEffectId = 0,
                nativeEffectCommandOffset = 200L
            ),
            1 to SystemNnnSpriteBitmap(
                resourceId = "lower-layer-one",
                bitmap = greenBitmap,
                layerIndex = 1,
                nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
                nativeEffectId = 0,
                nativeEffectCommandOffset = 200L
            )
        )
        val effects = listOf(SystemNnnActiveLayerEffect(2, 54, emptyList(), commandOffset = 150L))
        val orderedLayers = SystemNnnVisualEffectMath.nativeLayerRenderOrder(
            bitmapLayerIndices = sprites.keys,
            effectLayers = effects.map { it.layerIndex to it.effectId }
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(Modifier.size(800.dp, 600.dp).testTag("fill-layer-two-scene")) {
                    SystemNnnNativeLayerStack(
                        orderedLayers = orderedLayers,
                        spritesByLayer = sprites,
                        hiddenPartnerLayers = emptySet(),
                        changePartners = emptyMap(),
                        standaloneLayerEffects = effects,
                        stepNumber = 906L,
                        viewportWidth = 800.dp,
                        viewportHeight = 600.dp,
                        referenceWidth = 800f,
                        referenceHeight = 600f,
                        frameTimeMillis = 60_000,
                        onBitmapDisposed = {},
                        inlineHaikeiYure = false,
                        screenEffectLayerIndex = 10,
                        inlineHaikeiYureParameters = emptyList()
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val center = composeRule.onNodeWithTag("fill-layer-two-scene")
            .captureToImage().toPixelMap()[400, 300]
        assertEquals(
            "Images submitted after layer-2 FILL must be replayed over the cleared framebuffer",
            AndroidColor.GREEN,
            center.toArgb()
        )
    }


    @Test
    fun layerTwoFillRemainsAboveImageLayersWhenTheyHaveNoLaterDrawCommand() {
        val redBitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.RED)
            setHasAlpha(false)
        }
        val greenBitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.GREEN)
            setHasAlpha(false)
        }
        val sprites = mapOf(
            0 to SystemNnnSpriteBitmap(
                resourceId = "earlier-layer-zero",
                bitmap = redBitmap,
                layerIndex = 0,
                nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
                nativeEffectId = 0,
                nativeEffectCommandOffset = 100L
            ),
            1 to SystemNnnSpriteBitmap(
                resourceId = "earlier-layer-one",
                bitmap = greenBitmap,
                layerIndex = 1,
                nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
                nativeEffectId = 0,
                nativeEffectCommandOffset = 100L
            )
        )
        val effects = listOf(SystemNnnActiveLayerEffect(2, 54, emptyList(), commandOffset = 150L))
        val orderedLayers = SystemNnnVisualEffectMath.nativeLayerRenderOrder(
            bitmapLayerIndices = sprites.keys,
            effectLayers = effects.map { it.layerIndex to it.effectId }
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(Modifier.size(800.dp, 600.dp).testTag("earlier-fill-layer-two-scene")) {
                    SystemNnnNativeLayerStack(
                        orderedLayers = orderedLayers,
                        spritesByLayer = sprites,
                        hiddenPartnerLayers = emptySet(),
                        changePartners = emptyMap(),
                        standaloneLayerEffects = effects,
                        stepNumber = 906L,
                        viewportWidth = 800.dp,
                        viewportHeight = 600.dp,
                        referenceWidth = 800f,
                        referenceHeight = 600f,
                        frameTimeMillis = 60_000,
                        onBitmapDisposed = {},
                        inlineHaikeiYure = false,
                        screenEffectLayerIndex = 10,
                        inlineHaikeiYureParameters = emptyList()
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val center = composeRule.onNodeWithTag("earlier-fill-layer-two-scene")
            .captureToImage().toPixelMap()[400, 300]
        assertEquals(
            "FILL must still clear picture content whose last draw command preceded it",
            AndroidColor.BLACK,
            center.toArgb()
        )
    }



    @Test
    fun sameLayerFillPainterCoversItsBitmapAtNativeLayerPosition() {
        val blueBitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.BLUE)
            setHasAlpha(false)
        }
        val sprite = SystemNnnSpriteBitmap(
            resourceId = "red-fill-background",
            bitmap = blueBitmap,
            layerIndex = 0,
            nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
            nativeEffectId = 54,
            nativeEffectParameters = listOf(20, 255, 0, 0),
            nativeEffectCommandOffset = 100L
        )
        val sprites = mapOf(0 to sprite)
        val effects = listOf(
            SystemNnnActiveLayerEffect(
                layerIndex = 0,
                effectId = 54,
                parameters = listOf(20, 255, 0, 0),
                commandOffset = 100L
            )
        ).filter { effect ->
            SystemNnnVisualEffectMath.shouldRenderStandaloneLayerPainter(
                effect.effectId, sprites[effect.layerIndex]?.nativeEffectId
            )
        }
        val orderedLayers = SystemNnnVisualEffectMath.nativeLayerRenderOrder(
            bitmapLayerIndices = sprites.keys,
            effectLayers = effects.map { it.layerIndex to it.effectId }
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(Modifier.size(800.dp, 600.dp).testTag("same-layer-fill-scene")) {
                    SystemNnnNativeLayerStack(
                        orderedLayers = orderedLayers,
                        spritesByLayer = sprites,
                        hiddenPartnerLayers = emptySet(),
                        changePartners = emptyMap(),
                        standaloneLayerEffects = effects,
                        stepNumber = 1_373L,
                        viewportWidth = 800.dp,
                        viewportHeight = 600.dp,
                        referenceWidth = 800f,
                        referenceHeight = 600f,
                        frameTimeMillis = 60_000,
                        onBitmapDisposed = {},
                        inlineHaikeiYure = false,
                        screenEffectLayerIndex = 10,
                        inlineHaikeiYureParameters = emptyList()
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val center = composeRule.onNodeWithTag("same-layer-fill-scene")
            .captureToImage().toPixelMap()[400, 300].toArgb()
        assertEquals(
            "Layer-0 FILL must be painted after its bitmap, before higher native layers",
            AndroidColor.RED,
            center
        )
    }

    @Test
    fun lowerLayerFadeRunsBeforeHigherCharacterLayer() {
        val whiteBitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.WHITE)
            setHasAlpha(false)
        }
        val redCharacterBitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.RED)
            setHasAlpha(false)
        }
        val sprites = mapOf(
            0 to SystemNnnSpriteBitmap(
                resourceId = "white-background",
                bitmap = whiteBitmap,
                layerIndex = 0,
                nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
                nativeEffectId = 0
            ),
            7 to SystemNnnSpriteBitmap(
                resourceId = "character-above-fade",
                bitmap = redCharacterBitmap,
                layerIndex = 7,
                nativeRect = SystemNnnNativeRect(0, 0, 800, 600),
                nativeEffectId = 0
            )
        )
        val effects = listOf(SystemNnnActiveLayerEffect(
            layerIndex = 5,
            effectId = 10,
            parameters = listOf(20, 0, 0, 0),
            commandOffset = 150L
        ))
        val orderedLayers = SystemNnnVisualEffectMath.nativeLayerRenderOrder(
            bitmapLayerIndices = sprites.keys,
            effectLayers = effects.map { it.layerIndex to it.effectId }
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(Modifier.size(800.dp, 600.dp).testTag("ordered-fade-scene")) {
                    SystemNnnNativeLayerStack(
                        orderedLayers = orderedLayers,
                        spritesByLayer = sprites,
                        hiddenPartnerLayers = emptySet(),
                        changePartners = emptyMap(),
                        standaloneLayerEffects = effects,
                        stepNumber = 1_540L,
                        viewportWidth = 800.dp,
                        viewportHeight = 600.dp,
                        referenceWidth = 800f,
                        referenceHeight = 600f,
                        frameTimeMillis = 60_000,
                        onBitmapDisposed = {},
                        inlineHaikeiYure = false,
                        screenEffectLayerIndex = 10,
                        inlineHaikeiYureParameters = emptyList()
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val center = composeRule.onNodeWithTag("ordered-fade-scene")
            .captureToImage().toPixelMap()[400, 300].toArgb()
        assertEquals(
            "A layer-5 fade must not be moved above the higher layer-7 character",
            AndroidColor.RED,
            center
        )
    }
}
