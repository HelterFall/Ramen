package io.github.helterfall.ramen.nscripter

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.material3.Text
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun NscripterPlayerScreen(
    scene: NscripterSceneState,
    resources: NscripterResourceRepository?,
    screenWidth: Int,
    screenHeight: Int,
    timedWaitMillis: Int?,
    timerToken: Int,
    transitionDurationMillis: Int,
    transitionType: Int = 10,
    transitionMaskFile: String? = null,
    transitionColor: String? = null,
    transitionToken: Int = 0,
    transitionFromScene: NscripterSceneState? = null,
    canOpenSystemMenu: Boolean,
    onRequestSystemMenu: () -> Unit,
    isLoading: Boolean,
    isEnded: Boolean,
    errorMessage: String?,
    onTap: () -> Unit,
    onButton: (Int) -> Unit,
    onTextButton: (Int) -> Unit,
    onWheel: (Int) -> Unit,
    onChoice: (Int) -> Unit,
    onMenu: (String) -> Unit,
    menuVisible: Boolean,
    onToggleMenu: () -> Unit,
    onTimedWaitComplete: () -> Unit,
    traceRecording: Boolean,
    tracePanelVisible: Boolean,
    onTracePanelToggle: () -> Unit,
    onTraceRecordingChanged: (Boolean) -> Unit,
    onExportTrace: () -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(timedWaitMillis, timerToken) {
        val wait = timedWaitMillis
        if (wait != null) {
            delay(wait.toLong().coerceAtLeast(0L))
            onTimedWaitComplete()
        }
    }

    val transitionProgress = remember { Animatable(1f) }
    LaunchedEffect(transitionToken, transitionDurationMillis) {
        if (transitionToken > 0 && transitionDurationMillis > 0) {
            transitionProgress.snapTo(0f)
            transitionProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = transitionDurationMillis.coerceIn(1, 10000),
                    easing = LinearEasing
                )
            )
        } else {
            transitionProgress.snapTo(1f)
        }
    }

    val transitionMaskBitmap = remember(transitionMaskFile, resources) {
        transitionMaskFile?.let { resources?.loadBitmap(it) }
    }
    val sourceTransitionBitmap = remember(transitionFromScene?.background, resources) {
        transitionFromScene?.background?.let { resources?.loadBitmap(it, transparency = "c") }
    }
    val targetTransitionBitmap = remember(scene.background, resources) {
        scene.background?.let { resources?.loadBitmap(it, transparency = "c") }
    }
    if (transitionMaskBitmap != null) {
        DisposableEffect(transitionMaskBitmap) { onDispose { transitionMaskBitmap.recycleIfNeeded() } }
    }
    if (sourceTransitionBitmap != null) {
        DisposableEffect(sourceTransitionBitmap) { onDispose { sourceTransitionBitmap.recycleIfNeeded() } }
    }
    if (targetTransitionBitmap != null) {
        DisposableEffect(targetTransitionBitmap) { onDispose { targetTransitionBitmap.recycleIfNeeded() } }
    }

    var quakeOffset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(scene.quakeSequence) {
        if (scene.quakeDurationMillis <= 0 || scene.quakeAmplitude <= 0) {
            quakeOffset = Offset.Zero
            return@LaunchedEffect
        }
        val startedAt = android.os.SystemClock.uptimeMillis()
        while (true) {
            val elapsed = android.os.SystemClock.uptimeMillis() - startedAt
            val progress = (elapsed.toFloat() / scene.quakeDurationMillis.coerceAtLeast(1)).coerceIn(0f, 1f)
            if (progress >= 1f) break
            val envelope = (1f - progress)
            val amplitude = scene.quakeAmplitude * 2f * envelope
            val phase = elapsed / 32.0
            val x = if (scene.quakeAxis == "x" || scene.quakeAxis == "both") {
                (sin(phase) * amplitude).toFloat()
            } else 0f
            val y = if (scene.quakeAxis == "y" || scene.quakeAxis == "both") {
                (cos(phase * 0.83) * amplitude).toFloat()
            } else 0f
            quakeOffset = Offset(x, y)
            delay(16L)
        }
        quakeOffset = Offset.Zero
    }

    val screenInteractionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        BoxWithConstraints(
            Modifier
                .align(Alignment.Center)
                .aspectRatio(
                    screenWidth.coerceAtLeast(1).toFloat() / screenHeight.coerceAtLeast(1),
                    matchHeightConstraintsFirst = true
                )
                .background(Color.Black)
                .graphicsLayer {
                    translationX = quakeOffset.x
                    translationY = quakeOffset.y
                }
                .pointerInput(canOpenSystemMenu, onRequestSystemMenu) {
                    if (canOpenSystemMenu) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var invoked = false
                            do {
                                val event = awaitPointerEvent()
                                if (!invoked && event.changes.count { it.pressed } >= 2) {
                                    invoked = true
                                    event.changes.forEach { it.consume() }
                                    onRequestSystemMenu()
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                }
                .pointerInteropFilter { event ->
                    val isMouse = (event.source and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
                    val isStylus = (event.source and InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS
                    if (!isMouse && !isStylus) {
                        // Do not route touchscreen ACTION_DOWN/UP through the
                        // Android View bridge; Compose clickable must own taps.
                        false
                    } else if (scene.useWheel && event.action == MotionEvent.ACTION_SCROLL) {
                        val wheel = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                        if (wheel != 0f) {
                            onWheel(if (wheel > 0f) -2 else -3)
                            true
                        } else false
                    } else {
                        val secondaryButton =
                            event.buttonState and MotionEvent.BUTTON_SECONDARY != 0
                        val rightClick = event.action == MotionEvent.ACTION_BUTTON_PRESS &&
                            event.actionButton == MotionEvent.BUTTON_SECONDARY && secondaryButton
                        if (canOpenSystemMenu && rightClick) {
                            onRequestSystemMenu()
                            true
                        } else {
                            false
                        }
                    }
                }
                .clickable(
                    interactionSource = screenInteractionSource,
                    indication = null,
                    // Button definitions are not active hit targets until btnwait.
                    // Do not let a predeclared btn list disable ordinary text taps.
                    // Text remains a valid tap target during typewriter and
                    // timed waits; the VM decides whether the tap fast-forwards,
                    // advances, cancels auto mode, or is ignored by !w.
                    enabled = (scene.buttonWaitActive || scene.textButtonWaitActive ||
                        scene.choices.isEmpty()) && !isEnded,
                    onClick = onTap
                )
        ) {
            Crossfade(
                targetState = scene,
                animationSpec = if (transitionDurationMillis > 0) {
                    tween(durationMillis = transitionDurationMillis.coerceAtMost(10000))
                } else snap(),
                label = "nscripter-scene-crossfade"
            ) { displayScene ->
            BoxWithConstraints(
                Modifier.fillMaxSize().background(
                    Color(displayScene.backgroundColor?.let(::parseSceneColor) ?: 0xFF000000.toInt())
                )
            ) {
            val buttonInteractions = remember(displayScene.buttons) {
                displayScene.buttons.associate { it.buttonNumber to MutableInteractionSource() }
            }
            val background = remember(displayScene.background, resources) {
                displayScene.background?.let { resources?.loadBitmap(it, transparency = "c") }
            }
            if (background != null) {
                DisposableEffect(background) { onDispose { background.recycleIfNeeded() } }
                Image(
                    bitmap = background.asImageBitmap(),
                    contentDescription = "NScripter background",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }

            displayScene.sprites.filter { it.visible }.sortedBy { it.layer }.forEach { sprite ->
                val bitmap = remember(sprite, resources) {
                    if (sprite.stringSprite == null) {
                        resources?.loadBitmap(
                            sprite.image,
                            sprite.transparency,
                            sprite.maskFile,
                            sprite.colorKey
                        )
                    } else null
                }
                val spriteButton = displayScene.buttons.firstOrNull { it.spriteNumber == sprite.number }
                val buttonInteraction = spriteButton?.let { buttonInteractions[it.buttonNumber] }
                val buttonHovered = buttonInteraction?.collectIsHoveredAsState()?.value == true
                val buttonPressed = buttonInteraction?.collectIsPressedAsState()?.value == true
                val manualButtonFrames = nscripterSpriteUsesManualButtonFrames(
                    isBoundToButton = spriteButton != null,
                    frameCount = sprite.cellCount
                )
                var animationCell by remember(
                    sprite.number, sprite.layer, sprite.image, sprite.cellCount,
                    sprite.frameDurationsMillis, sprite.loopMode
                ) { mutableIntStateOf(0) }
                LaunchedEffect(
                    sprite.number, sprite.layer, sprite.cellCount,
                    sprite.frameDurationsMillis, sprite.loopMode, sprite.visible,
                    manualButtonFrames
                ) {
                    val count = sprite.cellCount.coerceIn(1, 256)
                    if (manualButtonFrames || count <= 1 || sprite.loopMode == 3 || sprite.frameDurationsMillis.isEmpty()) {
                        animationCell = 0
                        return@LaunchedEffect
                    }
                    var cell = 0
                    var direction = 1
                    while (true) {
                        val duration = sprite.frameDurationsMillis.getOrElse(cell) {
                            sprite.frameDurationsMillis.lastOrNull() ?: 0
                        }
                        if (duration <= 0) break
                        delay(duration.toLong())
                        var next = cell + direction
                        if (next >= count) {
                            when (sprite.loopMode) {
                                0 -> next = 0
                                1 -> {
                                    animationCell = count - 1
                                    break
                                }
                                else -> {
                                    direction = -1
                                    next = (count - 2).coerceAtLeast(0)
                                }
                            }
                        } else if (next < 0) {
                            direction = 1
                            next = 1.coerceAtMost(count - 1)
                        }
                        cell = next
                        animationCell = cell
                    }
                }
                if (bitmap != null) {
                    DisposableEffect(bitmap) { onDispose { bitmap.recycleIfNeeded() } }
                    val actualCells = sprite.cellCount.coerceIn(1, bitmap.width.coerceAtLeast(1))
                    val cellWidth = (bitmap.width / actualCells).coerceAtLeast(1)
                    val frameIndex = if (manualButtonFrames) {
                        nscripterSpriteButtonFrame(actualCells, buttonHovered, buttonPressed)
                    } else {
                        animationCell.coerceIn(0, actualCells - 1)
                    }
                    val frameBitmap = remember(bitmap, frameIndex, actualCells) {
                        if (actualCells <= 1) bitmap else runCatching {
                            Bitmap.createBitmap(
                                bitmap,
                                frameIndex * cellWidth,
                                0,
                                cellWidth.coerceAtMost(bitmap.width - frameIndex * cellWidth),
                                bitmap.height
                            )
                        }.getOrNull()
                    }
                    if (frameBitmap != null) {
                        if (frameBitmap !== bitmap) {
                            DisposableEffect(frameBitmap) { onDispose { frameBitmap.recycleIfNeeded() } }
                        }
                        Image(
                            bitmap = frameBitmap.asImageBitmap(),
                            contentDescription = "NScripter sprite " + sprite.number,
                            modifier = Modifier
                                .offset(
                                    x = maxWidth * (sprite.x.toFloat() / screenWidth.coerceAtLeast(1)),
                                    y = maxHeight * (sprite.y.toFloat() / screenHeight.coerceAtLeast(1))
                                )
                                .size(
                                    width = maxWidth * (frameBitmap.width.toFloat() / screenWidth.coerceAtLeast(1)),
                                    height = maxHeight * (frameBitmap.height.toFloat() / screenHeight.coerceAtLeast(1))
                                )
                                .graphicsLayer(
                                    alpha = sprite.opacity.coerceIn(0, 255) / 255f,
                                    scaleX = sprite.scaleX.coerceIn(1, 1000) / 100f,
                                    scaleY = sprite.scaleY.coerceIn(1, 1000) / 100f,
                                    rotationZ = sprite.rotationDegrees.toFloat()
                                ),
                            contentScale = ContentScale.Fit
                        )
                    }
                }
                val stringSprite = sprite.stringSprite
                if (stringSprite != null) {
                    val textPaint = remember(stringSprite) {
                        Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            textSize = stringSprite.fontHeight.toFloat()
                            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                        }
                    }
                    val logicalWidth = remember(stringSprite, textPaint) {
                        kotlin.math.ceil(
                            maxOf(
                                textPaint.measureText(stringSprite.text),
                                stringSprite.fontWidth.toFloat() * stringSprite.text.length
                            ) + stringSprite.shadow
                        ).toInt().coerceAtLeast(1)
                    }
                    val logicalHeight = (stringSprite.fontHeight + stringSprite.shadow + 2).coerceAtLeast(1)
                    Canvas(
                        modifier = Modifier
                            .offset(
                                x = maxWidth * (sprite.x.toFloat() / screenWidth.coerceAtLeast(1)),
                                y = maxHeight * (sprite.y.toFloat() / screenHeight.coerceAtLeast(1))
                            )
                            .size(
                                width = maxWidth * (logicalWidth.toFloat() / screenWidth.coerceAtLeast(1)),
                                height = maxHeight * (logicalHeight.toFloat() / screenHeight.coerceAtLeast(1))
                            )
                            .graphicsLayer(
                                alpha = sprite.opacity.coerceIn(0, 255) / 255f,
                                scaleX = sprite.scaleX.coerceIn(1, 1000) / 100f,
                                scaleY = sprite.scaleY.coerceIn(1, 1000) / 100f,
                                rotationZ = sprite.rotationDegrees.toFloat()
                            )
                    ) {
                        val canvas = drawContext.canvas.nativeCanvas
                        val scaleX = size.width / logicalWidth.toFloat()
                        val scaleY = size.height / logicalHeight.toFloat()
                        canvas.save()
                        canvas.scale(scaleX, scaleY)
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            textSize = stringSprite.fontHeight.toFloat()
                            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                        }
                        val baseline = stringSprite.fontHeight.toFloat()
                        if (stringSprite.shadow > 0) {
                            paint.color = parseSceneColor(stringSprite.shadowColor ?: "#000000")
                            canvas.drawText(
                                stringSprite.text,
                                stringSprite.shadow.toFloat(),
                                baseline + stringSprite.shadow,
                                paint
                            )
                        }
                        paint.color = parseSceneColor(stringSprite.color)
                        canvas.drawText(stringSprite.text, 0f, baseline, paint)
                        canvas.restore()
                    }
                }
            }

            if (displayScene.buttonWaitActive || displayScene.textButtonWaitActive) {
                displayScene.buttons.forEach { button ->
                    val buttonInteraction = buttonInteractions.getValue(button.buttonNumber)
                    val buttonHovered = buttonInteraction.collectIsHoveredAsState().value
                    val buttonPressed = buttonInteraction.collectIsPressedAsState().value
                    val sourceBitmap = remember(button.buttonImage, resources) {
                        if (button.spriteNumber == null) {
                            button.buttonImage?.let { resources?.loadBitmap(it) }
                        } else null
                    }
                    val buttonBitmap = remember(sourceBitmap, button.sourceX, button.sourceY, button.width, button.height) {
                        if (sourceBitmap == null) null else runCatching {
                            val x = button.sourceX.coerceIn(0, (sourceBitmap.width - 1).coerceAtLeast(0))
                            val y = button.sourceY.coerceIn(0, (sourceBitmap.height - 1).coerceAtLeast(0))
                            val width = button.width.coerceAtLeast(1).coerceAtMost(sourceBitmap.width - x)
                            val height = button.height.coerceAtLeast(1).coerceAtMost(sourceBitmap.height - y)
                            Bitmap.createBitmap(sourceBitmap, x, y, width, height)
                        }.getOrNull()
                    }
                    if (sourceBitmap != null) {
                        DisposableEffect(sourceBitmap) { onDispose { sourceBitmap.recycleIfNeeded() } }
                    }
                    if (buttonBitmap != null && buttonBitmap !== sourceBitmap) {
                        DisposableEffect(buttonBitmap) { onDispose { buttonBitmap.recycleIfNeeded() } }
                    }
                    val sprite = button.spriteNumber?.let { number ->
                        displayScene.sprites.firstOrNull { it.number == number }
                    }
                    val spriteBitmap = remember(sprite, resources) {
                        sprite?.takeIf { it.stringSprite == null }?.let {
                            resources?.loadBitmap(it.image, it.transparency, it.maskFile, it.colorKey)
                        }
                    }
                    if (spriteBitmap != null) {
                        DisposableEffect(spriteBitmap) { onDispose { spriteBitmap.recycleIfNeeded() } }
                    }
                    // Hit only the first visible frame, never the whole horizontal
                    // animation sheet. Keep this calculation shared with unit tests.
                    val spriteCellWidth = spriteBitmap?.let {
                        nscripterSpriteButtonHitWidth(it.width, sprite?.cellCount ?: 1)
                    }
                    // Resolve again from the rendered bitmap so hit testing matches
                    // the visible first animation cell even for older scene snapshots.
                    val width = spriteCellWidth ?: button.width.takeIf { it > 0 }
                        ?: buttonBitmap?.width ?: 1
                    val height = spriteBitmap?.height ?: button.height.takeIf { it > 0 }
                        ?: buttonBitmap?.height ?: 1
                    Box(
                        modifier = Modifier
                            .offset(
                                x = maxWidth * (button.x.toFloat() / screenWidth.coerceAtLeast(1)),
                                y = maxHeight * (button.y.toFloat() / screenHeight.coerceAtLeast(1))
                            )
                            .size(
                                width = maxWidth * (width.toFloat() / screenWidth.coerceAtLeast(1)),
                                height = maxHeight * (height.toFloat() / screenHeight.coerceAtLeast(1))
                            )
                            .hoverable(interactionSource = buttonInteraction)
                            .clickable(
                                interactionSource = buttonInteraction,
                                indication = null,
                                onClick = { onButton(button.buttonNumber) }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        // btndef supplies the hover/pressed artwork. Drawing it
                        // continuously overlays the off-state background (often
                        // menu_off.bmp), duplicating and shifting the menu image.
                        if (buttonBitmap != null && (buttonHovered || buttonPressed)) {
                            Image(
                                bitmap = buttonBitmap.asImageBitmap(),
                                contentDescription = "NScripter button " + button.buttonNumber,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.FillBounds
                            )
                        }
                        if (button.label.isNotBlank()) {
                            Text(button.label, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }

            }

        if (displayScene.textWindowVisible && (displayScene.dialogue.isNotEmpty() || displayScene.choices.isNotEmpty())) {
            val window = displayScene.textWindow
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val canvasWidth = screenWidth.coerceAtLeast(1)
                val canvasHeight = screenHeight.coerceAtLeast(1)
                val calculatedTextWidth = (
                    window.columns.coerceAtLeast(1) * window.fontSizeX.coerceAtLeast(1) +
                        (window.columns - 1).coerceAtLeast(0) * window.pitchX
                    )
                val textWidthPixels = (window.textAreaWidthPixels ?: calculatedTextWidth)
                    .coerceAtMost((canvasWidth - window.textX).coerceAtLeast(1))
                val textHeightPixels = (
                    window.lines.coerceAtLeast(1) *
                        (window.fontSizeY.coerceAtLeast(1) + window.pitchY.coerceAtLeast(0))
                    ).coerceAtMost((canvasHeight - window.textY).coerceAtLeast(1))
                val textWidth = maxWidth * (textWidthPixels.toFloat() / canvasWidth)
                val textHeight = maxHeight * (textHeightPixels.toFloat() / canvasHeight)
                val fontSize = with(androidx.compose.ui.platform.LocalDensity.current) {
                    (maxHeight * (window.fontSizeY.coerceAtLeast(1).toFloat() / canvasHeight)).toSp()
                }
                val lineHeight = with(androidx.compose.ui.platform.LocalDensity.current) {
                    (maxHeight * (
                        (window.fontSizeY.coerceAtLeast(1) + window.pitchY.coerceAtLeast(0)).toFloat() /
                            canvasHeight
                        )).toSp()
                }
                val letterSpacing = with(androidx.compose.ui.platform.LocalDensity.current) {
                    val nominalGlyphWidth = window.fontSizeY.coerceAtLeast(1) * 0.6f
                    val spacing = window.fontSizeX.coerceAtLeast(1) - nominalGlyphWidth + window.pitchX
                    (maxWidth * (spacing / canvasWidth)).toSp()
                }
                val textStyle = androidx.compose.ui.text.TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    letterSpacing = letterSpacing,
                    fontWeight = if (window.bold) FontWeight.Bold else FontWeight.Normal,
                    shadow = if (window.shadow) androidx.compose.ui.graphics.Shadow(
                        color = Color.Black,
                        offset = androidx.compose.ui.geometry.Offset(2f, 2f),
                        blurRadius = 1.5f
                    ) else null
                )

                if (window.isWindow) {
                    val windowImage = remember(window.backgroundImage, resources) {
                        window.backgroundImage?.let { resources?.loadBitmap(it) }
                    }
                    if (windowImage != null) {
                        DisposableEffect(windowImage) {
                            onDispose { windowImage.recycleIfNeeded() }
                        }
                        Image(
                            bitmap = windowImage.asImageBitmap(),
                            contentDescription = "NScripter text window backdrop",
                            modifier = Modifier
                                .offset(
                                    x = maxWidth * (window.x.toFloat() / canvasWidth),
                                    y = maxHeight * (window.y.toFloat() / canvasHeight)
                                )
                                .size(
                                    width = maxWidth * (window.width.coerceAtLeast(1).toFloat() / canvasWidth),
                                    height = maxHeight * (window.height.coerceAtLeast(1).toFloat() / canvasHeight)
                                ),
                            contentScale = ContentScale.FillBounds
                        )
                    } else {
                        Box(
                            Modifier
                                .offset(
                                    x = maxWidth * (window.x.toFloat() / canvasWidth),
                                    y = maxHeight * (window.y.toFloat() / canvasHeight)
                                )
                                .size(
                                    width = maxWidth * (window.width.coerceAtLeast(1).toFloat() / canvasWidth),
                                    height = maxHeight * (window.height.coerceAtLeast(1).toFloat() / canvasHeight)
                                )
                                .background(parseTextWindowBackgroundColor(window.color))
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .offset(
                            x = maxWidth * (window.textX.toFloat() / canvasWidth),
                            y = maxHeight * (window.textY.toFloat() / canvasHeight)
                        )
                        .size(width = textWidth, height = textHeight),
                    verticalArrangement = Arrangement.spacedBy(
                        maxHeight * (window.pitchY.coerceAtLeast(0).toFloat() / canvasHeight)
                    )
                ) {
                    displayScene.speaker?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = Color.White, style = textStyle)
                    }
                    if (displayScene.dialogue.isNotEmpty()) {
                        val textButtonInteraction = remember(displayScene.dialogue) {
                            MutableInteractionSource()
                        }
                        val textButtonHovered = textButtonInteraction.collectIsHoveredAsState().value
                        val activeTextButtons = displayScene.textButtonsEnabled &&
                            (displayScene.textButtonWaitActive || displayScene.buttonWaitActive)
                        val annotatedDialogue = remember(
                            displayScene.dialogue,
                            displayScene.textButtons,
                            displayScene.linkColor,
                            displayScene.linkHoverColor,
                            textButtonHovered
                        ) {
                            buildAnnotatedString {
                                append(displayScene.dialogue)
                                displayScene.textButtons.forEach { button ->
                                    val start = button.start.coerceIn(0, length)
                                    val end = button.end.coerceIn(start, length)
                                    if (end > start) {
                                        addStyle(
                                            SpanStyle(
                                                color = parseTextColor(
                                                    if (textButtonHovered) displayScene.linkHoverColor
                                                    else displayScene.linkColor
                                                ),
                                                textDecoration = TextDecoration.Underline
                                            ),
                                            start,
                                            end
                                        )
                                        addStringAnnotation(
                                            tag = "nscripter-text-button",
                                            annotation = button.number.toString(),
                                            start = start,
                                            end = end
                                        )
                                    }
                                }
                            }
                        }
                        if (activeTextButtons && displayScene.textButtons.isNotEmpty()) {
                            ClickableText(
                                text = annotatedDialogue,
                                style = textStyle.copy(color = Color.White),
                                modifier = Modifier.hoverable(textButtonInteraction),
                                maxLines = window.lines.coerceAtLeast(1),
                                overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
                                onClick = { offset ->
                                    val buttonNumber = annotatedDialogue
                                        .getStringAnnotations("nscripter-text-button", offset, offset)
                                        .firstOrNull()?.item?.toIntOrNull() ?: 0
                                    onTextButton(buttonNumber)
                                }
                            )
                        } else {
                            Text(
                                annotatedDialogue,
                                color = Color.White,
                                style = textStyle,
                                maxLines = window.lines.coerceAtLeast(1),
                                overflow = androidx.compose.ui.text.style.TextOverflow.Clip
                            )
                        }
                    }
                    displayScene.choices.forEachIndexed { index, choice ->
                        val interaction = remember(index) { MutableInteractionSource() }
                        val pressed = interaction.collectIsPressedAsState().value
                        Text(
                            choice.label,
                            color = parseTextColor(
                                if (pressed) displayScene.selectMouseOverColor else displayScene.selectMouseOffColor
                            ),
                            style = textStyle,
                            modifier = Modifier.clickable(
                                interactionSource = interaction,
                                indication = null,
                                onClick = { onChoice(index) }
                            )
                        )
                    }
                }

                if (displayScene.clickIndicatorVisible) {
                    Text(
                        "▼",
                        color = Color.White,
                        style = textStyle,
                        modifier = Modifier.offset(
                            x = maxWidth * (displayScene.clickIndicatorX.coerceAtLeast(0).toFloat() / canvasWidth),
                            y = maxHeight * (displayScene.clickIndicatorY.coerceAtLeast(0).toFloat() / canvasHeight)
                        )
                    )
                }
            }
        }

        if (displayScene.menu.isNotEmpty() && menuVisible) {
            val menuStyle = displayScene.menuWindowStyle
            // Block the underlying game click target while the native-style
            // NScripter system menu is open. Tapping outside dismisses the menu
            // instead of advancing the script behind it.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.52f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onToggleMenu
                    )
            )
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(0.82f)
                    .background(parseMenuWindowColor(menuStyle.color))
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(menuStyle.pitchY.coerceAtLeast(4).dp)
            ) {
                displayScene.menu.forEach { item ->
                    Text(
                        item.label,
                        color = Color.White,
                        fontSize = (menuStyle.fontSizeY.coerceAtLeast(1) * 1.15f).sp,
                        fontWeight = if (menuStyle.bold) FontWeight.Bold else FontWeight.Normal,
                        style = androidx.compose.ui.text.TextStyle(
                            fontFamily = FontFamily.Monospace,
                            shadow = if (menuStyle.shadow) androidx.compose.ui.graphics.Shadow(
                                color = Color.Black,
                                offset = androidx.compose.ui.geometry.Offset(1f, 1f),
                                blurRadius = 1.5f
                            ) else null
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onMenu(item.action) }
                            .padding(vertical = 6.dp, horizontal = 8.dp)
                    )
                }
            }
        }


        }
            }
            NscripterTransitionOverlay(
                effectType = transitionType,
                progress = transitionProgress.value,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                effectColor = transitionColor,
                maskBitmap = transitionMaskBitmap,
                sourceBitmap = sourceTransitionBitmap,
                targetBitmap = targetTransitionBitmap,
                modifier = Modifier.fillMaxSize()
            )
        }
            Column(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .background(Color(0xCC101010))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        if (traceRecording) "TRACE ●" else "TRACE",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onTracePanelToggle
                        ).padding(3.dp)
                    )
                    if (tracePanelVisible) {
                        Text(
                            if (traceRecording) "СТОП ЗАПИСЬ" else "НАЧАТЬ ЗАПИСЬ",
                            color = if (traceRecording) Color(0xFFFFB0A8) else Color(0xFFB7F0C2),
                            fontSize = 11.sp,
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onTraceRecordingChanged(!traceRecording) }
                            ).padding(3.dp)
                        )
                        Text(
                            "ЭКСПОРТ JSONL",
                            color = Color.White,
                            fontSize = 11.sp,
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onExportTrace
                            ).padding(3.dp)
                        )
                    }
                }
        }
    }

