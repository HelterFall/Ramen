package io.github.helterfall.ramen.importer

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class YurisDetectorStage2Test {
    @Test
    fun detectsStructurallyValidYscfConfiguration() {
        val root = Files.createTempDirectory("ramen-yuris-yscf").toFile()
        try {
            File(root, "yscfg.ybn").writeBytes(createYscf())

            val result = VisualNovelDetector().detect(root)

            assertEquals("yu-ris", result.engineId)
            assertEquals("PARSER_AVAILABLE", result.compatibilityStatus)
            assertEquals(true, result.evidence.contains("1280x720"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun detectsStructurallyValidYscmCommandTable() {
        val root = Files.createTempDirectory("ramen-yuris-yscm").toFile()
        try {
            File(root, "ysc.ybn").writeBytes(createYscm())

            val result = VisualNovelDetector().detect(root)

            assertEquals("yu-ris", result.engineId)
            assertEquals("PARSER_AVAILABLE", result.compatibilityStatus)
            assertEquals(true, result.evidence.contains("1 command definitions"))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun createYscf(): ByteArray {
        val bytes = ByteArray(78)
        val out = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        out.put("YSCF".toByteArray(Charsets.US_ASCII))
        out.putInt(494)
        out.putInt(0)
        out.putInt(1)
        out.putInt(1280)
        out.putInt(720)
        out.putInt(1)
        repeat(12) { out.put(0) }
        repeat(9) { out.putInt(0) }
        out.putShort(0)
        return bytes
    }

    private fun createYscm(): ByteArray = ByteArrayOutputStream().apply {
        write("YSCM".toByteArray(Charsets.US_ASCII))
        writeUInt32(494)
        writeUInt32(1)
        writeUInt32(0)
        writeCString("WORD")
        write(1)
        writeCString("TEXT")
        write(3)
        write(0)
        repeat(37) { writeCString("") }
        repeat(256) { write(0) }
    }.toByteArray()

    private fun ByteArrayOutputStream.writeCString(value: String) {
        write(value.toByteArray(Charsets.US_ASCII))
        write(0)
    }

    private fun ByteArrayOutputStream.writeUInt32(value: Long) {
        repeat(4) { index -> write(((value ushr (index * 8)) and 0xFFL).toInt()) }
    }
}
