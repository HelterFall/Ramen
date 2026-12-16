package io.github.helterfall.ramen.inspection

import io.github.helterfall.ramen.importer.VisualNovelDetector
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisYpfArchiveParserTest {
    @Test
    fun parsesModernArchiveWith64BitOffsetsAndExtractsZlibAndPlainEntries() {
        val script = "yst00001.ybn".toByteArray(CP932)
        val scriptPayload = "YSTB fixture payload".toByteArray(Charsets.US_ASCII)
        val compressed = ByteArrayOutputStream().also { output ->
            DeflaterOutputStream(output).use { it.write(scriptPayload) }
        }.toByteArray()
        val imageName = "bg/背景.ycg".toByteArray(CP932)
        val imagePayload = byteArrayOf(1, 2, 3, 4, 5, 6)

        val archiveBytes = createArchive(
            version = 500,
            entries = listOf(
                FixtureEntry(script, 0, 1, scriptPayload, compressed),
                FixtureEntry(imageName, 8, 0, imagePayload, imagePayload)
            )
        )
        val root = Files.createTempDirectory("ramen-yuris-ypf").toFile()
        val archiveFile = File(root, "game.ypf")

        try {
            archiveFile.writeBytes(archiveBytes)
            FileRandomAccessSource(archiveFile).use { source ->
                val parser = YurisYpfArchiveParser()
                val archive = parser.parse(source)

                assertEquals(500L, archive.version)
                assertEquals(2, archive.entries.size)
                assertEquals("yst00001.ybn", archive.entries[0].name)
                assertTrue(archive.entries[0].dataOffsetBytes >= archive.dataRegionOffsetBytes)
                assertEquals("bg/背景.ycg", archive.entries[1].name)
                assertEquals(8, archive.entries[1].fileType)
                assertEquals(0xC9, archive.nameXorKey)

                val extraction = File(root, "extracted")
                val summary = parser.extractAll(source, archive, extraction)
                assertEquals(2, summary.fileCount)
                assertTrue(File(extraction, "yst00001.ybn").readBytes().contentEquals(scriptPayload))
                assertTrue(File(extraction, "bg/背景.ycg").readBytes().contentEquals(imagePayload))
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun parsesLegacy32BitOffsetArchiveWhereHeaderSizeExcludesFixedHeader() {
        val name = "data.bin".toByteArray(CP932)
        val payload = byteArrayOf(9, 8, 7)
        val bytes = createArchive(
            version = 200,
            entries = listOf(FixtureEntry(name, 2, 0, payload, payload))
        )
        val file = Files.createTempFile("ramen-yuris-legacy", ".ypf").toFile()
        try {
            file.writeBytes(bytes)
            FileRandomAccessSource(file).use { source ->
                val archive = YurisYpfArchiveParser().parse(source)
                assertEquals(200L, archive.version)
                assertEquals(1, archive.entries.size)
                assertEquals(32L, archive.dataRegionOffsetBytes - archive.headerSizeBytes)
                assertEquals(3L, archive.entries.single().storedSizeBytes)
                assertEquals(0xFF, archive.nameXorKey)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun appliesThePublicVersion290NameXorKey() {
        val payload = byteArrayOf(1, 2)
        val bytes = createArchive(
            version = 290,
            entries = listOf(FixtureEntry("script.ybn".toByteArray(CP932), 0, 0, payload, payload))
        )
        val file = Files.createTempFile("ramen-yuris-v290", ".ypf").toFile()
        try {
            file.writeBytes(bytes)
            FileRandomAccessSource(file).use { source ->
                val archive = YurisYpfArchiveParser().parse(source)
                assertEquals(0xBF, archive.nameXorKey)
                assertEquals("script.ybn", archive.entries.single().name)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun detectorRecognizesStructurallyValidYpfArchive() {
        val payload = byteArrayOf(7, 6, 5)
        val bytes = createArchive(
            version = 500,
            entries = listOf(FixtureEntry("script.ybn".toByteArray(CP932), 0, 0, payload, payload))
        )
        val root = Files.createTempDirectory("ramen-yuris-detect").toFile()
        try {
            File(root, "data.ypf").writeBytes(bytes)

            val detection = VisualNovelDetector().detect(root)

            assertEquals("yu-ris", detection.engineId)
            assertEquals("PARSER_AVAILABLE", detection.compatibilityStatus)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsDirectoryAndDataOffsetsOutsideTheFile() {
        val payload = byteArrayOf(1, 2, 3)
        val valid = createArchive(
            version = 500,
            entries = listOf(FixtureEntry("a.bin".toByteArray(CP932), 0, 0, payload, payload))
        )
        val invalid = valid.copyOf()
        val nameLength = decryptLength(valid[0x24].toInt() and 0xFF, 500)
        val offsetPosition = 0x20 + 5 + nameLength + 10
        repeat(8) { index -> invalid[offsetPosition + index] = 0xFF.toByte() }
        val file = Files.createTempFile("ramen-yuris-invalid", ".ypf").toFile()
        try {
            file.writeBytes(invalid)
            FileRandomAccessSource(file).use { source ->
                assertTrue(runCatching { YurisYpfArchiveParser().parse(source) }.exceptionOrNull() is java.io.IOException)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun refusesPathTraversalDuringExtraction() {
        val payload = byteArrayOf(1)
        val bytes = createArchive(
            version = 500,
            entries = listOf(FixtureEntry("../outside.bin".toByteArray(CP932), 0, 0, payload, payload))
        )
        val root = Files.createTempDirectory("ramen-yuris-traversal").toFile()
        val archiveFile = File(root, "data.ypf")
        try {
            archiveFile.writeBytes(bytes)
            FileRandomAccessSource(archiveFile).use { source ->
                val parser = YurisYpfArchiveParser()
                val archive = parser.parse(source)
                assertTrue(runCatching {
                    parser.extractAll(source, archive, File(root, "out"))
                }.exceptionOrNull() is java.io.IOException)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private data class FixtureEntry(
        val encodedName: ByteArray,
        val fileType: Int,
        val compression: Int,
        val uncompressed: ByteArray,
        val stored: ByteArray
    )

    private fun createArchive(version: Int, entries: List<FixtureEntry>): ByteArray {
        val offsetWidth = if (version >= 477) 8 else 4
        val extraBytes = when {
            version == 0xDE -> 8
            version in 0x1D9 until 477 -> 4
            else -> 0
        }
        val xorKey = when (version) {
            290 -> 0xBF
            500 -> 0xC9
            else -> 0xFF
        }
        val directoryBytes = entries.sumOf { entry ->
            5 + entry.encodedName.size + 18 + (offsetWidth - 4) + extraBytes
        }
        val dataStart = 32 + directoryBytes
        var nextDataOffset = dataStart.toLong()
        val offsets = entries.map { entry ->
            val offset = nextDataOffset
            nextDataOffset += entry.stored.size.toLong()
            offset
        }

        val output = ByteArrayOutputStream()
        output.write("YPF".toByteArray(Charsets.US_ASCII))
        output.write(0)
        writeUInt32(output, version.toLong())
        writeUInt32(output, entries.size.toLong())
        writeUInt32(output, if (version < 300) directoryBytes.toLong() else dataStart.toLong())
        repeat(16) { output.write(0) }

        entries.forEachIndexed { index, entry ->
            writeUInt32(output, 0L)
            output.write(encryptLength(entry.encodedName.size, version))
            entry.encodedName.forEach { value -> output.write(value.toInt() xor xorKey) }
            output.write(entry.fileType)
            output.write(entry.compression)
            writeUInt32(output, entry.uncompressed.size.toLong())
            writeUInt32(output, entry.stored.size.toLong())
            writeOffset(output, offsets[index], offsetWidth)
            writeUInt32(output, 0L)
            repeat(extraBytes) { output.write(0) }
        }
        entries.forEach { output.write(it.stored) }
        return output.toByteArray()
    }

    private fun writeOffset(output: ByteArrayOutputStream, offset: Long, width: Int) {
        repeat(width) { index ->
            output.write(((offset ushr (index * 8)) and 0xFFL).toInt())
        }
    }

    private fun writeUInt32(output: ByteArrayOutputStream, value: Long) {
        repeat(4) { index ->
            output.write(((value ushr (index * 8)) and 0xFFL).toInt())
        }
    }

    private fun encryptLength(length: Int, version: Int): Int =
        swap(length, if (version == 500) SWAP_500 else SWAP_DEFAULT) xor 0xFF

    private fun decryptLength(encrypted: Int, version: Int): Int =
        swap(encrypted xor 0xFF, if (version == 500) SWAP_500 else SWAP_DEFAULT)

    private fun swap(value: Int, table: IntArray): Int {
        for (index in table.indices step 2) {
            if (value == table[index]) return table[index + 1]
            if (value == table[index + 1]) return table[index]
        }
        return value
    }

    companion object {
        private val CP932 = Charset.forName("windows-31j")
        private val SWAP_DEFAULT = intArrayOf(
            0x03, 0x48, 0x06, 0x35, 0x0C, 0x10, 0x11, 0x19,
            0x1C, 0x1E, 0x09, 0x0B, 0x0D, 0x13, 0x15, 0x1B,
            0x20, 0x23, 0x26, 0x29, 0x2C, 0x2F, 0x2E, 0x32
        )
        private val SWAP_500 = intArrayOf(
            0x03, 0x0A, 0x11, 0x18, 0x14, 0x2E, 0x06, 0x35,
            0x09, 0x0B, 0x0C, 0x10, 0x0D, 0x13, 0x15, 0x1B,
            0x1C, 0x1E, 0x20, 0x23, 0x26, 0x29, 0x2C, 0x2F
        )
    }
}
