package io.github.helterfall.ramen.runtime.yuris

import io.github.helterfall.ramen.parser.yuris.YurisYstbInstruction
import io.github.helterfall.ramen.parser.yuris.YurisYstbProgram
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

data class YurisLabel(
    val name: String,
    val nameHash: Long,
    val codePosition: Long,
    val scriptId: Int,
    val ifLevel: Int,
    val loopLevel: Int
)

data class YurisLabelTable(val version: Long, val labels: List<YurisLabel>)

class YurisYslbParser(
    private val maxLabels: Int = 1_000_000,
    private val maxNameBytes: Int = 255
) {
    @Throws(IOException::class)
    fun parse(bytes: ByteArray): YurisLabelTable {
        val reader = LabelReader(bytes)
        if (!reader.readBytes(4).contentEquals("YSLB".toByteArray(Charsets.US_ASCII))) {
            throw IOException("The YSLB signature is missing.")
        }
        val version = reader.readUInt32()
        val count = reader.readUInt32()
        if (count > maxLabels.toLong()) throw IOException("The YSLB label count is too large.")
        val index = LongArray(256) { reader.readUInt32() }
        if (index.any { it > count }) throw IOException("The YSLB hash index is outside the label table.")
        val labels = ArrayList<YurisLabel>(count.toInt())
        repeat(count.toInt()) {
            val length = reader.readUInt8()
            if (length == 0 || length > maxNameBytes) throw IOException("The YSLB label name length is invalid.")
            val name = CP932.decode(ByteBuffer.wrap(reader.readBytes(length))).toString()
            val hash = reader.readUInt32()
            val position = reader.readUInt32()
            val scriptId = reader.readUInt16()
            val ifLevel = reader.readUInt8()
            val loopLevel = reader.readUInt8()
            if (name.isBlank() || name.any { it.isISOControl() }) throw IOException("The YSLB contains an invalid label name.")
            labels += YurisLabel(name, hash, position, scriptId, ifLevel, loopLevel)
        }
        if (reader.remaining() != 0) throw IOException("The YSLB contains unexpected trailing bytes.")
        return YurisLabelTable(version, labels)
    }

    private class LabelReader(private val bytes: ByteArray) {
        private var position = 0
        fun remaining() = bytes.size - position
        fun readUInt8(): Int {
            ensure(1)
            return bytes[position++].toInt() and 0xFF
        }
        fun readUInt16(): Int {
            ensure(2)
            val result = (bytes[position].toInt() and 0xFF) or ((bytes[position + 1].toInt() and 0xFF) shl 8)
            position += 2
            return result
        }
        fun readUInt32(): Long {
            ensure(4)
            val result = (bytes[position].toLong() and 0xFFL) or
                ((bytes[position + 1].toLong() and 0xFFL) shl 8) or
                ((bytes[position + 2].toLong() and 0xFFL) shl 16) or
                ((bytes[position + 3].toLong() and 0xFFL) shl 24)
            position += 4
            return result
        }
        fun readBytes(length: Int): ByteArray {
            ensure(length)
            return bytes.copyOfRange(position, position + length).also { position += length }
        }
        private fun ensure(length: Int) {
            if (length < 0 || length > remaining()) throw IOException("The YSLB file is truncated.")
        }
    }

    companion object {
        private val CP932 = Charset.forName("windows-31j")
    }
}

data class YurisMenuOption(
    val id: String,
    val label: String,
    val code: Int,
    val enabled: Boolean = true,
    val checked: Boolean = false,
    val separator: Boolean = false
)

