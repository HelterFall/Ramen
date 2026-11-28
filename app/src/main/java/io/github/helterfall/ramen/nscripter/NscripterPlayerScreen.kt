package io.github.helterfall.ramen.nscripter

import android.graphics.Bitmap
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
    isLoading: Boolean,
    isEnded: Boolean,
    errorMessage: String?,
    onTap: () -> Unit,
    onButton: (Int) -> Unit,
    onChoice: (Int) -> Unit,
    onMenu: (String) -> Unit,
    menuVisible: Boolean,
    onToggleMenu: () -> Unit,
    onTimedWaitComplete: () -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(timedWaitMillis) {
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
                .background(Color(scene.backgroundColor?.let(::parseSceneColor) ?: 0xFF000000.toInt()))
                .clickable(
                    interactionSource = screenInteractionSource,
                    indication = null,
                    enabled = scene.buttons.isEmpty() && scene.choices.isEmpty() &&
                        timedWaitMillis == null && !isEnded,
                    onClick = onTap
                )
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
            val background = remember(scene.background, resources) {
                scene.background?.let { resources?.loadBitmap(it) }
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

            scene.sprites.filter { it.visible }.forEach { sprite ->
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

            scene.buttons.forEach { button ->
                val sprite = button.spriteNumber?.let { number ->
                    scene.sprites.firstOrNull { it.number == number }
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
        }

        if (scene.textWindowVisible && (scene.dialogue.isNotEmpty() || scene.choices.isNotEmpty())) {
            val window = scene.textWindow
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val canvasWidth = screenWidth.coerceAtLeast(1)
                val canvasHeight = screenHeight.coerceAtLeast(1)
                val textWidthPixels = (
                    window.columns.coerceAtLeast(1) * window.fontSizeX.coerceAtLeast(1) +
                        (window.columns - 1).coerceAtLeast(0) * window.pitchX
                    ).coerceAtMost((canvasWidth - window.textX).coerceAtLeast(1))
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
                    (maxWidth * (window.pitchX.toFloat() / canvasWidth)).toSp()
                }
                val textStyle = androidx.compose.ui.text.TextStyle(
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
                            .background(parseWindowColor(window.color))
                    )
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
                    scene.speaker?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = Color.White, style = textStyle)
                    }
                    if (scene.dialogue.isNotEmpty()) {
                        Text(
                            scene.dialogue,
                            color = Color.White,
                            style = textStyle,
                            maxLines = window.lines.coerceAtLeast(1),
                            overflow = androidx.compose.ui.text.style.TextOverflow.Clip
                        )
                    }
                    scene.choices.forEachIndexed { index, choice ->
                        val interaction = remember(index) { MutableInteractionSource() }
                        val pressed = interaction.collectIsPressedAsState().value
                        Text(
                            choice.label,
                            color = parseTextColor(
                                if (pressed) scene.selectMouseOverColor else scene.selectMouseOffColor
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

                if (scene.clickIndicatorVisible) {
                    Text(
                        "▼",
                        color = Color.White,
                        style = textStyle,
                        modifier = Modifier.offset(
                            x = maxWidth * (
                                (window.textX + textWidthPixels - window.fontSizeX).coerceAtLeast(0).toFloat() /
                                    canvasWidth
                                ),
                            y = maxHeight * (
                                (window.textY + textHeightPixels - window.fontSizeY).coerceAtLeast(0).toFloat() /
                                    canvasHeight
                                )
                        )
                    )
                }
            }
        }

        if (scene.menu.isNotEmpty() && menuVisible) {
            Column(
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                scene.menu.forEach { item ->
                    Text(
                        item.label,
                        color = Color.White,
                        modifier = Modifier.clickable { onMenu(item.action) }.padding(8.dp)
                    )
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

private fun parseTextColor(value: String): Color =
    runCatching { Color(android.graphics.Color.parseColor(value)) }.getOrDefault(Color.White)

private fun Bitmap.recycleIfNeeded() {
    if (!isRecycled) recycle()
}
