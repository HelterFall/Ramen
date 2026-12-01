package io.github.helterfall.ramen.runtime.systemnnn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemNnnVisualEffectMathTest {

    @Test
    fun observedNativeEffectCatalogMatchesAllThirtyThreeGameEffectSignatures() {
        val expected = mapOf(
            0 to 0, 1 to 0, 2 to 5, 8 to 2, 9 to 13, 10 to 5, 11 to 4,
            17 to 6, 20 to 6, 22 to 16, 27 to 12, 29 to 9, 31 to 5, 39 to 4,
            40 to 8, 43 to 7, 50 to 15, 52 to 1, 54 to 0, 55 to 13, 56 to 8,
            63 to 15, 64 to 16, 65 to 14, 66 to 0, 69 to 13, 71 to 18, 73 to 1,
            74 to 13, 82 to 14, 99 to 10, 100 to 13, 102 to 9
        )
        val actual = SystemNnnVisualEffectMath.observedGameEffectSignatures.associate {
            it.effectId to it.parameterCount
        }
        assertEquals(expected, actual)
        assertEquals(33, actual.size)
    }
    @Test
    fun targetGameShortFormSunaAndRain2SamplesHaveNativeLayerPaths() {
        assertTrue(
            SystemNnnVisualEffectMath.hasNativeLayerEffectPath(
                29, listOf(9_999, 1, 14, 14)
            )
        )
        assertTrue(
            SystemNnnVisualEffectMath.hasNativeLayerEffectPath(
                56, listOf(0, 0, 270, 4)
            )
        )
    }

    @Test
    fun bitmaplessNativeEffectsJoinTheLayerStackInStrictLayerOrder() {
        val order = SystemNnnVisualEffectMath.nativeLayerRenderOrder(
            bitmapLayerIndices = listOf(7, 9, 12, 1),
            effectLayers = listOf(
                0 to 54,
                6 to 55,
                8 to 29,
                11 to 10,
                13 to 17,
                14 to 66
            )
        )

        assertEquals(listOf(0, 1, 6, 7, 8, 9, 11, 12, 13), order)
        for (effectId in listOf(10, 11, 17, 29, 54, 55)) {
            assertTrue(SystemNnnVisualEffectMath.hasStandaloneLayerPainter(effectId))
        }
        assertFalse(SystemNnnVisualEffectMath.hasStandaloneLayerPainter(66))
    }

    @Test
    fun framebufferLayerPaintersRemainAfterTheirOwnBitmapBlit() {
        for (effectId in listOf(10, 11, 17, 54, 55)) {
            assertTrue(
                "Framebuffer effect $effectId must still paint when its layer has a bitmap",
                SystemNnnVisualEffectMath.shouldRenderStandaloneLayerPainter(
                    effectId = effectId,
                    spriteEffectId = effectId
                )
            )
        }

        assertFalse(
            "Bitmap-local SUNA must not be painted a second time",
            SystemNnnVisualEffectMath.shouldRenderStandaloneLayerPainter(
                effectId = 29,
                spriteEffectId = 29
            )
        )
        assertTrue(
            "A bitmapless framebuffer layer still needs its standalone painter",
            SystemNnnVisualEffectMath.shouldRenderStandaloneLayerPainter(
                effectId = 54,
                spriteEffectId = null
            )
        )
    }

    @Test
    fun nativeDialogueRequiresTheMessageWindowPrintFlag() {
        val previousDialogue = "？？？\\r\\n“Когда ты будешь в моем животе!”"

        assertTrue(
            SystemNnnVisualEffectMath.shouldRenderNativeDialogue(true, previousDialogue)
        )
        assertFalse(
            SystemNnnVisualEffectMath.shouldRenderNativeDialogue(false, previousDialogue)
        )
        assertFalse(
            SystemNnnVisualEffectMath.shouldRenderNativeDialogue(true, "")
        )
    }

    @Test
    fun nativeKeUsesTheRuntimeCountMaximumInsteadOfScriptParameterZero() {
        val introParameters = listOf(1, 32, 32, 16, 0, 10, 5, 1, 12, 81, 4, 120)

        assertEquals(
            999_999,
            SystemNnnVisualEffectMath.nativeEffectDurationFrames(27, introParameters)
        )
    }

    @Test
    fun translucentLayerRetainsItsNativeOpacityDuringSourceOverComposition() {
        assertEquals(
            0.56f,
            SystemNnnVisualEffectMath.layerOpacity(8, 0, listOf(20, 56)),
            0.001f
        )
        assertEquals(
            1f,
            SystemNnnVisualEffectMath.layerOpacity(0, 0, emptyList()),
            0.001f
        )
    }

    @Test
    fun film18DrawFrameSynchronizesLayerElevenFadeWithHaikeiYure() {
        val parameters = listOf(60, 0, 0, 0, 0)
        val fadeFrame = SystemNnnVisualEffectMath.layerEffectFrame(
            drawDrivenFrame = 99,
            wallClockFrame = 24,
            durationFrames = 60
        )

        assertEquals(60, fadeFrame)
        assertEquals(
            0f,
            checkNotNull(SystemNnnVisualEffectMath.screenFade(10, fadeFrame, parameters)).alpha,
            0f
        )
        assertEquals(
            0.6f,
            checkNotNull(SystemNnnVisualEffectMath.screenFade(10, 24, parameters)).alpha,
            0.001f
        )
    }

    @Test
    fun film18Ev0601aPixelSurvivesAllSevenLayersAndTranslucentTaoppt01() {
        val placement = checkNotNull(SystemNnnVisualEffectMath.stretchBltPlacement(
            baseRect = SystemNnnNativeRect(-85, 0, 900, 600),
            logicalScreenWidth = 800,
            logicalScreenHeight = 600,
            destinationOffsetX = -85,
            destinationOffsetY = 0,
            bitmapWidth = 900,
            bitmapHeight = 600,
            scaleX = 1.01f,
            scaleY = 1.01f,
            pivot = SystemNnnVisualOffset(0f, 0f)
        ))
        assertEquals(-139f, placement.left, 0.001f)
        assertEquals(-3f, placement.top, 0.001f)
        assertEquals(909f, placement.width, 0.001f)
        assertEquals(606f, placement.height, 0.001f)

        // The viewport point maps through the native offset around the logical screen center.
        assertEquals(
            225 to 150,
            SystemNnnVisualEffectMath.stretchBltSourcePixelAtViewportPoint(
                placement, 900, 600, viewportX = 88, viewportY = 149
            )
        )

        // Reference SRC_OVER pixel buffer for layers 0,1,6,7,8,9,10,11.
        var pixel = SystemNnnVisualEffectMath.sourceOverArgb(0x00000000, 0xFF000000.toInt())
        pixel = SystemNnnVisualEffectMath.sourceOverArgb(pixel, 0xFFF6F5F5.toInt())

        // OLDFILM and KE are sparse; this logical pixel has no scratch or particle coverage.
        val oldFilm = SystemNnnVisualEffectMath.oldFilmMarks(
            frame = 99L,
            parameters = listOf(20, 0, 0, 800, 600, 5, 1, 21, 19, 9, 200, 80, 30),
            screenWidth = 800,
            screenHeight = 600,
            seed = 6 xor 0xB24
        )
        assertFalse(oldFilm.any {
            88 >= it.x && 88 < it.x + it.width && 149 >= it.y && 149 < it.y + it.height
        })
        val particles = SystemNnnNativeEffectRenderer.keParticles(
            bitmapWidth = 320,
            bitmapHeight = 160,
            frame = 97,
            parameters = listOf(1, 32, 32, 16, 0, 10, 5, 1, 12, 81, 4, 120),
            screenWidth = 800,
            screenHeight = 600
        )
        assertFalse(particles.any { particle ->
            val width = particle.sourceRect.width * particle.scale
            val height = particle.sourceRect.height * particle.scale
            kotlin.math.abs(88f - particle.x) <= width / 2f &&
                kotlin.math.abs(149f - particle.y) <= height / 2f
        })

        // SUNA draws a grayscale-alpha texture tile with 30% Canvas draw opacity.
        val sunaParameters = listOf(0, 1, 10, 30, 5, 60, 0, 0, 800, 600)
        val sunaTiles = SystemNnnNativeEffectRenderer.sunaOverlayTiles(800, 600, 99, sunaParameters)
        val sunaTile = checkNotNull(sunaTiles.firstOrNull {
            88 >= it.destinationX && 88 < it.destinationX + it.destinationWidth &&
                149 >= it.destinationY && 149 < it.destinationY + it.destinationHeight
        })
        val texture = SystemNnnNativeEffectRenderer.sunaNoiseTexture(0xC14 xor 0x2953554E)
        val textureX = sunaTile.sourceX +
            ((88 - sunaTile.destinationX) * sunaTile.sourceWidth / sunaTile.destinationWidth)
        val textureY = sunaTile.sourceY +
            ((149 - sunaTile.destinationY) * sunaTile.sourceHeight / sunaTile.destinationHeight)
        val sunaPixel = texture[textureY * 128 + textureX]
        pixel = SystemNnnVisualEffectMath.sourceOverArgb(pixel, sunaPixel, 0.30f)

        // TRANS(9) blends the yellow-brown layer at its native 56% opacity.
        pixel = SystemNnnVisualEffectMath.sourceOverArgb(pixel, 0xFFB88A36.toInt(), 0.56f)

        // HAIKEIYURE(10) moves, but does not replace, the accumulated pixel.
        val fadeFrame = SystemNnnVisualEffectMath.layerEffectFrame(
            drawDrivenFrame = 99,
            wallClockFrame = 24,
            durationFrames = 60
        )
        val fade = checkNotNull(SystemNnnVisualEffectMath.screenFade(
            10, fadeFrame, listOf(60, 0, 0, 0, 0)
        ))
        pixel = SystemNnnVisualEffectMath.sourceOverArgb(
            pixel, 0xFF000000.toInt(), fade.alpha
        )

        assertEquals(255, pixel ushr 24)
        assertTrue(((pixel ushr 16) and 0xFF) > 100)
        assertTrue(((pixel ushr 8) and 0xFF) > 100)
        assertTrue((pixel and 0xFF) > 40)
    }

    @Test
    fun nativeEffectContinuationAndUnregisteredIdsDoNotReplaceThePreviousEffect() {
        for (effectId in listOf(-1, 4, 5, 6, 7)) {
            assertFalse(SystemNnnVisualEffectMath.shouldApplyNativeLayerEffectCommand(effectId))
        }
        assertTrue(SystemNnnVisualEffectMath.shouldApplyNativeLayerEffectCommand(1))
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(100, emptyList()))
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(100, listOf(20, 20, 0, 25, 25)))
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(100, listOf(20, 20, 0, 25, 25, 1)))
        assertFalse(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(100, listOf(20, 20, 0, 25, 25, 2)))
        for (effectId in listOf(0, 1, 8, 9, 66, 82)) {
            assertTrue(SystemNnnVisualEffectMath.shouldApplyNativeLayerEffectCommand(effectId))
        }
    }

    @Test
    fun composeSuppressesNativeEffectsThatOwnPrintingOrAreNoOp() {
        assertFalse(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(39, emptyList()))
        assertFalse(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(64, emptyList()))
        assertFalse(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(65, emptyList()))
        assertFalse(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(99, emptyList()))
        // BUFFER (66) has native Print() == no-op and CheckAllPrint() == FALSE.
        assertFalse(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(66, emptyList()))

        // The observed software CLOUD and layer-local HAIKEIYURE paths own their
        // source drawing; unsupported modes retain an explicit bitmap fallback.
        assertFalse(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(
            82, listOf(0, 300, 13, 4, 9_999, 200, 1362, 200, 0, 1, 255, 160, 110, 50)
        ))
        assertTrue(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(
            82, listOf(0, 300, 13, 4, 9_999, 200, 1362, 200, 2, 1, 255, 160, 110, 50)
        ))
        assertFalse(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(100, listOf(20, 20, 0, 25, 25, 0)))
        assertTrue(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(100, listOf(20, 20, 0, 25, 25, 1)))

        val fallbackEffects = listOf(
            8, 9, 19, 40, 54, 61, 90,
            93, 94, 95, 107, 110, 113, 124, 125, 126, 127, 131, 132
        )
        for (effectId in fallbackEffects) {
            assertTrue(
                "effect $effectId must retain its source bitmap until a Compose painter exists",
                SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(effectId, emptyList())
            )
        }

        assertTrue(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(null, emptyList()))
        assertTrue(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(0, emptyList()))
        assertTrue(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(17, emptyList()))
        assertFalse(SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(29, listOf(90, 1, 20, 20, 0, 0, 0, 800, 600)))
    }




    @Test
    fun colorAddSubUsesNativeStartAndEndRgbParameterOrder() {
        val parameters = listOf(80, -130, -255, -255, -230, -255, -255, 1, 0, 0)
        assertEquals(SystemNnnVisualColor(-229, -254, -254),
            SystemNnnVisualEffectMath.colorAddSubOffset(0, parameters))
        assertEquals(SystemNnnVisualColor(-179, -254, -254),
            SystemNnnVisualEffectMath.colorAddSubOffset(40, parameters))
        assertEquals(SystemNnnVisualColor(-129, -254, -254),
            SystemNnnVisualEffectMath.colorAddSubOffset(80, parameters))
    }

    @Test
    fun stretchBltUsesNativeScaleOperandsAndSpeedParameters() {
        val parameters = listOf(
            430, 0, 0, 205, 205, 200, 200, 5, 3, 0, 100, 100, 0, 0
        )
        assertEquals(2.0f,
            SystemNnnVisualEffectMath.stretchBltScale(0, parameters, horizontal = true), 0.001f)
        assertEquals(2.0f,
            SystemNnnVisualEffectMath.stretchBltScale(0, parameters, horizontal = false), 0.001f)
        assertEquals(2.05f,
            SystemNnnVisualEffectMath.stretchBltScale(3, parameters, horizontal = true), 0.001f)
        assertEquals(1f, SystemNnnVisualEffectMath.stretchBltAlpha(3, parameters), 0.001f)
        assertEquals(SystemNnnVisualOffset(0f, 0f),
            SystemNnnVisualEffectMath.stretchBltPivotOffset(parameters))
    }

    @Test
    fun stretchBltUsesLogicalScreenCenterPlusNativeDestinationOffsets() {
        val fromRect = SystemNnnNativeRect(-85, 0, 900, 600)
        val unscaled = checkNotNull(
            SystemNnnVisualEffectMath.stretchBltPlacement(
                baseRect = fromRect,
                logicalScreenWidth = 800,
                logicalScreenHeight = 600,
                destinationOffsetX = -85,
                destinationOffsetY = 0,
                bitmapWidth = 900,
                bitmapHeight = 600,
                scaleX = 1f,
                scaleY = 1f,
                pivot = SystemNnnVisualOffset(0f, 0f)
            )
        )
        assertEquals(-135f, unscaled.left, 0.001f)
        assertEquals(0f, unscaled.top, 0.001f)
        assertEquals(900f, unscaled.width, 0.001f)
        assertEquals(600f, unscaled.height, 0.001f)

        val zoomed = checkNotNull(
            SystemNnnVisualEffectMath.stretchBltPlacement(
                baseRect = fromRect,
                logicalScreenWidth = 800,
                logicalScreenHeight = 600,
                destinationOffsetX = -85,
                destinationOffsetY = 0,
                bitmapWidth = 900,
                bitmapHeight = 600,
                scaleX = 1.01f,
                scaleY = 1.01f,
                pivot = SystemNnnVisualOffset(0f, 0f)
            )
        )
        // The pivot is the logical screen center plus destination offset (-85px).
        assertEquals(-139f, zoomed.left, 0.001f)
        assertEquals(-3f, zoomed.top, 0.001f)
        assertEquals(909f, zoomed.width, 0.001f)
        assertEquals(606f, zoomed.height, 0.001f)
    }

    @Test
    fun stretchBltRespectsNativeAlphaModeAndColorAddSubFlag() {
        val alphaParameters = listOf(
            20, 0, 0, 100, 100, 100, 100, 0, 0, 2, 40, 100, 0, 0
        )
        assertEquals(1f, SystemNnnVisualEffectMath.stretchBltAlpha(0, alphaParameters), 0.001f)
        assertEquals(0.7f, SystemNnnVisualEffectMath.stretchBltAlpha(10, alphaParameters), 0.001f)
        assertEquals(0.4f, SystemNnnVisualEffectMath.stretchBltAlpha(20, alphaParameters), 0.001f)
        assertEquals(SystemNnnVisualColor(0, 0, 0),
            SystemNnnVisualEffectMath.stretchBltColorOffset(5, alphaParameters))
        val colorParameters = alphaParameters.toMutableList().apply {
            while (size <= 20) add(0)
            this[14] = 1
            this[15] = 30; this[16] = 20; this[17] = 10
            this[18] = 0; this[19] = 0; this[20] = 0
        }
        assertEquals(SystemNnnVisualColor(15, 10, 5),
            SystemNnnVisualEffectMath.stretchBltColorOffset(10, colorParameters))
    }


    @Test
    fun turnMatchesObservedDiagnosticParameterVector() {
        val parameters = listOf(
            700, 375, 312, 0, 0, 220, 300, 2,
            100, 100, 0, 0, 0, 0, 0, 0
        )
        assertEquals(312f, SystemNnnVisualEffectMath.turnRotationDegrees(0, parameters), 0.001f)
        assertEquals(15f, SystemNnnVisualEffectMath.turnRotationDegrees(700, parameters), 0.001f)
        assertEquals(3f, SystemNnnVisualEffectMath.turnScale(0, parameters), 0.001f)
        assertEquals(2.2f, SystemNnnVisualEffectMath.turnScale(700, parameters), 0.001f)
        assertEquals(1f, SystemNnnVisualEffectMath.turnAlpha(350, parameters), 0.001f)
        assertEquals(
            SystemNnnVisualOffset(-252f, -238f),
            SystemNnnVisualEffectMath.turnCenteredOffset(0, parameters, -252, -238)
        )
    }

    @Test
    fun ctransOpacityMatchesObservedDiagnosticParameterVector() {
        val parameters = listOf(
            2000, 100, 0, 2, 100, 0, 0, 0, 800, 600, 0, 0, 800, 600
        )
        assertEquals(0, SystemNnnVisualEffectMath.nativeSpeedValue(
            0, 2000, 0, 100, delayCount = 100, speedType = 2
        ))
        assertEquals(50, SystemNnnVisualEffectMath.nativeSpeedValue(
            50, 2000, 0, 100, delayCount = 100, speedType = 2
        ))
        assertEquals(100, SystemNnnVisualEffectMath.nativeSpeedValue(
            100, 2000, 0, 100, delayCount = 100, speedType = 2
        ))
        assertEquals(null, SystemNnnVisualEffectMath.ctransClipRect(50, parameters, 800, 600))
        assertEquals(null, SystemNnnVisualEffectMath.ctransColorOffset(50, parameters))
    }

    @Test
    fun turnUsesNativeAngleScaleAlphaAndPivotOperandOrder() {
        val parameters = listOf(
            20, 180, 0, 12, -8, 200, 50, 2, 80, 20,
            0, 0, 0, 0, 0, 0
        )
        assertEquals(0f, SystemNnnVisualEffectMath.turnRotationDegrees(0, parameters), 0.001f)
        assertEquals(90f, SystemNnnVisualEffectMath.turnRotationDegrees(10, parameters), 0.001f)
        assertEquals(180f, SystemNnnVisualEffectMath.turnRotationDegrees(20, parameters), 0.001f)
        assertEquals(0.5f, SystemNnnVisualEffectMath.turnScale(0, parameters), 0.001f)
        assertEquals(1.25f, SystemNnnVisualEffectMath.turnScale(10, parameters), 0.001f)
        assertEquals(2f, SystemNnnVisualEffectMath.turnScale(20, parameters), 0.001f)
        assertEquals(0.2f, SystemNnnVisualEffectMath.turnAlpha(0, parameters), 0.001f)
        assertEquals(0.5f, SystemNnnVisualEffectMath.turnAlpha(10, parameters), 0.001f)
        assertEquals(0.8f, SystemNnnVisualEffectMath.turnAlpha(20, parameters), 0.001f)
        assertEquals(SystemNnnVisualOffset(12f, -8f),
            SystemNnnVisualEffectMath.turnPivotOffset(parameters))
    }


    @Test
    fun turnCenteredLayerOffsetKeepsNativePivotAtScreenCenterPlusDestinationOffset() {
        val parameters = listOf(
            20, 90, 0, 12, -8, 100, 100, 0
        )
        assertEquals(
            SystemNnnVisualOffset(-12f, 8f),
            SystemNnnVisualEffectMath.turnCenteredOffset(
                frame = 0,
                parameters = parameters,
                destinationX = 0,
                destinationY = 0
            )
        )
        assertEquals(
            SystemNnnVisualOffset(38f, 38f),
            SystemNnnVisualEffectMath.turnCenteredOffset(
                frame = 0,
                parameters = parameters,
                destinationX = 50,
                destinationY = 30
            )
        )
    }

    @Test
    fun turnDefaultParametersMatchNativeSetParam() {
        assertEquals(0f, SystemNnnVisualEffectMath.turnRotationDegrees(0, emptyList()), 0.001f)
        assertEquals(1f, SystemNnnVisualEffectMath.turnScale(0, emptyList()), 0.001f)
        assertEquals(1f, SystemNnnVisualEffectMath.turnAlpha(0, emptyList()), 0.001f)
        assertEquals(SystemNnnVisualOffset(0f, 0f),
            SystemNnnVisualEffectMath.turnSplineOffset(10, emptyList()))
    }

    @Test
    fun turnSplineUsesNativeQuadraticAndCubicControlPoints() {
        val quadratic = MutableList(32) { 0 }.apply {
            this[0] = 10
            this[25] = 2
            this[26] = 0; this[27] = 0
            this[28] = 100; this[29] = 100
            this[30] = 200; this[31] = 0
        }
        val midpoint = SystemNnnVisualEffectMath.turnSplineOffset(5, quadratic)
        assertEquals(100f, midpoint.x, 0.01f)
        assertEquals(50f, midpoint.y, 0.01f)
        val cubic = MutableList(36) { 0 }.apply {
            this[0] = 10
            this[25] = 3
            this[26] = 0; this[27] = 0
            this[28] = 100; this[29] = 100
            this[30] = 100; this[31] = 200
            this[32] = 0; this[33] = 0
        }
        val cubicMid = SystemNnnVisualEffectMath.turnSplineOffset(5, cubic)
        assertEquals(75f, cubicMid.x, 0.01f)
        assertEquals(112.5f, cubicMid.y, 0.01f)
    }

    @Test
    fun ctransColorAndClipUseNativeOperandIndices() {
        val parameters = listOf(
            20, 0, 100, 0, 0, 1,
            100, 80, 300, 200,
            0, 20, 100, 100, 1,
            30, 40, 50, 0, 10, 20,
            0, 0
        )
        assertEquals(SystemNnnVisualColor(0, 10, 20),
            SystemNnnVisualEffectMath.ctransColorOffset(0, parameters))
        assertEquals(SystemNnnVisualColor(15, 25, 35),
            SystemNnnVisualEffectMath.ctransColorOffset(10, parameters))
        assertEquals(SystemNnnVisualColor(30, 40, 50),
            SystemNnnVisualEffectMath.ctransColorOffset(20, parameters))
        assertEquals(SystemNnnNativeRect(0, 20, 100, 100),
            SystemNnnVisualEffectMath.ctransClipRect(0, parameters, 800, 600))
        assertEquals(SystemNnnNativeRect(50, 50, 200, 150),
            SystemNnnVisualEffectMath.ctransClipRect(10, parameters, 800, 600))
        assertEquals(SystemNnnNativeRect(100, 80, 300, 200),
            SystemNnnVisualEffectMath.ctransClipRect(20, parameters, 800, 600))
        assertEquals(null, SystemNnnVisualEffectMath.ctransClipRect(10, emptyList(), 800, 600))
    }

    @Test
    fun nativeLinearSpeedUsesTheFullFrameRange() {
        assertEquals(
            0,
            SystemNnnVisualEffectMath.nativeSpeedValue(0, 20, 0, 100)
        )
        assertEquals(
            50,
            SystemNnnVisualEffectMath.nativeSpeedValue(10, 20, 0, 100)
        )
        assertEquals(
            100,
            SystemNnnVisualEffectMath.nativeSpeedValue(20, 20, 0, 100)
        )
    }

    @Test
    fun nativeSpeedSupportsEasingAndDelayParameters() {
        assertEquals(
            25,
            SystemNnnVisualEffectMath.nativeSpeedValue(10, 20, 0, 100, speedType = 30)
        )
        assertEquals(
            0,
            SystemNnnVisualEffectMath.nativeSpeedValue(5, 20, 0, 100, delayCount = 5, speedType = 1)
        )
        assertEquals(
            33,
            SystemNnnVisualEffectMath.nativeSpeedValue(10, 20, 0, 100, delayCount = 5, speedType = 1)
        )
    }

    @Test
    fun changeEffectBlendsTwoLayersAndReversesTheWeights() {
        val parameters = listOf(20, 13, 100, 100, 0, 0, 0, 0)

        val start = SystemNnnVisualEffectMath.changeBlend(0, parameters)
        val middle = SystemNnnVisualEffectMath.changeBlend(10, parameters)
        val end = SystemNnnVisualEffectMath.changeBlend(20, parameters)

        assertEquals(1f, start.primaryAlpha, 0.001f)
        assertEquals(0f, start.secondaryAlpha, 0.001f)
        assertEquals(0.5f, middle.primaryAlpha, 0.001f)
        assertEquals(0.5f, middle.secondaryAlpha, 0.001f)
        assertEquals(0f, end.primaryAlpha, 0.001f)
        assertEquals(1f, end.secondaryAlpha, 0.001f)
    }

    @Test
    fun screenFadeInStartsWithColorAndEndsOnTheScene() {
        val parameters = listOf(20, 24, 32, 48, 0, 0)

        val start = SystemNnnVisualEffectMath.screenFade(10, 0, parameters)
        val end = SystemNnnVisualEffectMath.screenFade(10, 20, parameters)

        assertEquals(1f, checkNotNull(start).alpha, 0.001f)
        assertEquals(0f, checkNotNull(end).alpha, 0.001f)
        assertEquals(SystemNnnVisualColor(24, 32, 48), start.color)
    }

    @Test
    fun screenFadeOutStartsOnTheSceneAndEndsWithColor() {
        val parameters = listOf(20, 10, 20, 30, 0, 0)

        val start = SystemNnnVisualEffectMath.screenFade(11, 0, parameters)
        val end = SystemNnnVisualEffectMath.screenFade(11, 20, parameters)

        assertEquals(0f, checkNotNull(start).alpha, 0.001f)
        assertEquals(1f, checkNotNull(end).alpha, 0.001f)
    }

    @Test
    fun nativeScreenColorInheritsMissingGreenAndBlueComponents() {
        assertEquals(
            SystemNnnVisualColor(42, 42, 42),
            SystemNnnVisualEffectMath.nativeScreenColor(listOf(20, 42))
        )
        assertEquals(
            SystemNnnVisualColor(42, 17, 17),
            SystemNnnVisualEffectMath.nativeScreenColor(listOf(20, 42, 17))
        )
    }

    @Test
    fun scrollLoopFlagDefaultsToDisabled() {
        assertFalse(SystemNnnVisualEffectMath.scrollUsesLoopFrame(emptyList()))
        assertFalse(SystemNnnVisualEffectMath.scrollUsesLoopFrame(listOf(20, 32, 0)))
        assertTrue(SystemNnnVisualEffectMath.scrollUsesLoopFrame(listOf(20, 32, 0, 1)))
    }

    @Test
    fun bezierMotionUsesItsNativeStartAndEndControlPoints() {
        val parameters = listOf(20, 0, 10, 10, 20, 20, 30, 30, 40, 0, 0)

        val start = SystemNnnVisualEffectMath.bezierOffset(0, parameters)
        val middle = SystemNnnVisualEffectMath.bezierOffset(10, parameters)
        val end = SystemNnnVisualEffectMath.bezierOffset(20, parameters)

        assertEquals(0f, start.x, 0.001f)
        assertEquals(10f, start.y, 0.001f)
        assertEquals(15f, middle.x, 0.01f)
        assertEquals(25f, middle.y, 0.01f)
        assertEquals(30f, end.x, 0.001f)
        assertEquals(40f, end.y, 0.001f)
    }

    @Test
    fun bSplineMotionUsesItsNativeStartAndEndControlPoints() {
        val parameters = listOf(20, 0, 10, 10, 20, 20, 30, 0, 0)

        val start = SystemNnnVisualEffectMath.bSpline2Offset(0, parameters)
        val middle = SystemNnnVisualEffectMath.bSpline2Offset(10, parameters)
        val end = SystemNnnVisualEffectMath.bSpline2Offset(20, parameters)

        assertEquals(0f, start.x, 0.001f)
        assertEquals(10f, start.y, 0.001f)
        assertEquals(10f, middle.x, 0.01f)
        assertEquals(20f, middle.y, 0.01f)
        assertEquals(20f, end.x, 0.001f)
        assertEquals(30f, end.y, 0.001f)
    }


    @Test
    fun bezierAndBSplineUseNativeDefaultControlPointsAndDuration() {
        val bezierEnd = SystemNnnVisualEffectMath.bezierOffset(1, emptyList())
        val bSplineEnd = SystemNnnVisualEffectMath.bSpline2Offset(1, emptyList())

        assertEquals(400f, bezierEnd.x, 0.001f)
        assertEquals(100f, bezierEnd.y, 0.001f)
        assertEquals(400f, bSplineEnd.x, 0.001f)
        assertEquals(100f, bSplineEnd.y, 0.001f)
    }

    @Test
    fun nativeShakePatternMovesTheEntireFrameOnTheRequestedAxis() {
        val horizontal = (0..3).map {
            SystemNnnVisualEffectMath.shakeOffset(it, 4, vertical = false)
        }
        assertEquals(listOf(-16f, 12f, 16f, -12f), horizontal.map { it.x })
        assertTrue(horizontal.all { it.y == 0f })

        val vertical = SystemNnnVisualEffectMath.shakeOffset(0, 4, vertical = true)
        assertEquals(0f, vertical.x, 0.001f)
        assertEquals(-16f, vertical.y, 0.001f)
    }


    @Test
    fun moveRectMatchesNativeSignedRoundingAndKeepsSourceSizeUntilTheEnd() {
        val from = SystemNnnNativeRect(0, 0, 100, 120)
        val to = SystemNnnNativeRect(-3, 5, 80, 90)

        val middle = SystemNnnVisualEffectMath.moveRect(5, 10, from, to)
        assertEquals(-2, middle.x)
        assertEquals(3, middle.y)
        assertEquals(100, middle.width)
        assertEquals(120, middle.height)
        assertEquals(to, SystemNnnVisualEffectMath.moveRect(10, 10, from, to))
    }

    @Test
    fun scrollOffsetWrapsBothPositiveAndNegativeMotion() {
        val positive = SystemNnnVisualEffectMath.scrollOffset(
            frame = 3,
            parameters = listOf(20, 8, -5, 0),
            screenWidth = 20,
            screenHeight = 12
        )
        assertEquals(4f, positive.x, 0.001f)
        assertEquals(9f, positive.y, 0.001f)

        val negative = SystemNnnVisualEffectMath.scrollOffset(
            frame = 1,
            parameters = listOf(20, -3, -2, 0),
            screenWidth = 20,
            screenHeight = 12
        )
        assertEquals(17f, negative.x, 0.001f)
        assertEquals(10f, negative.y, 0.001f)
    }


    @Test
    fun screenFadeUsesNativeDirectionAndGrayscaleColorDefaults() {
        val parameters = listOf(20, 128)

        val fadeInStart = SystemNnnVisualEffectMath.screenFade(10, 0, parameters)
        val fadeInEnd = SystemNnnVisualEffectMath.screenFade(10, 20, parameters)
        val fadeOutStart = SystemNnnVisualEffectMath.screenFade(11, 0, parameters)
        val fadeOutEnd = SystemNnnVisualEffectMath.screenFade(11, 20, parameters)

        assertEquals(SystemNnnVisualColor(128, 128, 128), fadeInStart?.color)
        assertEquals(1f, fadeInStart?.alpha ?: -1f, 0.001f)
        assertEquals(0f, fadeInEnd?.alpha ?: -1f, 0.001f)
        assertEquals(0f, fadeOutStart?.alpha ?: -1f, 0.001f)
        assertEquals(1f, fadeOutEnd?.alpha ?: -1f, 0.001f)
    }

    @Test
    fun screenColorDefaultsEachMissingChannelToThePreviousChannel() {
        assertEquals(
            SystemNnnVisualColor(40, 40, 40),
            SystemNnnVisualEffectMath.nativeScreenColor(listOf(20, 40))
        )
        assertEquals(
            SystemNnnVisualColor(40, 90, 90),
            SystemNnnVisualEffectMath.nativeScreenColor(listOf(20, 40, 90))
        )
    }

    @Test
    fun bezierAndBSplineUseTheirNativeSpeedTypeOperands() {
        val bezier = listOf(20, 0, 0, 33, 0, 67, 0, 100, 0, 30, 0)
        val bSpline = listOf(20, 0, 0, 50, 0, 100, 0, 30, 0)

        assertEquals(25f, SystemNnnVisualEffectMath.bezierOffset(10, bezier).x, 0.2f)
        assertEquals(25f, SystemNnnVisualEffectMath.bSpline2Offset(10, bSpline).x, 0.01f)
    }

    @Test
    fun layerVisualConfigurationSurvivesSeparateCommandAdvances() {
        val store = SystemNnnVisualLayerConfigurationStore()
        val from = SystemNnnNativeRect(10, 20, 300, 400)
        val to = SystemNnnNativeRect(50, 60, 300, 400)

        val firstAdvance = store.snapshot()
        firstAdvance[7] = SystemNnnVisualLayerConfiguration(
            destinationRectFrom = from,
            destinationRect = to
        )
        store.replaceWith(firstAdvance)

        val secondAdvance = store.snapshot()
        assertEquals(from, secondAdvance[7]?.destinationRectFrom)
        assertEquals(to, secondAdvance[7]?.destinationRect)

        secondAdvance[7] = checkNotNull(secondAdvance[7]).copy(
            effectId = 52,
            effectParameters = listOf(24),
            effectCommandOffset = 0x1234L
        )
        store.replaceWith(secondAdvance)

        val afterImageLoad = checkNotNull(store.snapshot()[7])
        assertEquals(from, afterImageLoad.destinationRectFrom)
        assertEquals(to, afterImageLoad.destinationRect)
        assertEquals(52, afterImageLoad.effectId)
        assertEquals(listOf(24), afterImageLoad.effectParameters)
        assertEquals(0x1234L, afterImageLoad.effectCommandOffset)
    }

    @Test
    fun flashUsesNativeOnOffCycleAndConvertsToFillAtCountMax() {
        val parameters = listOf(20, 2, 3, 20, 30, 40)

        assertEquals(SystemNnnVisualColor(20, 30, 40),
            SystemNnnVisualEffectMath.flashState(0, parameters).color)
        assertTrue(SystemNnnVisualEffectMath.flashState(0, parameters).drawsFill)
        assertTrue(SystemNnnVisualEffectMath.flashState(1, parameters).drawsFill)
        assertFalse(SystemNnnVisualEffectMath.flashState(2, parameters).drawsFill)
        assertTrue(SystemNnnVisualEffectMath.flashState(5, parameters).drawsFill)
        assertTrue(SystemNnnVisualEffectMath.flashState(15, parameters).drawsFill)
        assertTrue(
            "CountMax switches native FLASH to a persistent FILL",
            SystemNnnVisualEffectMath.flashState(20, parameters).drawsFill
        )
        assertTrue(SystemNnnVisualEffectMath.flashState(21, parameters).drawsFill)
        assertFalse(SystemNnnVisualEffectMath.flashState(0, listOf(0, 0, 0, 1, 2, 3)).drawsFill)
    }

    @Test
    fun flashUsesTheIntroVectorAndKeepsItsTerminalFill() {
        val parameters = listOf(40, 2, 21, 0, 0, 0)
        assertTrue(SystemNnnVisualEffectMath.flashState(0, parameters).drawsFill)
        assertTrue(SystemNnnVisualEffectMath.flashState(1, parameters).drawsFill)
        assertFalse(SystemNnnVisualEffectMath.flashState(2, parameters).drawsFill)
        assertFalse(SystemNnnVisualEffectMath.flashState(22, parameters).drawsFill)
        assertTrue(SystemNnnVisualEffectMath.flashState(23, parameters).drawsFill)
        assertTrue(SystemNnnVisualEffectMath.flashState(40, parameters).drawsFill)
        assertTrue(SystemNnnVisualEffectMath.flashState(41, parameters).drawsFill)
    }

    @Test
    fun flashCountMaxTerminalFillUsesTheNativeFinalRgbValues() {
        val state = SystemNnnVisualEffectMath.flashState(
            frame = 20,
            parameters = listOf(20, 1, 5, 255, 0, 0)
        )
        assertTrue(state.drawsFill)
        assertEquals(SystemNnnVisualColor(255, 0, 0), state.color)
    }

    @Test
    fun haikeiYureMatchesNativeLayerLocalWaveAndStopsAtCountMax() {
        val parameters = listOf(20, 20, 0, 25, 25, 0, 0, 0)
        assertEquals(SystemNnnVisualOffset(20f, 0f),
            SystemNnnVisualEffectMath.haikeiYureOffset(0, parameters))
        assertEquals(SystemNnnVisualOffset(0f, 0f),
            SystemNnnVisualEffectMath.haikeiYureOffset(1, parameters))
        assertEquals(SystemNnnVisualOffset(-20f, 0f),
            SystemNnnVisualEffectMath.haikeiYureOffset(2, parameters))
        assertEquals(SystemNnnVisualOffset(0f, 0f),
            SystemNnnVisualEffectMath.haikeiYureOffset(20, parameters))
        assertEquals(SystemNnnVisualOffset(0f, 0f),
            SystemNnnVisualEffectMath.haikeiYureOffset(0, listOf(0, 20, 0, 25, 25)))
    }

    @Test
    fun setImageLayerRectKeepsThe800By89LayerYAsDestinationOnly() {
        val rect = SystemNnnNativeRect(x = 0, y = 250, width = 800, height = 89)
        val configuration = SystemNnnVisualLayerConfiguration()
            .withSetImageLayerRect(fromRect = rect, toRect = rect)

        assertEquals(rect, configuration.destinationRectFrom)
        assertEquals(rect, configuration.destinationRect)
        assertEquals(
            rect,
            SystemNnnVisualEffectMath.moveRect(
                0, 630, configuration.destinationRectFrom!!, configuration.destinationRect!!
            )
        )
    }

    @Test
    fun haikeiYureUsesNativeScreenBufferWaveForObservedIntroParameters() {
        val parameters = listOf(9999, 2, 1, 17, 26, 1, 0, 0, 0, 0, 0, 1, 4, 0)

        assertEquals(SystemNnnVisualOffset(2f, 1f),
            SystemNnnVisualEffectMath.haikeiYureOffset(0, parameters))
        assertEquals(SystemNnnVisualOffset(0f, -1f),
            SystemNnnVisualEffectMath.haikeiYureOffset(1, parameters))
        assertEquals(SystemNnnVisualOffset(-2f, 0f),
            SystemNnnVisualEffectMath.haikeiYureOffset(273, parameters))
    }

    @Test
    fun cloudUsesNativePerspectiveRowsAnd16Dot16HorizontalSampling() {
        val source = intArrayOf(
            0xff010101.toInt(), 0xff020202.toInt(), 0xff030303.toInt(), 0xff040404.toInt(),
            0xff050505.toInt(), 0xff060606.toInt(), 0xff070707.toInt(), 0xff080808.toInt()
        )
        val parameters = listOf(0, 2, 0, 0, 100, 1, 2, 100, 0, 0, 0, 0, 0, 0)
        val warped = checkNotNull(
            SystemNnnVisualEffectMath.cloudWarpPixels(
                frame = 0L,
                parameters = parameters,
                sourcePixels = source,
                sourceWidth = 4,
                sourceHeight = 2,
                screenWidth = 2,
                screenHeight = 2
            )
        )

        assertEquals(2, warped.width)
        assertEquals(2, warped.height)
        assertEquals(
            listOf(
                0xff040404.toInt(), 0xff020202.toInt(),
                0xff080808.toInt(), 0xff060606.toInt()
            ),
            warped.pixels.toList()
        )
    }

    @Test
    fun cloudMovesHorizontallyByNativeHundredthsPerFrame() {
        val width = 16
        val height = 8
        val source = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            -0x1000000 or (x shl 16) or (y shl 8) or (x + y)
        }
        val parameters = listOf(0, 4, 13, 0, 100, 1, 2, 100, 0, 0, 0, 0, 0, 0)
        val atStart = checkNotNull(
            SystemNnnVisualEffectMath.cloudWarpPixels(
                0L, parameters, source, width, height, 8, 4
            )
        )
        val afterOneHundredFrames = checkNotNull(
            SystemNnnVisualEffectMath.cloudWarpPixels(
                100L, parameters, source, width, height, 8, 4
            )
        )
        assertFalse(atStart.pixels.contentEquals(afterOneHundredFrames.pixels))
    }

    @Test
    fun roadSceneCloudBitmapChangesWhenCloudClockAdvances() {
        val sourceWidth = 32
        val sourceHeight = 24
        val source = IntArray(sourceWidth * sourceHeight) { index ->
            val x = index % sourceWidth
            val y = index / sourceWidth
            -0x1000000 or ((x * 7) shl 16) or ((y * 9) shl 8) or ((x + y) * 3)
        }
        val parameters = listOf(0, 300, 13, 4, 9_999, 200, 1_362, 200, 0, 1, 255, 160, 110, 50)
        val initial = checkNotNull(
            SystemNnnVisualEffectMath.cloudWarpPixels(
                frame = 0L,
                parameters = parameters,
                sourcePixels = source,
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight,
                screenWidth = 16,
                screenHeight = 12
            )
        )
        val advanced = checkNotNull(
            SystemNnnVisualEffectMath.cloudWarpPixels(
                frame = 1_000L,
                parameters = parameters,
                sourcePixels = source,
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight,
                screenWidth = 16,
                screenHeight = 12
            )
        )

        assertFalse(
            "The road-scene CLOUD bitmap must move while its independent clock advances",
            initial.pixels.contentEquals(advanced.pixels)
        )
    }

    @Test
    fun cloudAppliesNativePerRowSaturatingRgbAddAfterTheStartRow() {
        val source = IntArray(12) { 0xff112233.toInt() }
        val parameters = listOf(0, 3, 0, 0, 100, 1, 2, 100, 0, 1, 10, 0, 0, 1)
        val warped = checkNotNull(
            SystemNnnVisualEffectMath.cloudWarpPixels(
                0L, parameters, source, 4, 3, 2, 3
            )
        )
        // The first row at/after para[13] starts at zero; the final row
        // reaches half the configured +10 red offset for this 3-row test.
        assertEquals(0xff112233.toInt(), warped.pixels[0])
        assertEquals(0xff112233.toInt(), warped.pixels[2])
        assertEquals(0xff162233.toInt(), warped.pixels[4])
        assertEquals(null,
            SystemNnnVisualEffectMath.cloudWarpPixels(0L, parameters.toMutableList().apply { this[8] = 2 },
                source, 4, 2, 2, 2))
        assertEquals(null,
            SystemNnnVisualEffectMath.cloudWarpPixels(0L, parameters.toMutableList().apply { this[0] = 10 },
                source, 4, 2, 2, 2))
    }

    @Test
    fun overrapSnapshotReplacesOnlyTheCenteredGameViewport() {
        val wide = SystemNnnVisualEffectMath.aspectFitViewportBounds(
            canvasWidth = 1_920,
            canvasHeight = 1_080,
            sceneWidth = 800,
            sceneHeight = 600
        )
        assertEquals(SystemNnnViewportBounds(240, 0, 1_440, 1_080), wide)

        val portrait = SystemNnnVisualEffectMath.aspectFitViewportBounds(
            canvasWidth = 1_080,
            canvasHeight = 1_920,
            sceneWidth = 800,
            sceneHeight = 600
        )
        assertEquals(SystemNnnViewportBounds(0, 555, 1_080, 810), portrait)
    }

    @Test
    fun overrapTargetCaptureCoversTheLiveViewportButNotOtherCapturePurposes() {
        assertTrue(
            SystemNnnVisualEffectMath.shouldCoverViewportDuringOverrapTargetCapture(
                1L, SystemNnnScreenCapturePurpose.OVERRAP_TARGET
            )
        )
        assertFalse(
            SystemNnnVisualEffectMath.shouldCoverViewportDuringOverrapTargetCapture(
                0L, SystemNnnScreenCapturePurpose.OVERRAP_TARGET
            )
        )
        assertFalse(
            SystemNnnVisualEffectMath.shouldCoverViewportDuringOverrapTargetCapture(
                1L, SystemNnnScreenCapturePurpose.PREPARE_OVERRAP
            )
        )
        assertFalse(
            SystemNnnVisualEffectMath.shouldCoverViewportDuringOverrapTargetCapture(
                1L, SystemNnnScreenCapturePurpose.GET_BUFFER
            )
        )
    }

    @Test
    fun drawOneThenDrawSixtyFinishesOverrapAndLeavesFilm18LayersUncovered() {
        val duration = 60
        var elapsed = 0

        // The initial OVERRAP boundary consumes DRAW(1), followed by DRAW(60).
        elapsed = SystemNnnVisualEffectMath.advanceOverrapFrames(elapsed, 1, duration)
        assertEquals(1f / 60f, SystemNnnVisualEffectMath.overrapProgress(elapsed, duration), 0.0001f)
        elapsed = SystemNnnVisualEffectMath.advanceOverrapFrames(elapsed, 60, duration)

        assertEquals(duration, elapsed)
        assertEquals(1f, SystemNnnVisualEffectMath.overrapProgress(elapsed, duration), 0f)
        assertFalse(SystemNnnVisualEffectMath.shouldRenderOverrapFrame(
            sourceAvailable = false,
            targetAvailable = false
        ))

        val step131Layers = SystemNnnVisualEffectMath.nativeLayerRenderOrder(
            bitmapLayerIndices = listOf(1, 6, 7, 8, 9, 12),
            effectLayers = emptyList()
        )
        assertEquals(listOf(1, 6, 7, 8, 9, 12), step131Layers)
    }

    @Test
    fun film18Step131RendersEv0601aBelowTaoppt01BeforeLayerTenMoveScreen() {
        val ordered = SystemNnnVisualEffectMath.nativeLayerRenderOrder(
            bitmapLayerIndices = listOf(1, 7, 9, 12),
            effectLayers = listOf(
                0 to 54,
                6 to 55,
                8 to 29,
                10 to 100,
                11 to 10
            )
        )

        assertEquals(listOf(0, 1, 6, 7, 8, 9, 10, 11, 12), ordered)
        assertTrue(ordered.indexOf(1) < ordered.indexOf(9))
        assertEquals(0.56f, SystemNnnVisualEffectMath.layerOpacity(8, 0, listOf(20, 56)), 0.001f)

        val split = SystemNnnVisualEffectMath.splitNativeLayerStackAtScreenEffect(ordered, 10)
        assertEquals(listOf(0, 1, 6, 7, 8, 9, 10), split.beforeScreenEffect)
        assertEquals(listOf(11, 12), split.afterScreenEffect)
        assertTrue(split.beforeScreenEffect.contains(1))
        assertTrue(split.beforeScreenEffect.contains(9))
        assertFalse(split.afterScreenEffect.contains(1))
        assertFalse(split.afterScreenEffect.contains(9))
    }

    @Test
    fun film18Step131RawTransBitmapBlitPasses56PercentToCanvasDrawImageAboveEv0601a() {
        val parameters = listOf(20, 56)
        val rawBitmapBlit = SystemNnnVisualEffectMath.shouldDrawPlainLayerBitmap(8, parameters)

        assertTrue(rawBitmapBlit)
        assertEquals(
            0.56f,
            SystemNnnVisualEffectMath.rawBitmapBlitDrawAlpha(8, 0, parameters),
            0.001f
        )

        val ordered = SystemNnnVisualEffectMath.nativeLayerRenderOrder(
            bitmapLayerIndices = listOf(1, 7, 9, 12),
            effectLayers = listOf(6 to 55, 8 to 29, 10 to 100)
        )
        assertEquals(listOf(1, 6, 7, 8, 9, 10, 12), ordered)
        assertTrue(ordered.indexOf(1) < ordered.indexOf(9))
    }

    @Test
    fun haikeiYureScreenModeAdvancesOnDrawFramesAndProducesMovementForFilm18() {
        val parameters = listOf(9_999, 2, 1, 7, 26, 1, 0, 0, 0, 0, 0, 1, 4, 0)

        assertEquals(9_999, SystemNnnVisualEffectMath.nativeEffectDurationFrames(100, parameters))
        assertEquals(240, SystemNnnVisualEffectMath.advanceDrawDrivenEffectFrame(0, 240, 9_999))
        assertEquals(
            SystemNnnVisualOffset(2f, 1f),
            SystemNnnVisualEffectMath.haikeiYureOffset(0, parameters)
        )
        assertEquals(
            SystemNnnVisualOffset(1f, -1f),
            SystemNnnVisualEffectMath.haikeiYureOffset(1, parameters)
        )
        assertEquals(
            SystemNnnVisualOffset(0f, -1f),
            SystemNnnVisualEffectMath.haikeiYureOffset(240, parameters)
        )
        assertTrue((0..240).any {
            val offset = SystemNnnVisualEffectMath.haikeiYureOffset(it, parameters)
            offset.x != 0f || offset.y != 0f
        })
    }

    @Test
    fun haikeiYureScreenModeRunsAtItsNativeLayerWithoutViewportCapture() {
        val parameters = listOf(9_999, 2, 1, 7, 26, 1, 0, 0, 0, 0, 0, 1, 4, 0)

        assertTrue(SystemNnnVisualEffectMath.isInlineLayerStackScreenEffect(100, parameters))
        assertFalse(SystemNnnVisualEffectMath.requiresNativeScreenBufferCapture(100, parameters))
        assertFalse(
            SystemNnnVisualEffectMath.isWaitingForNativeScreenBufferSource(
                100, parameters, sourceAvailable = false
            )
        )
        assertFalse(SystemNnnVisualEffectMath.isInlineLayerStackScreenEffect(
            100, parameters.toMutableList().apply { this[5] = 0 }
        ))
        assertFalse(SystemNnnVisualEffectMath.isInlineLayerStackScreenEffect(55, parameters))
    }

    @Test
    fun haikeiYureMoveScreenUsesNativeLayerTenEvenWithoutLayerBitmap() {
        val parameters = listOf(9_999, 2, 1, 7, 26, 1, 0, 0, 0, 0, 0, 1, 4, 0)
        val ordered = SystemNnnVisualEffectMath.nativeLayerRenderOrder(
            bitmapLayerIndices = listOf(1, 6, 7, 8, 9, 12),
            effectLayers = listOf(10 to 100)
        )
        val split = SystemNnnVisualEffectMath.splitNativeLayerStackAtScreenEffect(ordered, 10)

        assertTrue(SystemNnnVisualEffectMath.isInlineLayerStackScreenEffect(100, parameters))
        assertEquals(listOf(1, 6, 7, 8, 9, 10, 12), ordered)
        assertEquals(listOf(1, 6, 7, 8, 9, 10), split.beforeScreenEffect)
        assertEquals(listOf(12), split.afterScreenEffect)
    }

    @Test
    fun clearingImageLayerOnlyClearsTheScreenEffectAtItsActualNativeLayer() {
        assertTrue(SystemNnnVisualEffectMath.shouldClearNativeScreenEffect(10, 10))
        assertFalse(SystemNnnVisualEffectMath.shouldClearNativeScreenEffect(31, 10))
        assertTrue(SystemNnnVisualEffectMath.shouldClearNativeScreenEffect(31, null))
        assertFalse(SystemNnnVisualEffectMath.shouldClearNativeScreenEffect(10, null))
    }

    @Test
    fun film18Draw131ComposesEverySceneLayerAroundHaikeiAndFadeIn() {
        val parameters = listOf(60, 0, 0, 0, 0)
        assertEquals(1f, checkNotNull(SystemNnnVisualEffectMath.screenFade(10, 0, parameters)).alpha)
        assertEquals(0.5f, checkNotNull(SystemNnnVisualEffectMath.screenFade(10, 30, parameters)).alpha)
        assertEquals(0f, checkNotNull(SystemNnnVisualEffectMath.screenFade(10, 60, parameters)).alpha)

        val order = SystemNnnVisualEffectMath.nativeLayerRenderOrder(
            bitmapLayerIndices = listOf(1, 7, 9, 12),
            effectLayers = listOf(0 to 54, 6 to 55, 8 to 29, 11 to 10, 13 to 17)
        )
        assertEquals(listOf(0, 1, 6, 7, 8, 9, 11, 12, 13), order)
        val split = SystemNnnVisualEffectMath.splitNativeLayerStackAtScreenEffect(order, 10)
        assertEquals(listOf(0, 1, 6, 7, 8, 9), split.beforeScreenEffect)
        assertEquals(listOf(11, 12, 13), split.afterScreenEffect)

        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(
            65, listOf(300, 0, 0, 100, 100, 101, 101, 5, 2, 0, 100, 100, 0, 0)
        ))
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(
            27, listOf(1, 32, 32, 16, 0, 10, 5, 1, 12, 81, 4, 120)
        ))
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(
            29, listOf(0, 1, 10, 30, 5, 60, 0, 0, 800, 600)
        ))
        assertEquals(999_999, SystemNnnVisualEffectMath.nativeEffectDurationFrames(
            27, listOf(1, 32, 32, 16, 0, 10, 5, 1, 12, 81, 4, 120)
        ))
        assertEquals(0.56f, SystemNnnVisualEffectMath.layerOpacity(8, 0, listOf(20, 56)), 0.001f)
        assertTrue(SystemNnnVisualEffectMath.hasStandaloneLayerPainter(55))
        assertTrue(SystemNnnVisualEffectMath.hasStandaloneLayerPainter(29))
        assertTrue(SystemNnnVisualEffectMath.isInlineLayerStackScreenEffect(
            100, listOf(9_999, 2, 1, 7, 26, 1, 0, 0, 0, 0, 0, 1, 4, 0)
        ))
    }

    @Test
    fun oldFilmPaintsIndependentLayerScratchesWithoutAteBitmap() {
        val parameters = listOf(20, 0, 0, 800, 600, 5, 1, 21, 19, 9, 200, 80, 100)
        val first = SystemNnnVisualEffectMath.oldFilmMarks(
            frame = 0L, parameters = parameters, screenWidth = 800, screenHeight = 600, seed = 6
        )
        val repeated = SystemNnnVisualEffectMath.oldFilmMarks(
            frame = 0L, parameters = parameters, screenWidth = 800, screenHeight = 600, seed = 6
        )
        val later = SystemNnnVisualEffectMath.oldFilmMarks(
            frame = 80L, parameters = parameters, screenWidth = 800, screenHeight = 600, seed = 6
        )

        assertEquals(5, first.size)
        assertEquals(first, repeated)
        assertNotEquals(first, later)
        assertTrue(first.all { it.x in 0 until 800 && it.y == 0 && it.height == 600 })
        assertTrue(first.all { it.width == 1 && it.color == SystemNnnVisualColor(21, 19, 9) })
        assertTrue(first.all { it.alpha == 1f })
        assertTrue(SystemNnnVisualEffectMath.shouldApplyNativeLayerEffectCommand(55))
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(55, parameters))
    }

    @Test
    fun destinationRectsAreClippedAtTheViewportInsteadOfFlaggedForPartialOverflow() {
        val text = SystemNnnNativeRect(x = 1, y = 250, width = 800, height = 89)
        val stretch = SystemNnnNativeRect(x = -85, y = 0, width = 900, height = 600)
        val outside = SystemNnnNativeRect(x = 800, y = 0, width = 20, height = 600)

        assertFalse(SystemNnnVisualEffectMath.isNativeRectFullyOutsideViewport(text, 800, 600))
        assertFalse(SystemNnnVisualEffectMath.isNativeRectFullyOutsideViewport(stretch, 800, 600))
        assertTrue(SystemNnnVisualEffectMath.isNativeRectFullyOutsideViewport(outside, 800, 600))
    }

    @Test
    fun stretchBltBoundsDiagnosticsUseTheTransformedFootprintNotItsAnchorRect() {
        val traceRect = SystemNnnNativeRect(x = 963, y = 274, width = 900, height = 600)

        assertTrue(SystemNnnVisualEffectMath.isNativeRectFullyOutsideViewport(traceRect, 800, 600))
        assertFalse(
            SystemNnnVisualEffectMath.isNativeLayerRectDefinitelyOutsideViewport(
                65, traceRect, 800, 600
            )
        )
        assertTrue(
            SystemNnnVisualEffectMath.isNativeLayerRectDefinitelyOutsideViewport(
                0, traceRect, 800, 600
            )
        )
    }

    @Test
    fun nativeLayerSupportIsParameterGatedAndNoOpIsNotWarned() {
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(0, emptyList()))
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(17, listOf(20, 2, 3, 20, 30, 40)))
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(
            82, listOf(0, 300, 13, 4, 9_999, 200, 1362, 200, 0, 1, 255, 160, 110, 50)
        ))
        assertFalse(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(
            82, listOf(20, 300, 13, 4, 9_999, 200, 1362, 200, 0, 1, 255, 160, 110, 50)
        ))
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(100, listOf(20, 20, 0, 25, 25, 0)))
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(100, listOf(20, 20, 0, 25, 25, 1)))
        assertFalse(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(27, emptyList()))
        assertFalse(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(29, emptyList()))
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(29, listOf(9_999, 1, 14, 14)))
        assertTrue(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(56, listOf(0, 0, 270, 4)))
        assertFalse(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(29, listOf(1, 2, 3)))
        assertFalse(SystemNnnVisualEffectMath.hasNativeLayerEffectPath(56, listOf(1, 2, 3)))
    }

    @Test
    fun characterJitterIsRepeatableForTheSameNativeParametersAndSeed() {
        val parameters = listOf(30, 8, 6, 8, 50, 50, 0, 0)
        val first = SystemNnnVisualEffectMath.charaBureOffset(5L, parameters, seed = 1234)
        val second = SystemNnnVisualEffectMath.charaBureOffset(5L, parameters, seed = 1234)
        val otherSeed = SystemNnnVisualEffectMath.charaBureOffset(5L, parameters, seed = 4321)

        assertEquals(first, second)
        assertNotEquals(first, otherSeed)
        assertTrue(kotlin.math.abs(first.x) <= 8f)
        assertTrue(kotlin.math.abs(first.y) <= 6f)
    }

    @Test
    fun flash40TwoOnTwentyOneOffConvertsToTerminalFillAtCountMax() {
        val parameters = listOf(40, 2, 21, 0, 0, 0)
        for (frame in listOf(0, 1, 23, 24)) {
            assertTrue("expected FLASH pulse at frame $frame",
                SystemNnnVisualEffectMath.flashState(frame, parameters).drawsFill)
        }
        for (frame in listOf(2, 22, 25, 39)) {
            assertFalse("expected FLASH off interval at frame $frame",
                SystemNnnVisualEffectMath.flashState(frame, parameters).drawsFill)
        }
        assertTrue(SystemNnnVisualEffectMath.flashState(40, parameters).drawsFill)
        assertTrue(SystemNnnVisualEffectMath.flashState(41, parameters).drawsFill)

        val fadeIn = checkNotNull(SystemNnnVisualEffectMath.screenFade(
            10, 0, listOf(60, 0, 0, 0, 0)
        ))
        assertEquals(1f, fadeIn.alpha, 0.001f)
    }

    @Test
    fun flashDoesNotResumeItsPulseAfterCountMaxConvertsItToFill() {
        val parameters = listOf(46, 2, 21, 255, 0, 0)

        assertTrue(SystemNnnVisualEffectMath.flashState(23, parameters).drawsFill)
        val terminal = SystemNnnVisualEffectMath.flashState(46, parameters)
        assertTrue(terminal.drawsFill)
        assertEquals(SystemNnnVisualColor(255, 0, 0), terminal.color)
        assertTrue(SystemNnnVisualEffectMath.flashState(47, parameters).drawsFill)
    }

    @Test
    fun flash60TwoOnNineOffConvertsToTerminalFillAtCountMax() {
        val parameters = listOf(60, 2, 9, 0, 0, 0)
        for (frame in listOf(0, 1, 11, 12, 22, 23, 33, 34, 44, 45, 55, 56)) {
            assertTrue("expected FLASH pulse at frame $frame",
                SystemNnnVisualEffectMath.flashState(frame, parameters).drawsFill)
        }
        for (frame in listOf(2, 3, 10, 13, 21, 24, 32, 35, 43, 46, 54, 57, 59)) {
            assertFalse("expected FLASH off interval at frame $frame",
                SystemNnnVisualEffectMath.flashState(frame, parameters).drawsFill)
        }
        assertTrue(SystemNnnVisualEffectMath.flashState(60, parameters).drawsFill)
        assertTrue(SystemNnnVisualEffectMath.flashState(61, parameters).drawsFill)
    }
    @Test
    fun softwareCloudWithZeroCountMaxKeepsAnIndependentAnimationClock() {
        assertTrue(SystemNnnVisualEffectMath.cloudShouldAdvance(0))
        assertFalse(SystemNnnVisualEffectMath.cloudShouldAdvance(1))
        assertFalse(SystemNnnVisualEffectMath.cloudShouldAdvance(9_999))
    }


    @Test
    fun cloudFrameUsesElapsedTimeAndCatchesUpAfterDelayedWakeups() {
        assertEquals(0, SystemNnnVisualEffectMath.cloudFrameForElapsedNanos(0L, 17))
        assertEquals(1, SystemNnnVisualEffectMath.cloudFrameForElapsedNanos(17_000_000L, 17))
        assertEquals(3, SystemNnnVisualEffectMath.cloudFrameForElapsedNanos(60_000_000L, 17))
        assertEquals(60, SystemNnnVisualEffectMath.cloudFrameForElapsedNanos(1_020_000_000L, 17))
        assertEquals(0, SystemNnnVisualEffectMath.cloudFrameForElapsedNanos(-1L, 17))
        assertEquals(1, SystemNnnVisualEffectMath.cloudFrameForElapsedNanos(1_000_000L, 0))
    }
    @Test
    fun cloudWarpPixelsReusesTheProvidedOutputBufferWithoutChangingItsPixelMap() {
        val parameters = listOf(0, 24, 13, 4, 9_999, 200, 1_362, 200, 0, 1, 255, 160, 110, 50)
        val sourceWidth = 128
        val sourceHeight = 96
        val screenWidth = 80
        val screenHeight = 32
        val sourcePixels = IntArray(sourceWidth * sourceHeight) { index ->
            val red = index and 0xff
            val green = (index ushr 3) and 0xff
            val blue = (index ushr 7) and 0xff
            -0x1000000 or (red shl 16) or (green shl 8) or blue
        }

        val expected = checkNotNull(SystemNnnVisualEffectMath.cloudWarpPixels(
            frame = 37L,
            parameters = parameters,
            sourcePixels = sourcePixels,
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            screenWidth = screenWidth,
            screenHeight = screenHeight
        ))
        val reusable = IntArray(expected.width * expected.height)
        val actual = checkNotNull(SystemNnnVisualEffectMath.cloudWarpPixels(
            frame = 37L,
            parameters = parameters,
            sourcePixels = sourcePixels,
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            reusableOutput = reusable
        ))

        assertTrue(actual.pixels === reusable)
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        assertTrue(expected.pixels.contentEquals(actual.pixels))
    }

    @Test
    fun gradationUsesAVisibleFallbackOnlyWhileItsViewportCaptureIsMissing() {
        assertTrue(SystemNnnVisualEffectMath.shouldDrawGradationCaptureFallback(50, false))
        assertFalse(SystemNnnVisualEffectMath.shouldDrawGradationCaptureFallback(50, true))
        assertFalse(SystemNnnVisualEffectMath.shouldDrawGradationCaptureFallback(10, false))
    }

    @Test
    fun stretchBlt205To200PercentZoomUsesLogicalScreenCenterPlusFromRectOffset() {
        // At the traced film=3 second insertion frame the source rect is (266,-88,900,600).
        val placement = checkNotNull(SystemNnnVisualEffectMath.stretchBltPlacement(
            baseRect = SystemNnnNativeRect(266, -88, 900, 600),
            logicalScreenWidth = 800,
            logicalScreenHeight = 600,
            destinationOffsetX = 266,
            destinationOffsetY = -88,
            bitmapWidth = 900,
            bitmapHeight = 600,
            scaleX = 1815f / 900f,
            scaleY = 1210f / 600f,
            pivot = SystemNnnVisualOffset(0f, 0f)
        ))
        // Restore the original native destination offset contract: screen center plus (266,-88).
        assertEquals(-241f, placement.left, 0.001f)
        assertEquals(-393f, placement.top, 0.001f)
        assertEquals(1815f, placement.width, 0.001f)
        assertEquals(1210f, placement.height, 0.001f)

        assertEquals(
            318 to 195,
            SystemNnnVisualEffectMath.stretchBltSourcePixelAtViewportPoint(
                placement, 900, 600, viewportX = 400, viewportY = 0
            )
        )

        val zoomed205Percent = checkNotNull(SystemNnnVisualEffectMath.stretchBltPlacement(
            baseRect = SystemNnnNativeRect(269, -88, 900, 600),
            logicalScreenWidth = 800,
            logicalScreenHeight = 600,
            destinationOffsetX = 269,
            destinationOffsetY = -88,
            bitmapWidth = 900,
            bitmapHeight = 600,
            scaleX = 2.05f,
            scaleY = 2.05f,
            pivot = SystemNnnVisualOffset(0f, 0f)
        ))
        assertEquals(-253f, zoomed205Percent.left, 0.001f)
        assertEquals(-403f, zoomed205Percent.top, 0.001f)
        assertEquals(1845f, zoomed205Percent.width, 0.001f)
        assertEquals(1230f, zoomed205Percent.height, 0.001f)
    }

    @Test
    fun film3AndFilm5Ev0601aUseLogicalScreenCenterForStretchBltOffsets() {
        val film3Parameters = listOf(430, 0, 0, 205, 205, 200, 200, 5, 3, 0, 100, 100, 0, 0)
        val film3 = checkNotNull(SystemNnnVisualEffectMath.stretchBltPlacement(
            baseRect = SystemNnnNativeRect(269, -88, 900, 600),
            logicalScreenWidth = 800,
            logicalScreenHeight = 600,
            destinationOffsetX = 269,
            destinationOffsetY = -88,
            bitmapWidth = 900,
            bitmapHeight = 600,
            scaleX = SystemNnnVisualEffectMath.stretchBltScale(0, film3Parameters, horizontal = true),
            scaleY = SystemNnnVisualEffectMath.stretchBltScale(0, film3Parameters, horizontal = false),
            pivot = SystemNnnVisualOffset(0f, 0f)
        ))
        assertEquals(-231f, film3.left, 0.001f)
        assertEquals(-388f, film3.top, 0.001f)
        assertEquals(1800f, film3.width, 0.001f)
        assertEquals(1200f, film3.height, 0.001f)

        val film5Parameters = listOf(530, 0, 0, 233, 233, 230, 230, 5, 3, 0, 100, 100, 0, 0)
        val film5 = checkNotNull(SystemNnnVisualEffectMath.stretchBltPlacement(
            baseRect = SystemNnnNativeRect(287, -27, 900, 600),
            logicalScreenWidth = 800,
            logicalScreenHeight = 600,
            destinationOffsetX = 287,
            destinationOffsetY = -27,
            bitmapWidth = 900,
            bitmapHeight = 600,
            scaleX = SystemNnnVisualEffectMath.stretchBltScale(0, film5Parameters, horizontal = true),
            scaleY = SystemNnnVisualEffectMath.stretchBltScale(0, film5Parameters, horizontal = false),
            pivot = SystemNnnVisualOffset(0f, 0f)
        ))
        assertEquals(-348f, film5.left, 0.001f)
        assertEquals(-417f, film5.top, 0.001f)
        assertEquals(2070f, film5.width, 0.001f)
        assertEquals(1380f, film5.height, 0.001f)
    }


}
