package io.github.helterfall.ramen.runtime.yuris

import io.github.helterfall.ramen.parser.yuris.YurisYstbInstruction
import io.github.helterfall.ramen.parser.yuris.YurisYstbProgram
import io.github.helterfall.ramen.parser.yuris.YurisYstdCounts
import java.io.IOException

data class YurisProjectScript(
    val scriptId: Int,
    val sourcePath: String,
    val program: YurisYstbProgram,
    val compiledFileName: String? = null
)

data class YurisProjectControlSnapshot(
    val scriptId: Int,
    val programCounter: Int,
    val loopFrames: List<YurisScriptVm.YurisLoopSnapshot>,
    val ifFrames: List<YurisScriptVm.YurisIfSnapshot>
)

/** Project-level VM: YSLB script ids resolve against parsed YSTL entries and loaded YSTB programs. */
class YurisProjectVm(
    scripts: Map<Int, YurisProjectScript>,
    private val variables: YurisVariableStore,
    labels: List<YurisLabel>,
    entryScriptId: Int,
    val globalCounts: YurisYstdCounts? = null,
    private val maxCallDepth: Int = 64,
    private val maxLoopDepth: Int = 64,
    private val maxIfDepth: Int = 64,
    private val scriptLoader: ((Int) -> YurisProjectScript?)? = null,
    private val onUnknownCommand: ((Int, YurisYstbInstruction) -> Unit)? = null
) {
    private data class IfBlock(val elseIndex: Int?, val endIndex: Int)
    private data class LoopFrame(
        val startIndex: Int,
        val endIndex: Int,
        var remaining: Long,
        val total: Long = remaining
    )
    private data class IfFrame(val startIndex: Int, val endIndex: Int)
    private data class ExecutionFrame(
        val scriptId: Int,
        var pc: Int,
        val loops: MutableList<LoopFrame> = ArrayList(),
        val ifs: MutableList<IfFrame> = ArrayList()
    )
    private data class Layout(
        val positionToIndex: Map<Long, Int>,
        val ifBlocks: Map<Int, IfBlock>,
        val loopEnds: Map<Int, Int>
    )

    private val scripts = scripts.toMutableMap()
    private val labels = labels.groupBy { normalizeLabel(it.name) }
    private val layouts = LinkedHashMap<Int, Layout>()
    private val dispatcher = YurisCommandDispatcher(variables)
    private val expressionVm = YurisExpressionVm(variables)
    private val calls = ArrayList<ExecutionFrame>()
    private var active = ExecutionFrame(entryScriptId, 0)
    var isFinished: Boolean = false
        private set

    init {
        require(maxCallDepth in 1..64)
        require(maxLoopDepth in 1..64)
        require(maxIfDepth in 1..64)
        if (this.scripts.isEmpty()) throw IOException("The YU-RIS project has no compiled scripts.")
        if (entryScriptId !in this.scripts) throw IOException("The YU-RIS entry script is missing.")
        this.scripts.forEach { (scriptId, script) -> layouts[scriptId] = buildLayout(script.program) }
    }

    private fun ensureScript(scriptId: Int): YurisProjectScript? {
        scripts[scriptId]?.let { return it }
        val loaded = scriptLoader?.invoke(scriptId) ?: return null
        if (loaded.scriptId != scriptId) {
            throw IOException("The YU-RIS script loader returned the wrong script id.")
        }
        scripts[scriptId] = loaded
        layouts[scriptId] = buildLayout(loaded.program)
        return loaded
    }

    val currentScriptId: Int get() = active.scriptId
    val programCounter: Int get() = active.pc
    val currentScriptSourcePath: String? get() = scripts[active.scriptId]?.sourcePath
    val currentScriptCompiledFileName: String? get() = scripts[active.scriptId]?.compiledFileName
    var lastExecutedScriptSourcePath: String? = null
        private set
    var lastExecutedScriptCompiledFileName: String? = null
        private set

    fun startAtLabel(label: String) {
        val target = resolveLabel(label, currentScriptId)
            ?: throw IOException("YU-RIS entry label not found: " + label)
        active = ExecutionFrame(target.first.scriptId, target.second)
        isFinished = false
    }

    fun jumpToLabel(label: String): Boolean {
        val target = resolveLabel(label, currentScriptId) ?: return false
        if (target.first.scriptId == active.scriptId) {
            trimControlToLabel(target.first)
            active.pc = target.second
        } else {
            active = ExecutionFrame(target.first.scriptId, target.second)
        }
        isFinished = false
        return true
    }

    fun selectMenuCode(code: Int): Boolean =
        variables.setSystemVariable("_MENUCODE", null, YurisValue.NumberValue(code.toDouble()))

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
        val script = ensureScript(active.scriptId) ?: throw IOException("The active YU-RIS script is missing.")
        val instructions = script.program.instructions
        if (active.pc !in instructions.indices) return returnFromScript()
        val index = active.pc
        val instruction = instructions[index]
        lastExecutedScriptSourcePath = script.sourcePath
        lastExecutedScriptCompiledFileName = script.compiledFileName

        when (instruction.commandName.uppercase()) {
            "IF" -> {
                val block = layouts.getValue(active.scriptId).ifBlocks[index]
                    ?: throw IOException("IF block metadata is missing in script " + active.scriptId + ".")
                val truthy = eval(instruction.operands.firstOrNull()).isTruthy()
                val existing = active.ifs.indexOfLast { it.startIndex == index }
                if (truthy) {
                    if (existing < 0) {
                        if (active.ifs.size >= maxIfDepth) throw IOException("The YU-RIS IF stack limit was exceeded.")
                        active.ifs += IfFrame(index, block.endIndex)
                    }
                    active.pc++
                } else {
                    if (existing >= 0) while (active.ifs.size > existing) active.ifs.removeAt(active.ifs.lastIndex)
                    active.pc = block.elseIndex?.plus(1) ?: block.endIndex + 1
                }
                return null
            }
            "ELSE" -> {
                val block = layouts.getValue(active.scriptId).ifBlocks.values.firstOrNull { it.elseIndex == index }
                    ?: throw IOException("ELSE block metadata is missing.")
                val current = active.ifs.indexOfLast { it.endIndex == block.endIndex }
                if (current >= 0) {
                    while (active.ifs.size > current) active.ifs.removeAt(active.ifs.lastIndex)
                    active.pc = block.endIndex + 1
                } else active.pc++
                return null
            }
            "IFEND" -> {
                val current = active.ifs.indexOfLast { it.endIndex == index }
                if (current >= 0) active.ifs.removeAt(current)
                active.pc++
                return null
            }
            "LOOP" -> {
                val end = layouts.getValue(active.scriptId).loopEnds[index]
                    ?: throw IOException("LOOP block metadata is missing.")
                if (active.loops.any { it.startIndex == index }) {
                    active.pc++
                    return null
                }
                if (active.loops.size >= maxLoopDepth) throw IOException("The YU-RIS LOOP stack limit was exceeded.")
                val count = eval(instruction.operands.firstOrNull()).asNumber().toLong()
                if (count <= 0L) active.pc = end + 1
                else {
                    active.loops += LoopFrame(index, end, count, count)
                    variables.setSystemVariable("_LC", null, YurisValue.NumberValue(1.0))
                    active.pc++
                }
                return null
            }
            "LOOPEND" -> {
                val loop = active.loops.lastOrNull()
                if (loop == null || loop.endIndex != index) active.pc++
                else {
                    loop.remaining--
                    if (loop.remaining > 0L) {
                        active.pc = loop.startIndex + 1
                        variables.setSystemVariable(
                            "_LC",
                            null,
                            YurisValue.NumberValue((loop.total - loop.remaining + 1L).toDouble())
                        )
                    } else {
                        active.loops.removeAt(active.loops.lastIndex)
                        variables.setSystemVariable("_LC", null, YurisValue.ZERO)
                        active.pc++
                    }
                }
                return null
            }
            "LOOPBREAK" -> {
                val level = evalNamed(instruction, "LV").asNumber().toInt().coerceAtLeast(1)
                val target = active.loops.size - level
                val loop = active.loops.getOrNull(target)
                if (loop == null) active.pc++
                else {
                    while (active.loops.size > target) active.loops.removeAt(active.loops.lastIndex)
                    variables.setSystemVariable("_LC", null, YurisValue.ZERO)
                    active.pc = loop.endIndex + 1
                }
                return null
            }
            "LOOPCONTINUE" -> {
                active.pc = active.loops.lastOrNull()?.endIndex ?: index + 1
                return null
            }
            "IFBREAK" -> {
                val level = evalNamed(instruction, "LV").asNumber().toInt().coerceAtLeast(1)
                val target = active.ifs.size - level
                val branch = active.ifs.getOrNull(target)
                if (branch == null) active.pc++
                else {
                    while (active.ifs.size > target) active.ifs.removeAt(active.ifs.lastIndex)
                    active.pc = branch.endIndex + 1
                }
                return null
            }
            "IFCONTINUE" -> {
                val level = evalNamed(instruction, "LV").asNumber().toInt().coerceAtLeast(1)
                val target = active.ifs.size - level
                val branch = active.ifs.getOrNull(target)
                if (branch == null) active.pc++
                else {
                    while (active.ifs.size > target + 1) active.ifs.removeAt(active.ifs.lastIndex)
                    active.pc = branch.startIndex
                }
                return null
            }
            "GO", "GOSUB" -> {
                if (instruction.commandName.equals("GOSUB", true)) passParameters(instruction, "P")
                val name = labelArgument(instruction)
                val target = resolveLabel(name, currentScriptId)
                    ?: throw IOException("YU-RIS label not found: " + name)
                if (instruction.commandName.equals("GOSUB", true)) {
                    if (calls.size >= maxCallDepth) throw IOException("The cross-script YU-RIS GOSUB stack limit was exceeded.")
                    val caller = copyFrame(active)
                    caller.pc = index + 1
                    calls += caller
                }
                if (target.first.scriptId == active.scriptId) {
                    trimControlToLabel(target.first)
                    active.pc = target.second
                } else {
                    active = ExecutionFrame(target.first.scriptId, target.second)
                }
                return null
            }
            "RETURN" -> {
                passParameters(instruction, "R")
                return returnFromScript()
            }
            "END" -> {
                isFinished = true
                return YurisRuntimeEvent.Finished
            }
            else -> {
                active.pc++
                if (instruction.commandName.startsWith("UNKNOWN_", ignoreCase = true)) {
                    onUnknownCommand?.invoke(script.scriptId, instruction)
                    return null
                }
                return dispatcher.dispatch(instruction)
            }
        }
    }

    fun snapshot(): YurisVmSnapshot = YurisVmSnapshot(
        programCounter = active.pc,
        variables = variables.snapshot(),
        callStack = emptyList(),
        loopFrames = active.loops.map { YurisScriptVm.YurisLoopSnapshot(it.startIndex, it.endIndex, it.remaining) },
        finished = isFinished,
        ifFrames = active.ifs.map { YurisScriptVm.YurisIfSnapshot(it.startIndex, it.endIndex) },
        scriptId = active.scriptId,
        projectCallStack = calls.map { saved ->
            YurisProjectControlSnapshot(
                saved.scriptId,
                saved.pc,
                saved.loops.map { YurisScriptVm.YurisLoopSnapshot(it.startIndex, it.endIndex, it.remaining) },
                saved.ifs.map { YurisScriptVm.YurisIfSnapshot(it.startIndex, it.endIndex) }
            )
        }
    )

    fun restore(snapshot: YurisVmSnapshot) {
        if (snapshot.projectCallStack.size > maxCallDepth) throw IOException("The saved cross-script call stack is too deep.")
        ensureScript(snapshot.scriptId) ?: throw IOException("A saved YU-RIS script is missing.")
        snapshot.projectCallStack.forEach { saved ->
            ensureScript(saved.scriptId) ?: throw IOException("A saved YU-RIS script is missing.")
        }
        validateFrame(snapshot.scriptId, snapshot.programCounter, snapshot.loopFrames, snapshot.ifFrames)
        val restoredCalls = snapshot.projectCallStack.map { saved ->
            validateFrame(saved.scriptId, saved.programCounter, saved.loopFrames, saved.ifFrames)
            executionFrame(saved.scriptId, saved.programCounter, saved.loopFrames, saved.ifFrames)
        }
        variables.restore(snapshot.variables)
        active = executionFrame(snapshot.scriptId, snapshot.programCounter, snapshot.loopFrames, snapshot.ifFrames)
        calls.clear()
        calls.addAll(restoredCalls)
        isFinished = snapshot.finished
    }

    private fun returnFromScript(): YurisRuntimeEvent? {
        if (calls.isEmpty()) {
            isFinished = true
            return YurisRuntimeEvent.Finished
        }
        active = calls.removeAt(calls.lastIndex)
        return null
    }

    private fun passParameters(instruction: YurisYstbInstruction, prefix: String) {
        val parameter = Regex("^" + prefix + "(INT|STR|FLT)([0-9]*)$", RegexOption.IGNORE_CASE)
        instruction.operands.forEach { operand ->
            val match = parameter.matchEntire(operand.parameterName) ?: return@forEach
            val variableType = match.groupValues[1].uppercase()
            val index = match.groupValues[2].toIntOrNull() ?: 1
            val raw = eval(operand)
            val value = when (variableType) {
                "STR" -> YurisValue.StringValue(raw.asString())
                "INT" -> YurisValue.NumberValue(raw.asNumber().toLong().toDouble())
                else -> YurisValue.NumberValue(raw.asNumber())
            }
            variables.setSystemVariable("_" + prefix + variableType, index, value)
        }
    }

    private fun resolveLabel(name: String, preferredScriptId: Int): Pair<YurisLabel, Int>? {
        val candidates = labels[normalizeLabel(name)] ?: return null
        for (label in candidates.sortedByDescending { if (it.scriptId == preferredScriptId) 1 else 0 }) {
            ensureScript(label.scriptId) ?: continue
            val index = layouts[label.scriptId]?.positionToIndex?.get(label.codePosition) ?: continue
            return label to index
        }
        return null
    }

    private fun buildLayout(program: YurisYstbProgram): Layout {
        val ifBlocks = LinkedHashMap<Int, IfBlock>()
        val loopEnds = LinkedHashMap<Int, Int>()
        val ifOpen = ArrayList<Pair<Int, Int?>>()
        val loopOpen = ArrayList<Int>()
        program.instructions.forEachIndexed { index, instruction ->
            when (instruction.commandName.uppercase()) {
                "IF" -> {
                    if (ifOpen.size >= maxIfDepth) throw IOException("The YU-RIS IF nesting limit was exceeded.")
                    ifOpen += index to null
                }
                "ELSE" -> {
                    val open = ifOpen.lastOrNull() ?: throw IOException("YSTB contains ELSE without IF.")
                    ifOpen[ifOpen.lastIndex] = open.first to index
                }
                "IFEND" -> {
                    val open = ifOpen.removeLastOrNull() ?: throw IOException("YSTB contains IFEND without IF.")
                    ifBlocks[open.first] = IfBlock(open.second, index)
                }
                "LOOP" -> {
                    if (loopOpen.size >= maxLoopDepth) throw IOException("The YU-RIS LOOP nesting limit was exceeded.")
                    loopOpen += index
                }
                "LOOPEND" -> {
                    val start = loopOpen.removeLastOrNull() ?: throw IOException("YSTB contains LOOPEND without LOOP.")
                    loopEnds[start] = index
                }
            }
        }
        if (ifOpen.isNotEmpty() || loopOpen.isNotEmpty()) throw IOException("A YU-RIS script has an unterminated control block.")
        return Layout(
            program.instructions.mapIndexed { index, instruction -> instruction.codePosition to index }.toMap(),
            ifBlocks,
            loopEnds
        )
    }

    private fun trimControlToLabel(label: YurisLabel) {
        while (active.ifs.size > label.ifLevel) active.ifs.removeAt(active.ifs.lastIndex)
        while (active.loops.size > label.loopLevel) active.loops.removeAt(active.loops.lastIndex)
    }

    private fun copyFrame(source: ExecutionFrame) = ExecutionFrame(
        source.scriptId,
        source.pc,
        source.loops.map { it.copy() }.toMutableList(),
        source.ifs.toMutableList()
    )

    private fun executionFrame(
        scriptId: Int,
        pc: Int,
        loops: List<YurisScriptVm.YurisLoopSnapshot>,
        ifs: List<YurisScriptVm.YurisIfSnapshot>
    ) = ExecutionFrame(
        scriptId, pc,
        loops.map { LoopFrame(it.startIndex, it.endIndex, it.remaining) }.toMutableList(),
        ifs.map { IfFrame(it.startIndex, it.endIndex) }.toMutableList()
    )

    private fun validateFrame(
        scriptId: Int,
        pc: Int,
        loops: List<YurisScriptVm.YurisLoopSnapshot>,
        ifs: List<YurisScriptVm.YurisIfSnapshot>
    ) {
        val script = ensureScript(scriptId) ?: throw IOException("A saved YU-RIS script is missing.")
        if (pc !in 0..script.program.instructions.size || loops.size > maxLoopDepth || ifs.size > maxIfDepth) {
            throw IOException("A saved YU-RIS frame is invalid.")
        }
        loops.forEach { loop ->
            if (loop.startIndex !in script.program.instructions.indices ||
                layouts.getValue(scriptId).loopEnds[loop.startIndex] != loop.endIndex
            ) throw IOException("A saved YU-RIS LOOP frame is invalid.")
        }
        ifs.forEach { branch ->
            if (branch.startIndex !in script.program.instructions.indices ||
                layouts.getValue(scriptId).ifBlocks[branch.startIndex]?.endIndex != branch.endIndex
            ) throw IOException("A saved YU-RIS IF frame is invalid.")
        }
    }

    private fun eval(operand: io.github.helterfall.ramen.parser.yuris.YurisYstbOperand?): YurisValue {
        if (operand == null) return YurisValue.ZERO
        operand.textValue?.let { return YurisValue.StringValue(it) }
        return if (operand.expression.isEmpty()) YurisValue.ZERO else expressionVm.evaluate(operand.expression)
    }

    private fun evalNamed(instruction: YurisYstbInstruction, name: String): YurisValue =
        eval(instruction.operands.firstOrNull { it.parameterName.equals(name, true) })

    private fun labelArgument(instruction: YurisYstbInstruction): String {
        val operand = instruction.operands.firstOrNull { it.parameterName.equals("LABEL", true) }
            ?: instruction.operands.firstOrNull()
            ?: throw IOException("YU-RIS " + instruction.commandName + " has no label operand.")
        return eval(operand).asString().trim().removePrefix("#=").removeSurrounding("\"").removeSurrounding("'")
    }

    private fun normalizeLabel(value: String): String =
        value.trim().removePrefix("#=").removeSurrounding("\"").removeSurrounding("'").lowercase()
}
