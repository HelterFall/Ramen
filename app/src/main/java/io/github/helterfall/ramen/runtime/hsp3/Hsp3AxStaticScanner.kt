package io.github.helterfall.ramen.runtime.hsp3

import io.github.helterfall.ramen.parser.Hsp3Program
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets

data class Hsp3ScannedOpcode(val tokenType: Int, val opcodeId: Long, val count: Int)
data class Hsp3ScannedUnsupportedCommand(
    val tokenType: Int, val opcodeId: Int, val codeOffset: Int, val detail: String
)
data class Hsp3AxRuntimeAnalysis(
    val performed: Boolean = false,
    val completed: Boolean = false,
    val instructionsExecuted: Long = 0L,
    val instructionLimit: Int = 0,
    val status: String = "NOT_RUN",
    val stopReason: String? = null,
    val diagnostics: List<Hsp3VmRuntimeDiagnostic> = emptyList(),
    val notes: List<String> = emptyList(),
    val instructionTrace: List<Hsp3VmInstructionTrace> = emptyList(),
    val fileAccessAttempts: List<Hsp3VmFileAccessAttempt> = emptyList(),
    val fileAccessAttemptsTotal: Long = 0L,
    val fileAccessAttemptsDropped: Long = 0L
)

data class Hsp3AxScanReport(
    val format: String,
    val hspVersion: Long,
    val opcodeCount: Int,
    val opcodes: List<Hsp3ScannedOpcode>,
    val unsupportedCommands: List<Hsp3ScannedUnsupportedCommand>,
    val runtimeAnalysis: Hsp3AxRuntimeAnalysis = Hsp3AxRuntimeAnalysis()
) {
    fun toJson(): String = buildString {
        append("{\n  \"format\": ").append(jsonString(format))
        append(",\n  \"hspVersion\": ").append(hspVersion)
        append(",\n  \"opcodeCount\": ").append(opcodeCount)
        append(",\n  \"opcodes\": [")
        opcodes.forEachIndexed { index, opcode ->
            if (index > 0) append(',')
            append("\n    {\"tokenType\": ").append(opcode.tokenType)
            append(", \"id\": ").append(opcode.opcodeId)
            append(", \"count\": ").append(opcode.count).append('}')
        }
        if (opcodes.isNotEmpty()) append("\n  ")
        append("],\n  \"unsupportedCommands\": [")
        unsupportedCommands.forEachIndexed { index, command ->
            if (index > 0) append(',')
            append("\n    {\"tokenType\": ").append(command.tokenType)
            append(", \"id\": ").append(command.opcodeId)
            append(", \"codeOffset\": ").append(command.codeOffset)
            append(", \"detail\": ").append(jsonString(command.detail)).append('}')
        }
        if (unsupportedCommands.isNotEmpty()) append("\n  ")
        append("],\n  \"runtimeAnalysis\": {")
        append("\n    \"mode\": \"bounded_vm_diagnostic\",")
        append("\n    \"scope\": \"reachable_control_flow_paths_only\",")
        append("\n    \"sideEffects\": \"file_writes_audio_and_native_dll_hpi_suppressed\",")
        append("\n    \"performed\": ").append(runtimeAnalysis.performed)
        append(",\n    \"completed\": ").append(runtimeAnalysis.completed)
        append(",\n    \"status\": ").append(jsonString(runtimeAnalysis.status))
        append(",\n    \"instructionsExecuted\": ").append(runtimeAnalysis.instructionsExecuted)
        append(",\n    \"instructionLimit\": ").append(runtimeAnalysis.instructionLimit)
        append(",\n    \"stopReason\": ")
            .append(runtimeAnalysis.stopReason?.let(::jsonString) ?: "null")
        append(",\n    \"diagnostics\": [")
        runtimeAnalysis.diagnostics.forEachIndexed { index, diagnostic ->
            if (index > 0) append(',')
            append("\n      {\"pc\": ").append(diagnostic.programCounter)
            append(", \"codeOffset\": ").append(diagnostic.codeOffset)
            append(", \"instruction\": ").append(jsonString(diagnostic.instruction))
            append(", \"commandType\": ").append(diagnostic.commandType?.toString() ?: "null")
            append(", \"commandId\": ").append(diagnostic.commandId?.toString() ?: "null")
            append(", \"exception\": ").append(jsonString(diagnostic.exceptionType))
            append(", \"message\": ").append(jsonString(diagnostic.message))
            append(", \"hostLocation\": ").append(jsonString(diagnostic.hostLocation))
            append(", \"occurrences\": ").append(diagnostic.occurrences).append('}')
        }
        if (runtimeAnalysis.diagnostics.isNotEmpty()) append("\n    ")
        append("],\n    \"instructionTrace\": [")
        runtimeAnalysis.instructionTrace.forEachIndexed { index, trace ->
            if (index > 0) append(',')
            append("\n      {\"pc\": ").append(trace.programCounter)
            append(", \"codeOffset\": ").append(trace.codeOffset)
            append(", \"tokenType\": ").append(trace.tokenType?.toString() ?: "null")
            append(", \"id\": ").append(trace.id?.toString() ?: "null")
            append(", \"instruction\": ").append(jsonString(trace.instruction))
            append(", \"arguments\": [")
            trace.arguments.forEachIndexed { argumentIndex, argument ->
                if (argumentIndex > 0) append(", ")
                append(jsonString(argument))
            }
            append("]}")
        }
        if (runtimeAnalysis.instructionTrace.isNotEmpty()) append("\n    ")
        append("],\n    \"fileAccessAttemptsTotal\": ").append(runtimeAnalysis.fileAccessAttemptsTotal)
        append(",\n    \"fileAccessAttemptsDropped\": ").append(runtimeAnalysis.fileAccessAttemptsDropped)
        append(",\n    \"fileAccessAttempts\": [")
        runtimeAnalysis.fileAccessAttempts.forEachIndexed { index, attempt ->
            if (index > 0) append(',')
            append("\n      {\"pc\": ").append(attempt.programCounter)
            append(", \"codeOffset\": ").append(attempt.codeOffset)
            append(", \"tokenType\": ").append(attempt.tokenType?.toString() ?: "null")
            append(", \"id\": ").append(attempt.id?.toString() ?: "null")
            append(", \"operation\": ").append(jsonString(attempt.operation))
            append(", \"path\": ").append(jsonString(attempt.path))
            append(", \"result\": ").append(jsonString(attempt.result))
            append(", \"occurrences\": ").append(attempt.occurrences).append('}')
        }
        if (runtimeAnalysis.fileAccessAttempts.isNotEmpty()) append("\n    ")
        append("],\n    \"notes\": [")
        runtimeAnalysis.notes.forEachIndexed { index, note ->
            if (index > 0) append(',')
            append("\n      ").append(jsonString(note))
        }
        if (runtimeAnalysis.notes.isNotEmpty()) append("\n    ")
        append("]\n  }\n}\n")
    }

    @Throws(IOException::class)
    fun writeJson(file: File) {
        val parent = file.absoluteFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create HSP SCAN output directory.")
        }
        file.writeText(toJson(), StandardCharsets.UTF_8)
    }

    private fun jsonString(value: String): String = buildString {
        append('"')
        value.forEach { character ->
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (character.code < 0x20) {
                    append("\\u").append(character.code.toString(16).padStart(4, '0'))
                } else append(character)
            }
        }
        append('"')
    }
}

