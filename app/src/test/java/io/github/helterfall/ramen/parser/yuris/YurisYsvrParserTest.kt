package io.github.helterfall.ramen.parser.yuris

import io.github.helterfall.ramen.runtime.yuris.YurisExpressionVm
import io.github.helterfall.ramen.runtime.yuris.YurisVariableStore
import io.github.helterfall.ramen.runtime.yuris.YurisValue
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Test

class YurisYsvrParserTest {
    @Test
    fun readsTypedVariablesAndDimensions() {
        val bytes = ByteArrayOutputStream().also { out ->
            val data = DataOutputStream(out)
            data.writeBytes("YSVR")
            writeLeInt(data, 500)
            writeLeShort(data, 2)
            // Global integer array, 2 x 3, initial value 42.
            data.writeByte(1); data.writeByte(1)
            writeLeShort(data, 0); writeLeShort(data, 12)
            data.writeByte(1); data.writeByte(2)
            writeLeInt(data, 2); writeLeInt(data, 3)
            writeLeLong(data, 42)
            // Global string with initial expression PUSH_STRING("hello").
            data.writeByte(1); data.writeByte(1)
            writeLeShort(data, 0); writeLeShort(data, 14)
            data.writeByte(3); data.writeByte(0)
            val payload = "\"hello\"".toByteArray(Charsets.US_ASCII)
            val expression = byteArrayOf(0x4D, payload.size.toByte(), 0) + payload
            writeLeShort(data, expression.size); data.write(expression)
        }.toByteArray()

        val table = YurisYsvrParser().parse(bytes)
        assertEquals(500L, table.version)
        assertEquals(2, table.variables.size)
        assertEquals(listOf(2L, 3L), table.variables[0].dimensions)
        assertEquals(42L, table.variables[0].initialInteger)
        val store = YurisVariableStore(table)
        assertEquals(42.0, store.get(YurisVariableStore.NUMBER_TAG, 12, listOf(0, 0)).asNumber(), 0.0)
        assertEquals("hello", store.get(YurisVariableStore.STRING_TAG, 14).asString())
    }

    @Test
    fun readsVersion490CommercialPre481RecordLayoutWithoutScopeExtension() {
        val bytes = ByteArrayOutputStream().also { out ->
            val data = DataOutputStream(out)
            data.writeBytes("YSVR")
            writeLeInt(data, 490)
            writeLeShort(data, 1)
            data.writeByte(0) // Legacy system scope.
            writeLeShort(data, 0)
            writeLeShort(data, 9)
            data.writeByte(0) // NONE
            data.writeByte(0) // no dimensions
        }.toByteArray()

        val table = YurisYsvrParser().parse(bytes)

        assertEquals(490L, table.version)
        assertEquals(1, table.variables.size)
        assertEquals(0, table.variables.single().scope)
        assertEquals(null, table.variables.single().scopeExtension)
        assertEquals(9, table.variables.single().variableId)
    }

    @Test
    fun rejectsOutOfRangeArrayDimensions() {
        val bytes = ByteArrayOutputStream().also { out ->
            val data = DataOutputStream(out)
            data.writeBytes("YSVR")
            writeLeInt(data, 500)
            writeLeShort(data, 1)
            data.writeByte(1); data.writeByte(1)
            writeLeShort(data, 0); writeLeShort(data, 1)
            data.writeByte(1); data.writeByte(1)
            writeLeInt(data, Int.MAX_VALUE)
            writeLeLong(data, 1)
        }.toByteArray()
        assertEquals(true, runCatching { YurisYsvrParser(maxArrayElements = 64).parse(bytes) }.isFailure)
    }

    private fun writeLeShort(data: DataOutputStream, value: Int) {
        data.writeByte(value and 0xFF)
        data.writeByte((value ushr 8) and 0xFF)
    }
    private fun writeLeInt(data: DataOutputStream, value: Int) {
        repeat(4) { shift -> data.writeByte((value ushr (shift * 8)) and 0xFF) }
    }
    private fun writeLeLong(data: DataOutputStream, value: Long) {
        repeat(8) { shift -> data.writeByte((value ushr (shift * 8)).toInt() and 0xFF) }
    }
}
