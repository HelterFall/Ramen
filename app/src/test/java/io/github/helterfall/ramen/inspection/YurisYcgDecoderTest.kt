package io.github.helterfall.ramen.inspection

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisYcgDecoderTest {
    @Test
    fun decodesTwoZlibSegmentsIntoBgraPixels() {
        val first = byteArrayOf(0x10, 0x20)
        val second = byteArrayOf(0x30, 0xFF.toByte())
        val bytes = makeYcg(first, second)

        val decoded = YurisYcgDecoder().decode(bytes)

        assertEquals(1, decoded.width)
        assertEquals(1, decoded.height)
        assertEquals(32, decoded.bitsPerPixel)
        assertTrue(decoded.bgraPixels.contentEquals(first + second))
        assertEquals(0xFF302010.toInt(), decoded.toArgbPixels().single())
    }

    @Test
    fun reportsMethodTwoAsUnspecifiedInsteadOfGuessing() {
        val invalid = makeYcg(byteArrayOf(1, 2), byteArrayOf(3, 4)).also { bytes ->
            putInt(bytes, 16, 2)
        }
        val error = runCatching { YurisYcgDecoder().decode(invalid) }.exceptionOrNull()
        assertTrue(error is UnsupportedYurisYcgCompressionException)
        assertEquals(2, (error as UnsupportedYurisYcgCompressionException).method)
    }

    @Test
    fun dispatchesStandardPngBmpAndOggResources() {
        val decoder = YurisAssetDecoder()
        val png = ByteArray(24).also { bytes ->
            byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
            ).copyInto(bytes)
            "IHDR".toByteArray(Charsets.US_ASCII).copyInto(bytes, 12)
            putBigEndianInt(bytes, 16, 1)
            putBigEndianInt(bytes, 20, 1)
        }
        val bmp = ByteArray(58).also { bytes ->
            bytes[0] = 'B'.code.toByte()
            bytes[1] = 'M'.code.toByte()
            putInt(bytes, 2, bytes.size)
            putInt(bytes, 10, 54)
            putInt(bytes, 14, 40)
            putInt(bytes, 18, 1)
            putInt(bytes, 22, 1)
            bytes[26] = 1
            bytes[28] = 24
        }
        val ogg = "OggS".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 1, 2)

        assertEquals(ImageEncoding.PNG, (decoder.decode("picture.png", png) as YurisDecodedAsset.Image).encoding)
        assertEquals(ImageEncoding.BMP, (decoder.decode("picture.bmp", bmp) as YurisDecodedAsset.Image).encoding)
        val audio = decoder.decode("theme.ogg", ogg) as YurisDecodedAsset.Audio
        assertEquals("audio/ogg", audio.mimeType)
        assertTrue(audio.encodedBytes.contentEquals(ogg))
    }

    private fun makeYcg(first: ByteArray, second: ByteArray): ByteArray {
        val packed1 = zlib(first)
        val packed2 = zlib(second)
        val bytes = ByteArray(0x38 + packed1.size + packed2.size)
        "YCG".toByteArray(Charsets.US_ASCII).copyInto(bytes)
        putInt(bytes, 4, 1)
        putInt(bytes, 8, 1)
        putInt(bytes, 12, 32)
        putInt(bytes, 16, 1)
        putInt(bytes, 0x20, first.size)
        putInt(bytes, 0x24, packed1.size)
        putInt(bytes, 0x30, second.size)
        putInt(bytes, 0x34, packed2.size)
        packed1.copyInto(bytes, 0x38)
        packed2.copyInto(bytes, 0x38 + packed1.size)
        return bytes
    }

    private fun zlib(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out ->
            DeflaterOutputStream(out).use { it.write(bytes) }
        }.toByteArray()

    private fun putInt(target: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(target, offset, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(value)
    }

    private fun putBigEndianInt(target: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(target, offset, 4).order(ByteOrder.BIG_ENDIAN).putInt(value)
    }
}
