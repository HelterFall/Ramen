package io.github.helterfall.ramen.parser.yuris

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisYstbBytecodeParserTest {
    @Test
    fun parsesTextImagesBranchesCallsAndSoundFromSplitTables() {
        val yscm = commandTable()
        val programBytes = createSplitScript()
        val parsed = YurisYstbBytecodeParser().parse(programBytes, yscm)

        assertEquals(300L, parsed.version)
        assertEquals(5, parsed.instructions.size)
        assertEquals(YurisCommandKind.TEXT, parsed.instructions[0].kind)
        assertEquals("Hello", parsed.instructions[0].operands.single().textValue)
        assertEquals("TEXT", parsed.instructions[0].operands.single().parameterName)
        assertEquals(YurisCommandKind.IMAGE, parsed.instructions[1].kind)
        assertEquals("FILE", parsed.instructions[1].operands.first().parameterName)
        assertEquals(YurisCommandKind.CONDITIONAL, parsed.instructions[2].kind)
        assertEquals(3, parsed.instructions[2].operands.size)
        assertEquals(YurisCommandKind.CALL, parsed.instructions[3].kind)
        assertEquals(YurisCommandKind.AUDIO, parsed.instructions[4].kind)
        assertEquals("PUSH_STRING", parsed.instructions[4].operands[1].expression.single().mnemonic)
    }

    @Test
    fun detectsCommercialVersion490SplitTableXorKeyFromLineNumbers() {
        val customKey = 0x12AB34CDL
        val bytes = createSplitScript(version = 490, key = customKey)

        val parsed = YurisYstbBytecodeParser().parse(bytes, commandTable())

        assertEquals(490L, parsed.version)
        assertEquals(customKey, parsed.encryptionKey)
        assertEquals("Hello", parsed.instructions.first().operands.single().textValue)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), parsed.instructions.map { it.lineNumber })
    }

    @Test
    fun detectsBothObservedPerScriptVersion474XorKeys() {
        val observedKeys = listOf(0x00B19733L, 0x5C197330L)

        observedKeys.forEach { expectedKey ->
            val bytes = createSplitScript(version = 474, key = expectedKey)
            val parsed = YurisYstbBytecodeParser().parse(bytes, commandTable())

            assertEquals(474L, parsed.version)
            assertEquals(expectedKey, parsed.encryptionKey)
            assertEquals("Hello", parsed.instructions.first().operands.single().textValue)
            assertEquals(listOf(1L, 2L, 3L, 4L, 5L), parsed.instructions.map { it.lineNumber })
        }
    }

    @Test
    fun parsesSecondObservedVersion474ScriptWithItsOwnXorKey() {
        // Reproduces the observed yst00001.ybn v474 key and split-section layout.
        // The original game dump is not stored in this repository.
        val expectedKey = 0x5C197330L
        val bytes = createSplitScript(version = 474, key = expectedKey)

        val parsed = YurisYstbBytecodeParser().parse(bytes, commandTable())

        assertEquals(expectedKey, parsed.encryptionKey)
        assertEquals(5, parsed.instructions.size)
        assertEquals(YurisCommandKind.TEXT, parsed.instructions.first().kind)
        assertEquals("Hello", parsed.instructions.first().operands.single().textValue)
        assertEquals(YurisCommandKind.AUDIO, parsed.instructions.last().kind)
    }

    @Test
    fun parsesObservedVersion474LayoutWithEighteenTwelveByteArgumentRecords() {
        val key = 0x5C197330L
        val bytes = createObservedV474LayoutScript(key)
        assertEquals(532, bytes.size)

        val header = YurisYstbHeaderParser().parse(bytes)
        assertEquals(13L, header.commandCount)
        assertEquals(52L, header.commandSectionSizeBytes)
        assertEquals(216L, header.argumentSectionSizeBytes)
        assertEquals(180L, header.expressionSectionSizeBytes)
        assertEquals(52L, header.lineNumberSectionSizeBytes)

        val parsed = YurisYstbBytecodeParser().parse(bytes, commandTable())
        assertEquals(474L, parsed.version)
        assertEquals(key, parsed.encryptionKey)
        assertEquals(13, parsed.instructions.size)
        assertEquals(18, parsed.instructions.sumOf { it.operands.size })
        assertEquals("Hello", parsed.instructions.first().operands.single().textValue)
        assertEquals(listOf(0x222L, 0x22CL, 0x22DL), parsed.instructions.take(3).map { it.lineNumber })
    }

    @Test
    fun parsesLegacyInlineCommandStreamAndWordText() {
        val yscm = YurisYscmTable(
            version = 200,
            commands = listOf(YurisYscmCommand(0, "WORD", listOf(YurisYscmParameter("TEXT", 3, 0)))),
            errorMessages = emptyList(),
            reservedBytes = ByteArray(0),
            trailingBytes = ByteArray(0)
        )
        val commands = ByteArrayOutputStream().apply {
            write(0) // WORD opcode
            write(1) // one descriptor
            writeUInt32(7) // source line
            writeDescriptor(id = 0, type = 3, assignment = 0, size = 2, offset = 0)
        }.toByteArray()
        val expression = "Hi".toByteArray(Charsets.US_ASCII)
        xor(commands, 0x07B4024AL)
        xor(expression, 0x07B4024AL)

        val bytes = ByteArrayOutputStream().apply {
            write("YSTB".toByteArray(Charsets.US_ASCII))
            writeUInt32(200)
            writeUInt32(commands.size.toLong())
            writeUInt32(expression.size.toLong())
            writeUInt32(32L + commands.size)
            writeUInt32(0)
            writeUInt32(0)
            writeUInt32(0)
            write(commands)
            write(expression)
        }.toByteArray()

        val parsed = YurisYstbBytecodeParser().parse(bytes, yscm)

        assertEquals(1, parsed.instructions.size)
        assertEquals(7L, parsed.instructions.single().lineNumber)
        assertEquals("Hi", parsed.instructions.single().operands.single().textValue)
    }

    @Test
    fun rejectsOperandExpressionRangesOutsideExpressionSection() {
        val invalid = createSplitScript().also { bytes ->
            // The first argument descriptor is after the command table and points past the expression blob.
            val argsOffset = 32 + 5 * 4
            val sizeOffset = argsOffset + 4
            val farOffset = 0x7FFFFFFF
            repeat(4) { index ->
                bytes[sizeOffset + 4 + index] = ((farOffset ushr (index * 8)) and 0xFF).toByte()
            }
            // The sections are encrypted; corrupting the encrypted descriptor still yields a bounded failure.
        }
        assertTrue(runCatching {
            YurisYstbBytecodeParser().parse(invalid, commandTable())
        }.exceptionOrNull() is java.io.IOException)
    }

    private fun createObservedV474LayoutScript(key: Long): ByteArray {
        val opcodes = listOf(0, 1, 2, 3, 4, 0, 1, 2, 3, 4, 0, 0, 0)
        val parameterCounts = listOf(1, 2, 3, 1, 2, 1, 2, 3, 1, 2, 0, 0, 0)
        val instructions = opcodes.mapIndexed { index, opcode ->
            val descriptors = when (opcode) {
                0 -> listOf(Descriptor(0, 3, 0, 5, 0))
                1 -> listOf(
                    Descriptor(0, 3, 0, 4, 8),
                    Descriptor(1, 1, 0, 4, 8)
                )
                2 -> listOf(
                    Descriptor(0, 1, 0, 4, 8),
                    Descriptor(1, 1, 0, 0, 0),
                    Descriptor(2, 1, 0, 0, 0)
                )
                3 -> listOf(Descriptor(0, 3, 0, 4, 8))
                4 -> listOf(
                    Descriptor(0, 1, 0, 4, 8),
                    Descriptor(1, 3, 0, 4, 8)
                )
                else -> emptyList()
            }
            val line = when (index) {
                0 -> 0x222
                1 -> 0x22C
                else -> 0x22D + index - 2
            }
            Instruction(opcode, line, descriptors.take(parameterCounts[index]))
        }

        val commandBytes = ByteArrayOutputStream()
        val argumentBytes = ByteArrayOutputStream()
        instructions.forEach { instruction ->
            commandBytes.write(instruction.opcode)
            commandBytes.write(instruction.operands.size)
            commandBytes.writeUInt16(0)
            instruction.operands.forEach { descriptor ->
                argumentBytes.writeDescriptor(
                    descriptor.id, descriptor.type, descriptor.assignment,
                    descriptor.size, descriptor.offset
                )
            }
        }

        val expressions = ByteArray(180)
        "Hello".toByteArray(Charsets.US_ASCII).copyInto(expressions, 0)
        byteArrayOf(0x42, 0x01, 0x00, 0x07).copyInto(expressions, 8)
        val lineBytes = ByteArrayOutputStream().apply {
            instructions.forEach { writeUInt32(it.line.toLong()) }
        }

        val commands = commandBytes.toByteArray()
        val arguments = argumentBytes.toByteArray()
        val lines = lineBytes.toByteArray()
        check(commands.size == 52)
        check(arguments.size == 216)
        check(expressions.size == 180)
        check(lines.size == 52)
        xor(commands, key)
        xor(arguments, key)
        xor(expressions, key)
        xor(lines, key)

        return ByteArrayOutputStream().apply {
            write("YSTB".toByteArray(Charsets.US_ASCII))
            writeUInt32(474)
            writeUInt32(instructions.size.toLong())
            writeUInt32(commands.size.toLong())
            writeUInt32(arguments.size.toLong())
            writeUInt32(expressions.size.toLong())
            writeUInt32(lines.size.toLong())
            writeUInt32(0)
            write(commands)
            write(arguments)
            write(expressions)
            write(lines)
        }.toByteArray()
    }

    private fun commandTable() = YurisYscmTable(
        version = 300,
        commands = listOf(
            YurisYscmCommand(0, "WORD", listOf(YurisYscmParameter("TEXT", 3, 0))),
            YurisYscmCommand(1, "CG", listOf(
                YurisYscmParameter("FILE", 3, 0),
                YurisYscmParameter("ID", 1, 0)
            )),
            YurisYscmCommand(2, "IF", listOf(
                YurisYscmParameter("COND", 1, 0),
                YurisYscmParameter("ELSE", 1, 0),
                YurisYscmParameter("END", 1, 0)
            )),
            YurisYscmCommand(3, "GOSUB", listOf(YurisYscmParameter("LABEL", 3, 0))),
            YurisYscmCommand(4, "SOUND", listOf(
                YurisYscmParameter("ID", 1, 0),
                YurisYscmParameter("FILE", 3, 0)
            ))
        ),
        errorMessages = emptyList(),
        reservedBytes = ByteArray(256),
        trailingBytes = ByteArray(0)
    )

    private data class Descriptor(
        val id: Int,
        val type: Int,
        val assignment: Int,
        val size: Int,
        val offset: Int
    )

    private data class Instruction(
        val opcode: Int,
        val line: Int,
        val operands: List<Descriptor>
    )

    private fun createSplitScript(version: Long = 300L, key: Long = KEY_290): ByteArray {
        val expressions = ByteArrayOutputStream()
        fun expression(bytes: ByteArray): Descriptor {
            val offset = expressions.size()
            expressions.write(bytes)
            return Descriptor(0, 1, 0, bytes.size, offset)
        }
        val wordOffset = expressions.size()
        expressions.write("Hello".toByteArray(Charsets.US_ASCII))
        val word = Descriptor(0, 3, 0, 5, wordOffset)
        val scalar = byteArrayOf(0x42, 0x01, 0x00, 0x07)
        val fileExpr = expression(scalar)
        val idExpr = expression(byteArrayOf(0x49, 0x04, 0x00, 1, 0, 0, 0))
        val condition = expression(scalar)
        val label = expression(byteArrayOf(0x4D, 0x02, 0x00, 'L'.code.toByte(), '1'.code.toByte()))
        val soundId = expression(scalar)
        val soundFileOffset = expressions.size()
        val soundExpression = byteArrayOf(
            0x4D, 0x0A, 0x00, 0x22,
            'p'.code.toByte(), 'l'.code.toByte(), 'a'.code.toByte(), 'y'.code.toByte(),
            '.'.code.toByte(), 'o'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(),
            0x22
        )
        expressions.write(soundExpression)
        val soundFile = Descriptor(1, 3, 0, soundExpression.size, soundFileOffset)

        val instructions = listOf(
            Instruction(0, 1, listOf(word)),
            Instruction(1, 2, listOf(fileExpr.copy(id = 0, type = 3), idExpr.copy(id = 1))),
            Instruction(2, 3, listOf(condition, Descriptor(1, 1, 0, 0, 0), Descriptor(2, 1, 0, 0, 0))),
            Instruction(3, 4, listOf(label)),
            Instruction(4, 5, listOf(soundId.copy(id = 0), soundFile))
        )

        val commandBytes = ByteArrayOutputStream()
        val descriptorBytes = ByteArrayOutputStream()
        instructions.forEach { instruction ->
            commandBytes.write(instruction.opcode)
            commandBytes.write(instruction.operands.size)
            commandBytes.writeUInt16(0)
            instruction.operands.forEach { descriptor ->
                descriptorBytes.writeDescriptor(
                    descriptor.id, descriptor.type, descriptor.assignment,
                    descriptor.size, descriptor.offset
                )
            }
        }
        val lineBytes = ByteArrayOutputStream().apply {
            instructions.forEach { writeUInt32(it.line.toLong()) }
        }
        val commandSection = commandBytes.toByteArray()
        val argumentSection = descriptorBytes.toByteArray()
        val expressionSection = expressions.toByteArray()
        val lineSection = lineBytes.toByteArray()
        xor(commandSection, key)
        xor(argumentSection, key)
        xor(expressionSection, key)
        xor(lineSection, key)

        return ByteArrayOutputStream().apply {
            write("YSTB".toByteArray(Charsets.US_ASCII))
            writeUInt32(version)
            writeUInt32(instructions.size.toLong())
            writeUInt32(commandSection.size.toLong())
            writeUInt32(argumentSection.size.toLong())
            writeUInt32(expressionSection.size.toLong())
            writeUInt32(lineSection.size.toLong())
            writeUInt32(0)
            write(commandSection)
            write(argumentSection)
            write(expressionSection)
            write(lineSection)
        }.toByteArray()
    }

    private fun ByteArrayOutputStream.writeDescriptor(
        id: Int,
        type: Int,
        assignment: Int,
        size: Int,
        offset: Int
    ) {
        writeUInt16(id)
        write(type)
        write(assignment)
        writeUInt32(size.toLong())
        writeUInt32(offset.toLong())
    }

    private fun ByteArrayOutputStream.writeUInt16(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeUInt32(value: Long) {
        repeat(4) { index -> write(((value ushr (index * 8)) and 0xFFL).toInt()) }
    }

    private fun xor(bytes: ByteArray, key: Long) {
        val keyBytes = byteArrayOf(
            (key ushr 24).toByte(), (key ushr 16).toByte(),
            (key ushr 8).toByte(), key.toByte()
        )
        bytes.indices.forEach { index ->
            bytes[index] = (bytes[index].toInt() xor keyBytes[index and 3].toInt()).toByte()
        }
    }

    companion object {
        private const val KEY_290 = 0xD36FAC96L
    }
}
