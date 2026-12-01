package io.github.helterfall.ramen.runtime.systemnnn

import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class SystemNnnVisualOffset(
    val x: Float,
    val y: Float
)

internal data class SystemNnnStretchBltPlacement(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

internal data class SystemNnnVisualBlend(
    val primaryAlpha: Float,
    val secondaryAlpha: Float
)

internal data class SystemNnnVisualColor(
    val red: Int,
    val green: Int,
    val blue: Int
)

internal data class SystemNnnScreenFade(
    val color: SystemNnnVisualColor,
    val alpha: Float
)

internal data class SystemNnnFlashState(
    val color: SystemNnnVisualColor,
    val drawsFill: Boolean
)

internal data class SystemNnnCloudPixels(
    val width: Int,
    val height: Int,
    val pixels: IntArray
)

internal data class SystemNnnOldFilmMark(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val color: SystemNnnVisualColor,
    val alpha: Float
)

internal data class SystemNnnViewportBounds(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int
)

internal data class SystemNnnNativeLayerStackSplit(
    val beforeScreenEffect: List<Int>,
    val afterScreenEffect: List<Int>
)

internal data class SystemNnnVisualLayerConfiguration(
    /** First destination RECT supplied to native SetImageLayerRect (dstFrom). */
    val destinationRectFrom: SystemNnnNativeRect? = null,
    /** Target/current destination RECT supplied to native SetImageLayerRect. */
    val destinationRect: SystemNnnNativeRect? = null,
    val effectId: Int? = null,
    val effectParameters: List<Int> = emptyList(),
    val effectCommandOffset: Long? = null
)

internal fun SystemNnnVisualLayerConfiguration.withSetImageLayerRect(
    fromRect: SystemNnnNativeRect,
    toRect: SystemNnnNativeRect
): SystemNnnVisualLayerConfiguration = copy(
    destinationRectFrom = fromRect,
    destinationRect = toRect
)

/**
 * Keeps effect-layer instructions even when a layer's bitmap has not been
 * loaded yet or a dialogue boundary splits the commands that configure it.
 */
internal class SystemNnnVisualLayerConfigurationStore {
    private val configurations = LinkedHashMap<Int, SystemNnnVisualLayerConfiguration>()

    fun snapshot(): MutableMap<Int, SystemNnnVisualLayerConfiguration> =
        LinkedHashMap(configurations)

    fun replaceWith(values: Map<Int, SystemNnnVisualLayerConfiguration>) {
        configurations.clear()
        configurations.putAll(values)
    }

    fun clear() {
        configurations.clear()
    }
}

/**
 * Pure calculations mirrored from the pinned System-NNN family compositor.
 * Time is expressed in native effect frames, not wall-clock milliseconds.
 */
internal data class SystemNnnNativeEffectSignature(val effectId: Int, val nativeName: String, val parameterCount: Int)

internal object SystemNnnVisualEffectMath {
    val observedGameEffectSignatures = listOf(
        SystemNnnNativeEffectSignature(0, "NOP", 0),
        SystemNnnNativeEffectSignature(1, "MAE", 0),
        SystemNnnNativeEffectSignature(2, "PUT", 5),
        SystemNnnNativeEffectSignature(8, "TRANS", 2),
        SystemNnnNativeEffectSignature(9, "CTRANS", 13),
        SystemNnnNativeEffectSignature(10, "FADEIN", 5),
        SystemNnnNativeEffectSignature(11, "FADEOUT", 4),
        SystemNnnNativeEffectSignature(17, "FLASH", 6),
        SystemNnnNativeEffectSignature(20, "LIGHT", 6),
        SystemNnnNativeEffectSignature(22, "KAGEROU", 16),
        SystemNnnNativeEffectSignature(27, "KE", 12),
        SystemNnnNativeEffectSignature(29, "SUNA", 9),
        SystemNnnNativeEffectSignature(31, "NEGA", 5),
        SystemNnnNativeEffectSignature(39, "SCROLL", 4),
        SystemNnnNativeEffectSignature(40, "CHANGE", 8),
        SystemNnnNativeEffectSignature(43, "MOZAIC", 7),
        SystemNnnNativeEffectSignature(50, "GRADATION", 15),
        SystemNnnNativeEffectSignature(52, "MOVE", 1),
        SystemNnnNativeEffectSignature(54, "FILL", 0),
        SystemNnnNativeEffectSignature(55, "OLDFILM", 13),
        SystemNnnNativeEffectSignature(56, "RAIN2", 8),
        SystemNnnNativeEffectSignature(63, "KOMAANIME", 15),
        SystemNnnNativeEffectSignature(64, "TURN", 16),
        SystemNnnNativeEffectSignature(65, "STRETCHBLT", 14),
        SystemNnnNativeEffectSignature(66, "BUFFER", 0),
        SystemNnnNativeEffectSignature(69, "HAMON", 13),
        SystemNnnNativeEffectSignature(71, "HOTARU", 18),
        SystemNnnNativeEffectSignature(73, "GET", 1),
        SystemNnnNativeEffectSignature(74, "BURA", 13),
        SystemNnnNativeEffectSignature(82, "CLOUD", 14),
        SystemNnnNativeEffectSignature(99, "COLORADDSUB", 10),
        SystemNnnNativeEffectSignature(100, "HAIKEIYURE", 13),
        SystemNnnNativeEffectSignature(102, "RAIN4", 9)
    )

    fun observedParameterCount(effectId: Int): Int? =
        observedGameEffectSignatures.firstOrNull { it.effectId == effectId }?.parameterCount

    fun observedEffectName(effectId: Int): String =
        observedGameEffectSignatures.firstOrNull { it.effectId == effectId }?.nativeName
            ?: "UNKNOWN"


    private val shakePattern = intArrayOf(-16, -12, 16, 12)

    fun nativeScreenColor(parameters: List<Int>): SystemNnnVisualColor {
        val red = (parameters.getOrNull(1) ?: 0).coerceIn(0, 255)
        val green = (parameters.getOrNull(2) ?: red).coerceIn(0, 255)
        val blue = (parameters.getOrNull(3) ?: green).coerceIn(0, 255)
        return SystemNnnVisualColor(red, green, blue)
    }

    /** Select the native effect clock: Draw-driven when supplied, wall clock otherwise. */
    fun layerEffectFrame(
        drawDrivenFrame: Int?,
        wallClockFrame: Int,
        durationFrames: Int
    ): Int = (drawDrivenFrame ?: wallClockFrame).coerceIn(0, durationFrames.coerceAtLeast(0))

    /** CPU reference for one SRC_OVER pixel, including Canvas.drawImage alpha. */
    fun sourceOverArgb(destination: Int, source: Int, drawAlpha: Float = 1f): Int {
        val sourceAlpha = ((source ushr 24) and 0xFF) / 255f * drawAlpha.coerceIn(0f, 1f)
        val destinationAlpha = ((destination ushr 24) and 0xFF) / 255f
        val outputAlpha = sourceAlpha + destinationAlpha * (1f - sourceAlpha)
        if (outputAlpha <= 0f) return 0

        fun channel(shift: Int): Int {
            val sourceChannel = (source ushr shift) and 0xFF
            val destinationChannel = (destination ushr shift) and 0xFF
            val premultiplied = sourceChannel * sourceAlpha +
                destinationChannel * destinationAlpha * (1f - sourceAlpha)
            return (premultiplied / outputAlpha).roundToInt().coerceIn(0, 255)
        }

        val alpha = (outputAlpha * 255f).roundToInt().coerceIn(0, 255)
        return (alpha shl 24) or (channel(16) shl 16) or
            (channel(8) shl 8) or channel(0)
    }

    fun screenFade(effectId: Int, frame: Int, parameters: List<Int>): SystemNnnScreenFade? {
        if (effectId != 10 && effectId != 11) return null
        val duration = (parameters.firstOrNull() ?: 20).coerceIn(1, 9_999)
        val progress = nativeSpeedValue(
            count = frame,
            countMax = duration,
            startData = 0,
            endData = 100,
            delayCount = parameters.getOrNull(5) ?: 0,
            speedType = parameters.getOrNull(4) ?: 0
        ).coerceIn(0, 100) / 100f
        val alpha = if (effectId == 10) 1f - progress else progress
        return SystemNnnScreenFade(nativeScreenColor(parameters), alpha)
    }


    /**
     * Target-specific FLASH (17) is a periodic whole-screen pulse. The terminal
     * CountMax frame is not painted, so a pulse that happens to align with the
     * duration cannot be frozen on screen as an accidental persistent fill.
     * A lasting fill is represented by a separate FILL (54) layer command.
     */
    fun flashState(frame: Int, parameters: List<Int>): SystemNnnFlashState {
        val duration = (parameters.firstOrNull() ?: 20).coerceIn(0, 9_999)
        val onTime = parameters.getOrNull(1) ?: 1
        val offTime = parameters.getOrNull(2) ?: onTime
        val period = (onTime.toLong() + offTime.toLong()).coerceAtLeast(1L)
        val red = parameters.getOrNull(3) ?: 255
        val green = parameters.getOrNull(4) ?: red
        val blue = parameters.getOrNull(5) ?: green
        val activePulse = frame in 0 until duration &&
            Math.floorMod(frame.toLong(), period) < onTime.toLong()
        return SystemNnnFlashState(
            color = SystemNnnVisualColor(
                red.coerceIn(0, 255),
                green.coerceIn(0, 255),
                blue.coerceIn(0, 255)
            ),
            drawsFill = activePulse
        )
    }

    /**
     * Native HAIKEIYURE (100) displacement. The C++ Print path applies it
     * either to a layer bitmap (para[5] == 0) or to the accumulated screen
     * buffer with MoveScreen() (para[5] == 1).
     */
    fun haikeiYureOffset(frame: Int, parameters: List<Int>): SystemNnnVisualOffset {
        val duration = (parameters.getOrNull(0) ?: 20).coerceAtLeast(0)
        if (duration == 0 || frame < 0 || frame >= duration) {
            return SystemNnnVisualOffset(0f, 0f)
        }

        val movementPercent = if ((parameters.getOrNull(11) ?: 0) != 0) {
            nativeSpeedValue(
                frame,
                duration,
                0,
                100,
                parameters.getOrNull(13) ?: 0,
                parameters.getOrNull(12) ?: 0
            )
        } else {
            100
        }
        val horizontal = ((parameters.getOrNull(1) ?: 20).toLong() *
            movementPercent.toLong() / 100L).toInt()
        val vertical = ((parameters.getOrNull(2) ?: 0).toLong() *
            movementPercent.toLong() / 100L).toInt()
        val phase = parameters.getOrNull(6) ?: 0
        val speedX = parameters.getOrNull(3) ?: 25
        val speedY = parameters.getOrNull(4) ?: 25

        fun nativeWave(speed: Int): Int {
            // Preserve C++ signed remainder order rather than floorMod.
            var value = (phase.toLong() + speed.toLong() * frame.toLong() + 75L) % 100L
            value = (value - 25L + 100L) % 100L
            if (value > 50L) value = 100L - value
            return value.toInt()
        }

        val waveX = nativeWave(speedX)
        val waveY = nativeWave(speedY)
        val dx = -horizontal.toLong() + (horizontal.toLong() * 2L * waveX.toLong()) / 50L
        val dy = -vertical.toLong() + (vertical.toLong() * 2L * waveY.toLong()) / 50L
        return SystemNnnVisualOffset(dx.toFloat(), dy.toFloat())
    }

    /** Advance a Draw-driven native effect counter, clamped to its CountMax. */
    fun advanceDrawDrivenEffectFrame(frame: Int, deltaFrames: Int, durationFrames: Int): Int {
        val duration = durationFrames.coerceAtLeast(0)
        return (frame.toLong() + deltaFrames.coerceAtLeast(0).toLong())
            .coerceAtMost(duration.toLong())
            .toInt()
    }

    /**
     * The Android software CLOUD path is continuously animated while its
     * native mode uses CountMax=0. Keep its clock independent of DRAW so it
     * continues while the script is waiting for player input.
     */
    fun cloudShouldAdvance(countMax: Int): Boolean = countMax == 0

    /**
     * Derive CLOUD's animation frame from elapsed monotonic time instead of
     * counting delayed coroutine wakeups. Missed UI frames then cause a visual
     * skip, not a permanently slowed animation clock.
     */
    fun cloudFrameForElapsedNanos(elapsedNanos: Long, frameTimeMillis: Int): Int {
        val frameDurationNanos = frameTimeMillis.coerceAtLeast(1).toLong() * 1_000_000L
        return (elapsedNanos.coerceAtLeast(0L) / frameDurationNanos)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
    }

    /** GRADATION must never expose an ungraded viewport while its capture is pending. */
    fun shouldDrawGradationCaptureFallback(effectId: Int, sourceAvailable: Boolean): Boolean =
        effectId == 50 && !sourceAvailable

    /**
     * Native software CLOUD (82) path observed in the supplied SPT diagnostics:
     * para[0] == 0, no DWQ mask (para[8] == 0), row-wise perspective sampling.
     *
     * The output is screen-width by para[1] rows. Source X uses the native
     * 16.16 accumulator and source Y is sampled once per output row.
     */
    fun cloudWarpPixels(
        frame: Long,
        parameters: List<Int>,
        sourcePixels: IntArray,
        sourceWidth: Int,
        sourceHeight: Int,
        screenWidth: Int,
        screenHeight: Int,
        reusableOutput: IntArray? = null,
        shouldAbort: () -> Boolean = { false }
    ): SystemNnnCloudPixels? {
        if (sourceWidth <= 0 || sourceHeight <= 0 || screenWidth <= 0 || screenHeight <= 0) return null
        if (sourcePixels.size.toLong() < sourceWidth.toLong() * sourceHeight.toLong()) return null
        if ((parameters.getOrNull(0) ?: 9_999) != 0) return null
        if ((parameters.getOrNull(8) ?: 0) != 0) return null

        val rows = (parameters.getOrNull(1) ?: 200).coerceIn(1, screenHeight)
        val pixelCount = screenWidth.toLong() * rows.toLong()
        if (pixelCount <= 0L || pixelCount > 24_000_000L) return null
        if (reusableOutput != null && reusableOutput.size < pixelCount.toInt()) return null
        if (shouldAbort()) return null

        val height = (parameters.getOrNull(4) ?: 200).toDouble()
        val nearDistance = (parameters.getOrNull(5) ?: 100).coerceAtLeast(1).toDouble()
        val farDistance = (parameters.getOrNull(6) ?: 500).let {
            if (it.toDouble() <= nearDistance) (nearDistance + 1.0) else it.toDouble()
        }
        val scalePercent = (parameters.getOrNull(7) ?: 100).coerceAtLeast(1)
        if (height <= 0.0 || farDistance <= nearDistance) return null

        val h2 = height * (farDistance - nearDistance) / farDistance
        val startDotPara = 100.0 / scalePercent.toDouble()
        val movementX = if (frame <= 0L) 0L else {
            Math.floorMod(
                (parameters.getOrNull(2) ?: 0).toLong() * frame,
                sourceWidth.toLong() * 100L
            )
        }
        val movementY = if (frame <= 0L) 0L else {
            Math.floorMod(
                (parameters.getOrNull(3) ?: 50).toLong() * frame,
                sourceHeight.toLong() * 100L
            )
        }
        val startDotY = movementY * 0.01
        val addSubEnabled = (parameters.getOrNull(9) ?: 0) != 0
        val colorStartY = (parameters.getOrNull(13) ?: 0).coerceIn(0, rows - 1)

        fun gradient(value: Int, row: Int): Int {
            if (!addSubEnabled || row < colorStartY) return 0
            val denominator = (rows - colorStartY).coerceAtLeast(1)
            val current = (row - colorStartY).coerceAtMost(denominator)
            val half = denominator / 2
            return ((value.toLong() * current.toLong() + half.toLong()) /
                denominator.toLong()).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        }

        val redOperand = parameters.getOrNull(10) ?: 0
        val greenOperand = parameters.getOrNull(11) ?: redOperand
        val blueOperand = parameters.getOrNull(12) ?: greenOperand
        val addRedValue = redOperand.coerceAtLeast(0)
        val addGreenValue = greenOperand.coerceAtLeast(0)
        val addBlueValue = blueOperand.coerceAtLeast(0)
        val subRedValue = (-redOperand.toLong()).coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val subGreenValue = (-greenOperand.toLong()).coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val subBlueValue = (-blueOperand.toLong()).coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

        val output = reusableOutput ?: IntArray(pixelCount.toInt())
        val screenHalf = screenWidth / 2
        val sourceFixedWidth = sourceWidth.toLong() shl 16
        val startXHighBase = screenHalf.toLong() + movementX / 100L
        val startXLowBase = ((movementX % 100L) * 65_536L) / 100L

        for (row in 0 until rows) {
            // The renderer runs on Dispatchers.Default; check once per row so a
            // superseded animation frame releases its shared scratch buffer promptly.
            if (shouldAbort()) return null
            val hk = (row + 1).toDouble() * h2 / rows.toDouble()
            val denominator = height - hk
            if (denominator <= 0.0) return null
            val nearZ = height * nearDistance / denominator
            val dotPara = startDotPara * nearZ / nearDistance
            val deltaDotY = (nearZ - nearDistance) * startDotPara
            val sourceYValue = startDotY + deltaDotY
            if (!sourceYValue.isFinite()) return null
            val sourceY = sourceYValue.toInt() % sourceHeight
            if (sourceY < 0) return null

            val dotParaInteger = dotPara.toInt()
            var dotParaHigh = dotParaInteger % sourceWidth
            if (dotParaHigh < 0) dotParaHigh += sourceWidth
            val fraction = dotPara - dotParaInteger.toDouble()
            var dotParaLow = (fraction * 65_536.0 + 0.5).toInt()
            if (dotParaLow >= 65_536) dotParaLow = 65_535
            if (dotParaLow < 0) dotParaLow = 0

            var startXHigh = startXHighBase
            var startXLow = startXLowBase
            startXHigh += (startXLow ushr 16) and 0xffffL
            startXHigh %= sourceWidth.toLong()
            startXLow = startXLow and 0xffffL

            var deltaXHigh = dotParaHigh.toLong() * screenHalf.toLong()
            var deltaXLow = dotParaLow.toLong() * screenHalf.toLong()
            deltaXHigh += (deltaXLow ushr 16) and 0xffffL
            deltaXHigh %= sourceWidth.toLong()
            deltaXLow = deltaXLow and 0xffffL

            deltaXHigh = (sourceWidth.toLong() - deltaXHigh) % sourceWidth.toLong()
            if (deltaXLow > 0L) {
                deltaXHigh = (deltaXHigh - 1L + sourceWidth.toLong()) % sourceWidth.toLong()
                deltaXLow = 65_536L - deltaXLow
            }

            startXHigh += deltaXHigh
            startXLow += deltaXLow
            startXHigh += (startXLow ushr 16) and 0xffffL
            startXHigh %= sourceWidth.toLong()
            startXLow = startXLow and 0xffffL

            var sourceFixed = (startXHigh shl 16) or startXLow
            val sourceStep = (dotParaHigh.toLong() shl 16) or dotParaLow.toLong()
            val addRed = gradient(addRedValue, row)
            val addGreen = gradient(addGreenValue, row)
            val addBlue = gradient(addBlueValue, row)
            val subRed = gradient(subRedValue, row)
            val subGreen = gradient(subGreenValue, row)
            val subBlue = gradient(subBlueValue, row)
            val outputOffset = row * screenWidth
            val sourceOffset = sourceY * sourceWidth

            for (x in 0 until screenWidth) {
                val sourceX = (sourceFixed ushr 16).toInt()
                if (sourceX !in 0 until sourceWidth) return null
                val pixel = sourcePixels[sourceOffset + sourceX]
                if (addSubEnabled && row >= colorStartY) {
                    val red = ((((pixel ushr 16) and 0xff) + addRed).coerceAtMost(255) - subRed)
                        .coerceAtLeast(0)
                    val green = ((((pixel ushr 8) and 0xff) + addGreen).coerceAtMost(255) - subGreen)
                        .coerceAtLeast(0)
                    val blue = (((pixel and 0xff) + addBlue).coerceAtMost(255) - subBlue)
                        .coerceAtLeast(0)
                    output[outputOffset + x] =
                        -0x1000000 or (red shl 16) or (green shl 8) or blue
                } else {
                    output[outputOffset + x] = -0x1000000 or (pixel and 0x00ffffff)
                }

                sourceFixed += sourceStep
                if ((sourceFixed ushr 16) >= sourceWidth.toLong()) {
                    sourceFixed -= sourceFixedWidth
                }
            }
        }

        return SystemNnnCloudPixels(screenWidth, rows, output)
    }

    /**
     * Returns true only for native effects with an Android rendering path.
     * Several paths are parameter-gated because the native object has modes
     * with materially different screen/global behavior.
     */
    fun hasNativeLayerEffectPath(effectId: Int, parameters: List<Int>): Boolean =
        when (effectId) {
            82 -> (parameters.getOrNull(0) ?: 9_999) == 0 &&
                (parameters.getOrNull(8) ?: 0) == 0
            // Native SetParam supplies defaults for omitted operands; both layer-local
            // (0) and screen-buffer (1) modes are supported by the renderer.
            100 -> (parameters.getOrNull(5) ?: 0) in 0..1
            27 -> parameters.size >= 12
            // SUNA and RAIN2 SetParam() supply native defaults for omitted operands.
            29 -> parameters.size in 4..10
            56 -> parameters.size in 4..8
            63 -> parameters.size >= 15
            102 -> parameters.size >= 9
            0, 1, 2, 8, 9, 10, 11, 17, 18, 20, 22, 31, 39, 40, 43,
            50, 52, 54, 55, 62, 64, 65, 66, 69, 71, 73, 74, 99, 119, 132 -> true
            else -> false
        }

    // HAIKEIYURE layerType=1 has no standalone pixels, but its native layer
    // index is a real stack boundary where MoveScreen() executes.
    private val standaloneLayerPainterEffectIds = setOf(10, 11, 17, 29, 54, 55, 100)
    fun hasStandaloneLayerPainter(effectId: Int): Boolean =
        effectId in standaloneLayerPainterEffectIds

    // These effects operate on the shared native framebuffer after their
    // layer's bitmap blit. They still need their own painter when a bitmap on
    // that same layer carries the same effect ID.
    private val sharedFramebufferLayerPainterIds = setOf(10, 11, 17, 54, 55)

    fun shouldRenderStandaloneLayerPainter(
        effectId: Int,
        spriteEffectId: Int?
    ): Boolean = hasStandaloneLayerPainter(effectId) &&
        (spriteEffectId != effectId || effectId in sharedFramebufferLayerPainterIds)

    fun shouldRenderNativeDialogue(
        messageWindowPrintFlag: Boolean,
        dialogueText: String
    ): Boolean = messageWindowPrintFlag && dialogueText.isNotBlank()

    /** Compose the native layer stack in stable, ascending layer order. */
    fun nativeLayerRenderOrder(
        bitmapLayerIndices: Collection<Int>,
        effectLayers: Collection<Pair<Int, Int>>,
        layerCount: Int = 32
    ): List<Int> {
        val layers = LinkedHashSet<Int>()
        bitmapLayerIndices.filterTo(layers) { it in 0 until layerCount }
        effectLayers.asSequence()
            .filter { (layerIndex, effectId) ->
                layerIndex in 0 until layerCount && hasStandaloneLayerPainter(effectId)
            }
            .mapTo(layers) { it.first }
        return layers.sorted()
    }

    /** Native HAIKEIYURE layerType 1 calls MoveScreen at its own layer position. */
    fun isInlineLayerStackScreenEffect(effectId: Int?, parameters: List<Int>): Boolean =
        effectId == 100 && (parameters.getOrNull(5) ?: 0) == 1

    fun splitNativeLayerStackAtScreenEffect(
        orderedLayerIndices: List<Int>,
        effectLayerIndex: Int
    ): SystemNnnNativeLayerStackSplit = SystemNnnNativeLayerStackSplit(
        // Native Print() blits the layer bitmap first, then calls the layer effect.
        // Therefore a MoveScreen effect at layer N includes layer N in the shifted set.
        beforeScreenEffect = orderedLayerIndices.filter { it <= effectLayerIndex },
        afterScreenEffect = orderedLayerIndices.filter { it > effectLayerIndex }
    )

    /** Consume only frames advanced by DRAW/ShakinHensai, never wall-clock time. */
    fun advanceOverrapFrames(
        elapsedFrames: Int,
        drawFrames: Int,
        durationFrames: Int
    ): Int {
        if (durationFrames <= 0) return 0
        return (
            elapsedFrames.coerceAtLeast(0).toLong() + drawFrames.coerceAtLeast(0).toLong()
        ).coerceAtMost(durationFrames.toLong()).toInt()
    }

    fun overrapProgress(elapsedFrames: Int, durationFrames: Int): Float =
        if (durationFrames <= 0) 1f
        else (elapsedFrames.coerceIn(0, durationFrames).toFloat() / durationFrames.toFloat())

    fun shouldRenderOverrapFrame(sourceAvailable: Boolean, targetAvailable: Boolean): Boolean =
        sourceAvailable && targetAvailable

    fun shouldClearNativeScreenEffect(
        clearLayerIndex: Int,
        screenEffectLayerIndex: Int?
    ): Boolean = clearLayerIndex == (screenEffectLayerIndex ?: 31)

    /** Hide the live DrawOverrap target while the compositor snapshots its final frame. */
    fun shouldCoverViewportDuringOverrapTargetCapture(
        requestId: Long,
        purpose: SystemNnnScreenCapturePurpose?
    ): Boolean = requestId > 0L && purpose == SystemNnnScreenCapturePurpose.OVERRAP_TARGET

    /** True only for effects whose native screen-mode implementation reads the current framebuffer. */
    fun requiresNativeScreenBufferCapture(
        effectId: Int?,
        parameters: List<Int>
    ): Boolean = when (effectId) {
        2, 20, 22, 29, 31, 43, 50, 69, 71, 74 -> true
        // HAIKEIYURE mode 1 mutates the current framebuffer at its layer position.
        100 -> false
        else -> false
    }

    fun isWaitingForNativeScreenBufferSource(
        effectId: Int,
        parameters: List<Int>,
        sourceAvailable: Boolean
    ): Boolean = requiresNativeScreenBufferCapture(effectId, parameters) && !sourceAvailable

    /** CEffectKe::SetParam overrides the script's para[0] with 999999. */
    fun nativeEffectDurationFrames(
        effectId: Int?,
        parameters: List<Int>,
        defaultDurationFrames: Int = 20
    ): Int = if (effectId == 27) {
        999_999
    } else {
        (parameters.firstOrNull() ?: defaultDurationFrames).coerceIn(1, 9_999)
    }

    /** Native TRANS (8) and CTRANS (9) layer alpha, in source-over units. */
    fun layerOpacity(effectId: Int?, frame: Int, parameters: List<Int>): Float = when (effectId) {
        8 -> ((parameters.getOrNull(1) ?: 50).coerceIn(0, 100)) / 100f
        9 -> {
            val duration = (parameters.firstOrNull() ?: 20).coerceAtLeast(1)
            nativeSpeedValue(
                count = frame,
                countMax = duration,
                startData = (parameters.getOrNull(2) ?: 100).coerceIn(0, 100),
                endData = (parameters.getOrNull(1) ?: 50).coerceIn(0, 100),
                delayCount = parameters.getOrNull(4) ?: 0,
                speedType = parameters.getOrNull(3) ?: 0
            ).coerceIn(0, 100) / 100f
        }
        else -> 1f
    }

    /** Alpha passed directly to Canvas.drawImage for a raw native bitmap blit. */
    fun rawBitmapBlitDrawAlpha(effectId: Int?, frame: Int, parameters: List<Int>): Float =
        if (shouldDrawPlainLayerBitmap(effectId, parameters)) {
            layerOpacity(effectId, frame, parameters)
        } else {
            1f
        }

    fun scrollUsesLoopFrame(parameters: List<Int>): Boolean =
        (parameters.getOrNull(3) ?: 0) != 0

    /**
     * CEffectOldFilm::Print paints independently of a layer bitmap. Its
     * per-line scratch state is seeded here so Compose can reproduce the
     * native moving scratches deterministically between frames.
     */
    fun oldFilmMarks(
        frame: Long,
        parameters: List<Int>,
        screenWidth: Int,
        screenHeight: Int,
        seed: Int = 0
    ): List<SystemNnnOldFilmMark> {
        if (screenWidth <= 0 || screenHeight <= 0) return emptyList()
        val pointX = (parameters.getOrNull(1) ?: 0).coerceIn(0, screenWidth - 1)
        val pointY = (parameters.getOrNull(2) ?: 0).coerceIn(0, screenHeight - 1)
        val areaWidth = (parameters.getOrNull(3) ?: screenWidth).coerceAtLeast(1)
            .coerceAtMost(screenWidth - pointX)
        val areaHeight = (parameters.getOrNull(4) ?: screenHeight).coerceAtLeast(1)
            .coerceAtMost(screenHeight - pointY)
        val count = (parameters.getOrNull(5) ?: 3).coerceIn(0, 10)
        val lineWidth = (parameters.getOrNull(6) ?: 1).coerceIn(1, 4)
            .coerceAtMost(areaWidth)
        val red = (parameters.getOrNull(7) ?: 128).coerceIn(0, 255)
        val green = (parameters.getOrNull(8) ?: 128).coerceIn(0, 255)
        val blue = (parameters.getOrNull(9) ?: 128).coerceIn(0, 255)
        val lifeBase = (parameters.getOrNull(10) ?: 200).coerceAtLeast(1)
        val lifeRandom = (parameters.getOrNull(11) ?: 80).coerceAtLeast(0)
        val printChance = (parameters.getOrNull(12) ?: 30).coerceIn(0, 100)
        val alphaMin = (parameters.getOrNull(13) ?: 100).coerceIn(0, 100)
        val alphaMax = (parameters.getOrNull(14) ?: 100).coerceIn(0, 100)
        val lowerAlpha = minOf(alphaMin, alphaMax)
        val upperAlpha = maxOf(alphaMin, alphaMax)
        val marks = ArrayList<SystemNnnOldFilmMark>(count)
        val elapsed = frame.coerceAtLeast(0L)
        val maxX = (areaWidth - lineWidth).coerceAtLeast(0)

        fun random(value: Int): Int = mix(value) and Int.MAX_VALUE
        repeat(count) { line ->
            val lineSeed = seed xor (line * 0x45d9f3b)
            val lifeSpread = if (lifeRandom == 0) 0 else random(lineSeed xor 0x13579bdf) % lifeRandom
            val life = (lifeBase + lifeSpread).coerceAtLeast(1)
            val lineFrame = elapsed % life.toLong()
            val initialX = if (maxX == 0) 0 else random(lineSeed xor 0x2468ace) % (maxX + 1)
            val velocity = 128 + random(lineSeed xor 0x1020304) % 1_024
            val direction = if ((random(lineSeed xor 0x556677) and 1) == 0) 1 else -1
            val period = 10 + random(lineSeed xor 0x7654321) % 20
            val reversals = (lineFrame / period.toLong()).toInt()
            val segmentFrame = (lineFrame % period.toLong()).toInt()
            // Alternating native direction segments cancel in pairs.
            val completedDistance256 = if (reversals % 2 == 0) 0L else {
                direction.toLong() * velocity.toLong() * period.toLong()
            }
            val currentSign = if (reversals % 2 == 0) direction else -direction
            val distance256 = completedDistance256 +
                currentSign.toLong() * velocity.toLong() * segmentFrame.toLong()
            val range256 = maxX.toLong() * 256L
            val unfolded = initialX.toLong() * 256L + distance256
            val folded = if (range256 <= 0L) 0L else {
                val period256 = range256 * 2L
                val wrapped = Math.floorMod(unfolded, period256)
                if (wrapped <= range256) wrapped else period256 - wrapped
            }
            val x = pointX + (folded / 256L).toInt()
            if (random(lineSeed xor elapsed.toInt() xor (line * 0x9e3779b)) % 100 < printChance) {
                val alpha = if (upperAlpha == lowerAlpha) lowerAlpha else {
                    lowerAlpha + random(lineSeed xor elapsed.toInt() xor 0x6a09e667) %
                        (upperAlpha - lowerAlpha + 1)
                }
                marks += SystemNnnOldFilmMark(
                    x = x.coerceIn(pointX, pointX + maxX),
                    y = pointY,
                    width = lineWidth,
                    height = areaHeight,
                    color = SystemNnnVisualColor(red, green, blue),
                    alpha = alpha / 100f
                )
            }
        }
        return marks
    }

    /** Aspect-fit bounds shared by the live scene and native OVERrap snapshot. */
    fun aspectFitViewportBounds(
        canvasWidth: Int,
        canvasHeight: Int,
        sceneWidth: Int,
        sceneHeight: Int
    ): SystemNnnViewportBounds {
        if (canvasWidth <= 0 || canvasHeight <= 0 || sceneWidth <= 0 || sceneHeight <= 0) {
            return SystemNnnViewportBounds(0, 0, 0, 0)
        }
        val canvasAspect = canvasWidth.toFloat() / canvasHeight.toFloat()
        val sceneAspect = sceneWidth.toFloat() / sceneHeight.toFloat()
        return if (canvasAspect > sceneAspect) {
            val width = (canvasHeight.toFloat() * sceneAspect).roundToInt().coerceIn(1, canvasWidth)
            SystemNnnViewportBounds((canvasWidth - width) / 2, 0, width, canvasHeight)
        } else {
            val height = (canvasWidth.toFloat() / sceneAspect).roundToInt().coerceIn(1, canvasHeight)
            SystemNnnViewportBounds(0, (canvasHeight - height) / 2, canvasWidth, height)
        }
    }

    /** True when a native blit is wholly outside the clipped game viewport. */
    fun isNativeRectFullyOutsideViewport(
        rect: SystemNnnNativeRect,
        screenWidth: Int,
        screenHeight: Int
    ): Boolean =
        rect.x.toLong() >= screenWidth.toLong() ||
            rect.y.toLong() >= screenHeight.toLong() ||
            rect.x.toLong() + rect.width.toLong() <= 0L ||
            rect.y.toLong() + rect.height.toLong() <= 0L

    /**
     * A STRETCHBLT layer's configured native rect is only the transform anchor.
     * Its final scaled placement can overlap the viewport even when this unscaled
     * rect is fully outside, so raw-rect bounds must not be reported as invisible.
     */
    fun isNativeLayerRectDefinitelyOutsideViewport(
        effectId: Int?,
        rect: SystemNnnNativeRect,
        screenWidth: Int,
        screenHeight: Int
    ): Boolean = effectId != 65 &&
        isNativeRectFullyOutsideViewport(rect, screenWidth, screenHeight)

    /**
     * Native CAllEffect::SetEffectScript treats MAE (id=1) as a continuation
     * marker: it returns TRUE without calling SetParam, so the current effect
     * stays active. IDs 4..7 remain unregistered and are rejected.
     */
    fun shouldApplyNativeLayerEffectCommand(effectId: Int): Boolean =
        effectId !in setOf(-1, 4, 5, 6, 7)

    /**
     * Whether the Compose renderer should draw the source bitmap as a fallback.
     *
     * The native CheckNeedPicPrint flag cannot be reused as a Compose draw
     * decision: FALSE means the native effect has its own Print implementation.
     * TURN, STRETCHBLT, COLORADDSUB, the observed static CLOUD software mode,
     * and layer-local HAIKEIYURE own their source drawing. BUFFER is deliberately
     * omitted because its native Print method is a no-op and CheckAllPrint is FALSE.
     * SCROLL has its own repeated translated bitmap painter. Unsupported modes may
     * retain the original bitmap only as an explicit incomplete fallback.
     */
    fun shouldDrawPlainLayerBitmap(effectId: Int?, parameters: List<Int>): Boolean =
        when (effectId) {
            27, 29, 39, 56, 63, 64, 65, 66, 99, 102 -> false
            82 -> (parameters.getOrNull(0) ?: 9_999) != 0 ||
                (parameters.getOrNull(8) ?: 0) != 0
            100 -> (parameters.getOrNull(5) ?: 0) != 0
            else -> true
        }

    fun nativeSpeedValue(
        count: Int,
        countMax: Int,
        startData: Int,
        endData: Int,
        delayCount: Int = 0,
        speedType: Int = 0,
        randomSeed: Int = count
    ): Int {
        var start = startData
        var end = endData
        var encodedType = speedType

        if ((encodedType / 100) % 2 != 0) {
            val swap = start
            start = end
            end = swap
        }

        val randomFlag = encodedType / 200
        encodedType %= 100
        val acceleration = encodedType / 15
        val curve = encodedType % 15

        val maxFrame = countMax.coerceAtLeast(1)
        val frame = count.coerceIn(0, maxFrame)
        val delay = delayCount.coerceAtLeast(0)
        val waveDiv = delay.coerceAtLeast(1)
        val waveDiv2 = waveDiv * 2
        val waveCount = frame % waveDiv
        val waveCount2 = frame % waveDiv2
        val c = frame.toDouble()
        val max = maxFrame.toDouble()
        var ratio = c / max

        when (curve) {
            1 -> ratio = if (frame < delay) {
                0.0
            } else {
                (frame - delay).toDouble() / (maxFrame - delay).coerceAtLeast(1).toDouble()
            }
            2 -> ratio = if (frame < delay) {
                c / delay.coerceAtLeast(1).toDouble()
            } else {
                1.0
            }
            3 -> ratio = if (frame < delay) {
                c / delay.coerceAtLeast(1).toDouble()
            } else {
                (max - c) / (maxFrame - delay).coerceAtLeast(1).toDouble()
            }
            4 -> ratio = when {
                frame < delay -> c / delay.coerceAtLeast(1).toDouble()
                frame >= maxFrame - delay -> (max - c) / delay.coerceAtLeast(1).toDouble()
                else -> 1.0
            }
            5 -> {
                ratio = if (waveCount2 < waveDiv) waveCount2.toDouble()
                else (waveDiv2 - waveCount2).toDouble()
                ratio /= waveDiv.toDouble()
            }
            6 -> {
                ratio = if (waveCount2 < waveDiv) (waveDiv - waveCount2).toDouble()
                else (waveCount2 - waveDiv).toDouble()
                ratio /= waveDiv.toDouble()
            }
            7 -> ratio = waveCount.toDouble() / waveDiv.toDouble()
            8 -> ratio = (waveDiv - waveCount).toDouble() / waveDiv.toDouble()
            9 -> {
                if (frame <= waveDiv2 * 2) {
                    ratio = if (waveCount2 < waveDiv) waveCount2.toDouble()
                    else (waveDiv2 - waveCount2).toDouble()
                    ratio /= waveDiv.toDouble()
                } else {
                    val lastWave = maxFrame - waveDiv2 * 2
                    val lastDiv = (lastWave / 2).coerceAtLeast(1)
                    val last = frame - waveDiv2 * 2
                    ratio = if (last <= lastDiv) last.toDouble()
                    else (lastWave - last).toDouble()
                    ratio /= (lastWave / 2).coerceAtLeast(1).toDouble()
                }
            }
            10 -> {
                if (frame <= waveDiv * 2) {
                    ratio = waveCount.toDouble() / waveDiv.toDouble()
                } else {
                    val lastWave = maxFrame - waveDiv * 2
                    ratio = (frame - waveDiv * 2).toDouble() /
                        lastWave.coerceAtLeast(1).toDouble()
                }
            }
            // 0, 11 and 12 use the ordinary linear interpolation.
            else -> Unit
        }

        ratio = ratio.coerceIn(0.0, 1.0)
        ratio = when (acceleration) {
            2 -> ratio * ratio
            3 -> ratio.pow(1.0) // Native custom parameter defaults to 100%.
            4 -> sqrt(ratio)
            5 -> (1.0 - cos(ratio * Math.PI)) * 0.5
            else -> ratio
        }

        if (randomFlag != 0) {
            val mixed = mix(randomSeed)
            ratio *= (mixed % 10_000).toDouble() / 10_000.0
        }

        val value = start.toDouble() + (end.toLong() - start.toLong()).toDouble() * ratio
        return (value + 0.5).toInt()
    }

    fun changeBlend(
        frame: Int,
        parameters: List<Int>
    ): SystemNnnVisualBlend {
        val duration = (parameters.getOrNull(0) ?: 20).coerceIn(1, 9_999)
        val endTransparency = parameters.getOrNull(2) ?: 100
        val startTransparency = parameters.getOrNull(3) ?: endTransparency
        val transitionType = parameters.getOrNull(6) ?: 0
        val transitionSubFrame = parameters.getOrNull(7) ?: 0
        val changeType = parameters.getOrNull(4) ?: 0
        val changeSubFrame = parameters.getOrNull(5) ?: 0

        val transparency = nativeSpeedValue(
            frame, duration, startTransparency, endTransparency,
            transitionSubFrame, transitionType
        )
        val change = nativeSpeedValue(
            frame, duration, 100, 0, changeSubFrame, changeType
        )
        val primary = (change.toLong() * transparency / 100L).coerceIn(0L, 100L)
        val secondary = ((100 - change).toLong() * transparency / 100L).coerceIn(0L, 100L)
        return SystemNnnVisualBlend(primary / 100f, secondary / 100f)
    }

    fun bezierOffset(frame: Int, parameters: List<Int>): SystemNnnVisualOffset {
        // Native defaults from CEffectBezierMove::SetParam.
        val duration = (parameters.getOrNull(0) ?: 1).coerceAtLeast(1)
        val speed = nativeSpeedValue(
            frame, duration, 0, 10_000,
            parameters.getOrNull(10) ?: 0,
            parameters.getOrNull(9) ?: 0
        )
        val t = speed / 10_000f
        val inverse = 1f - t
        val x1 = (parameters.getOrNull(1) ?: 0).toFloat()
        val y1 = (parameters.getOrNull(2) ?: 0).toFloat()
        val x2 = (parameters.getOrNull(3) ?: 200).toFloat()
        val y2 = (parameters.getOrNull(4) ?: -100).toFloat()
        val x3 = (parameters.getOrNull(5) ?: 300).toFloat()
        val y3 = (parameters.getOrNull(6) ?: -200).toFloat()
        val x4 = (parameters.getOrNull(7) ?: 400).toFloat()
        val y4 = (parameters.getOrNull(8) ?: 100).toFloat()
        return SystemNnnVisualOffset(
            inverse * inverse * inverse * x1 +
                3f * t * inverse * inverse * x2 +
                3f * t * t * inverse * x3 +
                t * t * t * x4,
            inverse * inverse * inverse * y1 +
                3f * t * inverse * inverse * y2 +
                3f * t * t * inverse * y3 +
                t * t * t * y4
        )
    }

    fun bSpline2Offset(frame: Int, parameters: List<Int>): SystemNnnVisualOffset {
        // Native defaults from CEffectBSpline2::SetParam.
        val duration = (parameters.getOrNull(0) ?: 1).coerceAtLeast(1)
        val speed = nativeSpeedValue(
            frame, duration, 0, 10_000,
            parameters.getOrNull(8) ?: 0,
            parameters.getOrNull(7) ?: 0
        )
        val t = speed / 10_000f
        val inverse = 1f - t
        val x1 = parameters.getOrNull(1) ?: 0
        val y1 = parameters.getOrNull(2) ?: 0
        val x2 = parameters.getOrNull(3) ?: 200
        val y2 = parameters.getOrNull(4) ?: -200
        val x3 = parameters.getOrNull(5) ?: 400
        val y3 = parameters.getOrNull(6) ?: 100
        return SystemNnnVisualOffset(
            inverse * inverse * x1 +
                2f * inverse * t * x2 +
                t * t * x3,
            inverse * inverse * y1 +
                2f * inverse * t * y2 +
                t * t * y3
        )
    }

    fun shakeOffset(
        frame: Int,
        frameCount: Int,
        vertical: Boolean
    ): SystemNnnVisualOffset {
        val duration = frameCount.coerceAtLeast(1)
        if (frame < 0 || frame >= duration) return SystemNnnVisualOffset(0f, 0f)
        val index = Math.floorMod(duration - frame, shakePattern.size)
        val displacement = shakePattern[index].toFloat()
        return if (vertical) {
            SystemNnnVisualOffset(0f, displacement)
        } else {
            SystemNnnVisualOffset(displacement, 0f)
        }
    }


    fun moveRect(
        frame: Int,
        durationFrames: Int,
        from: SystemNnnNativeRect,
        to: SystemNnnNativeRect
    ): SystemNnnNativeRect {
        val duration = durationFrames.coerceAtLeast(1)
        val count = frame.coerceIn(0, duration)
        if (count >= duration) return to

        fun interpolate(start: Int, end: Int): Int {
            val delta = (end.toLong() - start.toLong()) * count.toLong()
            val half = duration / 2L
            val roundedDelta = if (delta >= 0L) {
                (delta + half) / duration
            } else {
                -((-delta + half) / duration)
            }
            return (start.toLong() + roundedDelta)
                .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                .toInt()
        }

        // Native CalcuOnly moves only the origin until the final frame.
        return SystemNnnNativeRect(
            x = interpolate(from.x, to.x),
            y = interpolate(from.y, to.y),
            width = from.width,
            height = from.height
        )
    }

    fun scrollOffset(
        frame: Int,
        parameters: List<Int>,
        screenWidth: Int,
        screenHeight: Int
    ): SystemNnnVisualOffset {
        if (screenWidth <= 0 || screenHeight <= 0) return SystemNnnVisualOffset(0f, 0f)
        val x = (parameters.getOrNull(1) ?: 32).toLong() * frame.toLong()
        val y = (parameters.getOrNull(2) ?: 0).toLong() * frame.toLong()
        return SystemNnnVisualOffset(
            Math.floorMod(x, screenWidth.toLong()).toFloat(),
            Math.floorMod(y, screenHeight.toLong()).toFloat()
        )
    }

    /** Deterministic replay of the native randomized character-jitter envelope. */
    fun charaBureOffset(
        frame: Long,
        parameters: List<Int>,
        seed: Int
    ): SystemNnnVisualOffset {
        val amplitudeX = (parameters.getOrNull(1) ?: 4).coerceAtLeast(0)
        val amplitudeY = (parameters.getOrNull(2) ?: 4).coerceAtLeast(0)
        if (amplitudeX == 0 && amplitudeY == 0) return SystemNnnVisualOffset(0f, 0f)

        val baseDuration = (parameters.getOrNull(3) ?: 8).coerceAtLeast(1)
        val sizeRandom = (parameters.getOrNull(4) ?: 50).coerceAtLeast(0)
        val timeRandom = (parameters.getOrNull(5) ?: 50).coerceAtLeast(0)
        val speedType = parameters.getOrNull(6) ?: 0
        val subFrame = parameters.getOrNull(7) ?: 0
        var segmentStart = 0L
        var previousX = 0
        var previousY = 0

        for (segment in 0..4_096) {
            val randomTime = mix(seed xor (segment * 0x45d9f3b))
            val timeRange = (baseDuration.toLong() * timeRandom).coerceAtLeast(1L)
            val segmentDuration = (
                baseDuration.toLong() * 100L - randomTime.toLong() % timeRange
            ).div(100L).coerceIn(1L, 9_999L).toInt()
            val randomX = mix(seed xor (segment * 0x119de1f3) xor 0x13579bdf)
            val randomY = mix(seed xor (segment * 0x3449f5) xor 0x2468ace)

            fun target(amplitude: Int, random: Int): Int {
                if (amplitude == 0) return 0
                val range = (amplitude.toLong() * sizeRandom).coerceAtLeast(1L)
                val value = (amplitude.toLong() * 100L - random.toLong() % range) / 100L
                val signed = value.toInt()
                return if (random % 100 < 50) -signed else signed
            }

            val targetX = target(amplitudeX, randomX)
            val targetY = target(amplitudeY, randomY)
            val segmentEnd = segmentStart + segmentDuration
            if (frame <= segmentEnd) {
                val localFrame = (frame - segmentStart).coerceIn(0L, segmentDuration.toLong()).toInt()
                return SystemNnnVisualOffset(
                    nativeSpeedValue(localFrame, segmentDuration, previousX, targetX, subFrame, speedType).toFloat(),
                    nativeSpeedValue(localFrame, segmentDuration, previousY, targetY, subFrame, speedType).toFloat()
                )
            }
            previousX = targetX
            previousY = targetY
            segmentStart = segmentEnd
        }

        return SystemNnnVisualOffset(previousX.toFloat(), previousY.toFloat())
    }


    /** Native STRETCHBLT (65): 100 in the parameter array means a 1x scale. */
    fun stretchBltScale(
        frame: Int,
        parameters: List<Int>,
        horizontal: Boolean
    ): Float {
        val duration = (parameters.getOrNull(0) ?: 20).coerceAtLeast(1)
        val endIndex = if (horizontal) 3 else 4
        val startIndex = if (horizontal) 5 else 6
        val end = parameters.getOrNull(endIndex) ?: 100
        val start = parameters.getOrNull(startIndex) ?: end
        val scaleHundredths = nativeSpeedValue(
            frame,
            duration,
            start * 100,
            end * 100,
            parameters.getOrNull(8) ?: 0,
            parameters.getOrNull(7) ?: 0
        )
        return (scaleHundredths / 10_000f).coerceAtLeast(0.001f)
    }

    /** STRETCHBLT transparency percentage. Native modes 0/1 do not use this value. */
    fun stretchBltAlpha(frame: Int, parameters: List<Int>): Float {
        if ((parameters.getOrNull(9) ?: 0) != 2) return 1f
        val duration = (parameters.getOrNull(0) ?: 20).coerceAtLeast(1)
        val start = parameters.getOrNull(11) ?: 100
        val end = parameters.getOrNull(10) ?: start
        return nativeSpeedValue(
            frame, duration, start, end,
            parameters.getOrNull(13) ?: 0,
            parameters.getOrNull(12) ?: 0
        ).coerceIn(0, 100) / 100f
    }

    /** Native STRETCHBLT center is source center plus para[1]/para[2]. */
    fun stretchBltPivotOffset(parameters: List<Int>): SystemNnnVisualOffset =
        SystemNnnVisualOffset(
            (parameters.getOrNull(1) ?: 0).toFloat(),
            (parameters.getOrNull(2) ?: 0).toFloat()
        )

    /**
     * Applies STRETCHBLT using native destination offsets from logical-screen
     * center. baseRect supplies the destination extent; destinationOffsetX/Y
     * are the original lp->dst.left/top operands, not absolute screen positions.
     * This preserves native anchoring for bitmaps wider or taller than the viewport.
     */
    fun stretchBltPlacement(
        baseRect: SystemNnnNativeRect,
        logicalScreenWidth: Int,
        logicalScreenHeight: Int,
        destinationOffsetX: Int,
        destinationOffsetY: Int,
        bitmapWidth: Int,
        bitmapHeight: Int,
        scaleX: Float,
        scaleY: Float,
        pivot: SystemNnnVisualOffset
    ): SystemNnnStretchBltPlacement? {
        if (baseRect.width <= 0 || baseRect.height <= 0 ||
            bitmapWidth <= 0 || bitmapHeight <= 0 ||
            !scaleX.isFinite() || !scaleY.isFinite() ||
            scaleX <= 0f || scaleY <= 0f
        ) return null

        // Scale the destination rectangle first, then retain the native
        // integer center/pivot arithmetic used by the blitter.
        val destinationWidth = (baseRect.width * scaleX + 0.5f).toInt()
        val destinationHeight = (baseRect.height * scaleY + 0.5f).toInt()
        if (destinationWidth < 1 || destinationHeight < 1) return null
        val scaledCenterX = (
            (bitmapWidth / 2 + pivot.x.toInt()).toLong() * destinationWidth.toLong() /
                bitmapWidth.toLong()
            ).toInt()
        val scaledCenterY = (
            (bitmapHeight / 2 + pivot.y.toInt()).toLong() * destinationHeight.toLong() /
                bitmapHeight.toLong()
            ).toInt()
        val nativeCenterX = logicalScreenWidth.coerceAtLeast(1) / 2 + destinationOffsetX
        val nativeCenterY = logicalScreenHeight.coerceAtLeast(1) / 2 + destinationOffsetY
        return SystemNnnStretchBltPlacement(
            left = (nativeCenterX - scaledCenterX).toFloat(),
            top = (nativeCenterY - scaledCenterY).toFloat(),
            width = destinationWidth.toFloat(),
            height = destinationHeight.toFloat()
        )
    }

    /** Map a logical viewport pixel back to its full STRETCHBLT source pixel. */
    fun stretchBltSourcePixelAtViewportPoint(
        placement: SystemNnnStretchBltPlacement,
        bitmapWidth: Int,
        bitmapHeight: Int,
        viewportX: Int,
        viewportY: Int
    ): Pair<Int, Int>? {
        if (bitmapWidth <= 0 || bitmapHeight <= 0 ||
            placement.width <= 0f || placement.height <= 0f
        ) return null
        val relativeX = viewportX - placement.left
        val relativeY = viewportY - placement.top
        if (relativeX < 0f || relativeY < 0f ||
            relativeX >= placement.width || relativeY >= placement.height
        ) return null
        val sourceX = (relativeX * bitmapWidth / placement.width).roundToInt()
            .coerceIn(0, bitmapWidth - 1)
        val sourceY = (relativeY * bitmapHeight / placement.height).roundToInt()
            .coerceIn(0, bitmapHeight - 1)
        return sourceX to sourceY
    }

    /** Native STRETCHBLT color add/subtract; disabled means an unmodified source. */
    fun stretchBltColorOffset(frame: Int, parameters: List<Int>): SystemNnnVisualColor {
        if ((parameters.getOrNull(14) ?: 0) == 0) return SystemNnnVisualColor(0, 0, 0)
        val duration = (parameters.getOrNull(0) ?: 20).coerceAtLeast(1)
        fun channel(startIndex: Int, endIndex: Int): Int {
            val end = parameters.getOrNull(endIndex) ?: 0
            val start = parameters.getOrNull(startIndex) ?: end
            return nativeSpeedValue(
                frame, duration, start, end,
                parameters.getOrNull(22) ?: 0,
                parameters.getOrNull(21) ?: 0
            )
        }
        return SystemNnnVisualColor(channel(18, 15), channel(19, 16), channel(20, 17))
    }

    /** Native EFFECT_TURN (64): angle is stored in tenths of a degree. */

    /** Native COLORADDSUB (99): end/start RGB and speed operands follow SetParam. */
    fun colorAddSubOffset(frame: Int, parameters: List<Int>): SystemNnnVisualColor {
        val duration = (parameters.getOrNull(0) ?: 20).coerceAtLeast(1)
        fun channel(startIndex: Int, endIndex: Int, defaultEnd: Int = 0): Int {
            val end = parameters.getOrNull(endIndex) ?: defaultEnd
            val start = parameters.getOrNull(startIndex) ?: end
            return nativeSpeedValue(
                frame, duration, start, end,
                parameters.getOrNull(9) ?: 0,
                parameters.getOrNull(8) ?: 0
            )
        }
        val endR = parameters.getOrNull(1) ?: 0
        val endG = parameters.getOrNull(2) ?: endR
        val endB = parameters.getOrNull(3) ?: endG
        return SystemNnnVisualColor(
            channel(4, 1, endR),
            channel(5, 2, endG),
            channel(6, 3, endB)
        )
    }

    fun turnRotationDegrees(frame: Int, parameters: List<Int>): Float {
        val duration = (parameters.getOrNull(0) ?: 20).coerceAtLeast(1)
        val start = parameters.getOrNull(2) ?: (parameters.getOrNull(1) ?: 0)
        val end = parameters.getOrNull(1) ?: 0
        val angleTenths = nativeSpeedValue(
            frame, duration, start * 10, end * 10,
            parameters.getOrNull(11) ?: 0, parameters.getOrNull(10) ?: 0
        )
        return Math.floorMod(angleTenths, 3600) / 10f
    }

    /** Native TURN scale: para[6] is start, para[5] is end; 100 means 1:1. */
    fun turnScale(frame: Int, parameters: List<Int>): Float {
        val duration = (parameters.getOrNull(0) ?: 20).coerceAtLeast(1)
        val end = parameters.getOrNull(5) ?: 100
        val start = parameters.getOrNull(6) ?: end
        val nativeTenths = nativeSpeedValue(
            frame, duration, start * 10, end * 10,
            parameters.getOrNull(13) ?: 0, parameters.getOrNull(12) ?: 0
        )
        return (nativeTenths / 10).coerceAtLeast(1) / 100f
    }

    /** Native TURN only applies this opacity when para[7] == 2. */
    fun turnAlpha(frame: Int, parameters: List<Int>): Float {
        if ((parameters.getOrNull(7) ?: 0) != 2) return 1f
        val duration = (parameters.getOrNull(0) ?: 20).coerceAtLeast(1)
        return nativeSpeedValue(
            frame, duration,
            parameters.getOrNull(9) ?: 100,
            parameters.getOrNull(8) ?: 100,
            parameters.getOrNull(15) ?: 0,
            parameters.getOrNull(14) ?: 0
        ).coerceIn(0, 100) / 100f
    }

    /** Native TURN pivot is source center plus para[3]/para[4]. */
    fun turnPivotOffset(parameters: List<Int>): SystemNnnVisualOffset =
        SystemNnnVisualOffset(
            (parameters.getOrNull(3) ?: 0).toFloat(),
            (parameters.getOrNull(4) ?: 0).toFloat()
        )

    /** Native TURN's optional quadratic/cubic spline translation (para[25] = 2/3). */
    fun turnSplineOffset(frame: Int, parameters: List<Int>): SystemNnnVisualOffset {
        val splineType = parameters.getOrNull(25) ?: 0
        if (splineType != 2 && splineType != 3) return SystemNnnVisualOffset(0f, 0f)
        val duration = (parameters.getOrNull(0) ?: 20).coerceAtLeast(1)
        val speed = nativeSpeedValue(
            frame, duration, 0, 10_000,
            parameters.getOrNull(35) ?: 0, parameters.getOrNull(34) ?: 0
        )
        val t = speed.coerceIn(0, 10_000) / 10_000f
        val inverse = 1f - t
        val x1 = (parameters.getOrNull(26) ?: 0).toFloat()
        val y1 = (parameters.getOrNull(27) ?: 0).toFloat()
        val x2 = (parameters.getOrNull(28) ?: 200).toFloat()
        val y2 = (parameters.getOrNull(29) ?: -100).toFloat()
        val x3 = (parameters.getOrNull(30) ?: 300).toFloat()
        val y3 = (parameters.getOrNull(31) ?: -200).toFloat()
        if (splineType == 2) {
            return SystemNnnVisualOffset(
                inverse * inverse * x1 + 2f * inverse * t * x2 + t * t * x3,
                inverse * inverse * y1 + 2f * inverse * t * y2 + t * t * y3
            )
        }
        val x4 = (parameters.getOrNull(32) ?: 400).toFloat()
        val y4 = (parameters.getOrNull(33) ?: 100).toFloat()
        val t2 = t * t
        val t3 = t2 * t
        val inverse2 = inverse * inverse
        val inverse3 = inverse2 * inverse
        return SystemNnnVisualOffset(
            inverse3 * x1 + 3f * t * inverse2 * x2 + 3f * t2 * inverse * x3 + t3 * x4,
            inverse3 * y1 + 3f * t * inverse2 * y2 + 3f * t2 * inverse * y3 + t3 * y4
        )
    }


    /**
     * Native TURN maps the source pivot (bitmap center + para[3..4]) to
     * screen center + destination offset + optional spline offset. The caller
     * aligns the node to screen center, so this returns only the additional layout offset.
     */
    fun turnCenteredOffset(
        frame: Int,
        parameters: List<Int>,
        destinationX: Int,
        destinationY: Int
    ): SystemNnnVisualOffset {
        val pivot = turnPivotOffset(parameters)
        val spline = turnSplineOffset(frame, parameters)
        // The caller aligns the layer box to screen center. Its offset is therefore
        // only the native destination displacement minus the source pivot delta.
        // The bitmap half-size is already accounted for by Alignment.Center.
        return SystemNnnVisualOffset(
            destinationX + spline.x - pivot.x,
            destinationY + spline.y - pivot.y
        )
    }

    /** Native CTRANS colour offset; null means the normal mask/translucency path. */
    fun ctransColorOffset(frame: Int, parameters: List<Int>): SystemNnnVisualColor? {
        if ((parameters.getOrNull(14) ?: 0) == 0) return null
        val duration = (parameters.getOrNull(0) ?: 20).coerceAtLeast(1)
        fun channel(startIndex: Int, endIndex: Int): Int {
            val end = parameters.getOrNull(endIndex) ?: 0
            val start = parameters.getOrNull(startIndex) ?: end
            return nativeSpeedValue(
                frame, duration, start, end,
                parameters.getOrNull(22) ?: 0, parameters.getOrNull(21) ?: 0
            )
        }
        return SystemNnnVisualColor(channel(18, 15), channel(19, 16), channel(20, 17))
    }

    /** Native CTRANS clip rectangle interpolates start para[10..13] to end para[6..9]. */
    fun ctransClipRect(
        frame: Int,
        parameters: List<Int>,
        screenWidth: Int,
        screenHeight: Int
    ): SystemNnnNativeRect? {
        if ((parameters.getOrNull(5) ?: 0) == 0) return null
        val duration = (parameters.getOrNull(0) ?: 20).coerceAtLeast(1)
        fun value(startIndex: Int, endIndex: Int, defaultEnd: Int): Int {
            val end = parameters.getOrNull(endIndex) ?: defaultEnd
            val start = parameters.getOrNull(startIndex) ?: end
            return nativeSpeedValue(frame, duration, start, end)
        }
        val clipEndWidth = parameters.getOrNull(8) ?: screenWidth
        val clipEndHeight = parameters.getOrNull(9) ?: screenHeight
        return SystemNnnNativeRect(
            x = value(10, 6, 0),
            y = value(11, 7, 0),
            width = value(12, 8, clipEndWidth),
            height = value(13, 9, clipEndHeight)
        )
    }

    private fun mix(value: Int): Int {
        var mixed = value
        mixed = (mixed xor (mixed ushr 16)) * 0x7feb352d
        mixed = (mixed xor (mixed ushr 15)) * 0x846ca68b.toInt()
        mixed = mixed xor (mixed ushr 16)
        return mixed and Int.MAX_VALUE
    }
}
