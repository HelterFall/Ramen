package io.github.helterfall.ramen.runtime.yuris

import io.github.helterfall.ramen.parser.yuris.YurisAssignmentOperator
import io.github.helterfall.ramen.parser.yuris.YurisCommandKind
import io.github.helterfall.ramen.parser.yuris.YurisOperandType
import io.github.helterfall.ramen.parser.yuris.YurisYstbInstruction
import io.github.helterfall.ramen.parser.yuris.YurisYstbOperand
import io.github.helterfall.ramen.parser.yuris.YurisYstbProgram
import org.junit.Assert.assertEquals
import org.junit.Test

class YurisProjectVmTest {
    @Test
    fun gosubCallsAnotherScriptAndReturnsToCaller() {
        val scripts = mapOf(
            0 to script(0, "main.yst", command(0, "GOSUB", textOperand("HELPER")), command(1, "WORD", textOperand("after")), command(2, "END")),
            1 to script(1, "helper.yst", command(0, "WORD", textOperand("subroutine")), command(1, "RETURN"))
        )
        val vm = YurisProjectVm(scripts, YurisVariableStore(), listOf(label("HELPER", 1, 0)), 0)
        assertEquals("subroutine", (vm.runUntilEvent() as YurisRuntimeEvent.ShowText).text)
        assertEquals(1, vm.currentScriptId)
        assertEquals("after", (vm.runUntilEvent() as YurisRuntimeEvent.ShowText).text)
        assertEquals(0, vm.currentScriptId)
        assertEquals(YurisRuntimeEvent.Finished, vm.runUntilEvent())
    }

    @Test
    fun goSwitchesScriptsWithoutPushingCallFrame() {
        val scripts = mapOf(
            0 to script(0, "main.yst", command(0, "GO", textOperand("SCENE")), command(1, "WORD", textOperand("unreachable"))),
            2 to script(2, "scene.yst", command(0, "WORD", textOperand("scene")), command(1, "END"))
        )
        val vm = YurisProjectVm(scripts, YurisVariableStore(), listOf(label("SCENE", 2, 0)), 0)
        assertEquals("scene", (vm.runUntilEvent() as YurisRuntimeEvent.ShowText).text)
        assertEquals(2, vm.currentScriptId)
        assertEquals(YurisRuntimeEvent.Finished, vm.runUntilEvent())
    }

    @Test
    fun snapshotRestoresCrossScriptCallStack() {
        val scripts = mapOf(
            0 to script(0, "main.yst", command(0, "GOSUB", textOperand("HELPER")), command(1, "END")),
            1 to script(1, "helper.yst", command(0, "WORD", textOperand("inside")), command(1, "RETURN"))
        )
        val labels = listOf(label("HELPER", 1, 0))
        val original = YurisProjectVm(scripts, YurisVariableStore(), labels, 0)
        original.step()
        val saved = original.snapshot()
        val restored = YurisProjectVm(scripts, YurisVariableStore(), labels, 0)
        restored.restore(saved)
        assertEquals(1, restored.currentScriptId)
        assertEquals("inside", (restored.runUntilEvent() as YurisRuntimeEvent.ShowText).text)
        assertEquals(YurisRuntimeEvent.Finished, restored.runUntilEvent())
    }

    private fun script(id: Int, path: String, vararg instructions: YurisYstbInstruction) =
        YurisProjectScript(id, path, YurisYstbProgram(300, 0, instructions.toList()))

    private fun command(index: Int, name: String, operand: YurisYstbOperand) =
        YurisYstbInstruction(index, index.toLong(), index, name, YurisCommandKind.OTHER, 0, listOf(operand), index.toLong())

    private fun textOperand(value: String) = YurisYstbOperand(
        index = 0, parameterId = 0, parameterName = "LABEL", type = YurisOperandType.STRING,
        assignment = YurisAssignmentOperator.SET, rawBytes = ByteArray(0), textValue = value, expression = emptyList()
    )

    private fun label(name: String, scriptId: Int, position: Long) =
        YurisLabel(name, name.hashCode().toLong() and 0xFFFF_FFFFL, position, scriptId, 0, 0)
}
