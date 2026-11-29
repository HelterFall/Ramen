package io.github.helterfall.ramen.runtime.nativeaudio

import io.github.helterfall.ramen.inspection.GpkImageFormat
import io.github.helterfall.ramen.inspection.GpkImageResource
import io.github.helterfall.ramen.inspection.ReadOnlyRandomAccessSource
import io.github.helterfall.ramen.inspection.ResourceArchiveParsers
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AndroidGpkImageDecoderTest {

    @Test
    fun packTypeZero24BitBmpWithoutAlphaMaskProducesOpaqueArgbPixels() {
        // Native LoadDWQData consumes ordinary DWQ 24-bit rows as RGB triplets.
        // PACKTYPE=0 has no separate DWQ mask, so each converted Android pixel
        // must carry alpha=0xFF rather than inherit a zero high byte.
        val rawRow = byteArrayOf(
            0x12, 0x34, 0x56,
            0x78, 0x9A.toByte(), 0xBC.toByte()
        )

        val decoded = intArrayOf(
            dwqRgb24PixelToOpaqueArgb(rawRow, 0),
            dwqRgb24PixelToOpaqueArgb(rawRow, 3)
        )

        assertArrayEquals(
            intArrayOf(0xFF123456.toInt(), 0xFF789ABC.toInt()),
            decoded
        )
        assertEquals(0xFF, decoded[0] ushr 24)
        assertEquals(0xFF, decoded[1] ushr 24)
    }

    @Test
    fun packTypeZero24BitBmpWithoutMaskSelectsSequentialDwqDecoder() {
        val bmp = ByteArray(0x36 + 4)
        putU32(bmp, 10, 0x36)
        putU32(bmp, 18, 1)
        putU32(bmp, 22, 1)
        putU16(bmp, 28, 24)
        putU32(bmp, 30, 0)
        bmp[0x36] = 0x12
        bmp[0x37] = 0x34
        bmp[0x38] = 0x56

        val resource = GpkImageResource(
            name = "ev0601a",
            format = GpkImageFormat.BMP,
            blockOffset = 0L,
            blockSizeBytes = bmp.size.toLong(),
            payloadOffset = 0L,
            payloadSizeBytes = bmp.size.toLong(),
            widthPixels = 1,
            heightPixels = 1,
            packType = 0,
            bmpPixelDataOffsetBytes = 0x36L,
            bmpBitsPerPixel = 24,
            bmpCompression = 0L,
            bmpTopDown = false,
            hasAlpha = false
        )

        val failure = assertThrows(IOException::class.java) {
            AndroidGpkImageDecoder().decode(ByteArraySource(bmp), resource)
        }

        // The JVM Android stub cannot allocate a Bitmap. This decoder-specific
        // message proves PACKTYPE=0/24-bit/no-mask selected decodeSequentialDwqBmp
        // rather than the BitmapFactory or alpha-mask branches.
        assertEquals("Could not allocate the sequential DWQ bitmap.", failure.message)
    }

    @Test
    fun dwqJpegAlphaMaskReplacesOnlyTheAlphaChannel() {
    @Test
    fun dwqJpegAlphaMaskReplacesOnlyTheAlphaChannel() {
        val source = intArrayOf(0xFF112233.toInt(), 0xFFABCDEF.toInt(), 0xFF010203.toInt())
        val alpha = intArrayOf(0, 127, 255)

        val pixels = source.indices.map { index ->
            compositeDwqAlphaMaskPixel(source[index], alpha[index])
        }

        assertEquals(0x00112233, pixels[0])
        assertEquals(0x7FABCDEF, pixels[1])
        assertEquals(0xFF010203.toInt(), pixels[2])
    }

    @Test
    fun packtypeSevenAlphaMaskDecodesPackedBmpAndCompositesOntoJpegRgb() {
        // A 1x1 8-bit packed BMP: palette entry 1 carries alpha=127 in red.
        val mask = ByteArray(0x3F)
        putU32(mask, 10, 0x3E)
        putU32(mask, 18, 1)
        putU32(mask, 22, 1)
        putU16(mask, 28, 8)
        putU32(mask, 46, 2)
        mask[60] = 127
        mask[62] = 1

        val alpha = ResourceArchiveParsers.decodeBlackCycDwqAlphaMask(mask, 1, 1)
        assertArrayEquals(intArrayOf(127), alpha)
        assertEquals(0x7F123456, compositeDwqAlphaMaskPixel(0xFF123456.toInt(), alpha.single()))
    }
    @Test
    fun packtypeOneUsesDwqDecoderEvenWhenConvenienceFlagIsMissing() {
        val bmp = ByteArray(0x36 + 3)
        putU32(bmp, 10, 0x36)
        putU32(bmp, 18, 1)
        putU32(bmp, 22, 1)
        putU16(bmp, 28, 24)
        bmp[0x36] = 1
        bmp[0x37] = 2
        bmp[0x38] = 3

        val header = ByteArray(0x40) { ' '.code.toByte() }
        "IF PACKTYPE==".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        "0 ".toByteArray(Charsets.US_ASCII).copyInto(header, 0x0D)
        "BMP ".toByteArray(Charsets.US_ASCII).copyInto(header, 0x2C)
        "PACKTYPE=1      ".toByteArray(Charsets.US_ASCII).copyInto(header, 0x30)
        val block = header + bmp

        val resource = GpkImageResource(
            name = "packed",
            format = GpkImageFormat.BMP,
            blockOffset = 0L,
            blockSizeBytes = block.size.toLong(),
            payloadOffset = 0x40L,
            payloadSizeBytes = bmp.size.toLong(),
            widthPixels = 1,
            heightPixels = 1,
            packType = 1,
            dwqPackedBmp = false
        )

        val failure = assertThrows(IOException::class.java) {
            AndroidGpkImageDecoder().decode(ByteArraySource(block), resource)
        }
        // The local JVM Android stub fails only at Bitmap allocation. Reaching this
        // message proves PACKTYPE=1 was decoded as DWQ, not sent to BitmapFactory.
        assertEquals("Could not allocate the decoded DWQ bitmap.", failure.message)
    }

    @Test
    fun rejectsIndexedPackedDwqBlocksAboveConfiguredBudgetBeforeReading() {
        val source = ByteArraySource(ByteArray(65))
        val resource = GpkImageResource(
            name = "oversized",
            format = GpkImageFormat.BMP,
            blockOffset = 0L,
            blockSizeBytes = 65L,
            payloadOffset = 0x40L,
            payloadSizeBytes = 1L,
            widthPixels = 1,
            heightPixels = 1,
            packType = 1,
            dwqPackedBmp = true
        )

        val failure = assertThrows(IOException::class.java) {
            AndroidGpkImageDecoder(
                maxDecodedPixels = 1L,
                maxPackedBlockBytes = 64L
            ).decode(source, resource)
        }

        assertEquals("Packed DWQ resource exceeds the configured block-size budget.", failure.message)
        assertEquals(0, source.readCalls)
    }

    @Test
    fun appliesConfiguredBlockBudgetToStandaloneWgqFiles() {
        val directory = Files.createTempDirectory("ramen-wgq-block-budget").toFile()
        try {
            val image = File(directory, "oversized.wgq").apply {
                writeBytes(ByteArray(0x76))
            }
            val failure = assertThrows(IOException::class.java) {
                AndroidGpkImageDecoder(
                    maxDecodedPixels = 1L,
                    maxPackedBlockBytes = 0x75L
                ).decodeStandaloneWgq(image)
            }

            assertEquals(
                "The WGQ image resource exceeds the configured block-size budget or supported buffer range.",
                failure.message
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    private class ByteArraySource(
        private val bytes: ByteArray
    ) : ReadOnlyRandomAccessSource {
        var readCalls: Int = 0
            private set

        override val sizeBytes: Long
            get() = bytes.size.toLong()

        override fun readAt(
            position: Long,
            target: ByteArray,
            targetOffset: Int,
            length: Int
        ): Int {
            readCalls++
            require(position >= 0L)
            require(targetOffset >= 0 && targetOffset <= target.size)
            require(length >= 0 && length <= target.size - targetOffset)
            if (length == 0) return 0
            if (position >= bytes.size.toLong()) return -1

            val start = position.toInt()
            val count = minOf(length, bytes.size - start)
            bytes.copyInto(target, targetOffset, start, start + count)
            return count
        }

        override fun close() = Unit
    }

    private fun putU32(bytes: ByteArray, offset: Int, value: Int) {
        repeat(4) { index ->
            bytes[offset + index] = (value ushr (index * 8)).toByte()
        }
    }

    private fun putU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = value.toByte()
        bytes[offset + 1] = (value ushr 8).toByte()
    }
}