object Hsp3AxStaticScanner {
    private const val EXFLG_1 = 0x2000
    private const val EXFLG_2 = 0x4000

    /** Static-only opcode inventory. No VM code executes and no assets are opened. */
    @Throws(IOException::class)
    fun scan(
        program: Hsp3Program,
        runtimeAnalysis: Hsp3AxRuntimeAnalysis = Hsp3AxRuntimeAnalysis()
    ): Hsp3AxScanReport {
        val tokens = try { program.tokens().toList() }
        catch (error: Exception) {
            throw IOException("HSP SCAN could not read the CS token stream: ${error.message}", error)
        }
        val heads = tokens.filter { token ->
            token.extensionFlags and EXFLG_1 != 0 && token.extensionFlags and EXFLG_2 == 0 &&
                token.type in setOf(
                    Hsp3BytecodeDecoder.TYPE_VAR,
                    Hsp3BytecodeDecoder.TYPE_STRUCT,
                    Hsp3BytecodeDecoder.TYPE_INTCMD,
                    Hsp3BytecodeDecoder.TYPE_EXTCMD,
                    Hsp3BytecodeDecoder.TYPE_CMPCMD,
                    Hsp3BytecodeDecoder.TYPE_PROGCMD,
                    Hsp3BytecodeDecoder.TYPE_MODCMD,
                    Hsp3BytecodeDecoder.TYPE_DLLFUNC,
                    Hsp3BytecodeDecoder.TYPE_DLLCTRL,
                    Hsp3BytecodeDecoder.TYPE_USERDEF
                )
        }
        val counts = heads.groupingBy { it.type to it.value }.eachCount()
        val instructions = Hsp3BytecodeDecoder().decode(program)
        val decodedUnsupported = instructions.filterIsInstance<Hsp3Instruction.Unsupported>()
            .filterNot { it.commandType == Hsp3BytecodeDecoder.TYPE_USERDEF }
            .map { instruction ->
                Hsp3ScannedUnsupportedCommand(
                    instruction.commandType, instruction.commandId, instruction.codeOffset,
                    instruction.detail.ifBlank {
                        "Unsupported opcode type=${instruction.commandType} id=0x${instruction.commandId.toString(16)}"
                    }
                )
            }
        // TYPE_USERDEF can also occur inside expressions and be retained as an opaque
        // value by the decoder. Inspect the CS tokens directly so every HPIDAT
        // reference can still be resolved to its DLL filename from the DS.
        val hpidatReferences = tokens.filter { it.type == Hsp3BytecodeDecoder.TYPE_USERDEF }
            .map { token ->
                val pluginIndex = token.value.toInt()
                val plugin = program.externalLibraries.plugins.getOrNull(pluginIndex)
                val detail = if (plugin != null) {
                    "Unknown <hpidat #$pluginIndex>: DLL '${plugin.libraryName}', " +
                        "function '${plugin.functionName}' (HPIDAT[${plugin.index}], " +
                        "DS offsets ${plugin.libraryNameOffset}/${plugin.functionNameOffset})."
                } else {
                    val candidates = program.externalLibraries.plugins.take(12).joinToString("; ") {
                        "#${it.index} ${it.libraryName}!${it.functionName}"
                    }
                    "Unknown <hpidat #$pluginIndex>; no matching HPIDAT record." +
                        if (candidates.isBlank()) " HPIDAT table is empty."
                        else " DLL entries: $candidates"
                }
                Hsp3ScannedUnsupportedCommand(
                    Hsp3BytecodeDecoder.TYPE_USERDEF, pluginIndex, token.codeOffset, detail
                )
            }
        val unsupported = (decodedUnsupported + hpidatReferences)
            .distinctBy { Triple(it.tokenType, it.opcodeId, it.codeOffset) }
            .sortedWith(compareBy({ it.codeOffset }, { it.tokenType }, { it.opcodeId }))
        val opcodes = counts.entries.map { (key, count) ->
            Hsp3ScannedOpcode(key.first, key.second, count)
        }.sortedWith(compareBy({ it.tokenType }, { it.opcodeId }))
        return Hsp3AxScanReport(
            "ramen-hsp3-scan-v1", program.header.version, heads.size, opcodes, unsupported,
            runtimeAnalysis
        )
    }
}
