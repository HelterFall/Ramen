package io.github.helterfall.ramen.runtime.kirikiri

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class KirikiriXp3ContentSourceTest {
    @Test
    fun readsRawEntryThroughTheSharedXp3Parser() {
        val script = "var answer = 42;".toByteArray(StandardCharsets.UTF_8)
        val archive = File.createTempFile("ramen-xp3-source-", ".xp3")
        try {
            archive.writeBytes(buildXp3("scripts/startup.tjs", script))
            KirikiriXp3ContentSource.openFile(archive).use { source ->
                assertEquals(1, source.index.entries.size)
                assertArrayEquals(script, source.readEntryBytes("Scripts\\STARTUP.TJS"))
                assertEquals(
                    "var answer = 42;",
                    source.readEntryText("scripts/startup.tjs")
                )
            }
        } finally {
            archive.delete()
        }
    }

    private fun buildXp3(name: String, payload: ByteArray): ByteArray {
        val dataOffset = XP3_HEADER_SIZE.toLong()
        val nameBytes = name.toByteArray(StandardCharsets.UTF_16LE)
        val info = ByteBuffer.allocate(22 + nameBytes.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0)
            .putLong(payload.size.toLong())
            .putLong(payload.size.toLong())
            .putShort((nameBytes.size / 2).toShort())
            .put(nameBytes)
            .array()
        val segment = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0)
            .putLong(dataOffset)
            .putLong(payload.size.toLong())
            .putLong(payload.size.toLong())
            .array()

        val fileChunk = chunk("info", info) + chunk("segm", segment)
        val indexChunks = chunk("File", fileChunk)
        val indexBlock = byteArrayOf(0) + littleLong(indexChunks.size.toLong()) + indexChunks
        val indexOffset = dataOffset + payload.size.toLong()

        return ByteArrayOutputStream().apply {
            write(XP3_MAGIC)
            write(littleLong(indexOffset))
            write(payload)
            write(indexBlock)
        }.toByteArray()
    }

    private fun chunk(tag: String, body: ByteArray): ByteArray =
        tag.toByteArray(StandardCharsets.US_ASCII) + littleLong(body.size.toLong()) + body

    private fun littleLong(value: Long): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()

    companion object {
        private const val XP3_HEADER_SIZE = 19
        private val XP3_MAGIC = byteArrayOf(
            0x58, 0x50, 0x33, 0x0D, 0x0A, 0x20, 0x0A, 0x1A,
            0x8B.toByte(), 0x67, 0x01
        )
    }
}
