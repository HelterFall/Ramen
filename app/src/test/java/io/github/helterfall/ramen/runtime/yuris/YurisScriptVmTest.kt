package io.github.helterfall.ramen.runtime.yuris

import io.github.helterfall.ramen.parser.yuris.YurisAssignmentOperator
import io.github.helterfall.ramen.parser.yuris.YurisCommandKind
import io.github.helterfall.ramen.parser.yuris.YurisExpressionInstruction
import io.github.helterfall.ramen.parser.yuris.YurisOperandType
import io.github.helterfall.ramen.parser.yuris.YurisYstbInstruction
import io.github.helterfall.ramen.parser.yuris.YurisYstbOperand
import io.github.helterfall.ramen.parser.yuris.YurisYstbProgram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisScriptVmTest {
    @Test
    fun executesIfElseAndSkipsInactiveBranch() {
        val program = program(
            command(0, "IF", listOf(number(1))),
            command(1, "WORD", listOf(text("active"))),
            command(2, "ELSE"),
            command(3, "WORD", listOf(text("inactive"))),
            command(4, "IFEND"),
            command(5, "END")
        )
        val vm = YurisScriptVm(program, YurisVariableStore())
        val event = vm.runUntilEvent()
        assertEquals("active", (event as YurisRuntimeEvent.ShowText).text)
        assertEquals(YurisRuntimeEvent.Finished, vm.runUntilEvent())
    }


    @Test
    fun skipsMovieWhenMpeg1PlaybackIsUnavailableAndContinuesScenario() {
        val program = program(
            command(0, "MOVIE", listOf(operand("FILE", text = "pac/OP.mpg"))),
            command(1, "WORD", listOf(text("after movie"))),
            command(2, "END")
        )
        val vm = YurisScriptVm(program, YurisVariableStore())

        assertEquals("after movie", (vm.runUntilEvent() as YurisRuntimeEvent.ShowText).text)
        assertEquals(YurisRuntimeEvent.Finished, vm.runUntilEvent())
    }

    @Test
    fun executesCountedLoop() {
        val program = program(
            command(0, "LOOP", listOf(number(3))),
            command(1, "WORD", listOf(text("tick"))),
            command(2, "LOOPEND"),
            command(3, "END")
        )
        val vm = YurisScriptVm(program, YurisVariableStore())
        assertEquals("tick", (vm.runUntilEvent() as YurisRuntimeEvent.ShowText).text)
        assertEquals("tick", (vm.runUntilEvent() as YurisRuntimeEvent.ShowText).text)
        assertEquals("tick", (vm.runUntilEvent() as YurisRuntimeEvent.ShowText).text)
        assertEquals(YurisRuntimeEvent.Finished, vm.runUntilEvent())
    }

    @Test
    fun resolvesGoAndGosubLabelsInCurrentScript() {
        val program = program(
            command(0, "GOSUB", listOf(text("helper"))),
            command(1, "END"),
            command(2, "WORD", listOf(text("subroutine"))),
            command(3, "RETURN")
        )
        val vm = YurisScriptVm(program, YurisVariableStore(), labels = mapOf("helper" to 2L))
        assertEquals("subroutine", (vm.runUntilEvent() as YurisRuntimeEvent.ShowText).text)
        assertEquals(YurisRuntimeEvent.Finished, vm.runUntilEvent())
    }

    @Test
    fun appliesNumericAndStringLetAssignments() {
        val variables = YurisVariableStore()
        variables.set(YurisVariableStore.NUMBER_TAG, 2, YurisValue.NumberValue(10.0))
        variables.set(YurisVariableStore.STRING_TAG, 3, YurisValue.StringValue("old"))
        val numeric = operand(
            "VALUE",
            expression = listOf(
                YurisExpressionInstruction(0x48, "PUSH_VARIABLE", byteArrayOf(0x40, 2, 0)),
                YurisExpressionInstruction(0x42, "PUSH_INT8", byteArrayOf(5))
            ),
            assignment = YurisAssignmentOperator.ADD
        )
        val string = operand(
            "VALUE",
            expression = listOf(
                YurisExpressionInstruction(0x48, "PUSH_VARIABLE", byteArrayOf(0x24, 3, 0)),
                YurisExpressionInstruction(0x4D, "PUSH_STRING", "\"next\"".toByteArray(Charsets.US_ASCII))
            )
        )
        val program = program(
            command(0, "LET", listOf(numeric)),
            command(1, "LET", listOf(string)),
            command(2, "END")
        )
        assertEquals(YurisRuntimeEvent.Finished, YurisScriptVm(program, variables).runUntilEvent())
        assertEquals(15.0, variables.get(YurisVariableStore.NUMBER_TAG, 2).asNumber(), 0.0)
        assertEquals("next", variables.get(YurisVariableStore.STRING_TAG, 3).asString())
    }

    @Test
    fun snapshotRestoresProgramCounterAndVariables() {
        val program = program(command(0, "WORD", listOf(text("one"))), command(1, "END"))
        val variables = YurisVariableStore()
        variables.set(YurisVariableStore.NUMBER_TAG, 2, YurisValue.NumberValue(42.0))
        val original = YurisScriptVm(program, variables)
        val snapshot = original.snapshot()
        val restoredVariables = YurisVariableStore()
        val restored = YurisScriptVm(program, restoredVariables)
        restored.restore(snapshot)
        assertEquals(42.0, restoredVariables.get(YurisVariableStore.NUMBER_TAG, 2).asNumber(), 0.0)
    }

    private fun program(vararg commands: YurisYstbInstruction) =
        YurisYstbProgram(300, 0, commands.toList())

    private fun command(index: Int, name: String, operands: List<YurisYstbOperand> = emptyList()) =
        YurisYstbInstruction(index, index.toLong(), index, name, YurisCommandKind.OTHER, 0, operands, index.toLong())

    private fun text(value: String) = operand("TEXT", text = value)
    private fun number(value: Int): YurisYstbOperand {
        val raw = byteArrayOf(value.toByte())
        return operand("COUNT", expression = listOf(YurisExpressionInstruction(0x42, "PUSH_INT8", raw)))
    }
    private fun operand(
        name: String,
        text: String? = null,
        expression: List<YurisExpressionInstruction> = emptyList(),
        assignment: YurisAssignmentOperator = YurisAssignmentOperator.SET
    ) = YurisYstbOperand(
        index = 0,
        parameterId = 0,
        parameterName = name,
        type = if (text == null) YurisOperandType.INTEGER else YurisOperandType.STRING,
        assignment = assignment,
        rawBytes = ByteArray(0),
        textValue = text,
        expression = expression
    )
}
