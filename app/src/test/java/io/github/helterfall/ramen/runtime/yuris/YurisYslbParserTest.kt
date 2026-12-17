package io.github.helterfall.ramen.runtime.yuris

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class YurisYslbParserTest {
    @Test
    fun parsesLabelPositionAndScriptId() {
        val bytes = ByteArrayOutputStream().also { output ->
            val data = DataOutputStream(output)
            data.writeBytes("YSLB")
            writeLeInt(data, 300)
            writeLeInt(data, 1)
            repeat(256) { writeLeInt(data, 0) }
            val name = "SYSTEM_START".toByteArray(Charsets.US_ASCII)
            data.writeByte(name.size)
            data.write(name)
            writeLeInt(data, 0x12345678)
            writeLeInt(data, 4)
            writeLeShort(data, 2)
            data.writeByte(0)
            data.writeByte(0)
        }.toByteArray()

        val table = YurisYslbParser().parse(bytes)
        assertEquals(300L, table.version)
        assertEquals(1, table.labels.size)
        assertEquals("SYSTEM_START", table.labels.single().name)
        assertEquals(4L, table.labels.single().codePosition)
        assertEquals(2, table.labels.single().scriptId)
    }

    private fun writeLeShort(data: DataOutputStream, value: Int) {
        data.writeByte(value and 0xFF)
        data.writeByte((value ushr 8) and 0xFF)
    }

    private fun writeLeInt(data: DataOutputStream, value: Int) {
        repeat(4) { shift -> data.writeByte((value ushr (shift * 8)) and 0xFF) }
    }
}
