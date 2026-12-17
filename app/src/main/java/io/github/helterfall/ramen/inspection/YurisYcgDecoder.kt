package io.github.helterfall.ramen.inspection

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.InflaterInputStream

class UnsupportedYurisYcgCompressionException(val method: Int) :
    IOException("YCG compression method $method has no verified public decoder.")

data class YurisYcgImage(
    val width: Int,
    val height: Int,
    val bitsPerPixel: Int,
    /** Pixel bytes in BGRA order, row-major, as emitted by the YU-RIS YCG stream. */
    val bgraPixels: ByteArray
) {
    fun toArgbPixels(): IntArray {
        val pixelCount = width * height
        return IntArray(pixelCount) { index ->
            val offset = index * 4
            val blue = bgraPixels[offset].toInt() and 0xFF
            val green = bgraPixels[offset + 1].toInt() and 0xFF
            val red = bgraPixels[offset + 2].toInt() and 0xFF
            val alpha = bgraPixels[offset + 3].toInt() and 0xFF
            (alpha shl 24) or (red shl 16) or (green shl 8) or blue
        }
    }
}

/**
 * Decodes YCG's public zlib image variant.
 *
 * The 0x38-byte header describes two consecutive zlib streams whose uncompressed
 * outputs are concatenated into a BGRA32 pixel buffer. The alternate YSSnp method
 * is deliberately reported as unsupported rather than guessed.
 */
class YurisYcgDecoder(
    private val maxDecodedPixels: Long = DEFAULT_MAX_DECODED_PIXELS,
    private val maxDecodedBytes: Long = DEFAULT_MAX_DECODED_BYTES
) {
    init {
        require(maxDecodedPixels > 0L)
        require(maxDecodedBytes >= 4L)
    }

    @Throws(IOException::class)
    fun decode(bytes: ByteArray): YurisYcgImage {
        if (bytes.size < HEADER_SIZE_BYTES) {
            throw IOException("The YCG file is shorter than its fixed header.")
        }
        if (bytes[0] != 'Y'.code.toByte() ||
            bytes[1] != 'C'.code.toByte() ||
            bytes[2] != 'G'.code.toByte()
        ) {
            throw IOException("The YCG signature is missing.")
        }

        val width = uint32(bytes, 4)
        val height = uint32(bytes, 8)
        val bitsPerPixel = uint32(bytes, 12).toInt()
        val compressionMethod = uint32(bytes, 16).toInt()
        val unpackedSize1 = uint32(bytes, 0x20)
        val compressedSize1 = uint32(bytes, 0x24)
        val unpackedSize2 = uint32(bytes, 0x30)
        val compressedSize2 = uint32(bytes, 0x34)

        if (width == 0L || height == 0L ||
            width > Int.MAX_VALUE.toLong() || height > Int.MAX_VALUE.toLong() ||
            width > maxDecodedPixels || height > maxDecodedPixels ||
            width > maxDecodedPixels / height
        ) {
            throw IOException("The YCG dimensions exceed the configured image limits.")
        }
        if (bitsPerPixel != 32) {
            throw IOException("Unsupported YCG pixel depth: $bitsPerPixel.")
        }
        if (compressionMethod != COMPRESSION_ZLIB) {
            // Do not guess a codec: method 2 has no verified public YCG binary layout.
            throw UnsupportedYurisYcgCompressionException(compressionMethod)
        }

        val expectedBytes = width * height * BYTES_PER_PIXEL
        if (expectedBytes > maxDecodedBytes || expectedBytes > Int.MAX_VALUE.toLong()) {
            throw IOException("The decoded YCG image exceeds the configured byte budget.")
        }
        if (unpackedSize1 > expectedBytes || unpackedSize2 > expectedBytes ||
            unpackedSize1 + unpackedSize2 != expectedBytes
        ) {
            throw IOException("The YCG uncompressed segment sizes do not match its BGRA pixel dimensions.")
        }

        val compressedOffset1 = HEADER_SIZE_BYTES.toLong()
        val compressedOffset2 = checkedAdd(compressedOffset1, compressedSize1)
        val fileEnd = checkedAdd(compressedOffset2, compressedSize2)
        if (fileEnd > bytes.size.toLong()) {
            throw IOException("The YCG compressed image segments extend beyond the file.")
        }

        val first = inflateExact(
            bytes.copyOfRange(compressedOffset1.toInt(), compressedOffset2.toInt()),
            unpackedSize1.toInt()
        )
        val second = inflateExact(
            bytes.copyOfRange(compressedOffset2.toInt(), fileEnd.toInt()),
            unpackedSize2.toInt()
        )
        val pixels = ByteArray(expectedBytes.toInt())
        first.copyInto(pixels, 0)
        second.copyInto(pixels, first.size)

        return YurisYcgImage(width.toInt(), height.toInt(), bitsPerPixel, pixels)
    }

    private fun inflateExact(compressed: ByteArray, expectedSize: Int): ByteArray {
        val result = ByteArray(expectedSize)
        InflaterInputStream(ByteArrayInputStream(compressed)).use { input ->
            var cursor = 0
            while (cursor < result.size) {
                val read = input.read(result, cursor, result.size - cursor)
                if (read < 0) throw IOException("A YCG zlib segment ended before its declared output size.")
                if (read == 0) continue
                cursor += read
            }
            if (input.read() != -1) {
                throw IOException("A YCG zlib segment expands beyond its declared output size.")
            }
        }
        return result
    }

    private fun uint32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

    private fun checkedAdd(left: Long, right: Long): Long {
        return try {
            Math.addExact(left, right)
        } catch (overflow: ArithmeticException) {
            throw IOException("The YCG compressed segment offsets overflow.", overflow)
        }
    }

    companion object {
        private const val HEADER_SIZE_BYTES = 0x38
        private const val BYTES_PER_PIXEL = 4L
        private const val COMPRESSION_ZLIB = 1
        private const val DEFAULT_MAX_DECODED_PIXELS = 64L * 1024L * 1024L
        private const val DEFAULT_MAX_DECODED_BYTES = 256L * 1024L * 1024L
    }
}

