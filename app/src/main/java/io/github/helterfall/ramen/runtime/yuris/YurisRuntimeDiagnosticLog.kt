package io.github.helterfall.ramen.runtime.yuris

/**
 * Small thread-safe diagnostic collector for on-device YU-RIS startup and runtime failures.
 * It deliberately stores paths/names and stack traces only; game files remain read-only.
 */
class YurisRuntimeDiagnosticLog {
    companion object {
        private const val YCG_HEADER_BYTES = 32
    }

    private val archiveLines = mutableListOf<String>()
    private val metadataLines = mutableListOf<String>()
    private val loadedScripts = mutableListOf<String>()
    private var lastExecutedScript: String? = null
    private var failureStackTrace: String? = null
    private var runtimeMessage: String? = null

    fun setArchiveLog(lines: List<String>) = synchronized(this) {
        archiveLines.clear()
        archiveLines.addAll(lines)
    }

    fun recordMetadata(name: String, details: String) = synchronized(this) {
        metadataLines += "$name: $details"
    }

    fun recordScriptLoaded(fileName: String, version: Long, instructionCount: Int, xorKey: Long) =
        synchronized(this) {
            loadedScripts += "$fileName — YSTB v$version, $instructionCount command(s), XOR 0x" +
                xorKey.toString(16).padStart(8, '0')
        }

    fun markLastExecuted(scriptPath: String?) = synchronized(this) {
        if (!scriptPath.isNullOrBlank()) lastExecutedScript = scriptPath
    }

    fun recordFailure(failure: Throwable) = synchronized(this) {
        failureStackTrace = failure.stackTraceToString()
        runtimeMessage = failure.message ?: failure.javaClass.simpleName
    }


    fun recordYcgDecodeFailure(
        fileName: String,
        sourceBytes: ByteArray,
        failure: Throwable
    ) = synchronized(this) {
        val headerLength = minOf(YCG_HEADER_BYTES, sourceBytes.size)
        val headerHex = sourceBytes.copyOf(headerLength).joinToString(" ") { value ->
            (value.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
        val failureDescription = failure.message ?: failure.javaClass.simpleName
        metadataLines += fileName + ": WARN: YCG decode failed (" + failureDescription + "); " +
            "header first " + headerLength + "/" + YCG_HEADER_BYTES + " byte(s) (hex): " + headerHex
    }

    fun recordRuntimeMessage(message: String) = synchronized(this) {
        runtimeMessage = message
    }

    fun recordUnknownCommand(fileName: String, opcode: Int, lineNumber: Long) = synchronized(this) {
        val opcodeHex = opcode.toString(16).uppercase().padStart(2, '0')
        metadataLines += "$fileName: WARN: skipped unknown YSCM command 0x$opcodeHex at line $lineNumber"
    }

    fun render(): String = synchronized(this) {
        buildString {
            appendLine("YU-RIS runtime diagnostics")
            appendLine("==========================")
            appendLine("YPF archives:")
            if (archiveLines.isEmpty()) appendLine("  (no archive scan data)")
            else archiveLines.forEach { appendLine("  $it") }

            appendLine()
            appendLine("Metadata:")
            if (metadataLines.isEmpty()) appendLine("  (none)")
            else metadataLines.forEach { appendLine("  $it") }

            appendLine()
            appendLine("Loaded YSTB scripts:")
            if (loadedScripts.isEmpty()) appendLine("  (none)")
            else loadedScripts.forEach { appendLine("  $it") }

            appendLine()
            appendLine("Last executed YSTB: ${lastExecutedScript ?: "(none)"}")
            appendLine("Last runtime message: ${runtimeMessage ?: "(none)"}")
            appendLine()
            appendLine("Error stack trace:")
            appendLine(failureStackTrace ?: "(no exception stack trace captured)")
        }
    }
}