sealed class YurisRuntimeEvent {
    data class ShowText(val text: String, val speaker: String? = null) : YurisRuntimeEvent()
    data class ShowImage(
        val layer: String,
        val fileName: String,
        val x: Double = 0.0,
        val y: Double = 0.0,
        val z: Int = 0,
        val width: Int? = null,
        val height: Int? = null,
        val opacity: Int = 256,
        val transitionMode: Int = 0,
        val transitionLayer: String? = null,
        val transitionAlpha: Int = 256,
        val blendMode: Int = 0
    ) : YurisRuntimeEvent()
    data class TransformLayer(
        val layer: String,
        val x: Double? = null,
        val y: Double? = null,
        val width: Int? = null,
        val height: Int? = null,
        val rotationDegrees: Double? = null,
        val opacity: Int? = null,
        val saturation: Int? = null,
        val brightness: Int? = null
    ) : YurisRuntimeEvent()
    data class ClearLayer(val layer: String) : YurisRuntimeEvent()
    data class PlayAudio(val fileName: String, val isBgm: Boolean) : YurisRuntimeEvent()
    data object StopAudio : YurisRuntimeEvent()
    data object WaitForClick : YurisRuntimeEvent()
    data class Delay(val milliseconds: Long) : YurisRuntimeEvent()
    data class ShowChoices(val menuId: String, val options: List<YurisMenuOption>) : YurisRuntimeEvent()
    data class ScreenFlash(val argb: Int, val durationMillis: Long) : YurisRuntimeEvent()
    data class Unsupported(val commandName: String, val lineNumber: Long) : YurisRuntimeEvent()
    data class SaveRequested(val slot: String) : YurisRuntimeEvent()
    data class LoadRequested(val slot: String) : YurisRuntimeEvent()
    data class RuntimeError(val message: String) : YurisRuntimeEvent()
    data object Finished : YurisRuntimeEvent()
}

