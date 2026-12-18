package io.github.helterfall.ramen.parser.yuris

import io.github.helterfall.ramen.inspection.ReadOnlyRandomAccessSource
import java.io.IOException
import java.nio.charset.Charset

enum class YurisCommandKind {
    TEXT,
    IMAGE,
    AUDIO,
    CONDITIONAL,
    LOOP,
    JUMP,
    CALL,
    RETURN,
    CONTROL,
    OTHER
}

enum class YurisOperandType(val code: Int) {
    UNKNOWN(0),
    INTEGER(1),
    FLOAT(2),
    STRING(3);

    companion object {
        fun fromCode(value: Int) = entries.firstOrNull { it.code == (value and 0x03) } ?: UNKNOWN
    }
}

enum class YurisAssignmentOperator(val code: Int, val symbol: String) {
    SET(0, "="),
    ADD(1, "+="),
    SUBTRACT(2, "-="),
    MULTIPLY(3, "*="),
    DIVIDE(4, "/="),
    MODULO(5, "%="),
    BIT_AND(6, "&="),
    BIT_OR(7, "|="),
    BIT_XOR(8, "^="),
    UNKNOWN(-1, "?=");

    companion object {
        fun fromCode(value: Int) = entries.firstOrNull { it.code == value } ?: UNKNOWN
    }
}

data class YurisExpressionInstruction(
    val opcode: Int,
    val mnemonic: String,
    val operandBytes: ByteArray
)

data class YurisYstbOperand(
    val index: Int,
    val parameterId: Int,
    val parameterName: String,
    val type: YurisOperandType,
    val assignment: YurisAssignmentOperator,
    val rawBytes: ByteArray,
    val textValue: String?,
    val expression: List<YurisExpressionInstruction>,
    val expressionSize: Long = rawBytes.size.toLong(),
    val expressionOffset: Long = 0L
)

data class YurisYstbInstruction(
    val index: Int,
    val lineNumber: Long,
    val opcode: Int,
    val commandName: String,
    val kind: YurisCommandKind,
    val parameterCount: Int,
    val operands: List<YurisYstbOperand>,
    val codePosition: Long = index.toLong(),
    val argumentStart: Int = 0
)

data class YurisYstbProgram(
    val version: Long,
    val encryptionKey: Long,
    val instructions: List<YurisYstbInstruction>
)

/**
 * Decodes public YSTB command/operand tables using command names and parameter metadata
 * supplied by the matching YSCM file. Expressions are kept as parsed VM instructions;
 * this class does not execute script code or evaluate expressions.
 */
