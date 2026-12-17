package io.github.helterfall.ramen.parser.yuris

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisYscdParserTest {
    @Test
    fun parsesCommandAndSystemVariableIndexes() {
        val bytes = ByteArrayOutputStream().also { output ->
            val data = DataOutputStream(output)
            data.writeBytes("YSCD")
            writeInt(data, 500)
            writeInt(data, 1)
            writeInt(data, 0)
            writeString(data, "GOSUB")
            data.writeByte(1)
            writeString(data, "PINT")
            data.write(byteArrayOf(1, 2, 3, 4))
            writeInt(data, 2)
            writeInt(data, 0)
            writeString(data, "_MENUCODE")
            data.writeByte(1); data.writeByte(0)
            writeString(data, "_PINT")
            data.writeByte(1); data.writeByte(1); writeInt(data, 8)
            writeInt(data, 0)
            writeInt(data, 0)
            repeat(37) { writeString(data, "error" + it) }
            writeInt(data, 0)
            writeInt(data, 0)
            data.write(ByteArray(0x800))
        }.toByteArray()

        val table = YurisYscdParser().parse(bytes)
        assertEquals("GOSUB", table.commands.single().name)
        assertEquals("PINT", table.commands.single().parameters.single().name)
        assertEquals(0, table.systemVariables[0].index)
        assertEquals("_MENUCODE", table.systemVariables[0].name)
        assertEquals(listOf(8L), table.systemVariables[1].dimensions)
    }

    @Test
    fun rejectsNonzeroPaddingAndHugeVariableDimensions() {
        val bytes = ByteArrayOutputStream().also { output ->
            val data = DataOutputStream(output)
            data.writeBytes("YSCD")
            writeInt(data, 500)
            writeInt(data, 0)
            writeInt(data, 1)
        }.toByteArray()
        assertTrue(runCatching { YurisYscdParser().parse(bytes) }.isFailure)
    }

    private fun writeString(data: DataOutputStream, value: String) {
        data.write(value.toByteArray(Charsets.US_ASCII))
        data.writeByte(0)
    }

    private fun writeInt(data: DataOutputStream, value: Int) {
        repeat(4) { shift -> data.writeByte((value ushr (shift * 8)) and 0xFF) }
    }
}
