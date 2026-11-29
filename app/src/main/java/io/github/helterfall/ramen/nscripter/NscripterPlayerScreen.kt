package io.github.helterfall.ramen.nscripter

import android.graphics.Bitmap
import android.view.MotionEvent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.Text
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun NscripterPlayerScreen(
    scene: NscripterSceneState,
    resources: NscripterResourceRepository?,
    screenWidth: Int,
    screenHeight: Int,
    timedWaitMillis: Int?,
    timerToken: Int,
    transitionDurationMillis: Int,
    canInvokeTextGosub: Boolean,
    onInvokeTextGosub: () -> Unit,
    isLoading: Boolean,
    isEnded: Boolean,
    errorMessage: String?,
    onTap: () -> Unit,
    onButton: (Int) -> Unit,
    onWheel: (Int) -> Unit,
    onChoice: (Int) -> Unit,
    onMenu: (String) -> Unit,
    menuVisible: Boolean,
    onToggleMenu: () -> Unit,
    onTimedWaitComplete: () -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(timedWaitMillis, timerToken) {
        val wait = timedWaitMillis
        if (wait != null) {
            delay(wait.toLong().coerceAtLeast(0L))
            onTimedWaitComplete()
        }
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
                .pointerInput(canInvokeTextGosub, onInvokeTextGosub) {
                    if (canInvokeTextGosub) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var invoked = false
                            do {
                                val event = awaitPointerEvent()
                                if (!invoked && event.changes.count { it.pressed } >= 2) {
                                    invoked = true
                                    event.changes.forEach { it.consume() }
                                    onInvokeTextGosub()
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                }
                .pointerInteropFilter { event ->
                    if (scene.useWheel && event.action == MotionEvent.ACTION_SCROLL) {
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
                        if (canInvokeTextGosub && rightClick) {
                            onInvokeTextGosub()
                            true
                        } else {
                            false
                        }
                    }
                }
                .clickable(
                    interactionSource = screenInteractionSource,
                    indication = null,
                    enabled = scene.buttons.isEmpty() && scene.choices.isEmpty() &&
                        (scene.isTyping || timedWaitMillis == null) && !isEnded,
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
            val background = remember(displayScene.background, resources) {
                displayScene.background?.let { resources?.loadBitmap(it) }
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

            displayScene.sprites.filter { it.visible }.forEach { sprite ->
                val bitmap = remember(sprite, resources) {
                    resources?.loadBitmap(
                        sprite.image,
                        sprite.transparency,
                        sprite.maskFile,
                        sprite.colorKey
                    )
                }
                if (bitmap != null) {
                    DisposableEffect(bitmap) { onDispose { bitmap.recycleIfNeeded() } }
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "NScripter sprite " + sprite.number,
                        modifier = Modifier
                            .offset(
                                x = maxWidth * (sprite.x.toFloat() / screenWidth.coerceAtLeast(1)),
                                y = maxHeight * (sprite.y.toFloat() / screenHeight.coerceAtLeast(1))
                            )
                            .size(
                                width = maxWidth * (bitmap.width.toFloat() / screenWidth.coerceAtLeast(1)),
                                height = maxHeight * (bitmap.height.toFloat() / screenHeight.coerceAtLeast(1))
                            ),
                        contentScale = ContentScale.Fit
                    )
                }
            }

            displayScene.buttons.forEach { button ->
                val sprite = button.spriteNumber?.let { number ->
                    displayScene.sprites.firstOrNull { it.number == number }
                }
                val bitmap = sprite?.let {
                    remember(it, resources) {
                        resources?.loadBitmap(it.image, it.transparency, it.maskFile, it.colorKey)
                    }
                }
                if (bitmap != null) {
                    DisposableEffect(bitmap) { onDispose { bitmap.recycleIfNeeded() } }
                }
                val width = if (button.width > 0) button.width else bitmap?.width ?: 1
                val height = if (button.height > 0) button.height else bitmap?.height ?: 1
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
                        .clickable { onButton(button.buttonNumber) },
                    contentAlignment = Alignment.Center
                ) {
                    if (button.label.isNotBlank()) {
                        Text(button.label, color = Color.White, fontWeight = FontWeight.Bold)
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
                        Text(
                            displayScene.dialogue,
                            color = Color.White,
                            style = textStyle,
                            maxLines = window.lines.coerceAtLeast(1),
                            overflow = androidx.compose.ui.text.style.TextOverflow.Clip
                        )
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
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .background(parseWindowColor(menuStyle.color))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(menuStyle.pitchY.coerceAtLeast(0).dp)
            ) {
                displayScene.menu.forEach { item ->
                    Text(
                        item.label,
                        color = Color.White,
                        fontSize = menuStyle.fontSizeY.coerceAtLeast(1).sp,
                        fontWeight = if (menuStyle.bold) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.clickable { onMenu(item.action) }.padding(8.dp)
                    )
                }
            }
        }


        }
            }
        }
    }
}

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

private fun parseTextColor(value: String): Color =
    runCatching { Color(android.graphics.Color.parseColor(value)) }.getOrDefault(Color.White)

private fun Bitmap.recycleIfNeeded() {
    if (!isRecycled) recycle()
}
