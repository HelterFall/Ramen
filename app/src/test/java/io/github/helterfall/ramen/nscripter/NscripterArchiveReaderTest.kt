package io.github.helterfall.ramen.nscripter

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.nio.file.Files
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NscripterArchiveReaderTest {
    private val reader = NscripterArchiveReader()

    @Test
    fun parsesAndReadsStoredSarEntry() {
        val directory = Files.createTempDirectory("nscripter-sar").toFile()
        try {
            val payload = byteArrayOf(0x11, 0x22, 0x33)
            val archive = File(directory, "arc.sar")
            archive.writeBytes(createSar("images/cg.jpg", payload))

            val index = reader.readIndex(archive)

            assertEquals("SAR", index.format)
            assertEquals(1, index.entries.size)
            assertEquals("images/cg.jpg", index.entries.single().name)
            assertArrayEquals(payload, reader.readEntry(archive, index.entries.single()))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun parsesAndReadsUncompressedNsaEntry() {
        val directory = Files.createTempDirectory("nscripter-nsa").toFile()
        try {
            val payload = "voice-data".toByteArray(Charsets.US_ASCII)
            val archive = File(directory, "arc.nsa")
            archive.writeBytes(createNsa("sound/voice.wav", payload, compression = 0))

            val index = reader.readIndex(archive)

            assertEquals("NSA", index.format)
            assertEquals(0, index.entries.single().compressionType)
            assertArrayEquals(payload, reader.readEntry(archive, index.entries.single()))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun decompressesSpbBitmapStoredInNsaArchive() {
        val directory = Files.createTempDirectory("nscripter-nsa-spb").toFile()
        try {
            // 1x1 SPB: big-endian dimensions followed by one literal B, G and R sample.
            val packedSpb = byteArrayOf(0, 1, 0, 1, 0x10, 0x20, 0x30)
            val archive = File(directory, "arc.nsa")
            archive.writeBytes(
                createNsa(
                    name = "cg/one-pixel.bmp",
                    payload = packedSpb,
                    compression = 1,
                    unpackedSize = 0
                )
            )

            val entry = reader.readIndex(archive).entries.single()
            val bmp = reader.readEntry(archive, entry)

            assertEquals(58, bmp.size)
            assertArrayEquals(
                byteArrayOf('B'.code.toByte(), 'M'.code.toByte()),
                bmp.copyOfRange(0, 2)
            )
            assertArrayEquals(byteArrayOf(0x10, 0x20, 0x30), bmp.copyOfRange(54, 57))
            assertEquals(1, bmp[18].toInt() and 0xff)
            assertEquals(1, bmp[22].toInt() and 0xff)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun decompressesLzssNsaEntry() {
        val directory = Files.createTempDirectory("nscripter-nsa-lzss").toFile()
        try {
            // One MSB-first literal: flag 1 followed by ASCII 'H' (0x48).
            val packed = byteArrayOf(0xA4.toByte(), 0x00)
            val archive = File(directory, "arc.nsa")
            archive.writeBytes(createNsa("images/literal.bin", packed, compression = 2, unpackedSize = 1))
            val entry = reader.readIndex(archive).entries.single()

            assertEquals("H", reader.readEntry(archive, entry).toString(Charsets.US_ASCII))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun decompressesNbzWhenNsaDirectoryLeavesUnpackedSizeZero() {
        val directory = Files.createTempDirectory("nscripter-nsa-nbz").toFile()
        try {
            val payload = "nbz-payload".toByteArray(Charsets.US_ASCII)
            val packed = ByteArrayOutputStream().apply {
                writeU32(payload.size.toLong())
                BZip2CompressorOutputStream(this).use { it.write(payload) }
            }.toByteArray()
            val archive = File(directory, "arc.nsa")
            archive.writeBytes(createNsa("sound/voice.bin", packed, compression = 4, unpackedSize = 0))
            val entry = reader.readIndex(archive).entries.single()

            assertEquals(0L, entry.unpackedSize)
            assertArrayEquals(payload, reader.readEntry(archive, entry))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsTruncatedArchiveHeader() {
        val directory = Files.createTempDirectory("nscripter-invalid-archive").toFile()
        try {
            val archive = File(directory, "broken.sar")
            archive.writeBytes(byteArrayOf(0, 1, 0))

            try {
                reader.readIndex(archive)
                throw AssertionError("Expected IOException for truncated archive.")
            } catch (expected: IOException) {
                assertTrue(expected.message?.contains("header") == true)
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsExtendedNs2HeaderInsteadOfGuessingClassicNsaDirectory() {
        val directory = Files.createTempDirectory("nscripter-ns2-header").toFile()
        try {
            val archive = File(directory, "arc.nsa")
            archive.writeBytes(byteArrayOf(0, 0, 0, 0, 0, 12, 0, 0))
            try {
                reader.readIndex(archive)
                throw AssertionError("Expected explicit NS2 format rejection.")
            } catch (expected: IOException) {
                assertTrue(expected.message?.contains("NS2") == true)
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun resolvesLooseAssetWithWindowsStyleSeparators() {
        val directory = Files.createTempDirectory("nscripter-loose-path").toFile()
        try {
            val payload = byteArrayOf(7, 8, 9)
            val asset = File(directory, "system/chapters/chap01.bmp")
            asset.parentFile?.mkdirs()
            asset.writeBytes(payload)

            NscripterResourceRepository(directory, File(directory, "cache")).use { resources ->
                assertArrayEquals(payload, resources.readAsset("system\\chapters\\chap01.bmp"))
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun resolvesSarEntryWithWindowsStyleSeparators() {
        val directory = Files.createTempDirectory("nscripter-sar-windows-path").toFile()
        try {
            val payload = byteArrayOf(11, 12, 13)
            File(directory, "arc.sar").writeBytes(
                createSar("system/chapters/chap01.bmp", payload)
            )

            NscripterResourceRepository(directory, File(directory, "cache")).use { resources ->
                assertArrayEquals(payload, resources.readAsset("system\\chapters\\chap01.bmp"))
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun createSar(name: String, payload: ByteArray): ByteArray {
        val encodedName = name.toByteArray(Charset.forName("Shift_JIS"))
        val baseOffset = 6 + encodedName.size + 1 + 8
        return ByteArrayOutputStream().apply {
            writeU16(1)
            writeU32(baseOffset.toLong())
            write(encodedName)
            write(0)
            writeU32(0)
            writeU32(payload.size.toLong())
            write(payload)
        }.toByteArray()
    }

    private fun createNsa(
        name: String,
        payload: ByteArray,
        compression: Int,
        unpackedSize: Int = payload.size
    ): ByteArray {
        val encodedName = name.toByteArray(Charset.forName("Shift_JIS"))
        val baseOffset = 6 + encodedName.size + 1 + 13
        return ByteArrayOutputStream().apply {
            writeU16(1)
            writeU32(baseOffset.toLong())
            write(encodedName)
            write(0)
            write(compression)
            writeU32(0)
            writeU32(payload.size.toLong())
            writeU32(unpackedSize.toLong())
            write(payload)
        }.toByteArray()
    }

    private fun ByteArrayOutputStream.writeU16(value: Int) {
        write((value ushr 8) and 0xFF)
        write(value and 0xFF)
    }

    private fun ByteArrayOutputStream.writeU32(value: Long) {
        write(((value ushr 24) and 0xFF).toInt())
        write(((value ushr 16) and 0xFF).toInt())
        write(((value ushr 8) and 0xFF).toInt())
        write((value and 0xFF).toInt())
    }
}