internal fun nscripterSpriteButtonHitWidth(bitmapWidth: Int, frameCount: Int): Int {
    val safeWidth = bitmapWidth.coerceAtLeast(1)
    val safeFrameCount = frameCount.coerceIn(1, safeWidth)
    return (safeWidth / safeFrameCount).coerceAtLeast(1)
}

internal fun nscripterSpriteUsesManualButtonFrames(isBoundToButton: Boolean, frameCount: Int): Boolean =
    isBoundToButton && frameCount >= 2

internal fun nscripterSpriteButtonFrame(frameCount: Int, isHovered: Boolean, isPressed: Boolean): Int =
    if (frameCount >= 2 && (isHovered || isPressed)) 1 else 0

private fun parseSceneColor(value: String): Int =
    runCatching { android.graphics.Color.parseColor(value) }.getOrDefault(android.graphics.Color.BLACK)

private fun parseWindowColor(value: String): Color {
    val parsed = runCatching { android.graphics.Color.parseColor(value) }.getOrNull()
        ?: return Color.Transparent
    return if (value.length == 7) Color(parsed).copy(alpha = 0.58f) else Color(parsed)
}

// ONScripter treats a #RRGGBB text-window color as transparent: it removes
// the backdrop surface instead of painting a translucent rectangle.
private fun parseTextWindowBackgroundColor(value: String): Color =
    if (value.startsWith("#")) Color.Transparent else parseWindowColor(value)

private fun parseMenuWindowColor(value: String): Color {
    val parsed = runCatching { android.graphics.Color.parseColor(value) }.getOrNull()
        ?: return Color(0xF0101010)
    return Color(parsed).copy(alpha = 0.94f)
}

private fun parseTextColor(value: String): Color =
    runCatching { Color(android.graphics.Color.parseColor(value)) }.getOrDefault(Color.White)

private fun Bitmap.recycleIfNeeded() {
    if (!isRecycled) recycle()
}
