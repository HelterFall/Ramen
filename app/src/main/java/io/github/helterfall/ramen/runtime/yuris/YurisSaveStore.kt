package io.github.helterfall.ramen.runtime.yuris

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Properties

/** Atomic, app-owned save slots. Callers must pass GameStorage.dataDirectory, never the game root. */
class YurisSaveStore(private val dataDirectory: File) {
    fun save(slot: String, snapshot: YurisVmSnapshot) {
        val destination = slotFile(slot)
        if (!dataDirectory.exists() && !dataDirectory.mkdirs() && !dataDirectory.isDirectory) {
            throw IOException("Could not create the YU-RIS save directory.")
        }
        val properties = Properties().apply {
            setProperty("format", SAVE_FORMAT)
            setProperty("pc", snapshot.programCounter.toString())
            setProperty("finished", snapshot.finished.toString())
            setProperty("callStack", snapshot.callStack.joinToString(","))
            setProperty("loopCount", snapshot.loopFrames.size.toString())
            setProperty("ifCount", snapshot.ifFrames.size.toString())
            snapshot.ifFrames.forEachIndexed { index, frame ->
                setProperty("if." + index, listOf(frame.startIndex, frame.endIndex).joinToString(","))
            }
            snapshot.loopFrames.forEachIndexed { index, frame ->
                setProperty("loop." + index, listOf(frame.startIndex, frame.endIndex, frame.remaining).joinToString(","))
            }
            setProperty("variableCount", snapshot.variables.size.toString())
            snapshot.variables.entries.forEachIndexed { index, entry ->
                setProperty("variable." + index + ".key", entry.key)
                setProperty("variable." + index + ".value", entry.value)
            }
        }
        val temporary = File(dataDirectory, "." + destination.name + ".tmp")
        try {
            FileOutputStream(temporary, false).use { output ->
                properties.store(output, "Ramen YU-RIS save")
                output.fd.sync()
            }
            if (destination.exists() && !destination.delete()) {
                throw IOException("Could not replace the YU-RIS save slot.")
            }
            if (!temporary.renameTo(destination)) {
                throw IOException("Could not finalize the YU-RIS save slot.")
            }
        } catch (failure: Exception) {
            temporary.delete()
            if (failure is IOException) throw failure
            throw IOException("Could not write the YU-RIS save slot.", failure)
        }
    }

    fun load(slot: String): YurisVmSnapshot? {
        val source = slotFile(slot)
        if (!source.isFile) return null
        val properties = Properties()
        FileInputStream(source).use { input -> properties.load(input) }
        if (properties.getProperty("format") != SAVE_FORMAT) {
            throw IOException("Unsupported YU-RIS save format.")
        }
        val pc = properties.getProperty("pc")?.toIntOrNull()
            ?: throw IOException("The YU-RIS save has no valid program counter.")
        val finished = properties.getProperty("finished").toBoolean()
        val callStack = parseIntList(properties.getProperty("callStack").orEmpty())
        if (callStack.size > 64) throw IOException("The YU-RIS save call stack is too deep.")
        val loopCount = boundedCount(properties.getProperty("loopCount"), 64)
        val loops = List(loopCount) { index ->
            val fields = properties.getProperty("loop." + index).orEmpty().split(',')
            if (fields.size != 3) throw IOException("Invalid YU-RIS loop state in save.")
            YurisScriptVm.YurisLoopSnapshot(
                fields[0].toIntOrNull() ?: throw IOException("Invalid YU-RIS loop start."),
                fields[1].toIntOrNull() ?: throw IOException("Invalid YU-RIS loop end."),
                fields[2].toLongOrNull() ?: throw IOException("Invalid YU-RIS loop counter.")
            )
        }
        val ifCount = boundedCount(properties.getProperty("ifCount") ?: "0", 64)
        val ifFrames = List(ifCount) { index ->
            val fields = properties.getProperty("if." + index).orEmpty().split(',')
            if (fields.size != 2) throw IOException("Invalid YU-RIS IF state in save.")
            YurisScriptVm.YurisIfSnapshot(
                fields[0].toIntOrNull() ?: throw IOException("Invalid YU-RIS IF start."),
                fields[1].toIntOrNull() ?: throw IOException("Invalid YU-RIS IF end.")
            )
        }
        val variableCount = boundedCount(properties.getProperty("variableCount"), MAX_SAVE_VARIABLES)
        val variables = LinkedHashMap<String, String>()
        repeat(variableCount) { index ->
            val key = properties.getProperty("variable." + index + ".key")
                ?: throw IOException("Missing YU-RIS saved variable key.")
            val value = properties.getProperty("variable." + index + ".value")
                ?: throw IOException("Missing YU-RIS saved variable value.")
            if (key.length > 128 || value.length > MAX_VARIABLE_VALUE_CHARS) {
                throw IOException("A YU-RIS saved variable exceeds the configured limit.")
            }
            variables[key] = value
        }
        return YurisVmSnapshot(pc, variables, callStack, loops, finished, ifFrames)
    }

    private fun slotFile(slot: String): File {
        if (!slot.matches(Regex("[A-Za-z0-9_-]{1,32}"))) {
            throw IOException("Invalid YU-RIS save slot name.")
        }
        val canonicalRoot = dataDirectory.canonicalFile
        val file = File(canonicalRoot, "yuris-" + slot + ".save").canonicalFile
        if (file.parentFile != canonicalRoot) throw IOException("YU-RIS save path escapes its data directory.")
        return file
    }

    private fun boundedCount(raw: String?, max: Int): Int {
        val count = raw?.toIntOrNull() ?: throw IOException("Invalid YU-RIS save count.")
        if (count !in 0..max) throw IOException("YU-RIS save count exceeds the configured limit.")
        return count
    }

    private fun parseIntList(raw: String): List<Int> {
        if (raw.isBlank()) return emptyList()
        return raw.split(',').map { it.toIntOrNull() ?: throw IOException("Invalid YU-RIS call stack.") }
    }

    companion object {
        private const val SAVE_FORMAT = "ramen-yuris-save-1"
        private const val MAX_SAVE_VARIABLES = 100_000
        private const val MAX_VARIABLE_VALUE_CHARS = 64 * 1024
    }
}
