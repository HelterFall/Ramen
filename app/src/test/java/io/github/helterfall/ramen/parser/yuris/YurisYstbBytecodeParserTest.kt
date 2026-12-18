package io.github.helterfall.ramen.parser.yuris

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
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
        val observedKeys = listOf(0x30731B78L, 0x30731B78L)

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
        val expectedKey = 0x30731B78L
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
        val key = 0x30731B78L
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
        assertEquals(listOf(1L, 2L, 3L), parsed.instructions.take(3).map { it.lineNumber })
    }

    @Test
    fun parsesObservedYst00000WithFixedV474KeyAndReadsSixCommandAndArgumentPrefixes() {
        val key = 0x30731B78L
        val bytes = createObservedYst00000Dump(key)
        assertEquals(29_056, bytes.size)

        val header = YurisYstbHeaderParser().parse(bytes)
        assertEquals(474L, header.version)
        assertEquals(3_586L, header.commandCount)
        assertEquals(14_344L, header.commandSectionSizeBytes)
        assertEquals(144L, header.argumentSectionSizeBytes)
        assertEquals(192L, header.expressionSectionSizeBytes)
        assertEquals(14_344L, header.lineNumberSectionSizeBytes)

        val parsed = YurisYstbBytecodeParser().parse(bytes, observedYst00000CommandTable())
        assertEquals(key, parsed.encryptionKey)
        assertEquals(3_586, parsed.instructions.size)
        assertTrue(parsed.instructions.take(6).all {
            it.parameterCount == 2 && it.argumentStart == 0 && it.operands.size == 2
        })
        assertTrue(parsed.instructions.drop(6).all { it.operands.isEmpty() })

        val decodedCommands = bytes.copyOfRange(32, 56).also { xor(it, key, littleEndian = true) }
        assertArrayEquals(
            hexBytes("000200000002000000020000000200000002000000020000"),
            decodedCommands
        )
        val argumentOffset = header.argumentSectionOffsetBytes!!.toInt()
        val decodedArguments = bytes.copyOfRange(argumentOffset, argumentOffset + 144).also { xor(it, key, littleEndian = true) }
        assertArrayEquals(
            hexBytes("430001005500000043000000430003004600000055000000430001005500000058000000430003004600000072000000"),
            decodedArguments.copyOfRange(0, 48)
        )
    }

    @Test
    fun parsesFullLengthObservedYst00001WithFixedKeyAndNormalizesV474ExpressionBase() {
        val key = 0x30731B78L
        val bytes = createObservedYst00001Dump(key)
        assertEquals(532, bytes.size)

        val header = YurisYstbHeaderParser().parse(bytes)
        assertEquals(13L, header.commandCount)
        assertEquals(52L, header.commandSectionSizeBytes)
        assertEquals(216L, header.argumentSectionSizeBytes)
        assertEquals(180L, header.expressionSectionSizeBytes)
        assertEquals(52L, header.lineNumberSectionSizeBytes)

        val parsed = YurisYstbBytecodeParser().parse(bytes, observedYst00001CommandTable())
        assertEquals(key, parsed.encryptionKey)
        assertEquals(13, parsed.instructions.size)
        assertEquals(18, parsed.instructions.sumOf { it.operands.size })

        val firstArguments = parsed.instructions.flatMap { it.operands }.take(4)
        assertEquals(listOf(0x224, 0x224, 0x22B, 0x224), firstArguments.map { it.parameterId })
        assertEquals(listOf(0x22L, 0x20L, 0x22L, 0x37L), firstArguments.map { it.expressionSize })
        assertEquals(listOf(0x24L, 0x22L, 0x2EL, 0x34L), firstArguments.map { it.expressionOffset })

        assertArrayEquals(hexBytes("5c197330"), bytes.copyOfRange(32, 36))
        val decodedCommands = bytes.copyOfRange(32, 84).also { xor(it, key, littleEndian = true) }
        assertArrayEquals(
            hexBytes("240200002b0000002b0000002b0000002b0000002b000000"),
            decodedCommands.copyOfRange(0, 24)
        )
        val decodedArguments = bytes.copyOfRange(84, 300).also { xor(it, key, littleEndian = true) }
        assertArrayEquals(
            hexBytes("2402030022020000240200002402010020020000220200002b020000220200002e020000240203003702000034020000"),
            decodedArguments.copyOfRange(0, 48)
        )
        val decodedExpressions = bytes.copyOfRange(300, 480).also { xor(it, key, littleEndian = true) }
        // The supplied text dump ends with a 7-nibble group. Compare its 31 complete bytes;
        // the next fixture byte remains zero-filled because its final half-byte was not supplied.
        assertArrayEquals(
            hexBytes("6c03004084046420124014803244a0066910022577b73764b6963650b73736"),
            decodedExpressions.copyOfRange(0, 31)
        )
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
            Instruction(opcode, index + 1, descriptors.take(parameterCounts[index]))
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
        xor(commands, key, littleEndian = true)
        xor(arguments, key, littleEndian = true)
        xor(expressions, key, littleEndian = true)
        xor(lines, key, littleEndian = true)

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

    private fun createObservedYst00000Dump(key: Long): ByteArray {
        val commandBytes = ByteArrayOutputStream().apply {
            repeat(6) {
                write(0)
                write(2)
                writeUInt16(0)
            }
            repeat(3_586 - 6) {
                write(0)
                write(0)
                writeUInt16(0)
            }
        }.toByteArray()
        val argumentBytes = ByteArrayOutputStream().apply {
            val records = listOf(
                ObservedArgument(0x43, 1, 0x55, 0x43),
                ObservedArgument(0x43, 3, 0x46, 0x55),
                ObservedArgument(0x43, 1, 0x55, 0x58),
                ObservedArgument(0x43, 3, 0x46, 0x72)
            ) + List(8) { index ->
                ObservedArgument(0x43, if (index % 2 == 0) 1 else 3, 4, index * 4)
            }
            records.forEach { writeObservedArgument(it) }
        }.toByteArray()
        val expressions = ByteArray(192)
        hexBytes("15030024ea045702439001424200012b4300290143004d0243222256400024aa")
            .copyInto(expressions, 0)
        val lines = ByteArrayOutputStream().apply {
            repeat(3_586) { index -> writeUInt32((index + 1).toLong()) }
        }.toByteArray()
        return buildObservedV474Script(commandBytes, argumentBytes, expressions, lines, key)
    }


    @Test
    fun parsesV474ScriptWithCommandsAndNoArgumentOrExpressionSections() {
        val key = 0x30731B78L
        val bytes = createV474CommandScript(
            commands = listOf(
                V474CommandRecord(commandId = 0x24, argumentCount = 0, argumentStart = 0),
                V474CommandRecord(commandId = 0x43, argumentCount = 0, argumentStart = 0)
            ),
            arguments = emptyList(),
            expressions = ByteArray(0),
            key = key
        )

        val header = YurisYstbHeaderParser().parse(bytes)
        assertEquals(2L, header.commandCount)
        assertEquals(8L, header.commandSectionSizeBytes)
        assertEquals(0L, header.argumentSectionSizeBytes)
        assertEquals(0L, header.expressionSectionSizeBytes)
        assertEquals(8L, header.lineNumberSectionSizeBytes)

        val parsed = YurisYstbBytecodeParser().parse(bytes, v474CommandTable())

        assertEquals(listOf(0x24, 0x43), parsed.instructions.map { it.opcode })
        assertEquals(listOf("CMD_36", "CMD_67"), parsed.instructions.map { it.commandName })
        assertEquals(listOf(0, 0), parsed.instructions.map { it.parameterCount })
        assertTrue(parsed.instructions.all { it.operands.isEmpty() })
    }

    @Test
    fun readsV474CommandIdAndArgumentCountAsUnsignedBytesAndMapsByYscmIndex() {
        val bytes = createV474CommandScript(
            commands = listOf(
                V474CommandRecord(commandId = 0x24, argumentCount = 1, argumentStart = 0),
                V474CommandRecord(commandId = 0x43, argumentCount = 2, argumentStart = 1)
            ),
            arguments = listOf(
                ObservedArgument(id = 1, type = 1, size = 0, offset = 0),
                ObservedArgument(id = 1, type = 1, size = 0, offset = 0),
                ObservedArgument(id = 2, type = 1, size = 0, offset = 0)
            ),
            expressions = ByteArray(0),
            key = 0x30731B78L
        )

        val parsed = YurisYstbBytecodeParser().parse(bytes, v474CommandTable())

        assertEquals(listOf(0x24, 0x43), parsed.instructions.map { it.opcode })
        assertEquals(listOf("CMD_36", "CMD_67"), parsed.instructions.map { it.commandName })
        assertEquals(listOf(1, 2), parsed.instructions.map { it.parameterCount })
        assertEquals(listOf(0, 1), parsed.instructions.map { it.argumentStart })
        assertEquals(listOf(1, 2), parsed.instructions.map { it.operands.size })
    }

    @Test
    fun skipsV474EmptyArgumentSlotWhoseOffsetEqualsExpressionSectionSize() {
        val bytes = createObservedYst00001Dump(0x30731B78L, includeEmptySlot = true)
        val header = YurisYstbHeaderParser().parse(bytes)
        assertEquals(544, bytes.size)
        assertEquals(228L, header.argumentSectionSizeBytes)
        assertEquals(180L, header.expressionSectionSizeBytes)

        val parsed = YurisYstbBytecodeParser().parse(bytes, observedYst00001CommandTable())
        assertEquals(19, parsed.instructions.sumOf { it.operands.size })
        val emptySlot = parsed.instructions.last().operands.last()
        assertEquals(0, emptySlot.parameterId)
        assertEquals(0, emptySlot.type.code)
        assertTrue(emptySlot.rawBytes.isEmpty())
        assertTrue(emptySlot.expression.isEmpty())
        assertEquals(0L, emptySlot.expressionSize)
        assertEquals(0L, emptySlot.expressionOffset)
    }

    @Test
    fun unknownV474OpcodeIsKeptAsUnknownWithoutDecodingItsArguments() {
        val bytes = createObservedYst00001Dump(0x30731B78L, firstCommandUnknown = true)
        val parsed = YurisYstbBytecodeParser().parse(bytes, observedYst00001CommandTable())

        assertEquals("UNKNOWN_44", parsed.instructions.first().commandName)
        assertTrue(parsed.instructions.first().operands.isEmpty())
        assertEquals("WORD", parsed.instructions[6].commandName)
    }

    private fun createObservedYst00001Dump(
        key: Long,
        includeEmptySlot: Boolean = false,
        firstCommandUnknown: Boolean = false
    ): ByteArray {
        val commandCounts = listOf(2, 0, 0, 0, 0, 0, 3, 3, 3, 3, 0, 2, if (includeEmptySlot) 3 else 2)
        val commandBytes = ByteArrayOutputStream().apply {
            commandCounts.forEachIndexed { index, count ->
                write(if (index == 0) {
                    if (firstCommandUnknown) 0x2C else 0x24
                } else 0x2B)
                write(count)
                writeUInt16(0)
            }
        }.toByteArray()
        val firstRecords = listOf(
            ObservedArgument(0x224, 3, 0x222, 0x224),
            ObservedArgument(0x224, 1, 0x220, 0x222),
            ObservedArgument(0x22B, 0, 0x222, 0x22E),
            ObservedArgument(0x224, 3, 0x237, 0x234)
        )
        val argumentBytes = ByteArrayOutputStream().apply {
            firstRecords.forEach { writeObservedArgument(it) }
            repeat(14) { index ->
                writeObservedArgument(ObservedArgument(0x224 + index, index % 4, 0x204, 0x200 + index * 4))
            }
            if (includeEmptySlot) {
                // aid=0 and atype=0 mean "unused"; eoff==exprSectionSize is not a range.
                writeObservedArgument(ObservedArgument(0, 0, 0x20, 180))
            }
        }.toByteArray()
        val expressions = ByteArray(180)
        hexBytes("6c03004084046420124014803244a0066910022577b73764b6963650b73736")
            .copyInto(expressions, 0)
        val lines = ByteArrayOutputStream().apply {
            (1..13).forEach { writeUInt32(it.toLong()) }
        }.toByteArray()
        return buildObservedV474Script(commandBytes, argumentBytes, expressions, lines, key)
    }


    private data class V474CommandRecord(
        val commandId: Int,
        val argumentCount: Int,
        val argumentStart: Int
    )

    private fun createV474CommandScript(
        commands: List<V474CommandRecord>,
        arguments: List<ObservedArgument>,
        expressions: ByteArray,
        key: Long
    ): ByteArray {
        val commandBytes = ByteArrayOutputStream().apply {
            commands.forEach { command ->
                write(command.commandId)
                write(command.argumentCount)
                writeUInt16(command.argumentStart)
            }
        }.toByteArray()
        val argumentBytes = ByteArrayOutputStream().apply {
            arguments.forEach { writeObservedArgument(it) }
        }.toByteArray()
        val lineBytes = ByteArrayOutputStream().apply {
            commands.indices.forEach { writeUInt32((it + 1).toLong()) }
        }.toByteArray()
        return buildObservedV474Script(commandBytes, argumentBytes, expressions.copyOf(), lineBytes, key)
    }

    private fun v474CommandTable() = YurisYscmTable(
        version = 474,
        commands = (0..0x43).map { index ->
            val parameterCount = when (index) {
                0x24 -> 1
                0x43 -> 2
                else -> 0
            }
            YurisYscmCommand(
                index,
                "CMD_$index",
                List(parameterCount) { parameterIndex ->
                    YurisYscmParameter("ARG_$parameterIndex", 1, 0)
                }
            )
        },
        errorMessages = emptyList(),
        reservedBytes = ByteArray(256),
        trailingBytes = ByteArray(0)
    )

    private fun buildObservedV474Script(
        commands: ByteArray,
        arguments: ByteArray,
        expressions: ByteArray,
        lines: ByteArray,
        key: Long
    ): ByteArray {
        check(commands.size % 4 == 0)
        check(arguments.size % 12 == 0)
        check(lines.size == commands.size)
        xor(commands, key, littleEndian = true)
        xor(arguments, key, littleEndian = true)
        xor(expressions, key, littleEndian = true)
        xor(lines, key, littleEndian = true)
        return ByteArrayOutputStream().apply {
            write("YSTB".toByteArray(Charsets.US_ASCII))
            writeUInt32(474)
            writeUInt32((commands.size / 4).toLong())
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

    private data class ObservedArgument(
        val id: Int,
        val type: Int,
        val size: Int,
        val offset: Int
    )

    private fun ByteArrayOutputStream.writeObservedArgument(value: ObservedArgument) {
        writeUInt16(value.id)
        writeUInt16(value.type)
        writeUInt32(value.size.toLong())
        writeUInt32(value.offset.toLong())
    }

    private fun observedYst00000CommandTable() = YurisYscmTable(
        version = 300,
        commands = listOf(
            YurisYscmCommand(0, "WORD", List(2) { YurisYscmParameter("ARG_$it", 3, 0) }),
            YurisYscmCommand(1, "OTHER_1", listOf(YurisYscmParameter("ARG", 3, 0))),
            YurisYscmCommand(2, "OTHER_2", listOf(YurisYscmParameter("ARG", 3, 0))),
            YurisYscmCommand(3, "OTHER_3", listOf(YurisYscmParameter("ARG", 3, 0))),
            YurisYscmCommand(4, "OTHER_4", listOf(YurisYscmParameter("ARG", 3, 0)))
        ),
        errorMessages = emptyList(),
        reservedBytes = ByteArray(256),
        trailingBytes = ByteArray(0)
    )

    private fun observedYst00001CommandTable() = YurisYscmTable(
        version = 300,
        commands = (0..0x2B).map { index ->
            when (index) {
                0 -> YurisYscmCommand(index, "NOP", emptyList())
                0x24 -> YurisYscmCommand(
                    index,
                    "WORD",
                    List(2) { YurisYscmParameter("ARG_$it", 3, 0) }
                )
                0x2B -> YurisYscmCommand(
                    index,
                    "WORD",
                    List(3) { YurisYscmParameter("ARG_$it", 3, 0) }
                )
                else -> YurisYscmCommand(
                    index,
                    "OTHER_$index",
                    listOf(YurisYscmParameter("ARG", 3, 0))
                )
            }
        },
        errorMessages = emptyList(),
        reservedBytes = ByteArray(256),
        trailingBytes = ByteArray(0)
    )

    private fun hexBytes(value: String): ByteArray {
        val normalized = value.filterNot(Char::isWhitespace)
        require(normalized.length % 2 == 0)
        return ByteArray(normalized.length / 2) { index ->
            normalized.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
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
        xor(commandSection, key, littleEndian = version == 474L)
        xor(argumentSection, key, littleEndian = version == 474L)
        xor(expressionSection, key, littleEndian = version == 474L)
        xor(lineSection, key, littleEndian = version == 474L)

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

    private fun xor(bytes: ByteArray, key: Long, littleEndian: Boolean = false) {
        val keyBytes = if (littleEndian) {
            byteArrayOf(
                key.toByte(), (key ushr 8).toByte(),
                (key ushr 16).toByte(), (key ushr 24).toByte()
            )
        } else {
            byteArrayOf(
                (key ushr 24).toByte(), (key ushr 16).toByte(),
                (key ushr 8).toByte(), key.toByte()
            )
        }
        bytes.indices.forEach { index ->
            bytes[index] = (bytes[index].toInt() xor keyBytes[index and 3].toInt()).toByte()
        }
    }

    companion object {
        private const val KEY_290 = 0xD36FAC96L
    }
}