/** Converts YSCM commands into deterministic renderer, menu, audio and wait events. */
class YurisCommandDispatcher(
    private val variables: YurisVariableStore
) {
    private val expressionVm = YurisExpressionVm(variables)
    private val menuItems = LinkedHashMap<String, YurisMenuOption>()

    fun dispatch(instruction: YurisYstbInstruction): YurisRuntimeEvent? {
        val name = instruction.commandName.uppercase()
        fun operand(vararg names: String) =
            instruction.operands.firstOrNull { argument -> names.any { argument.parameterName.equals(it, true) } }
        fun value(argument: io.github.helterfall.ramen.parser.yuris.YurisYstbOperand?): YurisValue {
            if (argument == null) return YurisValue.EMPTY
            argument.textValue?.let { return YurisValue.StringValue(it) }
            return if (argument.expression.isNotEmpty()) expressionVm.evaluate(argument.expression) else YurisValue.EMPTY
        }
        fun string(vararg names: String): String = value(operand(*names)).asString()
        fun numberOrNull(vararg names: String): Double? = operand(*names)?.let { value(it).asNumber() }
        fun number(default: Double = 0.0, vararg names: String): Double =
            numberOrNull(*names) ?: default
        fun layer(): String = string("ID", "NO", "LAYER").ifBlank { "0" }
        fun imageFile(): String = string("FILE", "NAME", "PATH", "CG", "SRC")
        fun flag(vararg names: String): Boolean = numberOrNull(*names)?.let { it != 0.0 } == true

        when (name) {
            "WORD", "_", "DIALOG" -> {
                val textOperand = instruction.operands.firstOrNull { it.textValue != null }
                    ?: instruction.operands.firstOrNull()
                val text = if (textOperand?.textValue != null) textOperand.textValue
                    else value(textOperand).asString()
                val speaker = string("NAME", "SPEAKER", "CHARA", "TITLE").takeIf { it.isNotBlank() }
                return YurisRuntimeEvent.ShowText(text, speaker)
            }
            "CG" -> {
                val file = imageFile()
                if (file.isNotBlank()) {
                    return YurisRuntimeEvent.ShowImage(
                        layer = layer(),
                        fileName = file,
                        x = number(0.0, "X"),
                        y = number(0.0, "Y"),
                        z = number(0.0, "Z").toInt(),
                        width = numberOrNull("SX")?.toInt()?.takeIf { it > 0 },
                        height = numberOrNull("SY")?.toInt()?.takeIf { it > 0 },
                        opacity = number(256.0, "A").toInt().coerceIn(0, 256),
                        transitionMode = number(0.0, "T").toInt(),
                        transitionLayer = string("TID").takeIf { it.isNotBlank() },
                        transitionAlpha = number(256.0, "TA").toInt().coerceIn(0, 256),
                        blendMode = number(0.0, "MODE").toInt().coerceIn(0, 18)
                    )
                }
                if (operand("X", "Y", "A", "SX", "SY") != null) {
                    return YurisRuntimeEvent.TransformLayer(
                        layer = layer(),
                        x = numberOrNull("X"),
                        y = numberOrNull("Y"),
                        width = numberOrNull("SX")?.toInt()?.takeIf { it > 0 },
                        height = numberOrNull("SY")?.toInt()?.takeIf { it > 0 },
                        opacity = numberOrNull("A")?.toInt()?.coerceIn(0, 256)
                    )
                }
            }
            "CGACT" -> {
                val set = numberOrNull("SET")
                return YurisRuntimeEvent.TransformLayer(
                    layer = layer(),
                    x = numberOrNull("X"),
                    y = numberOrNull("Y"),
                    width = if (flag("SIZE", "SIZE2")) numberOrNull("SX")?.toInt()?.takeIf { it > 0 } else null,
                    height = if (flag("SIZE", "SIZE2")) numberOrNull("SY")?.toInt()?.takeIf { it > 0 } else null,
                    rotationDegrees = if (flag("ROTATION")) set else null,
                    saturation = if (flag("SAIDO")) set?.toInt()?.coerceIn(0, 256) else null,
                    brightness = if (flag("AKARUSA")) set?.toInt()?.coerceIn(0, 256) else null
                )
            }
            "CGEND" -> return YurisRuntimeEvent.ClearLayer(layer())
            "CGINFO" -> return null
            "MOVIE" -> return null // MPEG-1 playback is unavailable; skip the clip without blocking the scenario.
            "SOUND" -> {
                val file = string("FILE", "NAME", "PATH", "SOUND")
                if (file.isNotBlank()) {
                    val mode = string("TYPE", "MODE", "BGM").uppercase()
                    return YurisRuntimeEvent.PlayAudio(file, mode == "BGM" || mode == "1" || flag("BGM"))
                }
            }
            "BGM" -> {
                val file = imageFile()
                if (file.isNotBlank()) return YurisRuntimeEvent.PlayAudio(file, true)
            }
            "SOUNDEND" -> return YurisRuntimeEvent.StopAudio
            "WAIT" -> {
                val frames = number(0.0, "FRAME").toLong()
                val millis = number(0.0, "TIME", "MSEC", "MS").toLong()
                return when {
                    millis > 0L -> YurisRuntimeEvent.Delay(millis.coerceAtMost(MAX_WAIT_MILLIS))
                    frames > 0L -> YurisRuntimeEvent.Delay((frames * FRAME_MILLIS).coerceAtMost(MAX_WAIT_MILLIS))
                    else -> YurisRuntimeEvent.WaitForClick
                }
            }
            "MENU" -> {
                val id = string("ID").ifBlank { "M0" }
                val label = string("NAME")
                val enabled = number(1.0, "E") != 0.0 && number(256.0, "A") > 0.0
                val code = number(0.0, "CODE").toInt()
                val checked = number(0.0, "CHECK") != 0.0
                menuItems[id] = YurisMenuOption(
                    id = id,
                    label = label,
                    code = code,
                    enabled = enabled && label.isNotBlank(),
                    checked = checked,
                    separator = label.isBlank()
                )
                return null
            }
            "MENUACT", "WINDOW" -> {
                val menuId = string("ID", "MENUID").ifBlank { "M0" }.trimEnd('/')
                val choices = menuItems.values.filter { it.id == menuId || it.id.startsWith(menuId + "/") }
                if (choices.isEmpty()) return null
                return YurisRuntimeEvent.ShowChoices(menuId, choices)
            }
            "MENUEND" -> {
                val id = string("ID")
                if (id.isBlank()) menuItems.clear()
                else menuItems.keys.removeAll { it == id || it.startsWith(id.trimEnd('/') + "/") }
                return null
            }
            "FLASH" -> {
                val rawColor = string("COLOR", "RGB")
                val color = rawColor.removePrefix("#").toLongOrNull(16)?.toInt()
                    ?: number(0xFFFFFFFF.toDouble(), "VALUE").toLong().toInt()
                val time = number(250.0, "TIME", "MSEC", "MS").toLong().coerceIn(1L, MAX_WAIT_MILLIS)
                return YurisRuntimeEvent.ScreenFlash(color, time)
            }
            "SAVE" -> return YurisRuntimeEvent.SaveRequested(string("SLOT", "NAME", "NO").ifBlank { "quick" })
            "LOAD" -> return YurisRuntimeEvent.LoadRequested(string("SLOT", "NAME", "NO").ifBlank { "quick" })
            "LET", "INT", "FLT", "STR", "G_INT", "G_FLT", "G_STR", "S_INT", "S_FLT", "S_STR",
            "F_INT", "F_FLT", "F_STR" -> {
                val applied = instruction.operands.count { argument ->
                    val target = argument.expression.firstOrNull()
                    if (target?.opcode != 0x48 || target.operandBytes.size != 3) false
                    else {
                        val bytes = target.operandBytes
                        val tag = bytes[0].toInt() and 0xFF
                        val id = (bytes[1].toInt() and 0xFF) or ((bytes[2].toInt() and 0xFF) shl 8)
                        val rhs = argument.expression.drop(1)
                        val assigned = if (rhs.isEmpty()) YurisValue.ZERO else expressionVm.evaluate(rhs)
                        variables.applyAssignment(tag, id, argument.assignment.code, assigned)
                        true
                    }
                }
                if (applied == 0) return YurisRuntimeEvent.Unsupported(name, instruction.lineNumber)
                return null
            }
            "END" -> return YurisRuntimeEvent.Finished
            "INPUT", "MOUSE", "FPS", "MATH", "VARINFO", "SOUNDINFO", "LABEL", "RETURNCODE",
            "TASK", "TASKINFO", "TASKEND", "CGINFO" -> return null
        }
        return YurisRuntimeEvent.Unsupported(name, instruction.lineNumber)
    }

    companion object {
        private const val FRAME_MILLIS = 16L
        private const val MAX_WAIT_MILLIS = 60_000L
    }
}

