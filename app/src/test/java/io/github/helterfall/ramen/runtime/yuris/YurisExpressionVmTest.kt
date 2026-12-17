package io.github.helterfall.ramen.runtime.yuris

import io.github.helterfall.ramen.parser.yuris.YurisExpressionInstruction
import io.github.helterfall.ramen.parser.yuris.YurisVariableDefinition
import io.github.helterfall.ramen.parser.yuris.YurisVariableType
import io.github.helterfall.ramen.parser.yuris.YurisYsvrTable
import io.github.helterfall.ramen.parser.yuris.YurisYscdSystemVariable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisExpressionVmTest {
    @Test
    fun evaluatesIntegerArithmeticWithOperatorPrecedenceFromBytecodeOrder() {
        val variables = YurisVariableStore()
        val result = YurisExpressionVm(variables).evaluate(
            listOf(
                instruction(0x42, byteArrayOf(5)),
                instruction(0x57, byteArrayOf(7, 0)),
                instruction(0x2A),
                instruction(0x42, byteArrayOf(2)),
                instruction(0x2B)
            )
        )
        assertEquals(37.0, result.asNumber(), 0.0)
    }

    @Test
    fun concatenatesStringsAndConvertsValues() {
        val result = YurisExpressionVm(YurisVariableStore()).evaluate(
            listOf(
                instruction(0x4D, "\"hi\"".toByteArray(Charsets.US_ASCII)),
                instruction(0x42, byteArrayOf(7)),
                instruction(0x73),
                instruction(0x2B)
            )
        )
        assertEquals("hi7", result.asString())
    }

    @Test
    fun readsAndWritesTypedVariables() {
        val variables = YurisVariableStore()
        variables.set(YurisVariableStore.NUMBER_TAG, 12, YurisValue.NumberValue(8.0))
        variables.set(YurisVariableStore.STRING_TAG, 13, YurisValue.StringValue("text"))
        val vm = YurisExpressionVm(variables)
        val number = vm.evaluate(listOf(instruction(0x48, byteArrayOf(0x40, 12, 0))))
        val string = vm.evaluate(listOf(instruction(0x48, byteArrayOf(0x24, 13, 0))))
        assertEquals(8.0, number.asNumber(), 0.0)
        assertEquals("text", string.asString())
    }

    @Test
    fun setsSystemVariableByYscdNameAndOneBasedIndex() {
        val table = YurisYsvrTable(
            version = 500,
            variables = listOf(
                YurisVariableDefinition(
                    scope = 0,
                    scopeExtension = 0,
                    scriptId = 0,
                    variableId = 17,
                    type = YurisVariableType.INTEGER,
                    dimensions = listOf(3L),
                    initialInteger = 0L
                )
            )
        )
        val store = YurisVariableStore(
            table = table,
            activeScriptId = null,
            systemVariableIds = mapOf("@_PINT" to 17)
        )
        assertTrue(store.setSystemVariable("_PINT", 2, YurisValue.NumberValue(42.0)))
        assertEquals(42.0, store.get(YurisVariableStore.NUMBER_TAG, 17, listOf(1)).asNumber(), 0.0)
        assertTrue(!store.setSystemVariable("_MISSING", null, YurisValue.ZERO))
    }

    @Test
    fun createsSystemArraysFromYscdWhenYsvrDoesNotContainThem() {
        val store = YurisVariableStore(
            systemVariableIds = mapOf("_PINT" to 6),
            systemVariableDefinitions = listOf(
                YurisYscdSystemVariable(
                    index = 6,
                    name = "_PINT",
                    type = YurisVariableType.INTEGER.code,
                    dimensions = listOf(4L)
                )
            )
        )
        assertTrue(store.setSystemVariable("_PINT", 3, YurisValue.NumberValue(77.0)))
        assertEquals(77.0, store.get(YurisVariableStore.NUMBER_TAG, 6, listOf(2)).asNumber(), 0.0)
    }

    @Test
    fun rejectsDivisionByZero() {
        val error = runCatching {
            YurisExpressionVm(YurisVariableStore()).evaluate(
                listOf(
                    instruction(0x42, byteArrayOf(1)),
                    instruction(0x42, byteArrayOf(0)),
                    instruction(0x2F)
                )
            )
        }.exceptionOrNull()
        assertTrue(error is java.io.IOException)
    }

    @Test
    fun rejectsUnknownExpressionOpcodes() {
        val error = runCatching {
            YurisExpressionVm(YurisVariableStore()).evaluate(listOf(instruction(0xFE)))
        }.exceptionOrNull()
        assertTrue(error is UnsupportedOperationException)
    }

    private fun instruction(opcode: Int, bytes: ByteArray = ByteArray(0)) =
        YurisExpressionInstruction(opcode, "test", bytes)
}
