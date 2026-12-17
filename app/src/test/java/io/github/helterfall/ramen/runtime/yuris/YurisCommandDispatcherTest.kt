package io.github.helterfall.ramen.runtime.yuris

import io.github.helterfall.ramen.parser.yuris.YurisAssignmentOperator
import io.github.helterfall.ramen.parser.yuris.YurisCommandKind
import io.github.helterfall.ramen.parser.yuris.YurisExpressionInstruction
import io.github.helterfall.ramen.parser.yuris.YurisOperandType
import io.github.helterfall.ramen.parser.yuris.YurisYstbInstruction
import io.github.helterfall.ramen.parser.yuris.YurisYstbOperand
import org.junit.Assert.assertEquals
import org.junit.Test

class YurisCommandDispatcherTest {
    @Test
    fun cgCommandCarriesLayerGeometryAndOpacity() {
        val dispatcher = YurisCommandDispatcher(YurisVariableStore())
        val event = dispatcher.dispatch(
            command(
                "CG",
                text("ID", "BG"),
                text("FILE", "background.png"),
                number("X", 24),
                number("Y", 12),
                number("Z", 5),
                number("A", 128),
                number("SX", 800),
                number("SY", 600)
            )
        ) as YurisRuntimeEvent.ShowImage
        assertEquals("BG", event.layer)
        assertEquals("background.png", event.fileName)
        assertEquals(24.0, event.x, 0.0)
        assertEquals(12.0, event.y, 0.0)
        assertEquals(5, event.z)
        assertEquals(128, event.opacity)
        assertEquals(800, event.width)
        assertEquals(600, event.height)
    }

    @Test
    fun menuItemsBecomeInteractiveChoiceEvents() {
        val dispatcher = YurisCommandDispatcher(YurisVariableStore())
        dispatcher.dispatch(command("MENU", text("ID", "M0"), text("NAME", "Continue"), number("CODE", 42)))
        val choices = dispatcher.dispatch(command("MENUACT", text("ID", "M0"))) as YurisRuntimeEvent.ShowChoices
        assertEquals("M0", choices.menuId)
        assertEquals(1, choices.options.size)
        assertEquals("Continue", choices.options.single().label)
        assertEquals(42, choices.options.single().code)
    }

    private fun command(name: String, vararg operands: YurisYstbOperand) =
        YurisYstbInstruction(0, 0, 0, name, YurisCommandKind.OTHER, 0, operands.toList())

    private fun text(name: String, value: String) = YurisYstbOperand(
        index = 0, parameterId = 0, parameterName = name, type = YurisOperandType.STRING,
        assignment = YurisAssignmentOperator.SET, rawBytes = byteArrayOf(),
        textValue = value, expression = emptyList()
    )

    private fun number(name: String, value: Int): YurisYstbOperand {
        val expression = when {
            value in Byte.MIN_VALUE..Byte.MAX_VALUE ->
                YurisExpressionInstruction(0x42, "PUSH_INT8", byteArrayOf(value.toByte()))
            value in Short.MIN_VALUE..Short.MAX_VALUE ->
                YurisExpressionInstruction(
                    0x57,
                    "PUSH_INT16",
                    byteArrayOf(value.toByte(), (value shr 8).toByte())
                )
            else -> YurisExpressionInstruction(
                0x49,
                "PUSH_INT32",
                ByteArray(4) { index -> (value ushr (index * 8)).toByte() }
            )
        }
        return YurisYstbOperand(
            index = 0, parameterId = 0, parameterName = name, type = YurisOperandType.INTEGER,
            assignment = YurisAssignmentOperator.SET, rawBytes = byteArrayOf(), textValue = null,
            expression = listOf(expression)
        )
    }
}
