package io.github.helterfall.ramen.parser.yuris

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class YurisYstdParserTest {
    @Test
    fun parsesProjectWideVariableAndTextCounts() {
        val bytes = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .put("YSTD".toByteArray(Charsets.US_ASCII))
            .putInt(500)
            .putInt(12_345)
            .putInt(987)
            .array()

        val result = YurisYstdParser().parse(bytes)
        assertEquals(500L, result.version)
        assertEquals(12_345L, result.variableCount)
        assertEquals(987L, result.textCount)
    }

    @Test
    fun rejectsWrongMagicTruncatedAndUntrustedLargeCounts() {
        val valid = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .put("YSTD".toByteArray(Charsets.US_ASCII))
            .putInt(500).putInt(12).putInt(8).array()
        val wrongMagic = valid.copyOf().also { it[0] = 'X'.code.toByte() }
        assertThrows(java.io.IOException::class.java) { YurisYstdParser().parse(wrongMagic) }
        assertThrows(java.io.IOException::class.java) { YurisYstdParser().parse(valid.copyOf(12)) }
        assertThrows(java.io.IOException::class.java) {
            YurisYstdParser(maxVariableCount = 10).parse(valid)
        }
    }
}
