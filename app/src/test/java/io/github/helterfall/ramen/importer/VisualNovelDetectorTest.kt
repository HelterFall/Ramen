package io.github.helterfall.ramen.importer

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualNovelDetectorTest {
    @Test
    fun detectsRootHtmlEntryPointAsLimitedSupportedRuntime() {
        val root = Files.createTempDirectory("ramen-html-detect").toFile()
        try {
            File(root, "index.html").writeText("<html></html>")
            val result = VisualNovelDetector().detect(root)
            assertEquals("html5", result.engineId)
            assertEquals("SUPPORTED_LIMITED", result.compatibilityStatus)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun nestedHtmlEntryPointIsNotMistakenForRootRuntime() {
        val root = Files.createTempDirectory("ramen-nested-html-detect").toFile()
        try {
            val nested = File(root, "www")
            nested.mkdirs()
            File(nested, "index.html").writeText("<html></html>")
            val result = VisualNovelDetector().detect(root)
            assertEquals("unknown", result.engineId)
            assertEquals("UNKNOWN", result.compatibilityStatus)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun detectsTyranoMarker() {
        val root = Files.createTempDirectory("ramen-tyrano-detect").toFile()
        try {
            File(root, "index.html").writeText("<html></html>")
            val marker = File(root, "tyrano/tyrano.js")
            marker.parentFile?.mkdirs()
            marker.writeText("// original fixture marker")
            val result = VisualNovelDetector().detect(root)
            assertEquals("tyranoscript", result.engineId)
            assertEquals("DETECTED_UNSUPPORTED", result.compatibilityStatus)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun detectsRenpyScript() {
        val root = Files.createTempDirectory("ramen-renpy-detect").toFile()
        val gameFolder = File(root, "game")
        try {
            gameFolder.mkdirs()
            File(gameFolder, "script.rpy").writeText("label start:")
            val result = VisualNovelDetector().detect(root)
            assertEquals("renpy", result.engineId)
            assertEquals("DETECTED_UNSUPPORTED", result.compatibilityStatus)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun detectsStructurallyValidXp3AsParserAvailableWithoutClaimingRuntime() {
        val root = Files.createTempDirectory("ramen-xp3-detect").toFile()
        try {
            File(root, "data.xp3").writeBytes(createEmptyXp3Archive())
            val result = VisualNovelDetector().detect(root)
            assertEquals("kirikiri", result.engineId)
            assertEquals("PARSER_AVAILABLE", result.compatibilityStatus)
            assertTrue(result.evidence.contains("parsed 0 entries"))
            assertTrue(result.evidence.contains("TJS2/KAG execution"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun doesNotPromoteAnXp3ExtensionWithoutAValidHeader() {
        val root = Files.createTempDirectory("ramen-invalid-xp3-detect").toFile()
        try {
            File(root, "data.xp3").writeText("not an XP3 archive")
            val result = VisualNovelDetector().detect(root)
            assertEquals("kirikiri", result.engineId)
            assertEquals("DETECTED_UNSUPPORTED", result.compatibilityStatus)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun detectsSystemNnnSptWithoutClaimingFullCompatibility() {
        val root = Files.createTempDirectory("ramen-system-nnn-detect").toFile()
        try {
            File(root, "scenario.spt").writeBytes(createMinimalSptFixture())
            val result = VisualNovelDetector().detect(root)
            assertEquals("system-nnn-spt", result.engineId)
            assertEquals("PARSER_AVAILABLE", result.compatibilityStatus)
            assertTrue(result.evidence.contains("2 records across both indexed pools parsed"))
            assertTrue(result.evidence.contains("verified subset of commands"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun detectsUpdatedSystemNnnHeaderDigit() {
        val root = Files.createTempDirectory("ramen-system-nnn-header-detect").toFile()
        try {
            File(root, "scenario.spt").writeBytes(createMinimalSptFixture(headerVersion = 7))
            val result = VisualNovelDetector().detect(root)
            assertEquals("system-nnn-spt", result.engineId)
            assertEquals("PARSER_AVAILABLE", result.compatibilityStatus)
            assertTrue(result.evidence.contains("2 records across both indexed pools parsed"))
            assertTrue(result.evidence.contains("verified subset of commands"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun unknownContentStaysUnknown() {
        val root = Files.createTempDirectory("ramen-unknown-detect").toFile()
        try {
            File(root, "readme.txt").writeText("not an engine marker")
            val result = VisualNovelDetector().detect(root)
            assertEquals("unknown", result.engineId)
            assertEquals("UNKNOWN", result.compatibilityStatus)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun createEmptyXp3Archive(): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(XP3_MAGIC)
        writeLongLe(output, 19L)
        val indexOffset = output.size().toLong()
        output.write(0) // raw index block
        writeLongLe(output, 0L) // empty index chunk stream
        val bytes = output.toByteArray()
        putLongLe(bytes, 11, indexOffset)
        return bytes
    }

    private fun createMinimalSptFixture(headerVersion: Int = 0): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val header = ByteArray(0x100)
        putUInt32(header, 0x00, 20)
        putUInt32(header, 0x10, 1)
        putUInt32(header, 0x14, 0xC5BA)
        putUInt32(header, 0x18, 1)
        putUInt32(header, 0x1C, 0x167F2)
        putUInt32(header, 0x20, 0)
        putUInt32(header, 0x24, 0)
        putUInt32(header, 0x28, 0)
        putUInt32(header, 0x2C, 0)
        "SPTHEADER$headerVersion".toByteArray(Charsets.US_ASCII).copyInto(header, 0x30)
        output.write(header)

        writeUInt32(output, 0xC5BBL)
        writeAlignedRecord(output, "fixture")
        writeUInt32(output, 0x12345678L)
        writeUInt16(output, 1)
        writeUInt16(output, 0x6666)
        writeUInt16(output, 2)
        writeUInt16(output, 0x5555)
        writeUInt16(output, 1)
        writeUInt16(output, 0x4444)
        writeUInt32(output, 0x167F3L)
        writeAlignedRecord(output, "module")

        val raw = output.toByteArray()
        return ByteArray(raw.size) { index -> (raw[index].toInt() xor 0xFF).toByte() }
    }

    private fun writeAlignedRecord(output: java.io.ByteArrayOutputStream, value: String) {
        output.write(value.toByteArray(Charset.forName("Shift_JIS")))
        output.write(0)
        while (output.size() % 4 != 0) output.write(0)
    }

    private fun writeUInt32(output: java.io.ByteArrayOutputStream, value: Long) {
        repeat(4) { index -> output.write(((value ushr (index * 8)) and 0xFFL).toInt()) }
    }

    private fun writeUInt16(output: java.io.ByteArrayOutputStream, value: Int) {
        output.write(value and 0xFF)
        output.write((value ushr 8) and 0xFF)
    }

    private fun writeLongLe(output: ByteArrayOutputStream, value: Long) {
        repeat(8) { index -> output.write(((value ushr (index * 8)) and 0xFF).toInt()) }
    }

    private fun putLongLe(target: ByteArray, offset: Int, value: Long) {
        repeat(8) { index -> target[offset + index] = (value ushr (8 * index)).toByte() }
    }

    private fun putUInt32(target: ByteArray, offset: Int, value: Int) {
        repeat(4) { index -> target[offset + index] = (value ushr (8 * index)).toByte() }
    }

    companion object {
        private val XP3_MAGIC = byteArrayOf(
            0x58, 0x50, 0x33, 0x0D, 0x0A, 0x20, 0x0A, 0x1A, 0x8B.toByte(), 0x67, 0x01
        )
    }
}