class YurisYstbBytecodeParser(
    private val maxScriptBytes: Long = DEFAULT_MAX_SCRIPT_BYTES,
    private val maxInstructions: Int = DEFAULT_MAX_INSTRUCTIONS,
    private val charset: Charset = CP932
) {
    init {
        require(maxScriptBytes >= 32L)
        require(maxInstructions > 0)
    }

    @Throws(IOException::class)
    fun parse(
        source: ReadOnlyRandomAccessSource,
        yscm: YurisYscmTable,
        encryptionKeyOverride: Long? = null
    ): YurisYstbProgram {
        if (source.sizeBytes > maxScriptBytes || source.sizeBytes > Int.MAX_VALUE.toLong()) {
            throw IOException("The YSTB file exceeds the configured parser budget.")
        }
        val bytes = ByteArray(source.sizeBytes.toInt())
        source.readFullyAt(0L, bytes)
        return parse(bytes, yscm, encryptionKeyOverride)
    }

    @Throws(IOException::class)
    fun parse(
        bytes: ByteArray,
        yscm: YurisYscmTable,
        encryptionKeyOverride: Long? = null
    ): YurisYstbProgram {
        if (bytes.size.toLong() > maxScriptBytes) {
            throw IOException("The YSTB file exceeds the configured parser budget.")
        }
        val header = YurisYstbHeaderParser(maxInstructions.toLong()).parse(bytes)
        val key = encryptionKeyOverride ?: defaultKey(header.version)
        if (key !in 0L..UINT32_MASK) throw IOException("The YSTB XOR key must be an unsigned DWORD.")

        if (encryptionKeyOverride != null || header.layout == YurisYstbLayout.LEGACY_COMMAND_STREAM) {
            return if (header.layout == YurisYstbLayout.SPLIT_COMMAND_ARGUMENT_TABLES) {
                parseSplitTables(bytes, header, yscm, key)
            } else {
                parseLegacyStream(bytes, header, yscm, key)
            }
        }

        if (header.version == VERSION_474) {
            val commandBytes = section(bytes, header.commandSectionOffsetBytes, header.commandSectionSizeBytes)
            val argumentOffset = header.argumentSectionOffsetBytes
                ?: throw IOException("The split YSTB argument table is missing.")
            val argumentBytes = section(bytes, argumentOffset, header.argumentSectionSizeBytes)
            val commandCount = header.commandCount?.toInt()
                ?: throw IOException("The split YSTB command count is missing.")
            // Some v474 service scripts contain commands but no argument or expression data.
            // There are no ranges to infer in that layout, so decode the command and line tables
            // directly instead of rejecting an otherwise valid zero-length pair.
            if (header.argumentSectionSizeBytes == 0L && header.expressionSectionSizeBytes == 0L) {
                return parseSplitTables(bytes, header, yscm, KEY_474)
            }
            val bias = listOf(VERSION_474_EXPRESSION_BASE_BIAS, 0L).firstOrNull { candidateBias ->
                hasPlausibleSplitMetadata(
                    rawCommands = commandBytes,
                    rawArguments = argumentBytes,
                    expressionSize = header.expressionSectionSizeBytes,
                    commandCount = commandCount,
                    yscm = yscm,
                    key = KEY_474,
                    expressionBaseBiasBytes = candidateBias,
                    version = header.version
                )
            } ?: throw IOException("The YSTB v474 argument and expression ranges are inconsistent.")
            return parseSplitTables(bytes, header, yscm, KEY_474, bias)
        }

        // Preserve the established key inference for non-v474 split-table versions.
        val publicProgram = runCatching { parseSplitTables(bytes, header, yscm, key) }
        val publicProgramIsPlausible = publicProgram.getOrNull()?.let { program ->
            hasPlausibleLineNumbers(program) && hasRecognizedCommands(program, yscm)
        } == true
        if (publicProgramIsPlausible) return publicProgram.getOrThrow()

        for (candidate in guessSplitEncryptionCandidates(bytes, header, yscm)) {
            val decoded = runCatching {
                parseSplitTables(bytes, header, yscm, candidate.key, candidate.expressionBaseBiasBytes)
            }.getOrNull() ?: continue
            if (hasPlausibleLineNumbers(decoded) && hasRecognizedCommands(decoded, yscm)) return decoded
        }
        return publicProgram.getOrElse {
            parseSplitTables(bytes, header, yscm, key)
        }
    }

    private data class SplitEncryptionCandidate(
        val key: Long,
        val expressionBaseBiasBytes: Long
    )

    private fun guessSplitEncryptionCandidates(
        source: ByteArray,
        header: YurisYstbHeader,
        yscm: YurisYscmTable
    ): List<SplitEncryptionCandidate> {
        val lineOffset = header.lineNumberSectionOffsetBytes ?: return emptyList()
        val argumentOffset = header.argumentSectionOffsetBytes ?: return emptyList()
        if (header.lineNumberSectionSizeBytes < 4L) return emptyList()

        val rawLines = section(source, lineOffset, header.lineNumberSectionSizeBytes)
        val rawArguments = section(source, argumentOffset, header.argumentSectionSizeBytes)
        val rawCommands = section(source, header.commandSectionOffsetBytes, header.commandSectionSizeBytes)
        // Line numbers are normally the best source for XOR byte 1, but a long
        // script may cross 0xFF and change that byte in the source line table.
        // Expression-size/offset fields provide a fallback that excludes argId/argType.
        val keyByteOneCandidates = linkedSetOf(
            mostFrequentEncryptedByte(rawLines, 1),
            mostFrequentEncryptedArgumentByte(rawArguments, 1)
        )
        // Split-table command records often carry reserved tail bytes. Keep line-table
        // modes as fallbacks for variants where those bytes contain command-specific data.
        val keyByteTwoCandidates = linkedSetOf(
            mostFrequentEncryptedByte(rawCommands, 2),
            mostFrequentEncryptedByte(rawLines, 2)
        )
        val keyByteThreeCandidates = linkedSetOf(
            mostFrequentEncryptedByte(rawCommands, 3),
            mostFrequentEncryptedByte(rawLines, 3)
        )
        val candidates = ArrayList<SplitEncryptionCandidate>()
        val commandCount = header.commandCount?.toInt() ?: return emptyList()
        val expressionBiases = if (header.version == VERSION_474) {
            listOf(0L, VERSION_474_EXPRESSION_BASE_BIAS)
        } else {
            listOf(0L)
        }

        for (keyByteOne in keyByteOneCandidates) {
            for (keyByteTwo in keyByteTwoCandidates) {
                for (keyByteThree in keyByteThreeCandidates) {
                    for (firstKeyByte in 0..0xFF) {
                        val candidateKey = (firstKeyByte.toLong() shl 24) or
                            (keyByteOne.toLong() shl 16) or
                            (keyByteTwo.toLong() shl 8) or
                            keyByteThree.toLong()
                        if (!hasPlausibleLineNumbers(rawLines, candidateKey, header.version)) continue

                        for (expressionBias in expressionBiases) {
                            if (hasPlausibleSplitMetadata(
                                    rawCommands = rawCommands,
                                    rawArguments = rawArguments,
                                    expressionSize = header.expressionSectionSizeBytes,
                                    commandCount = commandCount,
                                    yscm = yscm,
                                    key = candidateKey,
                                    expressionBaseBiasBytes = expressionBias,
                                    version = header.version
                                )
                            ) {
                                candidates += SplitEncryptionCandidate(candidateKey, expressionBias)
                            }
                        }
                    }
                }
            }
        }
        return candidates
    }

    private fun mostFrequentEncryptedByte(rawLines: ByteArray, byteIndex: Int): Int {
        val counts = IntArray(256)
        for (index in byteIndex until rawLines.size step 4) {
            counts[rawLines[index].toInt() and 0xFF]++
        }
        return counts.indices.maxByOrNull { counts[it] } ?: 0
    }

    private fun mostFrequentEncryptedArgumentByte(rawArguments: ByteArray, byteIndex: Int): Int {
        val counts = IntArray(256)
        var recordOffset = 0
        while (recordOffset <= rawArguments.size - ARGUMENT_DESCRIPTOR_BYTES) {
            val sizeByte = rawArguments[recordOffset + 4 + byteIndex].toInt() and 0xFF
            val offsetByte = rawArguments[recordOffset + 8 + byteIndex].toInt() and 0xFF
            counts[sizeByte]++
            counts[offsetByte]++
            recordOffset += ARGUMENT_DESCRIPTOR_BYTES
        }
        return counts.indices.maxByOrNull { counts[it] } ?: 0
    }

    private fun hasPlausibleSplitMetadata(
        rawCommands: ByteArray,
        rawArguments: ByteArray,
        expressionSize: Long,
        commandCount: Int,
        yscm: YurisYscmTable,
        key: Long,
        expressionBaseBiasBytes: Long,
        version: Long
    ): Boolean {
        val commands = rawCommands.copyOf()
        val arguments = rawArguments.copyOf()
        xorInPlace(commands, key, version)
        xorInPlace(arguments, key, version)

        var argumentCursor = 0
        repeat(commandCount) { instructionIndex ->
            val commandOffset = instructionIndex * COMMAND_RECORD_BYTES
            val opcode = commands[commandOffset].toInt() and 0xFF
            val definition = yscm.command(opcode)
            val parameterCount = commands[commandOffset + 1].toInt() and 0xFF
            if (definition == null) {
                // Unknown YSCM command: consume its descriptors to keep the shared
                // argument cursor aligned, but do not attempt to validate expressions.
                val descriptorBytes = parameterCount * ARGUMENT_DESCRIPTOR_BYTES
                if (argumentCursor > arguments.size - descriptorBytes) return false
                argumentCursor += descriptorBytes
            } else {
                if (definition.parameters.isNotEmpty() && parameterCount > definition.parameters.size) {
                    return false
                }

                repeat(parameterCount) { operandIndex ->
                    if (argumentCursor > arguments.size - ARGUMENT_DESCRIPTOR_BYTES) return false
                    val argumentId = readUInt16(arguments, argumentCursor)
                    val argumentType = readUInt16(arguments, argumentCursor + 2)
                    val emptySlot = argumentId == 0 && argumentType == 0
                    if (!emptySlot) {
                        val sizeRaw = readUInt32(arguments, argumentCursor + 4)
                        val offsetRaw = readUInt32(arguments, argumentCursor + 8)
                        val flowTargetMetadata = definition.name.uppercase() in setOf("IF", "ELSE", "LOOP") &&
                            operandIndex > 0
                        val size: Long
                        val offset: Long
                        if (flowTargetMetadata || sizeRaw == 0L) {
                            size = sizeRaw
                            offset = offsetRaw
                        } else {
                            if (sizeRaw < expressionBaseBiasBytes || offsetRaw < expressionBaseBiasBytes) {
                                return false
                            }
                            size = sizeRaw - expressionBaseBiasBytes
                            offset = offsetRaw - expressionBaseBiasBytes
                        }
                        if (!flowTargetMetadata && size > 0L &&
                            (offset > expressionSize || size > expressionSize - offset)
                        ) {
                            return false
                        }
                    }
                    argumentCursor += ARGUMENT_DESCRIPTOR_BYTES
                }
            }
        }
        return argumentCursor == arguments.size
    }

    private fun hasPlausibleLineNumbers(rawLines: ByteArray, key: Long, version: Long): Boolean {
        val count = rawLines.size / 4
        if (count == 0) return false
        val xorKeyBytes = toKeyBytes(key, version)
        var previous = -1L
        repeat(count) { index ->
            val offset = index * 4
            val line = ((rawLines[offset].toInt() xor xorKeyBytes[0].toInt()) and 0xFF).toLong() or
                (((rawLines[offset + 1].toInt() xor xorKeyBytes[1].toInt()) and 0xFF).toLong() shl 8) or
                (((rawLines[offset + 2].toInt() xor xorKeyBytes[2].toInt()) and 0xFF).toLong() shl 16) or
                (((rawLines[offset + 3].toInt() xor xorKeyBytes[3].toInt()) and 0xFF).toLong() shl 24)
            if (line > MAX_PLAUSIBLE_LINE_NUMBER || (index > 0 && line < previous)) return false
            previous = line
        }
        return true
    }

    private fun hasRecognizedCommands(program: YurisYstbProgram, yscm: YurisYscmTable): Boolean =
        program.instructions.isNotEmpty() && program.instructions.all { instruction ->
            yscm.command(instruction.opcode)?.name == instruction.commandName
        }

    private fun hasPlausibleLineNumbers(program: YurisYstbProgram): Boolean {
        val lines = program.instructions.map { it.lineNumber }
        if (lines.isEmpty() || lines.any { it > MAX_PLAUSIBLE_LINE_NUMBER }) return false
        return lines.zipWithNext().all { (previous, next) -> next >= previous }
    }

    private fun hasPlausibleSplitMetadata(
        rawCommands: ByteArray,
        rawArguments: ByteArray,
        expressionSize: Long,
        commandCount: Int,
        yscm: YurisYscmTable,
        key: Long,
        expressionBaseBiasBytes: Long
    ): Boolean {
        val commands = rawCommands.copyOf()
        val arguments = rawArguments.copyOf()
        xorInPlace(commands, key, VERSION_474)
        xorInPlace(arguments, key, VERSION_474)

        var argumentCursor = 0
        repeat(commandCount) { instructionIndex ->
            val commandOffset = instructionIndex * COMMAND_RECORD_BYTES
            val opcode = commands[commandOffset].toInt() and 0xFF
            val definition = yscm.command(opcode) ?: return false
            val parameterCount = commands[commandOffset + 1].toInt() and 0xFF
            if (definition.parameters.isNotEmpty() && parameterCount > definition.parameters.size) {
                return false
            }

            repeat(parameterCount) { operandIndex ->
                if (argumentCursor > arguments.size - ARGUMENT_DESCRIPTOR_BYTES) return false
                val sizeRaw = readUInt32(arguments, argumentCursor + 4)
                val offsetRaw = readUInt32(arguments, argumentCursor + 8)
                val flowTargetMetadata = definition.name.uppercase() in setOf("IF", "ELSE", "LOOP") &&
                    operandIndex > 0
                val size: Long
                val offset: Long
                if (flowTargetMetadata || sizeRaw == 0L) {
                    size = sizeRaw
                    offset = offsetRaw
                } else {
                    if (sizeRaw < expressionBaseBiasBytes || offsetRaw < expressionBaseBiasBytes) {
                        return false
                    }
                    size = sizeRaw - expressionBaseBiasBytes
                    offset = offsetRaw - expressionBaseBiasBytes
                }
                if (!flowTargetMetadata && size > 0L &&
                    (offset > expressionSize || size > expressionSize - offset)
                ) {
                    return false
                }
                argumentCursor += ARGUMENT_DESCRIPTOR_BYTES
            }
        }
        return argumentCursor == arguments.size
    }

    private fun parseSplitTables(
        source: ByteArray,
        header: YurisYstbHeader,
        yscm: YurisYscmTable,
        key: Long,
        expressionBaseBiasBytes: Long = 0L
    ): YurisYstbProgram {
        val commands = section(source, header.commandSectionOffsetBytes, header.commandSectionSizeBytes)
        val arguments = section(source, header.argumentSectionOffsetBytes!!, header.argumentSectionSizeBytes)
        val expressions = section(source, header.expressionSectionOffsetBytes, header.expressionSectionSizeBytes)
        val lines = section(source, header.lineNumberSectionOffsetBytes!!, header.lineNumberSectionSizeBytes)
        xorInPlace(commands, key, header.version)
        xorInPlace(arguments, key, header.version)
        xorInPlace(expressions, key, header.version)
        xorInPlace(lines, key, header.version)

        val instructionCount = header.commandCount?.toInt()
            ?: throw IOException("The split YSTB header does not declare its command count.")
        val output = ArrayList<YurisYstbInstruction>(instructionCount)
        var argumentCursor = 0

        repeat(instructionCount) { instructionIndex ->
            val commandOffset = instructionIndex * COMMAND_RECORD_BYTES
            // Each v474 command is [cmdId:u8, argCount:u8, argStart:u16].
            val commandId = commands[commandOffset].toInt() and 0xFF
            val argumentCount = commands[commandOffset + 1].toInt() and 0xFF
            val argumentStart = readUInt16(commands, commandOffset + 2)
            val definition = yscm.command(commandId)
            val commandName = definition?.name ?: "UNKNOWN_$commandId"
            val lineNumber = readUInt32(lines, instructionIndex * 4)

            if (argumentCount > MAX_OPERANDS_PER_COMMAND) {
                throw IOException("YSTB instruction $instructionIndex declares too many operands.")
            }
            val operands = ArrayList<YurisYstbOperand>(argumentCount)
            if (definition == null) {
                val descriptorBytes = argumentCount * ARGUMENT_DESCRIPTOR_BYTES
                if (argumentCursor > arguments.size - descriptorBytes) {
                    throw IOException("The YSTB argument descriptor table is truncated.")
                }
                argumentCursor += descriptorBytes
            } else {
                repeat(argumentCount) { operandIndex ->
                    if (argumentCursor > arguments.size - ARGUMENT_DESCRIPTOR_BYTES) {
                        throw IOException("The YSTB argument descriptor table is truncated.")
                    }
                    val encodedDescriptor = readDescriptor(arguments, argumentCursor)
                    val emptySlot = encodedDescriptor.id == 0 &&
                        encodedDescriptor.type == 0 && encodedDescriptor.assignment == 0
                    val isFlowTarget = commandName.uppercase() in setOf("IF", "ELSE", "LOOP") &&
                        operandIndex > 0
                    val descriptor = when {
                        emptySlot -> encodedDescriptor.copy(size = 0L, offset = 0L)
                        !isFlowTarget && encodedDescriptor.size > 0L && expressionBaseBiasBytes > 0L -> {
                            if (encodedDescriptor.size < expressionBaseBiasBytes ||
                                encodedDescriptor.offset < expressionBaseBiasBytes
                            ) {
                                throw IOException("A YSTB v474 operand is below its declared expression base.")
                            }
                            encodedDescriptor.copy(
                                size = encodedDescriptor.size - expressionBaseBiasBytes,
                                offset = encodedDescriptor.offset - expressionBaseBiasBytes
                            )
                        }
                        else -> encodedDescriptor
                    }
                    argumentCursor += ARGUMENT_DESCRIPTOR_BYTES
                    operands += decodeOperand(
                        descriptor = descriptor,
                        operandIndex = operandIndex,
                        commandName = commandName,
                        definition = definition,
                        expressions = expressions
                    )
                }
            }
            output += YurisYstbInstruction(
                index = instructionIndex,
                lineNumber = lineNumber,
                opcode = commandId,
                commandName = commandName,
                kind = classify(commandName),
                parameterCount = argumentCount,
                operands = operands,
                codePosition = instructionIndex.toLong(),
                argumentStart = argumentStart
            )
        }

        if (argumentCursor != arguments.size) {
            throw IOException("The YSTB argument table contains unreferenced descriptors.")
        }
        return YurisYstbProgram(header.version, key, output)
    }

    private fun parseLegacyStream(
        source: ByteArray,
        header: YurisYstbHeader,
        yscm: YurisYscmTable,
        key: Long
    ): YurisYstbProgram {
        val commands = section(source, header.commandSectionOffsetBytes, header.commandSectionSizeBytes)
        val expressions = section(source, header.expressionSectionOffsetBytes, header.expressionSectionSizeBytes)
        xorInPlace(commands, key, header.version)
        xorInPlace(expressions, key, header.version)

        val output = ArrayList<YurisYstbInstruction>()
        var cursor = 0
        val returnCode = yscm.commands.firstOrNull { it.name.equals("RETURNCODE", true) }?.index

        while (cursor < commands.size) {
            if (output.size >= maxInstructions) {
                throw IOException("The legacy YSTB command stream exceeds the instruction limit.")
            }
            if (commands.size - cursor < LEGACY_COMMAND_HEADER_BYTES) {
                throw IOException("The legacy YSTB command header is truncated.")
            }
            val commandPosition = cursor.toLong()
            val opcode = commands[cursor].toInt() and 0xFF
            val parameterCount = commands[cursor + 1].toInt() and 0xFF
            val lineNumber = readUInt32(commands, cursor + 2)
            cursor += LEGACY_COMMAND_HEADER_BYTES
            val definition = yscm.command(opcode)
            val commandName = definition?.name ?: "UNKNOWN_$opcode"
            if (parameterCount > MAX_OPERANDS_PER_COMMAND) {
                throw IOException("Legacy YSTB instruction declares too many operands.")
            }

            val operands = ArrayList<YurisYstbOperand>(parameterCount)
            repeat(parameterCount) { operandIndex ->
                val shortReturnDescriptor = opcode == returnCode
                val descriptorSize = if (shortReturnDescriptor) {
                    if (header.version == VERSION_290) 8 else 4
                } else {
                    ARGUMENT_DESCRIPTOR_BYTES
                }
                if (commands.size - cursor < descriptorSize) {
                    throw IOException("A legacy YSTB operand descriptor is truncated.")
                }

                val descriptor = if (shortReturnDescriptor) {
                    val id = readUInt16(commands, cursor)
                    val type = commands[cursor + 2].toInt() and 0xFF
                    val assignment = commands[cursor + 3].toInt() and 0xFF
                    // RETURNCODE stores only its compact argument tag here; the size field
                    // is metadata, not an offset into the expression table.
                    YurisOperandDescriptor(id, type, assignment, 0L, 0L)
                } else {
                    readDescriptor(commands, cursor)
                }
                cursor += descriptorSize
                operands += decodeOperand(
                    descriptor = descriptor,
                    operandIndex = operandIndex,
                    commandName = commandName,
                    definition = definition,
                    expressions = expressions
                )
            }

            output += YurisYstbInstruction(
                index = output.size,
                lineNumber = lineNumber,
                opcode = opcode,
                commandName = commandName,
                kind = classify(commandName),
                parameterCount = 0,
                operands = operands,
                codePosition = commandPosition
            )
        }

        return YurisYstbProgram(header.version, key, output)
    }

    private fun decodeOperand(
        descriptor: YurisOperandDescriptor,
        operandIndex: Int,
        commandName: String,
        definition: YurisYscmCommand?,
        expressions: ByteArray
    ): YurisYstbOperand {
        val flowTargetMetadata = commandName.uppercase() in setOf("IF", "ELSE", "LOOP") &&
            operandIndex > 0
        if (!flowTargetMetadata && descriptor.size > 0L && (
                descriptor.offset > expressions.size.toLong() ||
                    descriptor.size > expressions.size.toLong() - descriptor.offset
                )
        ) {
            throw IOException("A YSTB operand points outside the expression section.")
        }
        val raw = if (flowTargetMetadata || descriptor.size == 0L) {
            ByteArray(0)
        } else {
            expressions.copyOfRange(
                descriptor.offset.toInt(),
                (descriptor.offset + descriptor.size).toInt()
            )
        }
        val type = YurisOperandType.fromCode(descriptor.type)
        val parameterName = definition?.parameters?.getOrNull(descriptor.id)?.name
            ?: "arg_${descriptor.id}"
        val text = if (commandName.equals("WORD", true)) {
            charset.decode(java.nio.ByteBuffer.wrap(raw)).toString()
        } else {
            null
        }
        val expression = if (text == null && raw.isNotEmpty()) decodeExpression(raw) else emptyList()

        return YurisYstbOperand(
            index = operandIndex,
            parameterId = descriptor.id,
            parameterName = parameterName,
            type = type,
            assignment = YurisAssignmentOperator.fromCode(descriptor.assignment),
            rawBytes = raw,
            textValue = text,
            expression = expression,
            expressionSize = descriptor.size,
            expressionOffset = descriptor.offset
        )
    }

    private fun decodeExpression(bytes: ByteArray): List<YurisExpressionInstruction> {
        val result = ArrayList<YurisExpressionInstruction>()
        var cursor = 0
        while (cursor < bytes.size) {
            if (bytes.size - cursor < EXPRESSION_INSTRUCTION_HEADER_BYTES) {
                throw IOException("A YSTB expression instruction header is truncated.")
            }
            val opcode = bytes[cursor].toInt() and 0xFF
            val operandLength = readUInt16(bytes, cursor + 1)
            cursor += EXPRESSION_INSTRUCTION_HEADER_BYTES
            if (operandLength > bytes.size - cursor) {
                throw IOException("A YSTB expression operand exceeds its expression range.")
            }
            val operand = bytes.copyOfRange(cursor, cursor + operandLength)
            cursor += operandLength
            result += YurisExpressionInstruction(opcode, expressionMnemonic(opcode), operand)
            if (result.size > MAX_EXPRESSION_INSTRUCTIONS) {
                throw IOException("A YSTB expression contains too many instructions.")
            }
        }
        return result
    }

    private fun expressionMnemonic(opcode: Int): String = when (opcode) {
        0x21 -> "NOT_EQUAL"
        0x25 -> "MOD"
        0x26 -> "LOGICAL_AND"
        0x29 -> "INDEX"
        0x2A -> "MULTIPLY"
        0x2B -> "ADD"
        0x2C -> "NOP"
        0x2D -> "SUBTRACT"
        0x2F -> "DIVIDE"
        0x3C -> "LESS"
        0x3D -> "EQUAL"
        0x3E -> "GREATER"
        0x41 -> "BIT_AND"
        0x42 -> "PUSH_INT8"
        0x46 -> "PUSH_FLOAT64"
        0x48 -> "PUSH_VARIABLE"
        0x49 -> "PUSH_INT32"
        0x4C -> "PUSH_INT64"
        0x4D -> "PUSH_STRING"
        0x4F -> "BIT_OR"
        0x52 -> "NEGATE"
        0x53 -> "LESS_OR_EQUAL"
        0x56 -> "PREPARE_INDEX"
        0x57 -> "PUSH_INT16"
        0x5A -> "GREATER_OR_EQUAL"
        0x5E -> "BIT_XOR"
        0x69 -> "TO_NUMBER"
        0x73 -> "TO_STRING"
        0x76 -> "PUSH_ARRAY_VARIABLE"
        0x7C -> "LOGICAL_OR"
        else -> "OP_${opcode.toString(16).uppercase().padStart(2, '0')}"
    }

    private fun classify(name: String): YurisCommandKind = when (name.uppercase()) {
        "WORD", "_" -> YurisCommandKind.TEXT
        "CG", "CGACT", "CGINFO", "CGEND" -> YurisCommandKind.IMAGE
        "SOUND", "SOUNDINFO", "SOUNDEND" -> YurisCommandKind.AUDIO
        "IF", "ELSE", "IFEND", "IFBREAK", "IFCONTINUE" -> YurisCommandKind.CONDITIONAL
        "LOOP", "LOOPEND", "LOOPBREAK", "LOOPCONTINUE" -> YurisCommandKind.LOOP
        "GO", "SCRIPTJUMP" -> YurisCommandKind.JUMP
        "GOSUB", "SCRIPT", "SUBSCRIPT" -> YurisCommandKind.CALL
        "RETURN" -> YurisCommandKind.RETURN
        "RETURNCODE", "END", "WAIT" -> YurisCommandKind.CONTROL
        else -> YurisCommandKind.OTHER
    }

    private fun readDescriptor(bytes: ByteArray, offset: Int): YurisOperandDescriptor {
        // v474 layout: argId:u16, argType:u16, expressionSize:u32, expressionOffset:u32.
        // argType's low/high bytes keep the VM type/assignment interpretation.
        val argumentType = readUInt16(bytes, offset + 2)
        return YurisOperandDescriptor(
            id = readUInt16(bytes, offset),
            type = argumentType and 0xFF,
            assignment = (argumentType ushr 8) and 0xFF,
            size = readUInt32(bytes, offset + 4),
            offset = readUInt32(bytes, offset + 8)
        )
    }

    private fun section(source: ByteArray, offset: Long, size: Long): ByteArray {
        if (offset < 0L || size < 0L || offset > source.size.toLong() ||
            size > source.size.toLong() - offset || size > Int.MAX_VALUE.toLong()
        ) {
            throw IOException("A YSTB section range is outside the source.")
        }
        return source.copyOfRange(offset.toInt(), (offset + size).toInt())
    }

    private fun toKeyBytes(key: Long, version: Long): ByteArray = if (version == VERSION_474) {
        byteArrayOf(
            key.toByte(),
            (key ushr 8).toByte(),
            (key ushr 16).toByte(),
            (key ushr 24).toByte()
        )
    } else {
        byteArrayOf(
            (key ushr 24).toByte(),
            (key ushr 16).toByte(),
            (key ushr 8).toByte(),
            key.toByte()
        )
    }

    private fun xorInPlace(bytes: ByteArray, key: Long, version: Long) {
        val xorKeyBytes = toKeyBytes(key, version)
        for (index in bytes.indices) {
            bytes[index] = (bytes[index].toInt() xor xorKeyBytes[index and 3].toInt()).toByte()
        }
    }

    private fun readUInt16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun readUInt32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

    private data class YurisOperandDescriptor(
        val id: Int,
        val type: Int,
        val assignment: Int,
        val size: Long,
        val offset: Long
    )

    companion object {
        private const val DEFAULT_MAX_SCRIPT_BYTES = 64L * 1024L * 1024L
        private const val DEFAULT_MAX_INSTRUCTIONS = 2_000_000
        private const val MAX_OPERANDS_PER_COMMAND = 255
        private const val MAX_EXPRESSION_INSTRUCTIONS = 1_000_000
        private const val COMMAND_RECORD_BYTES = 4
        private const val ARGUMENT_DESCRIPTOR_BYTES = 3 * 4 // Three DWORDs: packed tags, expression size, expression offset.
        private const val LEGACY_COMMAND_HEADER_BYTES = 6
        private const val EXPRESSION_INSTRUCTION_HEADER_BYTES = 3
        private const val VERSION_290 = 290L
        private const val VERSION_474 = 474L
        private const val VERSION_474_EXPRESSION_BASE_BIAS = 0x200L
        private const val KEY_200 = 0x07B4024AL
        private const val KEY_290 = 0xD36FAC96L
        private const val KEY_474 = 0x30731B78L
        private const val MAX_PLAUSIBLE_LINE_NUMBER = 1_000_000L
        private const val UINT32_MASK = 0xFFFF_FFFFL
        private fun defaultKey(version: Long) = when {
            version == VERSION_474 -> KEY_474
            version >= VERSION_290 -> KEY_290
            else -> KEY_200
        }
        private val CP932 = Charset.forName("windows-31j")
    }
}
