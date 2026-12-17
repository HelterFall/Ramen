package io.github.helterfall.ramen.parser.yuris

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisYscfgParserTest {
    @Test
    fun parsesConfigurationFieldsAndCp932Caption() {
        val caption = "ゲーム".toByteArray(java.nio.charset.Charset.forName("windows-31j"))
        val bytes = ByteArray(78 + caption.size)
        val out = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        out.put("YSCF".toByteArray(Charsets.US_ASCII))
        out.putInt(494)
        out.putInt(0)
        out.putInt(1)
        out.putInt(1280)
        out.putInt(720)
        out.putInt(1)
        repeat(8) { out.put((it + 1).toByte()) }
        repeat(4) { out.put((it + 10).toByte()) }
        out.putInt(2)
        out.putInt(0)
        out.putInt(1)
        out.putInt(1)
        out.putInt(1)
        out.putInt(0)
        out.putInt(1)
        out.putInt(2)
        out.putInt(0)
        out.putShort(caption.size.toShort())
        out.put(caption)

        val parsed = YurisYscfgParser().parse(bytes)

        assertEquals(494L, parsed.version)
        assertEquals(1280L, parsed.screenWidth)
        assertEquals(720L, parsed.screenHeight)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8), parsed.imageTypeSlots)
        assertEquals(listOf(10, 11, 12, 13), parsed.soundTypeSlots)
        assertEquals("ゲーム", parsed.caption)
        assertEquals(2L, parsed.threadCount)
    }

    @Test
    fun rejectsNonzeroPaddingAndOutOfRangeCaptionLength() {
        val invalidPadding = validConfig().also { bytes ->
            bytes[8] = 1
        }
        assertTrue(runCatching { YurisYscfgParser().parse(invalidPadding) }.exceptionOrNull() is java.io.IOException)

        val invalidCaption = validConfig().also { bytes ->
            bytes[76] = 0x7F
            bytes[77] = 0x7F
        }
        assertTrue(runCatching { YurisYscfgParser().parse(invalidCaption) }.exceptionOrNull() is java.io.IOException)
    }

    private fun validConfig(): ByteArray {
        val bytes = ByteArray(78)
        val out = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        out.put("YSCF".toByteArray(Charsets.US_ASCII))
        out.putInt(494)
        out.putInt(0)
        out.putInt(1)
        out.putInt(800)
        out.putInt(600)
        out.putInt(1)
        repeat(12) { out.put(0) }
        repeat(9) { out.putInt(0) }
        out.putShort(0)
        return bytes
    }

}
