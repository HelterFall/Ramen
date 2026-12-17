package io.github.helterfall.ramen.nscripter

import java.io.IOException

data class NscripterImageTag(
    val fileName: String,
    val transparency: String,
    val maskFile: String? = null,
    val colorKey: String? = null,
    val cellCount: Int = 1,
    val frameDurationsMillis: List<Int> = emptyList(),
    val loopMode: Int = 3
)

/**
 * Parses ONScripter's image tag and horizontal animation-cell suffix.
 *
 * Animated image sheets use /N[,duration,loop];filename. Loop modes follow
 * AnimationInfo: 0 loops, 1 plays once, 2 ping-pongs, and 3 is static.
 */
object NscripterImageTagParser {
    private val animationPrefix = Regex("""^/(\d+)(?:,(\d+),([0-3]))?;(.+)$""")
    private val animationSuffix = Regex(
        """(?i)^/?(.+\.(?:bmp|png|jpe?g|gif|webp|spb))/(\d+)(?:,(\d+),([0-3]))?;?$"""
    )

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
                'a', 'l', 'r', 'c' -> {
                    mode = value.first().lowercaseChar().toString()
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
                    colorKey = "#$rgb"
                    value = value.drop(7)
                }
                's' -> throw IOException("NScripter string-sprite (:s) rendering is not implemented yet.")
                '!' -> throw IOException("NScripter palette sprite tags are not implemented by the Kotlin renderer.")
                else -> throw IOException("Unknown NScripter image tag: :" + value.first())
            }
        }

        value = value.trim()
        if (value.isEmpty()) throw IOException("NScripter image tag has no image filename.")

        var cells = 1
        var durations = emptyList<Int>()
        var loop = 3

        val prefix = animationPrefix.matchEntire(value)
        if (prefix != null) {
            cells = prefix.groupValues[1].toIntOrNull()
                ?: throw IOException("Invalid NScripter animation cell count.")
            val duration = prefix.groupValues[2].toIntOrNull()
            loop = prefix.groupValues[3].toIntOrNull() ?: 3
            value = prefix.groupValues[4]
            if (duration != null) durations = List(cells.coerceIn(1, 256)) { duration.coerceIn(0, 60000) }
        } else {
            val suffix = animationSuffix.matchEntire(value)
            if (suffix != null) {
                cells = suffix.groupValues[2].toIntOrNull()
                    ?: throw IOException("Invalid NScripter animation cell count.")
                val duration = suffix.groupValues[3].toIntOrNull()
                loop = suffix.groupValues[4].toIntOrNull() ?: 3
                value = suffix.groupValues[1]
                if (duration != null) durations = List(cells.coerceIn(1, 256)) { duration.coerceIn(0, 60000) }
            } else if (value.startsWith("/") || value.contains(";")) {
                throw IOException("Malformed NScripter animation-cell suffix: $rawValue")
            }
        }

        if (cells !in 1..256) throw IOException("NScripter animation cell count must be between 1 and 256.")
        if (loop !in 0..3) throw IOException("NScripter animation loop mode must be 0, 1, 2 or 3.")
        if (cells == 1) {
            loop = 3
            durations = emptyList()
        }
        if (durations.isNotEmpty() && durations.size != cells) {
            throw IOException("NScripter animation timing does not match its cell count.")
        }
        if (value.isBlank()) throw IOException("NScripter image tag has no image filename.")

        return NscripterImageTag(
            // Normalize Windows separators before the resolver/cache sees the path.
            fileName = value.replace('\\', '/'),
            transparency = mode,
            maskFile = mask?.replace('\\', '/'),
            colorKey = colorKey,
            cellCount = cells,
            frameDurationsMillis = durations,
            loopMode = loop
        )
    }
}
