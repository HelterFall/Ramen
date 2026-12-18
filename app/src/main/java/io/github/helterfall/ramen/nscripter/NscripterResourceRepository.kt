package io.github.helterfall.ramen.nscripter

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale

/**
 * Resolves loose files first, followed by ONScripter's archive order:
 * arc.sar, arc.nsa, arc1.nsa ... arc9.nsa.
 *
 * The archive lookup follows SarReader's full-path, case-insensitive lookup.
 * It deliberately does not fall back to basename-only matches.
 */
class NscripterResourceRepository(
    private val gameDirectory: File,
    private val cacheDirectory: File,
    private val archiveReader: NscripterArchiveReader = NscripterArchiveReader()
) : Closeable {
    private data class IndexedArchive(
        val file: File,
        val entries: Map<String, NscripterArchiveEntry>
    )

    private val archives: List<IndexedArchive> = findArchives(gameDirectory)

    fun readAsset(name: String): ByteArray? {
        val normalized = normalize(name)
        if (normalized.isEmpty()) return null

        val root = gameDirectory.canonicalFile
        val requested = File(gameDirectory, normalized)
        if (Files.isSymbolicLink(requested.toPath())) return null
        val loose = requested.canonicalFile
        if (loose.toPath().startsWith(root.toPath()) && loose.isFile) {
            if (loose.length() > MAX_RESOURCE_BYTES) {
                throw IOException("NScripter resource exceeds the configured read limit: $name")
            }
            return loose.readBytes()
        }

        for (archive in archives) {
            val entry = archive.entries[normalized] ?: continue
            return archiveReader.readEntry(archive.file, entry, MAX_RESOURCE_BYTES)
        }
        return null
    }

    /**
     * Reads source dimensions without allocating or transforming a bitmap.
     * The VM uses these values to register sprite-backed hit regions before
     * the first Compose frame is drawn.
     */
    fun imageDimensions(imageName: String, transparency: String = "a"): Pair<Int, Int>? {
        val bytes = readAsset(imageName) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (
            bounds.outWidth.toLong() / sampleSize *
                (bounds.outHeight.toLong() / sampleSize) > MAX_BITMAP_PIXELS &&
            sampleSize < MAX_BITMAP_SAMPLE_SIZE
        ) {
            sampleSize *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: return null
        val actualWidth = if (
            transparency.equals("a", ignoreCase = true) && !decoded.hasAlpha() && decoded.width >= 2
        ) {
            // TRANS_ALPHA without per-pixel alpha uses the right half as a mask.
            // loadBitmap() displays only the left-hand image half.
            decoded.width / 2
        } else {
            decoded.width
        }
        val dimensions = actualWidth.coerceAtLeast(1) to decoded.height.coerceAtLeast(1)
        decoded.recycle()
        return dimensions
    }

    fun loadBitmap(
        imageName: String,
        transparency: String = "a",
        maskName: String? = null,
        colorKey: String? = null
    ): Bitmap? {
        val bytes = readAsset(imageName) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (
            bounds.outWidth.toLong() / sampleSize *
                (bounds.outHeight.toLong() / sampleSize) > MAX_BITMAP_PIXELS &&
            sampleSize < MAX_BITMAP_SAMPLE_SIZE
        ) {
            sampleSize *= 2
        }
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions) ?: return null
        val sourceHadAlpha = decoded.hasAlpha()
        val argb = if (decoded.config == Bitmap.Config.ARGB_8888 && decoded.isMutable) {
            decoded
        } else {
            decoded.copy(Bitmap.Config.ARGB_8888, true).also { decoded.recycle() } ?: decoded
        }

        return when (transparency.lowercase(Locale.ROOT).removePrefix(":")) {
            // TRANS_ALPHA: keep source alpha; when absent, the right half of the source
            // image is the inverse-blue-channel mask for the left-half picture.
            "a" -> if (sourceHadAlpha) argb else applyEmbeddedHalfMask(argb)
            // TRANS_TOPLEFT / TRANS_TOPRIGHT: pixels matching the sampled corner are clear.
            "l" -> applyCornerColorKey(argb, useRightCorner = false)
            "r" -> applyCornerColorKey(argb, useRightCorner = true)
            // TRANS_COPY: ONScripter forces every pixel fully opaque.
            "c" -> applyOpaqueCopy(argb)
            // TRANS_MASK: alpha = (mask blue channel XOR 0xff).
            "m" -> applyExternalMask(argb, maskName)
            // TRANS_DIRECT: alpha is transparent only for the specified RGB key.
            "direct" -> applyColorKey(argb, colorKey)
            else -> argb
        }
    }

    fun materializeAudio(name: String): File? {
        val normalized = normalize(name)
        if (normalized.isEmpty()) return null
        val extension = normalized.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension !in AUDIO_EXTENSIONS) return null
        val data = readAsset(normalized) ?: return null

        val safeName = normalized.substringAfterLast('/').ifBlank { "track.$extension" }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val key = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
            .take(8)
            .joinToString("") { "%02x".format(it) }

        val directory = File(cacheDirectory, "audio")
        if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Could not create NScripter audio cache.")
        }
        if (Files.isSymbolicLink(directory.toPath())) {
            throw IOException("NScripter audio cache cannot be a symbolic link.")
        }
        val target = File(directory, "$key-$safeName")
        if (Files.isSymbolicLink(target.toPath())) {
            throw IOException("NScripter audio cache file cannot be a symbolic link.")
        }
        if (!target.isFile || target.length() != data.size.toLong()) {
            val temporary = File(directory, target.name + ".tmp")
            try {
                temporary.writeBytes(data)
                if (target.exists() && !target.delete()) {
                    throw IOException("Could not replace the NScripter audio cache file.")
                }
                if (!temporary.renameTo(target)) {
                    throw IOException("Could not finalize the NScripter audio cache file.")
                }
            } finally {
                temporary.delete()
            }
        }
        return target
    }

    private fun findArchives(root: File): List<IndexedArchive> {
        if (!root.isDirectory || Files.isSymbolicLink(root.toPath())) return emptyList()
        return root.listFiles().orEmpty()
            .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) && isNscripterArchive(it.name) }
            .sortedWith(
                compareBy<File> { archivePriority(it.name) }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
            .mapNotNull { file ->
                runCatching {
                    val index = archiveReader.readIndex(file)
                    IndexedArchive(file, index.entries.associateBy { normalize(it.name) })
                }.getOrNull()
            }
    }

    private fun isNscripterArchive(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower == "arc.sar" || lower == "arc.nsa" ||
            Regex("^arc[1-9]\\.nsa$").matches(lower)
    }

    private fun archivePriority(name: String): Int {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            lower == "arc.sar" -> 0
            lower == "arc.nsa" -> 1
            lower.startsWith("arc") ->
                1 + (lower.substringAfter("arc").substringBefore('.').toIntOrNull() ?: 99)
            else -> 100
        }
    }

    private fun normalize(name: String): String {
        val normalized = name.replace('\\', '/').trim().removePrefix("./").lowercase(Locale.ROOT)
        if (normalized.isBlank() || normalized.startsWith("/") || '\u0000' in normalized ||
            normalized.split('/').any { it == ".." || it == "." || it.isBlank() }
        ) return ""
        return normalized
    }

    private fun applyEmbeddedHalfMask(source: Bitmap): Bitmap {
        if (source.width < 2) return source
        val width = source.width / 2
        val output = Bitmap.createBitmap(width, source.height, Bitmap.Config.ARGB_8888)
        val outputPixels = IntArray(width * source.height)
        for (y in 0 until source.height) {
            for (x in 0 until width) {
                val picture = source.getPixel(x, y)
                val mask = source.getPixel(width + x, y)
                val alpha = 255 - Color.blue(mask)
                outputPixels[y * width + x] = (picture and 0x00FFFFFF) or (alpha shl 24)
            }
        }
        output.setPixels(outputPixels, 0, width, 0, 0, width, source.height)
        source.recycle()
        return output
    }

    private fun applyExternalMask(source: Bitmap, maskName: String?): Bitmap {
        if (maskName.isNullOrBlank()) return source
        val maskBytes = readAsset(maskName) ?: return source
        val mask = BitmapFactory.decodeByteArray(maskBytes, 0, maskBytes.size) ?: return source
        if (mask.width != source.width || mask.height != source.height) {
            mask.recycle()
            return source
        }

        val pixels = IntArray(source.width * source.height)
        source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        for (y in 0 until source.height) {
            for (x in 0 until source.width) {
                val index = y * source.width + x
                val alpha = 255 - Color.blue(mask.getPixel(x, y))
                pixels[index] = (pixels[index] and 0x00FFFFFF) or (alpha shl 24)
            }
        }
        source.setPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        mask.recycle()
        return source
    }

    private fun applyCornerColorKey(source: Bitmap, useRightCorner: Boolean): Bitmap {
        val x = if (useRightCorner) source.width - 1 else 0
        val key = source.getPixel(x, 0) and 0x00FFFFFF
        return applyColorKey(source, key)
    }

    private fun applyColorKey(source: Bitmap, colorKey: String?): Bitmap {
        val rgb = runCatching {
            if (colorKey.isNullOrBlank()) source.getPixel(0, 0) else Color.parseColor(colorKey)
        }.getOrElse { source.getPixel(0, 0) } and 0x00FFFFFF
        return applyColorKey(source, rgb)
    }

    private fun applyColorKey(source: Bitmap, rgb: Int): Bitmap {
        val pixels = IntArray(source.width * source.height)
        source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        for (index in pixels.indices) {
            val alpha = if ((pixels[index] and 0x00FFFFFF) == rgb) 0 else 255
            pixels[index] = (pixels[index] and 0x00FFFFFF) or (alpha shl 24)
        }
        source.setPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        return source
    }

    private fun applyOpaqueCopy(source: Bitmap): Bitmap {
        source.setHasAlpha(false)
        return source
    }

    override fun close() = Unit

    companion object {
        private const val MAX_RESOURCE_BYTES = 64L * 1024L * 1024L
        private const val MAX_BITMAP_PIXELS = 8L * 1024L * 1024L
        private const val MAX_BITMAP_SAMPLE_SIZE = 8
        private val AUDIO_EXTENSIONS = setOf("ogg", "wav", "mp3")
    }
}
