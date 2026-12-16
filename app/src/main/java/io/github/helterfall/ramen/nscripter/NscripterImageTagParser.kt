package io.github.helterfall.ramen.nscripter

import java.io.IOException

data class NscripterImageTag(
    val fileName: String,
    val transparency: String,
    val maskFile: String? = null,
    val colorKey: String? = null
)

/**
 * Parses the image tags consumed by ONScripter's parseTaggedString().
 *
 * The Kotlin renderer currently implements alpha, top-left/top-right colour key,
 * opaque-copy, external-mask and direct-colour-key modes. Animated cells, palette
 * effects, layer handlers and text sprites are reported instead of being mistaken
 * for filenames.
 */
object NscripterImageTagParser {
    fun parse(rawValue: String): NscripterImageTag {
        var value = rawValue.trim()
        if (value.isEmpty()) throw IOException("NScripter image filename is empty.")

        var mode = "a"
        var mask: String? = null
        var colorKey: String? = null

        if (value.startsWith("*")) {
            throw IOException("NScripter layer sprites are not implemented by the Kotlin renderer.")
        }

        if (value.startsWith(":")) {
            value = value.drop(1).trimStart()
            if (value.isEmpty()) throw IOException("NScripter image tag has no mode or filename.")
            when (value.first().lowercaseChar()) {
                'a' -> {
                    mode = "a"
                    value = value.drop(1)
                }
                'l' -> {
                    mode = "l"
                    value = value.drop(1)
                }
                'r' -> {
                    mode = "r"
                    value = value.drop(1)
                }
                'c' -> {
                    mode = "c"
                    value = value.drop(1)
                }
                'm' -> {
                    mode = "m"
                    val maskAndImage = value.drop(1)
                    val separator = maskAndImage.indexOf(';')
                    if (separator <= 0 || separator == maskAndImage.lastIndex) {
                        throw IOException("NScripter :m image tag must be ':mMASK;IMAGE'.")
                    }
                    mask = maskAndImage.substring(0, separator).trim()
                    value = maskAndImage.substring(separator + 1)
                }
                '#' -> {
                    if (value.length < 7) throw IOException("NScripter direct-colour tag requires #RRGGBB.")
                    val rgb = value.substring(1, 7)
                    if (!rgb.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                        throw IOException("Invalid NScripter direct-colour key: #$rgb.")
                    }
                    mode = "direct"
                    colorKey = "#" + rgb
                    value = value.drop(7)
                }
                's' -> throw IOException("NScripter string-sprite (:s) rendering is not implemented yet.")
                '!' -> throw IOException("NScripter palette sprite tags are not implemented by the Kotlin renderer.")
                else -> throw IOException("Unknown NScripter image tag: :" + value.first())
            }
        }

        value = value.trim()
        if (value.isEmpty()) throw IOException("NScripter image tag has no image filename.")

        // ONScripter parses /N,... and ; animation-cell suffixes separately
        // from the image name. Avoid interpreting ordinary path separators as
        // animation markers; only reject separators after a recognized extension.
        val animationMarker = Regex(
            """(?i)\.(?:bmp|png|jpe?g|gif|webp|spb)(?:/[0-9]+|;[0-9]+|/[0-9]+,)"""
        ).find(value)
        if (animationMarker != null) {
            throw IOException("Animated NScripter image cells are not implemented yet: $rawValue")
        }
        if (value.endsWith(";") || value.contains(";")) {
            throw IOException("NScripter image cell/tag suffix is not implemented yet: $rawValue")
        }

        return NscripterImageTag(
            fileName = value,
            transparency = mode,
            maskFile = mask,
            colorKey = colorKey
        )
    }
}