sealed class YurisDecodedAsset {
    data class Image(
        val encoding: ImageEncoding,
        val width: Int,
        val height: Int,
        val encodedBytes: ByteArray? = null,
        val ycgPixels: YurisYcgImage? = null
    ) : YurisDecodedAsset()

    data class Audio(
        val mimeType: String,
        val encodedBytes: ByteArray
    ) : YurisDecodedAsset()
}

enum class ImageEncoding {
    YCG,
    PNG,
    BMP
}

/**
 * Identifies and validates common YPF image/audio resources. PNG and BMP payloads stay
 * encoded for Android BitmapFactory; OGG remains a media stream for the audio runtime.
 */
class YurisAssetDecoder(
    private val ycgDecoder: YurisYcgDecoder = YurisYcgDecoder(),
    private val maxStandardImagePixels: Long = DEFAULT_MAX_STANDARD_IMAGE_PIXELS
) {
    init {
        require(maxStandardImagePixels > 0L)
    }
    @Throws(IOException::class)
    fun decode(fileName: String, bytes: ByteArray): YurisDecodedAsset {
        val extension = fileName.substringAfterLast('.', "").lowercase()
        return when (extension) {
            "ycg" -> {
                val image = ycgDecoder.decode(bytes)
                YurisDecodedAsset.Image(
                    encoding = ImageEncoding.YCG,
                    width = image.width,
                    height = image.height,
                    ycgPixels = image
                )
            }
            "png" -> validatePng(bytes)
            "bmp" -> validateBmp(bytes)
            "ogg", "oga" -> {
                if (bytes.size < 4 || !bytes.copyOfRange(0, 4).contentEquals(OGG_MAGIC)) {
                    throw IOException("The OGG resource does not have an OggS capture pattern.")
                }
                YurisDecodedAsset.Audio("audio/ogg", bytes.copyOf())
            }
            else -> throw IOException("Unsupported YU-RIS asset extension: $extension")
        }
    }

    private fun validatePng(bytes: ByteArray): YurisDecodedAsset.Image {
        if (bytes.size < 24 || !bytes.copyOfRange(0, 8).contentEquals(PNG_MAGIC) ||
            !bytes.copyOfRange(12, 16).contentEquals(IHDR_MAGIC)
        ) {
            throw IOException("The PNG resource has an invalid signature or IHDR.")
        }
        val width = readBigEndianInt(bytes, 16)
        val height = readBigEndianInt(bytes, 20)
        if (width <= 0 || height <= 0 ||
            width.toLong() > maxStandardImagePixels / height.toLong()
        ) throw IOException("The PNG dimensions are invalid or exceed the image budget.")
        return YurisDecodedAsset.Image(ImageEncoding.PNG, width, height, encodedBytes = bytes.copyOf())
    }

    private fun validateBmp(bytes: ByteArray): YurisDecodedAsset.Image {
        if (bytes.size < 54 || bytes[0] != 'B'.code.toByte() || bytes[1] != 'M'.code.toByte()) {
            throw IOException("The BMP resource has an invalid or truncated BITMAPINFOHEADER.")
        }
        val declaredFileSize = readLittleEndianUInt32(bytes, 2)
        val pixelOffset = readLittleEndianUInt32(bytes, 10)
        val dibSize = readLittleEndianUInt32(bytes, 14)
        val width = readLittleEndianInt(bytes, 18)
        val heightSigned = readLittleEndianInt(bytes, 22)
        if (dibSize < 40L || dibSize > bytes.size.toLong() - 14L ||
            declaredFileSize > bytes.size.toLong() ||
            pixelOffset > bytes.size.toLong() ||
            width <= 0 || heightSigned == 0 || heightSigned == Int.MIN_VALUE
        ) {
            throw IOException("The BMP header fields are inconsistent with the resource length.")
        }
        val height = kotlin.math.abs(heightSigned)
        if (width.toLong() > maxStandardImagePixels / height.toLong()) {
            throw IOException("The BMP dimensions exceed the image budget.")
        }
        return YurisDecodedAsset.Image(ImageEncoding.BMP, width, height, encodedBytes = bytes.copyOf())
    }

    private fun readBigEndianInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun readLittleEndianInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun readLittleEndianUInt32(bytes: ByteArray, offset: Int): Long =
        readLittleEndianInt(bytes, offset).toLong() and 0xFFFF_FFFFL

    companion object {
        private const val DEFAULT_MAX_STANDARD_IMAGE_PIXELS = 64L * 1024L * 1024L
        private val PNG_MAGIC = byteArrayOf(
            0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
            0x0D, 0x0A, 0x1A, 0x0A
        )
        private val IHDR_MAGIC = "IHDR".toByteArray(Charsets.US_ASCII)
        private val OGG_MAGIC = "OggS".toByteArray(Charsets.US_ASCII)
    }
}