/**
 * Deterministic scenario VM. Unknown scenario commands are reported and skipped; unknown
 * expression opcodes fail closed. Recursion and loop nesting have conservative limits.
 */
class YurisScriptVm(
    private val program: YurisYstbProgram,
    val variables: YurisVariableStore,
    labels: Map<String, Long> = emptyMap(),
    private val maxCallDepth: Int = 64,
    private val maxLoopDepth: Int = 64,
    private val maxIfDepth: Int = 64
) {
    private val dispatcher = YurisCommandDispatcher(variables)
    private val expressionVm = YurisExpressionVm(variables)
    private val labelsByName = labels.mapKeys { normalizeLabel(it.key) }
    private val positionToIndex = program.instructions.mapIndexed { index, instruction ->
        instruction.codePosition to index
    }.toMap()
    private val ifBlocks: Map<Int, IfBlock>
    private val loopEnds: Map<Int, Int>
    private val loopStarts: Map<Int, Int>
    private val activeIfStack = ArrayList<IfFrame>()
    private val loopStack = ArrayList<LoopFrame>()
    private val callStack = ArrayList<Int>()
    var programCounter: Int = 0
        private set
    var isFinished: Boolean = false
        private set

    private data class IfBlock(val elseIndex: Int?, val endIndex: Int)
    private data class IfFrame(val startIndex: Int, val endIndex: Int)
    private data class LoopFrame(val startIndex: Int, val endIndex: Int, var remaining: Long)

    init {
        require(maxCallDepth in 1..64)
        require(maxLoopDepth in 1..64)
        require(maxIfDepth in 1..64)
        val ifMutable = LinkedHashMap<Int, IfBlock>()
        val loopMutable = LinkedHashMap<Int, Int>()
        val loopStartMutable = LinkedHashMap<Int, Int>()
        val ifOpen = ArrayList<Pair<Int, Int?>>()
        val loopOpen = ArrayList<Int>()
        program.instructions.forEachIndexed { index, instruction ->
            when (instruction.commandName.uppercase()) {
                "IF" -> {
                    if (ifOpen.size >= maxIfDepth) throw IOException("The YU-RIS IF nesting limit was exceeded.")
                    ifOpen.add(index to null)
                }
                "ELSE" -> {
                    val open = ifOpen.lastOrNull() ?: throw IOException("YSTB contains ELSE without IF.")
                    ifOpen[ifOpen.lastIndex] = open.first to index
                }
                "IFEND" -> {
                    val open = ifOpen.removeLastOrNull() ?: throw IOException("YSTB contains IFEND without IF.")
                    ifMutable[open.first] = IfBlock(open.second, index)
                }
                "LOOP" -> {
                    if (loopOpen.size >= maxLoopDepth) throw IOException("The YU-RIS LOOP nesting limit was exceeded.")
                    loopOpen.add(index)
                }
                "LOOPEND" -> {
                    val start = loopOpen.removeLastOrNull() ?: throw IOException("YSTB contains LOOPEND without LOOP.")
                    loopMutable[start] = index
                    loopStartMutable[index] = start
                }
            }
        }
        if (ifOpen.isNotEmpty() || loopOpen.isNotEmpty()) {
            throw IOException("YSTB contains an unterminated IF or LOOP block.")
        }
        ifBlocks = ifMutable
        loopEnds = loopMutable
        loopStarts = loopStartMutable
    }

    fun runUntilEvent(maxInstructions: Int = 10_000): YurisRuntimeEvent {
        require(maxInstructions > 0)
        repeat(maxInstructions) {
            val event = step()
            if (event != null) return event
            if (isFinished) return YurisRuntimeEvent.Finished
        }
        return YurisRuntimeEvent.Delay(1L)
    }

    fun step(): YurisRuntimeEvent? {
        if (isFinished) return YurisRuntimeEvent.Finished
        if (programCounter !in program.instructions.indices) {
            isFinished = true
            return YurisRuntimeEvent.Finished
        }
        val currentIndex = programCounter
        val instruction = program.instructions[currentIndex]
        val name = instruction.commandName.uppercase()

        when (name) {
            "IF" -> {
                val block = ifBlocks[currentIndex] ?: throw IOException("IF block metadata is missing.")
                val condition = eval(instruction.operands.firstOrNull()).isTruthy()
                val existing = activeIfStack.indexOfLast { it.startIndex == currentIndex }
                if (condition) {
                    if (existing < 0) {
                        if (activeIfStack.size >= maxIfDepth) throw IOException("The YU-RIS IF stack limit was exceeded.")
                        activeIfStack += IfFrame(currentIndex, block.endIndex)
                    }
                    programCounter = currentIndex + 1
                } else {
                    if (existing >= 0) {
                        while (activeIfStack.size > existing) activeIfStack.removeAt(activeIfStack.lastIndex)
                    }
                    programCounter = block.elseIndex?.plus(1) ?: block.endIndex + 1
                }
                return null
            }
            "ELSE" -> {
                val block = ifBlocks.entries.firstOrNull { it.value.elseIndex == currentIndex }?.value
                    ?: throw IOException("ELSE block metadata is missing.")
                val active = activeIfStack.indexOfLast { it.endIndex == block.endIndex }
                if (active >= 0) {
                    while (activeIfStack.size > active) activeIfStack.removeAt(activeIfStack.lastIndex)
                    programCounter = block.endIndex + 1
                } else {
                    programCounter = currentIndex + 1
                }
                return null
            }
            "IFEND" -> {
                val active = activeIfStack.indexOfLast { it.endIndex == currentIndex }
                if (active >= 0) activeIfStack.removeAt(active)
                programCounter++
                return null
            }
            "LOOP" -> {
                val end = loopEnds[currentIndex] ?: throw IOException("LOOP block metadata is missing.")
                val existing = loopStack.lastOrNull { it.startIndex == currentIndex }
                if (existing != null) {
                    programCounter++
                    return null
                }
                if (loopStack.size >= maxLoopDepth) throw IOException("The YU-RIS LOOP stack limit was exceeded.")
                val count = eval(instruction.operands.firstOrNull()).asNumber().toLong()
                if (count <= 0L) {
                    programCounter = end + 1
                } else {
                    loopStack += LoopFrame(currentIndex, end, count)
                    programCounter++
                }
                return null
            }
            "LOOPEND" -> {
                val frame = loopStack.lastOrNull()
                if (frame == null || frame.endIndex != currentIndex) {
                    programCounter++
                } else {
                    frame.remaining--
                    if (frame.remaining > 0L) programCounter = frame.startIndex + 1
                    else {
                        loopStack.removeAt(loopStack.lastIndex)
                        programCounter++
                    }
                }
                return null
            }
            "LOOPBREAK" -> {
                val level = evalNamed(instruction, "LV").asNumber().toInt().coerceAtLeast(1)
                val frameIndex = (loopStack.size - level).coerceAtLeast(0)
                val frame = loopStack.getOrNull(frameIndex)
                if (frame != null) {
                    while (loopStack.size > frameIndex) loopStack.removeAt(loopStack.lastIndex)
                    programCounter = frame.endIndex + 1
                } else programCounter++
                return null
            }
            "LOOPCONTINUE" -> {
                val frame = loopStack.lastOrNull() ?: run { programCounter++; return null }
                programCounter = frame.endIndex
                return null
            }
            "IFBREAK" -> {
                val level = evalNamed(instruction, "LV").asNumber().toInt().coerceAtLeast(1)
                val frameIndex = activeIfStack.size - level
                val frame = activeIfStack.getOrNull(frameIndex)
                if (frame != null) {
                    while (activeIfStack.size > frameIndex) activeIfStack.removeAt(activeIfStack.lastIndex)
                    programCounter = frame.endIndex + 1
                } else programCounter = currentIndex + 1
                return null
            }
            "IFCONTINUE" -> {
                val level = evalNamed(instruction, "LV").asNumber().toInt().coerceAtLeast(1)
                val frameIndex = activeIfStack.size - level
                val frame = activeIfStack.getOrNull(frameIndex)
                if (frame != null) {
                    while (activeIfStack.size > frameIndex + 1) activeIfStack.removeAt(activeIfStack.lastIndex)
                    programCounter = frame.startIndex
                } else programCounter = currentIndex + 1
                return null
            }
            "GO", "GOSUB" -> {
                val targetName = labelArgument(instruction)
                val position = labelsByName[normalizeLabel(targetName)]
                    ?: targetName.toLongOrNull()
                    ?: throw IOException("YU-RIS label not found: " + targetName)
                val target = positionToIndex[position]
                    ?: throw IOException("YU-RIS label target is outside the loaded script: " + targetName)
                if (name == "GOSUB") {
                    if (callStack.size >= maxCallDepth) throw IOException("The YU-RIS GOSUB nesting limit was exceeded.")
                    callStack += currentIndex + 1
                }
                programCounter = target
                return null
            }
            "RETURN" -> {
                if (callStack.isEmpty()) {
                    isFinished = true
                    return YurisRuntimeEvent.Finished
                }
                programCounter = callStack.removeAt(callStack.lastIndex)
                return null
            }
            "END" -> {
                isFinished = true
                return YurisRuntimeEvent.Finished
            }
            else -> {
                programCounter++
                return dispatcher.dispatch(instruction)
            }
        }
    }

    fun startAtLabel(label: String) {
        val target = labelsByName[normalizeLabel(label)]
            ?: throw IOException("YU-RIS entry label not found: " + label)
        programCounter = positionToIndex[target]
            ?: throw IOException("YU-RIS entry label target is outside the loaded script.")
        isFinished = false
    }

    fun snapshot(): YurisVmSnapshot = YurisVmSnapshot(
        programCounter = programCounter,
        variables = variables.snapshot(),
        callStack = callStack.toList(),
        loopFrames = loopStack.map { YurisLoopSnapshot(it.startIndex, it.endIndex, it.remaining) },
        finished = isFinished,
        ifFrames = activeIfStack.map { YurisIfSnapshot(it.startIndex, it.endIndex) }
    )

    fun restore(snapshot: YurisVmSnapshot) {
        require(snapshot.programCounter in 0..program.instructions.size)
        require(snapshot.callStack.size <= maxCallDepth)
        require(snapshot.loopFrames.size <= maxLoopDepth)
        require(snapshot.ifFrames.size <= maxIfDepth)
        programCounter = snapshot.programCounter
        isFinished = snapshot.finished
        variables.restore(snapshot.variables)
        callStack.clear()
        callStack.addAll(snapshot.callStack.filter { it in 0..program.instructions.size })
        loopStack.clear()
        snapshot.loopFrames.forEach { frame ->
            require(frame.startIndex in program.instructions.indices)
            require(loopEnds[frame.startIndex] == frame.endIndex)
            loopStack += LoopFrame(frame.startIndex, frame.endIndex, frame.remaining.coerceAtLeast(0L))
        }
        activeIfStack.clear()
        snapshot.ifFrames.forEach { frame ->
            require(frame.startIndex in program.instructions.indices)
            require(ifBlocks[frame.startIndex]?.endIndex == frame.endIndex)
            activeIfStack += IfFrame(frame.startIndex, frame.endIndex)
        }
    }

    private fun eval(operand: io.github.helterfall.ramen.parser.yuris.YurisYstbOperand?): YurisValue {
        if (operand == null) return YurisValue.ZERO
        operand.textValue?.let { return YurisValue.StringValue(it) }
        return if (operand.expression.isEmpty()) YurisValue.ZERO else expressionVm.evaluate(operand.expression)
    }

    private fun evalNamed(instruction: YurisYstbInstruction, name: String): YurisValue {
        val operand = instruction.operands.firstOrNull { it.parameterName.equals(name, true) }
        return eval(operand)
    }

    private fun labelArgument(instruction: YurisYstbInstruction): String {
        val operand = instruction.operands.firstOrNull { it.parameterName.equals("LABEL", true) }
            ?: instruction.operands.firstOrNull()
            ?: throw IOException("YU-RIS " + instruction.commandName + " has no label operand.")
        val raw = eval(operand).asString().trim()
        return raw.removePrefix("#=").removeSurrounding("\"").removeSurrounding("'")
    }

    private fun normalizeLabel(raw: String): String =
        raw.trim().removePrefix("#=").removeSurrounding("\"").removeSurrounding("'").lowercase()

    data class YurisLoopSnapshot(val startIndex: Int, val endIndex: Int, val remaining: Long)
    data class YurisIfSnapshot(val startIndex: Int, val endIndex: Int)
}

data class YurisVmSnapshot(
    val programCounter: Int,
    val variables: Map<String, String>,
    val callStack: List<Int>,
    val loopFrames: List<YurisScriptVm.YurisLoopSnapshot>,
    val finished: Boolean,
    val ifFrames: List<YurisScriptVm.YurisIfSnapshot> = emptyList(),
    val scriptId: Int = 0,
    val projectCallStack: List<YurisProjectControlSnapshot> = emptyList()
)
