package io.github.helterfall.ramen.parser.yuris

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisYstbHeaderParserTest {
    private val parser = YurisYstbHeaderParser()

    @Test
    fun parsesLegacyHeaderAndHonorsExplicitExpressionOffset() {
        val bytes = ByteArray(42)
        putMagic(bytes)
        putUInt32(bytes, 4, 299)
        putUInt32(bytes, 8, 6)
        putUInt32(bytes, 12, 4)
        putUInt32(bytes, 16, 38)

        val parsed = parser.parse(bytes)

        assertEquals(YurisYstbLayout.LEGACY_COMMAND_STREAM, parsed.layout)
        assertEquals(299L, parsed.version)
        assertEquals(32L, parsed.commandSectionOffsetBytes)
        assertEquals(6L, parsed.commandSectionSizeBytes)
        assertEquals(38L, parsed.expressionSectionOffsetBytes)
        assertEquals(4L, parsed.expressionSectionSizeBytes)
        assertEquals(null, parsed.commandCount)
    }

    @Test
    fun parsesSplitTablesForVersion300AndChecksAllSectionBoundaries() {
        val commandCount = 2
        val commandSize = commandCount * 4
        val argumentSize = 12
        val expressionSize = 5
        val lineNumberSize = commandCount * 4
        val totalSize = 32 + commandSize + argumentSize + expressionSize + lineNumberSize
        val bytes = ByteArray(totalSize)
        putMagic(bytes)
        putUInt32(bytes, 4, 300)
        putUInt32(bytes, 8, commandCount.toLong())
        putUInt32(bytes, 12, commandSize.toLong())
        putUInt32(bytes, 16, argumentSize.toLong())
        putUInt32(bytes, 20, expressionSize.toLong())
        putUInt32(bytes, 24, lineNumberSize.toLong())

        val parsed = parser.parse(bytes)

        assertEquals(YurisYstbLayout.SPLIT_COMMAND_ARGUMENT_TABLES, parsed.layout)
        assertEquals(2L, parsed.commandCount)
        assertEquals(32L, parsed.commandSectionOffsetBytes)
        assertEquals(8L, parsed.commandSectionSizeBytes)
        assertEquals(40L, parsed.argumentSectionOffsetBytes)
        assertEquals(12L, parsed.argumentSectionSizeBytes)
        assertEquals(52L, parsed.expressionSectionOffsetBytes)
        assertEquals(5L, parsed.expressionSectionSizeBytes)
        assertEquals(57L, parsed.lineNumberSectionOffsetBytes)
        assertEquals(8L, parsed.lineNumberSectionSizeBytes)
        assertEquals(totalSize.toLong(), parsed.fileSizeBytes)
    }

    @Test
    fun rejectsSplitHeaderWhenCommandTableSizeDoesNotMatchCount() {
        val bytes = ByteArray(32)
        putMagic(bytes)
        putUInt32(bytes, 4, 300)
        putUInt32(bytes, 8, 2)
        putUInt32(bytes, 12, 4)
        putUInt32(bytes, 16, 12)
        putUInt32(bytes, 20, 0)
        putUInt32(bytes, 24, 8)

        val failure = runCatching { parser.parseHeader(bytes, 56L) }.exceptionOrNull()

        assertTrue(failure is java.io.IOException)
    }

    @Test
    fun rejectsUnknownMagicAndTruncatedLegacySections() {
        val wrongMagic = ByteArray(32)
        putUInt32(wrongMagic, 4, 299)
        assertTrue(runCatching { parser.parse(wrongMagic) }.exceptionOrNull() is java.io.IOException)

        val truncated = ByteArray(36)
        putMagic(truncated)
        putUInt32(truncated, 4, 299)
        putUInt32(truncated, 8, 8)
        putUInt32(truncated, 12, 4)
        putUInt32(truncated, 16, 40)
        assertTrue(runCatching { parser.parse(truncated) }.exceptionOrNull() is java.io.IOException)
    }

    private fun putMagic(target: ByteArray) {
        "YSTB".toByteArray(Charsets.US_ASCII).copyInto(target, 0)
    }

    private fun putUInt32(target: ByteArray, offset: Int, value: Long) {
        repeat(4) { index ->
            target[offset + index] = ((value ushr (index * 8)) and 0xFFL).toByte()
        }
    }
}
