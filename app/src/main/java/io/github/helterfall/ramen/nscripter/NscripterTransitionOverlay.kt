package io.github.helterfall.ramen.nscripter

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Draws the reveal/occlusion pass for ONScripter transition types.
 *
 * The scene itself remains rendered by Compose. This overlay reproduces the
 * shutter/curtain geometry and mask/mosaic progression while Crossfade keeps
 * both scene trees alive during the transition.
 */
@Composable
internal fun NscripterTransitionOverlay(
    effectType: Int,
    progress: Float,
    screenWidth: Int,
    screenHeight: Int,
    effectColor: String?,
    maskBitmap: Bitmap?,
    sourceBitmap: Bitmap?,
    targetBitmap: Bitmap?,
    modifier: Modifier = Modifier
) {
    val p = progress.coerceIn(0f, 1f)
    val supportsOverlay = effectType in 2..9 || effectType == 10 && effectColor != null ||
        effectType == 15 || effectType == 16 || effectType == 17 || effectType == 18
    if (!supportsOverlay || p >= 1f) return

    val color = runCatching {
        Color(android.graphics.Color.parseColor(effectColor ?: "#000000"))
    }.getOrDefault(Color.Black)

    Canvas(modifier.fillMaxSize()) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        when (effectType) {
            2, 3 -> {
                val stripe = max(1f, width * 16f / screenWidth.coerceAtLeast(1))
                var x = 0f
                while (x < width) {
                    val reveal = stripe * p
                    val covered = stripe - reveal
                    if (covered > 0f) {
                        val left = if (effectType == 2) x + reveal else x
                        drawRect(color, Offset(left, 0f), Size(covered, height))
                    }
                    x += stripe
                }
            }
            4, 5 -> {
                val stripe = max(1f, height * 16f / screenHeight.coerceAtLeast(1))
                var y = 0f
                while (y < height) {
                    val reveal = stripe * p
                    val covered = stripe - reveal
                    if (covered > 0f) {
                        val top = if (effectType == 4) y + reveal else y
                        drawRect(color, Offset(0f, top), Size(width, covered))
                    }
                    y += stripe
                }
            }
            6, 7 -> {
                val stripe = max(1f, width * 24f / screenWidth.coerceAtLeast(1))
                val count = ceil(width / stripe).toInt()
                for (index in 0..count) {
                    val x = index * stripe
                    val reveal = (stripe * 2f * p - stripe * stripe * index / width)
                        .coerceIn(0f, stripe)
                    val covered = stripe - reveal
                    if (covered > 0f) {
                        val left = if (effectType == 6) x + reveal else x
                        drawRect(color, Offset(left, 0f), Size(covered, height))
                    }
                }
            }
            8, 9 -> {
                val stripe = max(1f, height * 24f / screenHeight.coerceAtLeast(1))
                val count = ceil(height / stripe).toInt()
                for (index in 0..count) {
                    val y = index * stripe
                    val reveal = (stripe * 2f * p - stripe * stripe * index / height)
                        .coerceIn(0f, stripe)
                    val covered = stripe - reveal
                    if (covered > 0f) {
                        val top = if (effectType == 8) y + reveal else y
                        drawRect(color, Offset(0f, top), Size(width, covered))
                    }
                }
            }
            10 -> {
                // A supplied color turns a crossfade into a color dip: the
                // overlay peaks at the midpoint and clears at the end.
                val alpha = (1f - abs(2f * p - 1f)).coerceIn(0f, 1f)
                if (alpha > 0f) drawRect(color.copy(alpha = alpha))
            }
            15, 18 -> {
                val mask = maskBitmap ?: return@Canvas
                val step = max(6f, min(width, height) / 64f)
                var y = 0f
                while (y < height) {
                    var x = 0f
                    while (x < width) {
                        val sampleX = (((x + step / 2f) / width) * mask.width)
                            .toInt().coerceIn(0, mask.width - 1)
                        val sampleY = (((y + step / 2f) / height) * mask.height)
                            .toInt().coerceIn(0, mask.height - 1)
                        val pixel = mask.getPixel(sampleX, sampleY)
                        val luminance = (
                            android.graphics.Color.red(pixel) * 0.2126f +
                                android.graphics.Color.green(pixel) * 0.7152f +
                                android.graphics.Color.blue(pixel) * 0.0722f
                            ) / 255f
                        val alpha = if (effectType == 15) {
                            if (luminance > p) 1f else 0f
                        } else {
                            ((luminance - p).coerceAtLeast(0f) * 1.5f).coerceIn(0f, 1f)
                        }
                        if (alpha > 0f) {
                            drawRect(color.copy(alpha = alpha), Offset(x, y), Size(step + 0.5f, step + 0.5f))
                        }
                        x += step
                    }
                    y += step
                }
            }
            16, 17 -> {
                val bitmap = if (effectType == 16) sourceBitmap else targetBitmap
                val block = if (effectType == 16) 4f + 44f * p else 48f - 44f * p
                val cell = max(4f, block)
                var y = 0f
                while (y < height) {
                    var x = 0f
                    while (x < width) {
                        val sampleColor = if (bitmap != null && !bitmap.isRecycled) {
                            val sampleX = (((x + cell / 2f) / width) * bitmap.width)
                                .toInt().coerceIn(0, bitmap.width - 1)
                            val sampleY = (((y + cell / 2f) / height) * bitmap.height)
                                .toInt().coerceIn(0, bitmap.height - 1)
                            Color(bitmap.getPixel(sampleX, sampleY))
                        } else {
                            Color(0xFF101010)
                        }
                        drawRect(
                            sampleColor.copy(alpha = if (bitmap == null) 0.82f else 0.96f),
                            Offset(x, y),
                            Size(min(cell + 0.5f, width - x), min(cell + 0.5f, height - y))
                        )
                        x += cell
                    }
                    y += cell
                }
            }
        }
    }
}
