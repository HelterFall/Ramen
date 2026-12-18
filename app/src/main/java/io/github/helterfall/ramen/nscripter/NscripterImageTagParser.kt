package io.github.helterfall.ramen.nscripter

import java.io.IOException

data class NscripterStringSprite(
    val fontWidth: Int,
    val fontHeight: Int,
    val shadow: Int,
    val color: String,
    val shadowColor: String?,
    val text: String
) : java.io.Serializable

data class NscripterImageTag(
    val fileName: String,
    val transparency: String,
    val maskFile: String? = null,
    val colorKey: String? = null,
    val cellCount: Int = 1,
    val frameDurationsMillis: List<Int> = emptyList(),
    val loopMode: Int = 3,
    val stringSprite: NscripterStringSprite? = null
)

/**
 * Parses ONScripter image tags, horizontal animation-cell suffixes and
 * the inline :s string-sprite form.
 */
object NscripterImageTagParser {
    private val animationPrefix = Regex("""^/(\d+)(?:,(\d+),([0-3]))?;(.+)$""")
    private val animationSuffix = Regex(
        """(?i)^/?(.+\.(?:bmp|png|jpe?g|gif|webp|spb))/(\d+)(?:,(\d+),([0-3]))?;?$"""
    )
    private val stringSpritePrefix = Regex(
        """^/(\d+),(\d+),(\d+);(#[0-9a-fA-F]{6})(#[0-9a-fA-F]{6})?(.*)$""",
        RegexOption.DOT_MATCHES_ALL
    )

    fun parse(rawValue: String): NscripterImageTag {
        var value = rawValue.trim()
        if (value.isEmpty()) throw IOException("NScripter image filename is empty.")

        var mode = "a"
        var mask: String? = null
        var colorKey: String? = null
        var stringSprite: NscripterStringSprite? = null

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
                's' -> {
                    mode = "s"
                    stringSprite = parseStringSprite(value.drop(1), rawValue)
                    value = ""
                }
                '!' -> throw IOException("NScripter palette sprite tags are not implemented by the Kotlin renderer.")
                else -> throw IOException("Unknown NScripter image tag: :" + value.first())
            }
        }

        var cells = 1
        var durations = emptyList<Int>()
        var loop = 3

        if (stringSprite == null) {
            value = value.trim()
            // :a;file, :l;file and :c;file are ordinary transparency tags.
            // The semicolon is a tag delimiter here, not an animation suffix.
            if (value.startsWith(";")) value = value.drop(1).trimStart()
            if (value.isEmpty()) throw IOException("NScripter image tag has no image filename.")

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
        }

        return NscripterImageTag(
            // Normalize Windows separators before the resolver/cache sees the path.
            fileName = value.replace('\\', '/'),
            transparency = mode,
            maskFile = mask?.replace('\\', '/'),
            colorKey = colorKey,
            cellCount = cells,
            frameDurationsMillis = durations,
            loopMode = loop,
            stringSprite = stringSprite
        )
    }

    private fun parseStringSprite(value: String, rawValue: String): NscripterStringSprite {
        val match = stringSpritePrefix.matchEntire(value)
            ?: throw IOException("Malformed NScripter string-sprite tag: $rawValue")
        val width = match.groupValues[1].toIntOrNull()
            ?: throw IOException("Invalid NScripter string-sprite character width.")
        val height = match.groupValues[2].toIntOrNull()
            ?: throw IOException("Invalid NScripter string-sprite character height.")
        val shadow = match.groupValues[3].toIntOrNull()
            ?: throw IOException("Invalid NScripter string-sprite shadow size.")
        if (width !in 1..256 || height !in 1..256 || shadow !in 0..32) {
            throw IOException("NScripter string-sprite dimensions or shadow size are out of range.")
        }
        // A leading caret is the string-sprite text introducer in game scripts.
        val text = match.groupValues[6].removePrefix("^")
        return NscripterStringSprite(
            fontWidth = width,
            fontHeight = height,
            shadow = shadow,
            color = match.groupValues[4].uppercase(),
            shadowColor = match.groupValues[5].takeIf { it.isNotEmpty() }?.uppercase(),
            text = text
        )
    }
}
