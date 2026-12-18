package io.github.helterfall.ramen.parser.yuris

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisYscmParserTest {
    @Test
    fun parsesCommandAndParameterNamesByTheirStableIndices() {
        val bytes = ByteArrayOutputStream().apply {
            write("YSCM".toByteArray(Charsets.US_ASCII))
            writeUInt32(494)
            writeUInt32(2)
            writeUInt32(0)
            writeCString("WORD")
            write(1)
            writeCString("TEXT")
            write(3)
            write(0)
            writeCString("CG")
            write(2)
            writeCString("ID")
            write(1)
            write(0)
            writeCString("FILE")
            write(3)
            write(0)
            repeat(37) { writeCString("error_$it") }
            repeat(256) { write(0) }
        }.toByteArray()

        val parsed = YurisYscmParser().parse(bytes)

        assertEquals(494L, parsed.version)
        assertEquals(2, parsed.commands.size)
        assertEquals("WORD", parsed.command(0)?.name)
        assertEquals("TEXT", parsed.command(0)?.parameters?.single()?.name)
        assertEquals(3, parsed.command(0)?.parameters?.single()?.typeCode)
        assertEquals(listOf("ID", "FILE"), parsed.command(1)?.parameters?.map { it.name })
        assertEquals(37, parsed.errorMessages.size)
        assertEquals(256, parsed.reservedBytes.size)
    }

    @Test
    fun opcodeIdsResolveToTheMatchingYscmTableIndices() {
        val bytes = ByteArrayOutputStream().apply {
            write("YSCM".toByteArray(Charsets.US_ASCII))
            writeUInt32(474)
            writeUInt32(0x68)
            writeUInt32(0)
            repeat(0x68) { index ->
                writeCString("CMD_$index")
                write(0)
            }
            repeat(37) { writeCString("error_$it") }
            repeat(256) { write(0) }
        }.toByteArray()

        val parsed = YurisYscmParser().parse(bytes)

        assertEquals("CMD_0", parsed.command(0)?.name)
        assertEquals("CMD_36", parsed.command(0x24)?.name)
        assertEquals(0x24, parsed.command(0x24)?.index)
        assertEquals("CMD_67", parsed.command(0x43)?.name)
        assertEquals(0x43, parsed.command(0x43)?.index)
        assertEquals(104, parsed.commands.size)
    }

    @Test
    fun rejectsBadMagicAndTruncatedCommandMetadata() {
        assertTrue(
            runCatching { YurisYscmParser().parse(ByteArray(300)) }.exceptionOrNull() is java.io.IOException
        )
        val truncated = ByteArrayOutputStream().apply {
            write("YSCM".toByteArray(Charsets.US_ASCII))
            writeUInt32(494)
            writeUInt32(1)
            writeUInt32(0)
            write(0x41)
        }.toByteArray()
        assertTrue(
            runCatching { YurisYscmParser().parse(truncated) }.exceptionOrNull() is java.io.IOException
        )
    }

    private fun ByteArrayOutputStream.writeCString(value: String) {
        write(value.toByteArray(Charsets.US_ASCII))
        write(0)
    }

    private fun ByteArrayOutputStream.writeUInt32(value: Long) {
        repeat(4) { index -> write(((value ushr (index * 8)) and 0xFFL).toInt()) }
    }
}
