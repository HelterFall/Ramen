package io.github.helterfall.ramen.parser.yuris

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisYstlParserTest {
    @Test
    fun parsesVersion477EntriesAndTextCounts() {
        val bytes = ByteArrayOutputStream().also { output ->
            val data = DataOutputStream(output)
            data.writeBytes("YSTL")
            writeInt(data, 477)
            writeInt(data, 2)
            entry(data, 4, "scenario/start.yst", 12, 8, 3)
            entry(data, 9, "scenario/empty.yst", -1, 0, 0)
        }.toByteArray()
        val table = YurisYstlParser().parse(bytes)
        assertEquals(477L, table.version)
        assertEquals("scenario/start.yst", table.script(4)?.sourcePath)
        assertEquals(3L, table.script(4)?.textCount)
        assertTrue(table.script(4)!!.hasCompiledScript)
        assertFalse(table.script(9)!!.hasCompiledScript)
    }

    @Test
    fun parsesV474ScriptListEntriesWithTextCountAndCorrectRecordBoundary() {
        val firstPath = "data\\script\\script_util.txt"
        val secondPath = "data\\script\\script_title.txt"
        assertEquals(27, firstPath.toByteArray(Charsets.US_ASCII).size)
        assertEquals(28, secondPath.toByteArray(Charsets.US_ASCII).size)
        val modificationTime = 0x0001F726FCAF0001L
        val bytes = ByteArrayOutputStream().also { output ->
            val data = DataOutputStream(output)
            data.writeBytes("YSTL")
            writeInt(data, 474)
            writeInt(data, 2)
            entry(data, 0, firstPath, 1, 128, 0, modificationTime)
            entry(data, 1, secondPath, 2, 64, 3)
        }.toByteArray()

        val table = YurisYstlParser().parse(bytes)
        assertEquals(474L, table.version)
        assertEquals(2, table.scripts.size)

        val first = table.script(0)!!
        assertEquals(firstPath, first.sourcePath)
        assertEquals(modificationTime, first.modificationTimeFileTime)
        assertEquals(1, first.variableCount)
        assertEquals(128L, first.labelCount)
        assertEquals(0L, first.textCount)

        val second = table.script(1)!!
        assertEquals(1, second.index)
        assertEquals(secondPath, second.sourcePath)
        assertEquals(3L, second.textCount)
    }

    @Test
    fun legacyEntriesDoNotHaveTextCount() {
        val bytes = ByteArrayOutputStream().also { output ->
            val data = DataOutputStream(output)
            data.writeBytes("YSTL")
            writeInt(data, 300)
            writeInt(data, 1)
            entry(data, 1, "start.yst", 2, 1, null)
        }.toByteArray()
        assertNull(YurisYstlParser().parse(bytes).scripts.single().textCount)
    }

    @Test
    fun rejectsDuplicateIndexesAndTruncatedInput() {
        val duplicate = ByteArrayOutputStream().also { output ->
            val data = DataOutputStream(output)
            data.writeBytes("YSTL")
            writeInt(data, 300)
            writeInt(data, 2)
            entry(data, 1, "a.yst", 0, 0, null)
            entry(data, 1, "b.yst", 0, 0, null)
        }.toByteArray()
        assertTrue(runCatching { YurisYstlParser().parse(duplicate) }.isFailure)
        assertTrue(runCatching { YurisYstlParser().parse(duplicate.copyOf(18)) }.isFailure)
    }

    private fun entry(
        data: DataOutputStream,
        index: Int,
        path: String,
        vars: Int,
        labels: Int,
        texts: Int?,
        modificationTime: Long = 0x0706050403020100L
    ) {
        val pathBytes = path.toByteArray(Charsets.US_ASCII)
        writeInt(data, index)
        writeInt(data, pathBytes.size)
        data.write(pathBytes)
        writeLong(data, modificationTime)
        writeInt(data, vars)
        writeInt(data, labels)
        texts?.let { writeInt(data, it) }
    }
    private fun writeInt(data: DataOutputStream, value: Int) {
        repeat(4) { shift -> data.writeByte((value ushr (shift * 8)) and 0xFF) }
    }
    private fun writeLong(data: DataOutputStream, value: Long) {
        repeat(8) { shift -> data.writeByte(((value ushr (shift * 8)) and 0xFFL).toInt() and 0xFF) }
    }
}
