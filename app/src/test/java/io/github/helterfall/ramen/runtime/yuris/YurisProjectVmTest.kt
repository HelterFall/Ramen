package io.github.helterfall.ramen.runtime.yuris

import io.github.helterfall.ramen.parser.yuris.YurisAssignmentOperator
import io.github.helterfall.ramen.parser.yuris.YurisCommandKind
import io.github.helterfall.ramen.parser.yuris.YurisOperandType
import io.github.helterfall.ramen.parser.yuris.YurisYstbInstruction
import io.github.helterfall.ramen.parser.yuris.YurisYstbOperand
import io.github.helterfall.ramen.parser.yuris.YurisYstbProgram
import io.github.helterfall.ramen.parser.yuris.YurisYsvrTable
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
        assertEquals("helper.yst", vm.lastExecutedScriptSourcePath)
        assertEquals("helper.ystb", vm.lastExecutedScriptCompiledFileName)
        assertEquals("after", (vm.runUntilEvent() as YurisRuntimeEvent.ShowText).text)
        assertEquals(0, vm.currentScriptId)
        assertEquals("main.yst", vm.lastExecutedScriptSourcePath)
        assertEquals("main.ystb", vm.lastExecutedScriptCompiledFileName)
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

    @Test
    fun gosubAndReturnTransferTypedSystemParameters() {
        val variables = YurisVariableStore(
            table = YurisYsvrTable(
                version = 500,
                variables = listOf(
                    systemArrayDefinition(4),
                    systemArrayDefinition(8)
                )
            ),
            activeScriptId = null,
            systemVariableIds = mapOf("_PINT" to 4, "_RINT" to 8)
        )
        val scripts = mapOf(
            0 to script(
                0,
                "main.yst",
                command(0, "GOSUB", textOperand("LABEL", "HELPER"), numberOperand("PINT1", 41)),
                command(1, "END")
            ),
            1 to script(
                1,
                "helper.yst",
                command(0, "RETURN", numberOperand("RINT1", 42))
            )
        )
        val vm = YurisProjectVm(scripts, variables, listOf(label("HELPER", 1, 0)), 0)
        vm.step()
        assertEquals(41.0, variables.get(YurisVariableStore.NUMBER_TAG, 4, listOf(0)).asNumber(), 0.0)
        vm.step()
        assertEquals(42.0, variables.get(YurisVariableStore.NUMBER_TAG, 8, listOf(0)).asNumber(), 0.0)
        assertEquals(0, vm.currentScriptId)
    }

    @Test
    fun goLoadsTargetScriptOnlyWhenTransitionIsExecutedAndCachesIt() {
        val main = script(
            0,
            "main.yst",
            command(0, "GO", textOperand("SCENE")),
            command(1, "WORD", textOperand("unreachable"))
        )
        val target = script(
            2,
            "scene.yst",
            command(0, "WORD", textOperand("scene")),
            command(1, "END")
        )
        var loadCount = 0
        val vm = YurisProjectVm(
            scripts = mapOf(0 to main),
            variables = YurisVariableStore(),
            labels = listOf(label("SCENE", 2, 0)),
            entryScriptId = 0,
            scriptLoader = { scriptId ->
                if (scriptId == 2) {
                    loadCount++
                    target
                } else {
                    null
                }
            }
        )

        assertEquals(0, loadCount)
        assertEquals("scene", (vm.runUntilEvent() as YurisRuntimeEvent.ShowText).text)
        assertEquals(1, loadCount)
        assertEquals(2, vm.currentScriptId)
        assertEquals(YurisRuntimeEvent.Finished, vm.runUntilEvent())
        assertEquals(1, loadCount)
    }

    @Test
    fun unknownYscmCommandIsLoggedAndSkippedWithoutStoppingExecution() {
        val unknown = command(0, "UNKNOWN_254").copy(opcode = 0xFE, lineNumber = 27)
        val main = script(
            0,
            "main.yst",
            unknown,
            command(1, "WORD", textOperand("continued")),
            command(2, "END")
        )
        var loggedScriptId: Int? = null
        var loggedOpcode: Int? = null
        var loggedLine: Long? = null
        val vm = YurisProjectVm(
            scripts = mapOf(0 to main),
            variables = YurisVariableStore(),
            labels = emptyList(),
            entryScriptId = 0,
            onUnknownCommand = { scriptId, instruction ->
                loggedScriptId = scriptId
                loggedOpcode = instruction.opcode
                loggedLine = instruction.lineNumber
            }
        )

        assertEquals("continued", (vm.runUntilEvent() as YurisRuntimeEvent.ShowText).text)
        assertEquals(0, loggedScriptId)
        assertEquals(0xFE, loggedOpcode)
        assertEquals(27L, loggedLine)
        assertEquals(YurisRuntimeEvent.Finished, vm.runUntilEvent())
    }

    private fun script(id: Int, path: String, vararg instructions: YurisYstbInstruction) =
        YurisProjectScript(
            id,
            path,
            YurisYstbProgram(300, 0, instructions.toList()),
            compiledFileName = path.substringBeforeLast('.') + ".ystb"
        )

    private fun command(index: Int, name: String, vararg operands: YurisYstbOperand) =
        YurisYstbInstruction(index, index.toLong(), index, name, YurisCommandKind.OTHER, 0, operands.toList(), index.toLong())

    private fun textOperand(value: String) = textOperand("LABEL", value)

    private fun textOperand(name: String, value: String) = YurisYstbOperand(
        index = 0, parameterId = 0, parameterName = name, type = YurisOperandType.STRING,
        assignment = YurisAssignmentOperator.SET, rawBytes = ByteArray(0), textValue = value, expression = emptyList()
    )

    private fun numberOperand(name: String, value: Int) = YurisYstbOperand(
        index = 0, parameterId = 0, parameterName = name, type = YurisOperandType.INTEGER,
        assignment = YurisAssignmentOperator.SET, rawBytes = ByteArray(0), textValue = null,
        expression = listOf(io.github.helterfall.ramen.parser.yuris.YurisExpressionInstruction(0x42, "PUSH_INT8", byteArrayOf(value.toByte())))
    )

    private fun systemArrayDefinition(id: Int) =
        io.github.helterfall.ramen.parser.yuris.YurisVariableDefinition(
            scope = 0,
            scopeExtension = 0,
            scriptId = 0,
            variableId = id,
            type = io.github.helterfall.ramen.parser.yuris.YurisVariableType.INTEGER,
            dimensions = listOf(8L),
            initialInteger = 0L
        )

    private fun label(name: String, scriptId: Int, position: Long) =
        YurisLabel(name, name.hashCode().toLong() and 0xFFFF_FFFFL, position, scriptId, 0, 0)
}
