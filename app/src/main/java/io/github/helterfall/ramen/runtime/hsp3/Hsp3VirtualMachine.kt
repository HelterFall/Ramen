package io.github.helterfall.ramen.runtime.hsp3

import io.github.helterfall.ramen.parser.Hsp3StringEncoding
import java.io.IOException
import java.util.ArrayDeque
import java.util.Calendar
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ThreadLocalRandom
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

interface Hsp3FileStorage {
    /** Returns a bounded file/resource payload, or null when no matching file exists. */
    @Throws(IOException::class)
    fun read(name: String): ByteArray?

    /** File length without materializing its contents, or null when missing. */
    @Throws(IOException::class)
    fun size(name: String): Long? = read(name)?.size?.toLong()

    /** Writes bytes inside the imported game's private directory. */
    @Throws(IOException::class)
    fun write(name: String, offset: Int, bytes: ByteArray)

    /** Mutating filesystem operations are sandboxed by the storage implementation. */
    @Throws(IOException::class)
    fun delete(name: String): Boolean = false

    @Throws(IOException::class)
    fun mkdir(name: String): Boolean = false

    @Throws(IOException::class)
    fun chdir(name: String): Boolean = false
    fun dirlist(name: String, pattern: String = "*", mode: Int = 0): String = ""
    fun copy(source: String, destination: String): Boolean = false
    fun directoryInfo(index: Int): String = ""
}

object Hsp3UnavailableFileStorage : Hsp3FileStorage {
    override fun read(name: String): ByteArray? = null
    override fun write(name: String, offset: Int, bytes: ByteArray) = Unit
}

interface Hsp3AudioPlayer {
    @Throws(IOException::class)
    fun load(bank: Int, encodedAudio: ByteArray, mode: Int)
    @Throws(IOException::class)
    fun play(bank: Int)
    @Throws(IOException::class)
    fun stop(bank: Int)
    fun close()
}

object Hsp3UnavailableAudioPlayer : Hsp3AudioPlayer {
    override fun load(bank: Int, encodedAudio: ByteArray, mode: Int) = Unit
    override fun play(bank: Int) = Unit
    override fun stop(bank: Int) = Unit
    override fun close() = Unit
}

sealed class Hsp3Instruction {
    internal var sourceCodeOffset: Int = -1
    internal var sourceTokenType: Int = -1
    internal var sourceTokenId: Long? = null
    data class Screen(val id: Int, val width: Int, val height: Int) : Hsp3Instruction()
    data class Buffer(val id: Int, val width: Int, val height: Int) : Hsp3Instruction()
    data class SelectSurface(val id: Int) : Hsp3Instruction()
    data class Picload(val name: String) : Hsp3Instruction()
    data class Cls(val mode: Int = 0) : Hsp3Instruction()
    data class Title(val value: String) : Hsp3Instruction()
    data class Width(val width: Int, val height: Int) : Hsp3Instruction()
    data class Palette(val arguments: List<Hsp3Expression?>) : Hsp3Instruction()
    data class Grect(
        val centerX: Int, val centerY: Int, val angleRadians: Double,
        val width: Int, val height: Int
    ) : Hsp3Instruction()
    data class FileExists(val fileName: Hsp3Expression) : Hsp3Instruction()
    data class Randomize(val seed: Hsp3Expression?) : Hsp3Instruction()
    data class Gcopy(
        val sourceId: Int,
        val sourceX: Int,
        val sourceY: Int,
        val width: Int,
        val height: Int,
        val destX: Int,
        val destY: Int
    ) : Hsp3Instruction()
    data class Boxf(val x1: Int, val y1: Int, val x2: Int, val y2: Int) : Hsp3Instruction()
    data class Mes(val value: String) : Hsp3Instruction()
    data class Pos(val x: Int, val y: Int) : Hsp3Instruction()
    data class Color(val red: Int, val green: Int, val blue: Int) : Hsp3Instruction()
    data class Font(val name: String, val size: Int, val style: Int) : Hsp3Instruction()
    data class Gmode(val mode: Int, val alpha: Int = 255) : Hsp3Instruction()
    data class Redraw(val enabled: Boolean) : Hsp3Instruction()
    data class Stick(
        val destinationVariable: Int,
        val nonTriggerMask: Int = 0,
        val destinationIndices: List<Hsp3Expression> = emptyList()
    ) : Hsp3Instruction()
    data class SetInt(val variable: Int, val value: Int) : Hsp3Instruction()
    data class AddInt(val variable: Int, val value: Int) : Hsp3Instruction()
    data class Assign(
        val variable: Int,
        val operator: Int,
        val expression: Hsp3Expression,
        val arrayIndices: List<Hsp3Expression> = emptyList(),
        val additionalExpressions: List<Hsp3Expression> = emptyList()
    ) : Hsp3Instruction()
    data class Dimension(
        val variable: Int,
        val dimensions: List<Hsp3Expression?>,
        val stringBuffer: Boolean = false
    ) : Hsp3Instruction()
    data class FileTransfer(
        val commandId: Int,
        val fileName: Hsp3Expression,
        val destinationVariable: Int,
        val size: Hsp3Expression? = null,
        val fileOffset: Hsp3Expression? = null
    ) : Hsp3Instruction()
    data class NativeCommand(
        val commandType: Int,
        val commandId: Int,
        val arguments: List<Hsp3Expression?>,
        val buttonUsesGosub: Boolean = false
    ) : Hsp3Instruction()
    data class GetKey(
        val destinationVariable: Int,
        val keyCode: Hsp3Expression,
        val destinationIndices: List<Hsp3Expression> = emptyList()
    ) : Hsp3Instruction()
    data class OnBranch(
        val selector: Hsp3Expression,
        val targets: List<Int>,
        val gosub: Boolean
    ) : Hsp3Instruction()
    data class OnCmdRegister(
        val targetCodeOffset: Int,
        val messageId: Hsp3Expression,
        val gosub: Boolean
    ) : Hsp3Instruction()
    data class ModuleFieldAssign(
        val parameterIndex: Int,
        val operator: Int,
        val expression: Hsp3Expression
    ) : Hsp3Instruction()
    data class ModuleCreate(
        val destinationVariable: Int,
        val structTagParameterIndex: Int,
        val initializers: List<Hsp3Expression?>
    ) : Hsp3Instruction()
    data class ModuleDelete(val destinationVariable: Int) : Hsp3Instruction()
    data class ModuleCall(
        val functionIndex: Int,
        val arguments: List<Hsp3Expression?>,
        val targetInstruction: Int
    ) : Hsp3Instruction()
    data class Jump(val targetInstruction: Int) : Hsp3Instruction()
    data class JumpIfZero(val variable: Int, val targetInstruction: Int) : Hsp3Instruction()
    data class JumpIfFalse(val condition: Hsp3Expression, val targetInstruction: Int) : Hsp3Instruction()
    data class Gosub(val targetInstruction: Int) : Hsp3Instruction()
    data class Return(val valueExpression: Hsp3Expression? = null) : Hsp3Instruction()
    data class Repeat(
        val count: Int,
        val exitInstruction: Int = -1,
        val initialValue: Int = 0,
        val countExpression: Hsp3Expression? = null,
        val initialValueExpression: Hsp3Expression? = null
    ) : Hsp3Instruction()
    object Loop : Hsp3Instruction()
    data class Break(val targetInstruction: Int) : Hsp3Instruction()
    data class Continue(
        val targetInstruction: Int,
        val countExpression: Hsp3Expression? = null
    ) : Hsp3Instruction()
    object Wait : Hsp3Instruction()
    data class WaitFor(
        val delayMillis: Long,
        val delayExpression: Hsp3Expression? = null,
        val delayMultiplier: Long = 1L
    ) : Hsp3Instruction()
    data class AwaitFor(
        val delayMillis: Long,
        val delayExpression: Hsp3Expression? = null,
        val delayMultiplier: Long = 1L
    ) : Hsp3Instruction()
    object End : Hsp3Instruction()
    data class Unsupported(
        val commandType:Int,val commandId:Int,val codeOffset:Int=-1,
        val tokenType:Int=-1,val tokenValue:Long=0L,val detail:String="",val fatal:Boolean=false
    ) : Hsp3Instruction()
}

/** Input contract uses OpenHSP's stick bit assignments and VK-style getkey IDs. */
fun interface Hsp3InputProvider {
    /** Current held-button mask: arrows 1/2/4/8, space 16, enter 32, esc 128, Z/X 2048/4096. */
    fun stickMask(): Int

    fun stickMask(checkActiveWindow: Boolean): Int = stickMask()

    fun mousePosition(): Pair<Int, Int> = 0 to 0

    fun isKeyDown(keyCode: Int): Boolean {
        val bit = when (keyCode) {
            37 -> 1
            38 -> 2
            39 -> 4
            40 -> 8
            32 -> 16
            13 -> 32
            17 -> 64
            27 -> 128
            9 -> 1024
            90 -> 2048
            88 -> 4096
            67 -> 8192
            65 -> 16384
            87 -> 32768
            68 -> 65536
            83 -> 131072
            else -> 0
        }
        return bit != 0 && stickMask() and bit != 0
    }
}

enum class Hsp3VmStatus {
    READY,
    YIELDED,
    ENDED,
    FAILED
}

data class Hsp3VmRuntimeDiagnostic(
    val programCounter: Int,
    val codeOffset: Int,
    val instruction: String,
    val commandType: Int?,
    val commandId: Int?,
    val exceptionType: String,
    val message: String,
    val hostLocation: String,
    val occurrences: Int = 1
)

data class Hsp3VmInstructionTrace(
    val programCounter: Int,
    val codeOffset: Int,
    val tokenType: Int?,
    val id: Long?,
    val instruction: String,
    val arguments: List<String>
)

data class Hsp3VmFileAccessAttempt(
    val programCounter: Int,
    val codeOffset: Int,
    val tokenType: Int?,
    val id: Long?,
    val operation: String,
    val path: String,
    val result: String,
    val occurrences: Long = 1L
)

enum class Hsp3VmObjectType { BUTTON, INPUT, MESBOX, COMBOBOX, LISTBOX }

data class Hsp3VmObjectSnapshot(
 val id: Int,
 val type: Hsp3VmObjectType,
 val x: Int,
 val y: Int,
 val width: Int,
 val height: Int,
 val text: String,
 val items: List<String> = emptyList(),
 val selectedIndex: Int = 0,
 val variableIndex: Int? = null,
 val readOnly: Boolean = false,
 val enabled: Boolean = true,
 val visible: Boolean = true,
 val maxLength: Int = -1,
 val passwordChar: Char? = null,
 val dropDownHeight: Int = 0
)

data class Hsp3VmMenuItemSnapshot(
 val id: Int,
 val text: String,
 val enabled: Boolean = true,
 val checked: Boolean = false,
 val separator: Boolean = false,
 val level: Int = 0
)

data class Hsp3VmMenuSnapshot(
 val attached: Boolean = false,
 val items: List<Hsp3VmMenuItemSnapshot> = emptyList()
)

data class Hsp3VmSnapshot(
    val programCounter: Int,
    val executedInstructions: Long,
    val status: Hsp3VmStatus,
    val variables: Map<Int, Int>,
    val errorMessage: String? = null,
    val values: Map<Int, Hsp3RuntimeValue> = emptyMap(),
    val yieldDelayMillis: Long = 0L,
    val arrayValues: Map<Pair<Int, List<Int>>, Hsp3RuntimeValue> = emptyMap(),
    val diagnostics: List<String> = emptyList(),
    val runtimeDiagnostics: List<Hsp3VmRuntimeDiagnostic> = emptyList(),
    val instructionTrace: List<Hsp3VmInstructionTrace> = emptyList(),
    val fileAccessAttempts: List<Hsp3VmFileAccessAttempt> = emptyList(),
    val fileAccessAttemptsTotal: Long = 0L,
    val fileAccessAttemptsDropped: Long = 0L,
    val virtualObjects: List<Hsp3VmObjectSnapshot> = emptyList(),
    val menu: Hsp3VmMenuSnapshot = Hsp3VmMenuSnapshot()
)

/**
 * Bounded HSP VM for decoded OpenHSP CS expressions and the Android 2D/input
 * command profile. Variable values retain HSP int/double/string types. Branches
 * and loop/call stacks are bounded, and every runSlice has an instruction cap.
 */
class Hsp3VirtualMachine(
    private val graphics: Hsp3Graphics,
    private val input: Hsp3InputProvider = Hsp3InputProvider { 0 },
    private val maxCallDepth: Int = DEFAULT_MAX_CALL_DEPTH,
    private val maxLoopDepth: Int = DEFAULT_MAX_LOOP_DEPTH,
    private val fileStorage: Hsp3FileStorage = Hsp3UnavailableFileStorage,
    private val audio: Hsp3AudioPlayer = Hsp3UnavailableAudioPlayer,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val externalLibraries: io.github.helterfall.ramen.parser.Hsp3ExternalLibraryManifest =
        io.github.helterfall.ramen.parser.Hsp3ExternalLibraryManifest.EMPTY,
    private val externalCallShim: Hsp3ExternalCallShim = Hsp3ExternalCallShim(),
    /** Diagnostic-only execution records command failures and advances past the failed instruction. */
    private val collectRuntimeDiagnostics: Boolean = false
) {
    private data class SharedInstructionBudget(var remaining: Int)

    private data class VirtualHspObject(
        val id: Int,
        val type: Hsp3VmObjectType,
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val text: String,
        val variableReference: Hsp3VariableReference? = null,
        val callbackCodeOffset: Int? = null,
        val callbackGosub: Boolean = false,
        val items: List<String> = emptyList(),
        val maxLength: Int = -1,
        val readOnly: Boolean = false,
        val enabled: Boolean = true,
        val visible: Boolean = true,
        val selectedIndex: Int = 0,
        val passwordChar: Char? = null,
        val selectionStart: Int = 0,
        val selectionEnd: Int = 0,
        val dropDownHeight: Int = 0
    )

    private data class VirtualMenuEntry(
        val id: Int,
        val text: String,
        val enabled: Boolean,
        val checked: Boolean,
        val separator: Boolean,
        val submenuHandle: Int? = null
    )

    private sealed interface PendingHostEvent {
        data class TextChanged(val objectId: Int, val text: String) : PendingHostEvent
        data class SelectionChanged(val objectId: Int, val selectedIndex: Int) : PendingHostEvent
        data class ObjectActivated(val objectId: Int) : PendingHostEvent
        data class MenuCommand(val commandId: Int) : PendingHostEvent
    }

    private data class RepeatFrame(
        val bodyStart: Int,
        val exitInstruction: Int,
        val endCount: Long?,
        var current: Int
    )

    private val variables = linkedMapOf<Int, Hsp3RuntimeValue>()
    private val arrayDefaultValues = linkedMapOf<Int, Hsp3RuntimeValue>()
    /** Stable sandbox addresses returned by varptr(); native imports never dereference them. */
    private val variablePointerHandles = linkedMapOf<Pair<Int, List<Int>>, Int>()
    private var nextVariablePointerHandle = 0x10000
    private var selectedNoteReference: Hsp3VariableReference? = null
    private var previousNoteReference: Hsp3VariableReference? = null
    private val commandEventTargets = linkedMapOf<Int, Int>()
    private val commandEventGosubModes = linkedMapOf<Int, Boolean>()
    private val pendingHostEvents = ConcurrentLinkedQueue<PendingHostEvent>()
    private val virtualObjects = linkedMapOf<Int, VirtualHspObject>()
    private var nextVirtualObjectId = 0
    private var objectWidth = 64
    private var objectHeight = 24
    private var objectMinY = 0
    private val virtualMenus = linkedMapOf<Int, MutableList<VirtualMenuEntry>>()
    private var nextVirtualMenuHandle = VIRTUAL_MENU_HANDLE_BASE
    private var attachedMenuHandle: Int? = null
    private var iparamValue = 0
    private var wparamValue = 0
    private var lparamValue = 0
    private val arrayDimensions = linkedMapOf<Int, List<Int>>()
    private val arrayValues = linkedMapOf<Pair<Int, List<Int>>, Hsp3RuntimeValue>()
    private val stringBuffers = linkedMapOf<Int, ByteArray>()
    /** Initial byte capacity for each element of an sdim array. */
    private val stringArrayBufferSizes = linkedMapOf<Int, Int>()
    /** Lazily materialized StrAlloc-backed storage for individual sdim array elements. */
    private val stringArrayBuffers = linkedMapOf<Pair<Int, List<Int>>, ByteArray>()
    private val callStack = ArrayDeque<Int>()
    private val repeatStack = ArrayDeque<RepeatFrame>()
    private var programCounter = 0
    private var executedInstructions = 0L
    private var previousStickMask = 0
    private var status = Hsp3VmStatus.READY
    private var errorMessage: String? = null
    private var yieldDelayMillis = 0L
    private var lastAwaitTickMillis: Long? = null
    private var pendingAwaitDeadlineMillis: Long? = null
    private var hspStat = 0
    private var statValue = 0
    private var hspError = 0
    private var stringSize = 0
    private var referenceString = ""
    private var referenceDouble = 0.0
    private var randomGenerator = java.util.Random()
    private var activeInstructionBudget: SharedInstructionBudget? = null
    private var easeType = 0
    private var easeReverse = 0
    private var easeStart = 0.0
    private var easeDiff = 0.0
    private var easeStartOriginal = 0.0
    private var easeDiffOriginal = 0.0
    private val ease4096 = 1.0 / 4096.0
    private val vmDiagnostics = mutableListOf<String>()
    private val runtimeDiagnosticRecords = linkedMapOf<String, Hsp3VmRuntimeDiagnostic>()
    private val instructionTrace = ArrayDeque<Hsp3VmInstructionTrace>()
    private val fileAccessAttemptRecords = linkedMapOf<String, Hsp3VmFileAccessAttempt>()
    private var fileAccessAttemptsTotal = 0L
    private var fileAccessAttemptsDropped = 0L
    private val handledExternalCallKeys = mutableSetOf<String>()
    private data class ModuleFrame(
        val functionIndex: Int,
        val returnInstruction: Int,
        val callDepthAtEntry: Int,
        val localValues: MutableMap<Int, Hsp3RuntimeValue>,
        val instance: Hsp3RuntimeValue.ModuleValue?,
        var returnValue: Hsp3RuntimeValue? = null
    )
    private val moduleCallStack = ArrayDeque<ModuleFrame>()
    private var activeInstructions: List<Hsp3Instruction> = emptyList()
    private var instructionAddressMap: Map<Int, Int> = emptyMap()

    init {
        require(maxCallDepth > 0)
        require(maxLoopDepth > 0)
    }

    fun runSlice(
        instructions: List<Hsp3Instruction>,
        instructionBudget: Int = DEFAULT_INSTRUCTION_BUDGET,
        includeState: Boolean = true
    ): Hsp3VmSnapshot {
        require(instructionBudget > 0)
        if (status == Hsp3VmStatus.ENDED || status == Hsp3VmStatus.FAILED) {
            return snapshot(includeState)
        }

        activeInstructions = instructions
        instructionAddressMap = instructions.mapIndexedNotNull { index, instruction ->
            instruction.sourceCodeOffset.takeIf { it >= 0 }?.let { it to index }
        }.toMap()
        drainPendingHostEvents(instructions.size)

        // Drain host events before honoring the old await deadline so button and
        // WM_COMMAND callbacks can wake a script waiting in its main loop.
        pendingAwaitDeadlineMillis?.let { deadline ->
            val now = monotonicMillis()
            val remaining = if (deadline > now) deadline - now else 0L
            if (remaining > 0L) {
                status = Hsp3VmStatus.YIELDED
                yieldDelayMillis = remaining
                return snapshot(includeState)
            }
            lastAwaitTickMillis = now
            pendingAwaitDeadlineMillis = null
        }

        status = Hsp3VmStatus.READY
        yieldDelayMillis = 0L
        val inheritedBudget = activeInstructionBudget
        val sharedBudget = inheritedBudget ?: SharedInstructionBudget(instructionBudget).also {
            activeInstructionBudget = it
        }
        var remainingBudget = minOf(instructionBudget, sharedBudget.remaining)
        var currentInstructionIndex = -1
        var currentInstruction: Hsp3Instruction? = null

        try {
            while (remainingBudget > 0 && sharedBudget.remaining > 0) {
                if (programCounter !in instructions.indices) {
                    status = Hsp3VmStatus.ENDED
                    break
                }
                val instruction = instructions[programCounter]
                currentInstructionIndex = programCounter
                currentInstruction = instruction
                remainingBudget -= 1
                sharedBudget.remaining -= 1
                executedInstructions += 1
                recordInstructionTrace(programCounter, instruction)

                try {
                    when (instruction) {
                    is Hsp3Instruction.Screen -> {
                        graphics.screen(instruction.id, instruction.width, instruction.height)
                        programCounter += 1
                    }
                    is Hsp3Instruction.Buffer -> {
                        graphics.buffer(instruction.id, instruction.width, instruction.height)
                        programCounter += 1
                    }
                    is Hsp3Instruction.SelectSurface -> {
                        graphics.gsel(instruction.id)
                        programCounter += 1
                    }
                    is Hsp3Instruction.Picload -> {
                        withFileAccessAttempt("picload", instruction.name) {
                            graphics.picload(instruction.name)
                        }
                        programCounter += 1
                    }
                    is Hsp3Instruction.Cls -> {
                        graphics.cls(instruction.mode)
                        programCounter += 1
                    }
                    is Hsp3Instruction.Title -> {
                        graphics.title(instruction.value)
                        programCounter += 1
                    }
                    is Hsp3Instruction.Width -> {
                        graphics.width(instruction.width, instruction.height)
                        programCounter += 1
                    }
                    is Hsp3Instruction.Palette -> {
                        graphics.palette(instruction.arguments.map { it?.let(::evaluate) })
                        programCounter += 1
                    }
                    is Hsp3Instruction.Grect -> {
                        graphics.grect(
                            instruction.centerX, instruction.centerY, instruction.angleRadians,
                            instruction.width, instruction.height
                        )
                        programCounter += 1
                    }
                    is Hsp3Instruction.Gcopy -> {
                        graphics.gcopy(
                            instruction.sourceId, instruction.sourceX, instruction.sourceY,
                            instruction.width, instruction.height, instruction.destX, instruction.destY
                        )
                        programCounter += 1
                    }
                    is Hsp3Instruction.Boxf -> {
                        graphics.boxf(instruction.x1, instruction.y1, instruction.x2, instruction.y2)
                        programCounter += 1
                    }
                    is Hsp3Instruction.Mes -> {
                        graphics.mes(instruction.value)
                        programCounter += 1
                    }
                    is Hsp3Instruction.Pos -> {
                        graphics.pos(instruction.x, instruction.y)
                        programCounter += 1
                    }
                    is Hsp3Instruction.Color -> {
                        graphics.color(instruction.red, instruction.green, instruction.blue)
                        programCounter += 1
                    }
                    is Hsp3Instruction.Font -> {
                        graphics.font(instruction.name, instruction.size, instruction.style)
                        programCounter += 1
                    }
                    is Hsp3Instruction.Gmode -> {
                        graphics.gmode(instruction.mode, instruction.alpha)
                        programCounter += 1
                    }
                    is Hsp3Instruction.Redraw -> {
                        graphics.redraw(instruction.enabled)
                        programCounter += 1
                    }
                    is Hsp3Instruction.Stick -> {
                        val indices = instruction.destinationIndices.map { evaluate(it).asInt() }
                        readStick(
                            instruction.destinationVariable,
                            indices,
                            instruction.nonTriggerMask,
                            true
                        )
                        programCounter += 1
                    }
                    is Hsp3Instruction.SetInt -> {
                        variables[instruction.variable] = Hsp3RuntimeValue.IntegerValue(instruction.value)
                        programCounter += 1
                    }
                    is Hsp3Instruction.AddInt -> {
                        val old = valueOf(instruction.variable)
                        val rhs = Hsp3RuntimeValue.IntegerValue(instruction.value)
                        variables[instruction.variable] = calculate(
                            Hsp3BytecodeDecoder.CALCCODE_ADD, old, rhs
                        )
                        programCounter += 1
                    }
                    is Hsp3Instruction.Dimension -> {
                        if (instruction.stringBuffer) {
                            val size = instruction.dimensions.firstOrNull()
                                ?.let { evaluate(it).asInt() } ?: DEFAULT_STRING_BUFFER_SIZE
                            val stringDimensions = instruction.dimensions.drop(1)
                                .mapNotNull { expression -> expression?.let { evaluate(it).asInt() } }
                            val invalidDimensions = stringDimensions.size > 4 ||
                                stringDimensions.any { it <= 0 || it > MAX_ARRAY_DIMENSION }
                            val elementCount = if (invalidDimensions) {
                                MAX_ARRAY_ELEMENTS + 1L
                            } else {
                                stringDimensions.fold(1L) { total, dimension ->
                                    if (total > MAX_ARRAY_ELEMENTS / dimension.toLong()) {
                                        MAX_ARRAY_ELEMENTS + 1L
                                    } else {
                                        total * dimension.toLong()
                                    }
                                }
                            }
                            if (size !in 1..MAX_STRING_BUFFER_BYTES) {
                                throw IOException("HSP sdim buffer size is outside the configured bound.")
                            }
                            if (invalidDimensions || elementCount > MAX_ARRAY_ELEMENTS) {
                                throw IOException("HSP sdim array dimensions exceed the configured bounds.")
                            }

                            stringBuffers.remove(instruction.variable)
                            stringArrayBuffers.keys.removeAll { it.first == instruction.variable }
                            arrayValues.keys.removeAll { it.first == instruction.variable }
                            if (stringDimensions.isEmpty()) {
                                stringArrayBufferSizes.remove(instruction.variable)
                                arrayDimensions.remove(instruction.variable)
                                arrayDefaultValues.remove(instruction.variable)
                                stringBuffers[instruction.variable] = ByteArray(size)
                                variables[instruction.variable] = Hsp3RuntimeValue.StringValue("")
                            } else {
                                // OpenHSP's string PVal owns one independent flexible buffer
                                // for every element in the d1*d2*d3*d4 pointer array.
                                stringArrayBufferSizes[instruction.variable] = size
                                arrayDefaultValues[instruction.variable] = Hsp3RuntimeValue.StringValue("")
                                arrayDimensions[instruction.variable] = stringDimensions
                                variables.remove(instruction.variable)
                            }
                        } else {
                            stringBuffers.remove(instruction.variable)
                            stringArrayBufferSizes.remove(instruction.variable)
                            stringArrayBuffers.keys.removeAll { it.first == instruction.variable }
                            val previousValue = variables[instruction.variable]
                                ?: arrayDefaultValues[instruction.variable]
                                ?: Hsp3RuntimeValue.IntegerValue(0)
                            val requested = instruction.dimensions
                                .mapNotNull { expression -> expression?.let { evaluate(it).asInt() } }
                                .ifEmpty { listOf(1) }
                            val invalidDimensions = requested.size !in 1..5 ||
                                requested.any { it <= 0 || it > MAX_ARRAY_DIMENSION }
                            val elementCount = if (invalidDimensions) {
                                MAX_ARRAY_ELEMENTS + 1L
                            } else {
                                requested.fold(1L) { total, size ->
                                    if (total > MAX_ARRAY_ELEMENTS / size.toLong()) {
                                        MAX_ARRAY_ELEMENTS + 1L
                                    } else {
                                        total * size.toLong()
                                    }
                                }
                            }
                            if (invalidDimensions || elementCount > MAX_ARRAY_ELEMENTS) {
                                throw IOException("HSP array dimensions exceed the configured bounds.")
                            }
                            arrayDimensions[instruction.variable] = requested
                            arrayDefaultValues[instruction.variable] = zeroValueLike(previousValue)
                            arrayValues.keys.removeAll { it.first == instruction.variable }
                            variables.remove(instruction.variable)
                        }
                        programCounter += 1
                    }
                    is Hsp3Instruction.Assign -> {
                        if (instruction.additionalExpressions.isNotEmpty() &&
                            instruction.operator != Hsp3BytecodeDecoder.CALCCODE_EQ
                        ) {
                            throw IOException("Comma-separated HSP assignment requires '='.")
                        }
                        val indices = instruction.arrayIndices.map { evaluate(it).asInt() }
                        val old = readVariable(instruction.variable, indices)
                        val rhs = evaluate(instruction.expression)
                        val value = if (instruction.operator == Hsp3BytecodeDecoder.CALCCODE_EQ) {
                            rhs
                        } else {
                            calculate(instruction.operator, old, rhs)
                        }
                        if (instruction.additionalExpressions.isEmpty()) {
                            writeVariable(instruction.variable, indices, value)
                        } else {
                            val dimensions = arrayDimensions[instruction.variable]
                            if (dimensions == null) {
                                if (indices.isNotEmpty()) {
                                    throw IOException("HSP comma-separated assignment target is not an array.")
                                }
                                val elementCount = instruction.additionalExpressions.size.toLong() + 1L
                                if (elementCount > MAX_ARRAY_ELEMENTS) {
                                    throw IOException("HSP comma-separated assignment exceeds the array limit.")
                                }
                                // OpenHSP's flexible one-dimensional variables grow when
                                // code_assign_multi() writes beyond their initial element.
                                arrayDimensions[instruction.variable] = listOf(elementCount.toInt())
                                variables.remove(instruction.variable)
                                arrayValues[instruction.variable to listOf(0)] = value
                            } else {
                                writeVariable(instruction.variable, indices, value)
                            }

                            val activeDimensions = arrayDimensions[instruction.variable]
                                ?: throw IOException("HSP comma-separated assignment target is not an array.")
                            val baseIndices = if (indices.isEmpty()) {
                                List(activeDimensions.size) { 0 }
                            } else {
                                indices
                            }
                            if (baseIndices.size != activeDimensions.size) {
                                throw IOException("HSP array assignment index count does not match its dimensions.")
                            }
                            var firstIndex = baseIndices.first()
                            instruction.additionalExpressions.forEach { nextExpression ->
                                firstIndex = Math.addExact(firstIndex, 1)
                                val nextIndices = baseIndices.toMutableList()
                                nextIndices[0] = firstIndex
                                val nextValue = evaluate(nextExpression)
                                if (nextValue.javaClass != value.javaClass) {
                                    throw IOException("HSP comma-separated array values must keep the variable type.")
                                }
                                // code_arrayint2() can extend a flexible one-dimensional array.
                                if (activeDimensions.size == 1 && firstIndex >= activeDimensions[0]) {
                                    if (firstIndex >= MAX_ARRAY_DIMENSION) {
                                        throw IOException("HSP array dimension exceeds the configured bounds.")
                                    }
                                    arrayDimensions[instruction.variable] = listOf(firstIndex + 1)
                                }
                                writeVariable(instruction.variable, nextIndices, nextValue)
                            }
                        }
                        programCounter += 1
                    }
                    is Hsp3Instruction.FileTransfer -> {
                        executeFileTransfer(instruction)
                        programCounter += 1
                    }
                    is Hsp3Instruction.FileExists -> {
                        val fileName = evaluate(instruction.fileName).asString()
                        val length = withFileAccessAttempt("exist", fileName) {
                            fileStorage.size(fileName)
                        }
                        stringSize = length?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: -1
                        statValue = stringSize
                        programCounter += 1
                    }
                    is Hsp3Instruction.Randomize -> {
                        val seed = instruction.seed?.let { evaluate(it).asInt().toLong() }
                            ?: (System.currentTimeMillis() / 1_000L)
                        randomGenerator = java.util.Random(seed)
                        programCounter += 1
                    }
                    is Hsp3Instruction.NativeCommand -> {
                        executeNative(instruction)
                        programCounter += 1
                    }
                    is Hsp3Instruction.GetKey -> {
                        val keyCode = evaluate(instruction.keyCode).asInt()
                        val indices = instruction.destinationIndices.map { evaluate(it).asInt() }
                        writeVariable(
                            instruction.destinationVariable,
                            indices,
                            Hsp3RuntimeValue.IntegerValue(if (input.isKeyDown(keyCode)) 1 else 0)
                        )
                        programCounter += 1
                    }
                    is Hsp3Instruction.OnBranch -> {
                        val selected = evaluate(instruction.selector).asInt()
                        val target = instruction.targets.getOrNull(selected)
                        if (target == null) {
                            programCounter += 1
                        } else if (instruction.gosub) {
                            if (callStack.size >= maxCallDepth) {
                                throw IOException("HSP on-gosub stack exceeded its configured depth.")
                            }
                            callStack.addLast(programCounter + 1)
                            programCounter = checkedTarget(target, instructions.size)
                        } else {
                            programCounter = checkedTarget(target, instructions.size)
                        }
                    }
                    is Hsp3Instruction.OnCmdRegister -> {
                        val messageId = evaluate(instruction.messageId).asInt()
                        commandEventTargets[messageId] = instruction.targetCodeOffset
                        commandEventGosubModes[messageId] = instruction.gosub
                        programCounter += 1
                    }
                    is Hsp3Instruction.ModuleFieldAssign -> {
                        val value = evaluate(instruction.expression)
                        val updated = if (instruction.operator == Hsp3BytecodeDecoder.CALCCODE_EQ) {
                            value
                        } else {
                            calculate(
                                instruction.operator,
                                readModuleField(instruction.parameterIndex),
                                value
                            )
                        }
                        writeModuleField(instruction.parameterIndex, updated)
                        programCounter += 1
                    }
                    is Hsp3Instruction.ModuleCreate -> {
                        createModuleInstance(instruction)
                        programCounter += 1
                    }
                    is Hsp3Instruction.ModuleDelete -> {
                        deleteModuleInstance(instruction.destinationVariable)
                        programCounter += 1
                    }
                    is Hsp3Instruction.ModuleCall -> {
                        val frame = createModuleFrame(
                            instruction.functionIndex,
                            instruction.arguments,
                            programCounter + 1
                        )
                        if (moduleCallStack.size >= maxCallDepth) {
                            throw IOException("HSP module-call stack exceeded its configured depth.")
                        }
                        moduleCallStack.addLast(frame)
                        programCounter = checkedTarget(instruction.targetInstruction, instructions.size)
                    }
                    is Hsp3Instruction.Jump -> {
                        programCounter = checkedTarget(instruction.targetInstruction, instructions.size)
                    }
                    is Hsp3Instruction.JumpIfZero -> {
                        programCounter = if ((valueOf(instruction.variable).asInt()) == 0) {
                            checkedTarget(instruction.targetInstruction, instructions.size)
                        } else programCounter + 1
                    }
                    is Hsp3Instruction.JumpIfFalse -> {
                        val value = evaluate(instruction.condition)
                        programCounter = if (value.asInt() == 0) {
                            checkedTarget(instruction.targetInstruction, instructions.size)
                        } else programCounter + 1
                    }
                    is Hsp3Instruction.Gosub -> {
                        if (callStack.size >= maxCallDepth) {
                            throw IOException("HSP gosub stack exceeded its configured depth.")
                        }
                        callStack.addLast(programCounter + 1)
                        programCounter = checkedTarget(instruction.targetInstruction, instructions.size)
                    }
                    is Hsp3Instruction.Return -> {
                        val moduleFrame = moduleCallStack.lastOrNull()
                        if (moduleFrame != null && callStack.size <= moduleFrame.callDepthAtEntry) {
                            moduleFrame.returnValue = instruction.valueExpression?.let(::evaluate)
                            moduleCallStack.removeLast()
                            programCounter = checkedTarget(moduleFrame.returnInstruction, instructions.size)
                        } else {
                            if (callStack.isEmpty()) throw IOException("HSP return has no matching gosub.")
                            programCounter = callStack.removeLast()
                        }
                    }
                    is Hsp3Instruction.Repeat -> {
                        val repeatCount = instruction.countExpression
                            ?.let { evaluate(it).asInt() } ?: instruction.count
                        val initialValue = instruction.initialValueExpression
                            ?.let { evaluate(it).asInt() } ?: instruction.initialValue
                        val exit = if (instruction.exitInstruction >= 0) {
                            checkedTarget(instruction.exitInstruction, instructions.size)
                        } else {
                            findMatchingLoop(instructions, programCounter + 1) + 1
                        }
                        if (repeatCount == 0) {
                            programCounter = exit
                        } else {
                            if (repeatStack.size >= maxLoopDepth) {
                                throw IOException("HSP repeat stack exceeded its configured depth.")
                            }
                            val endCount = if (repeatCount < 0) null
                                else initialValue.toLong() + repeatCount.toLong()
                            repeatStack.addLast(
                                RepeatFrame(programCounter + 1, exit, endCount, initialValue)
                            )
                            programCounter += 1
                        }
                    }
                    Hsp3Instruction.Loop -> {
                        val frame = repeatStack.lastOrNull()
                        if (frame == null) {
                            vmDiagnostics += "loop at instruction $programCounter has no active repeat; skipped."
                            programCounter += 1
                        } else {
                            programCounter = advanceRepeat(frame, instructions.size)
                        }
                    }
                    is Hsp3Instruction.Break -> {
                        if (repeatStack.isNotEmpty()) repeatStack.removeLast()
                        else vmDiagnostics += "break at instruction $programCounter has no active repeat."
                        programCounter = checkedTarget(instruction.targetInstruction, instructions.size)
                    }
                    is Hsp3Instruction.Continue -> {
                        val frame = repeatStack.lastOrNull()
                        if (frame == null) {
                            vmDiagnostics += "continue at instruction $programCounter has no active repeat."
                            programCounter = checkedTarget(instruction.targetInstruction, instructions.size)
                        } else {
                            val nextCount = instruction.countExpression
                                ?.let { evaluate(it).asInt() } ?: (frame.current + 1)
                            frame.current = nextCount - 1
                            programCounter = checkedTarget(
                                instruction.targetInstruction,
                                instructions.size
                            )
                        }
                    }
                    is Hsp3Instruction.AwaitFor -> {
                        val requestedDelay = instruction.delayExpression
                            ?.let { evaluate(it).asInt().toLong() * instruction.delayMultiplier }
                            ?: instruction.delayMillis
                        val delay = requestedDelay.coerceIn(0L, MAX_WAIT_MS)
                        val now = monotonicMillis()
                        val lastTick = lastAwaitTickMillis ?: now
                        val deadline = try {
                            Math.addExact(lastTick, delay)
                        } catch (_: ArithmeticException) {
                            Long.MAX_VALUE
                        }
                        val remaining = if (deadline > now) deadline - now else 0L
                        programCounter += 1
                        if (remaining > 0L && !collectRuntimeDiagnostics) {
                            pendingAwaitDeadlineMillis = deadline
                            status = Hsp3VmStatus.YIELDED
                            yieldDelayMillis = remaining
                            return snapshot(includeState)
                        }
                        if (collectRuntimeDiagnostics) pendingAwaitDeadlineMillis = null
                        lastAwaitTickMillis = now
                    }
                    Hsp3Instruction.Wait -> {
                        programCounter += 1
                        if (!collectRuntimeDiagnostics) {
                            status = Hsp3VmStatus.YIELDED
                            yieldDelayMillis = DEFAULT_WAIT_MS
                            return snapshot(includeState)
                        }
                    }
                    is Hsp3Instruction.WaitFor -> {
                        val requestedDelay = instruction.delayExpression
                            ?.let { evaluate(it).asInt().toLong() * instruction.delayMultiplier }
                            ?: instruction.delayMillis
                        val delay = requestedDelay.coerceIn(0L, MAX_WAIT_MS)
                        programCounter += 1
                        if (delay > 0L && !collectRuntimeDiagnostics) {
                            status = Hsp3VmStatus.YIELDED
                            yieldDelayMillis = delay
                            return snapshot(includeState)
                        }
                        // Diagnostic scans ignore time delays and inspect the next reachable instruction.
                    }
                    Hsp3Instruction.End -> {
                        status = Hsp3VmStatus.ENDED
                        return snapshot(includeState)
                    }
                    is Hsp3Instruction.Unsupported -> {
                        val message = instruction.detail.ifBlank {
                            "Unsupported HSP opcode type=${instruction.commandType} id=0x${instruction.commandId.toString(16)} at CS+0x${instruction.codeOffset.toString(16)}."
                        }
                        if (instruction.fatal) throw IOException(message)
                        vmDiagnostics += "$message (skipped; no Android host handler)."
                        programCounter += 1
                    }
                    }
                } catch (error: Exception) {
                    if (!collectRuntimeDiagnostics) throw error
                    recordRuntimeDiagnostic(currentInstructionIndex, instruction, error)
                    // The scan is best-effort: keep the VM state accumulated so far,
                    // skip this failed instruction and continue discovering later failures.
                    programCounter = currentInstructionIndex + 1
                    status = Hsp3VmStatus.READY
                    yieldDelayMillis = 0L
                    pendingAwaitDeadlineMillis = null
                }
            }
            if ((remainingBudget == 0 || sharedBudget.remaining == 0) &&
                programCounter in instructions.indices
            ) {
                status = Hsp3VmStatus.YIELDED
                yieldDelayMillis = BUDGET_YIELD_MS
            }
            return snapshot(includeState)
        } catch (error: Exception) {
            status = Hsp3VmStatus.FAILED
            hspError = 1
            val instruction = currentInstruction
            val commandContext = when (instruction) {
                is Hsp3Instruction.NativeCommand ->
                    "native(type=" + instruction.commandType + ", id=0x" +
                        instruction.commandId.toString(16) + ", args=" + instruction.arguments.size + ")"
                is Hsp3Instruction.Unsupported ->
                    "unsupported(type=" + instruction.commandType + ", id=0x" +
                        instruction.commandId.toString(16) + ")"
                null -> "no-current-instruction"
                else -> instruction.javaClass.simpleName
            }
            val sourceOffset = instruction?.sourceCodeOffset ?: -1
            val sourceLocation = if (sourceOffset >= 0) {
                "CS+0x" + sourceOffset.toString(16)
            } else {
                "CS+unknown"
            }
            val runtimeFrame = runtimeHostFrame(error)
            val hostLocation = runtimeFrame?.let {
                it.className.substringAfterLast('.') + "." + it.methodName +
                    "(" + it.fileName + ":" + it.lineNumber + ")"
            } ?: "host location unavailable"
            val reason = error.message ?: error.javaClass.simpleName
            errorMessage = error.javaClass.simpleName + ": " + reason +
                "; PC=" + currentInstructionIndex + "; " + sourceLocation +
                "; " + commandContext + "; " + hostLocation
            recordRuntimeDiagnostic(currentInstructionIndex, currentInstruction, error)
            vmDiagnostics += "Runtime stopped: " + errorMessage
            return snapshot(includeState)
        } finally {
            if (inheritedBudget == null) activeInstructionBudget = null
        }
    }

    /**
     * Prefer the originating application frame over a VM wrapper frame. Some
     * diagnostics enrich/rethrow host exceptions to add decoded operand context.
     */
    private fun runtimeHostFrame(error: Throwable): StackTraceElement? =
        generateSequence(error) { it.cause }
            .toList()
            .asReversed()
            .asSequence()
            .flatMap { it.stackTrace.asSequence() }
            .firstOrNull { it.className.startsWith("io.github.helterfall.ramen.") }

    private fun recordRuntimeDiagnostic(
        programCounter: Int,
        instruction: Hsp3Instruction?,
        error: Exception
    ) {
        val commandType = when (instruction) {
            is Hsp3Instruction.NativeCommand -> instruction.commandType
            is Hsp3Instruction.Unsupported -> instruction.commandType
            else -> null
        }
        val commandId = when (instruction) {
            is Hsp3Instruction.NativeCommand -> instruction.commandId
            is Hsp3Instruction.Unsupported -> instruction.commandId
            else -> null
        }
        val instructionName = when (instruction) {
            null -> "unknown"
            is Hsp3Instruction.NativeCommand -> "native"
            is Hsp3Instruction.Unsupported -> "unsupported"
            else -> instruction.javaClass.simpleName
        }
        val runtimeFrame = runtimeHostFrame(error)
        val hostLocation = runtimeFrame?.let {
            it.className.substringAfterLast('.') + "." + it.methodName +
                "(" + it.fileName + ":" + it.lineNumber + ")"
        } ?: "host location unavailable"
        val message = error.message ?: error.javaClass.simpleName
        val codeOffset = instruction?.sourceCodeOffset ?: -1
        val key = listOf(
            programCounter.toString(), codeOffset.toString(), commandType.toString(),
            commandId.toString(), error.javaClass.name, message, hostLocation
        ).joinToString("|")
        val previous = runtimeDiagnosticRecords[key]
        runtimeDiagnosticRecords[key] = if (previous == null) {
            Hsp3VmRuntimeDiagnostic(
                programCounter, codeOffset, instructionName, commandType, commandId,
                error.javaClass.simpleName, message, hostLocation
            )
        } else {
            previous.copy(occurrences = previous.occurrences + 1)
        }
    }

    private fun recordInstructionTrace(pc: Int, instruction: Hsp3Instruction) {
        if (!collectRuntimeDiagnostics) return
        val native = instruction as? Hsp3Instruction.NativeCommand
        val unsupported = instruction as? Hsp3Instruction.Unsupported
        val tokenType = instruction.sourceTokenType.takeIf { it >= 0 }
            ?: native?.commandType ?: unsupported?.tokenType
        val tokenId = instruction.sourceTokenId ?: native?.commandId?.toLong() ?: unsupported?.tokenValue
        val arguments = when (instruction) {
            is Hsp3Instruction.NativeCommand -> instruction.arguments.map(::traceExpression)
            is Hsp3Instruction.FileExists -> listOf(traceExpression(instruction.fileName))
            is Hsp3Instruction.FileTransfer -> listOf(
                "file=" + traceExpression(instruction.fileName),
                "destinationVariable=" + instruction.destinationVariable,
                "size=" + traceExpression(instruction.size),
                "offset=" + traceExpression(instruction.fileOffset)
            )
            is Hsp3Instruction.Picload -> listOf(instruction.name)
            is Hsp3Instruction.Stick -> listOf(
                "destinationVariable=" + instruction.destinationVariable,
                "nonTriggerMask=" + instruction.nonTriggerMask
            ) + instruction.destinationIndices.map(::traceExpression)
            is Hsp3Instruction.AwaitFor -> listOf(
                "delayMillis=" + instruction.delayMillis,
                "delayExpression=" + traceExpression(instruction.delayExpression)
            )
            is Hsp3Instruction.WaitFor -> listOf(
                "delayMillis=" + instruction.delayMillis,
                "delayExpression=" + traceExpression(instruction.delayExpression),
                "delayMultiplier=" + instruction.delayMultiplier
            )
            is Hsp3Instruction.Repeat -> listOf(
                "count=" + instruction.count,
                "initialValue=" + instruction.initialValue,
                "countExpression=" + traceExpression(instruction.countExpression),
                "initialValueExpression=" + traceExpression(instruction.initialValueExpression),
                "exitInstruction=" + instruction.exitInstruction
            )
            is Hsp3Instruction.JumpIfFalse -> listOf(
                "condition=" + traceExpression(instruction.condition),
                "target=" + instruction.targetInstruction
            )
            is Hsp3Instruction.Jump -> listOf("target=" + instruction.targetInstruction)
            is Hsp3Instruction.Gosub -> listOf("target=" + instruction.targetInstruction)
            is Hsp3Instruction.Continue -> listOf(
                "target=" + instruction.targetInstruction,
                "countExpression=" + traceExpression(instruction.countExpression)
            )
            Hsp3Instruction.End, Hsp3Instruction.Wait, Hsp3Instruction.Loop -> emptyList()
            else -> listOf(instruction.toString().take(MAX_TRACE_ARGUMENT_CHARS))
        }
        instructionTrace.addLast(
            Hsp3VmInstructionTrace(
                pc, instruction.sourceCodeOffset, tokenType, tokenId,
                instruction.javaClass.simpleName,
                arguments.map { it.take(MAX_TRACE_ARGUMENT_CHARS) }
            )
        )
        while (instructionTrace.size > MAX_INSTRUCTION_TRACE_ENTRIES) instructionTrace.removeFirst()
    }

    private fun traceExpression(expression: Hsp3Expression?): String =
        expression?.root?.toString()?.take(MAX_TRACE_ARGUMENT_CHARS) ?: "<omitted>"

    private fun recordFileAccessAttempt(operation: String, path: String, result: String) {
        if (!collectRuntimeDiagnostics) return
        fileAccessAttemptsTotal += 1L
        val instruction = activeInstructions.getOrNull(programCounter)
        val tokenType = instruction?.sourceTokenType?.takeIf { it >= 0 }
            ?: (instruction as? Hsp3Instruction.NativeCommand)?.commandType
        val id = instruction?.sourceTokenId ?: when (instruction) {
            is Hsp3Instruction.NativeCommand -> instruction.commandId.toLong()
            is Hsp3Instruction.Unsupported -> instruction.tokenValue
            else -> null
        }
        val boundedPath = path.take(MAX_FILE_ACCESS_PATH_CHARS)
        val boundedResult = result.take(MAX_FILE_ACCESS_RESULT_CHARS)
        val codeOffset = instruction?.sourceCodeOffset ?: -1
        val key = listOf(
            programCounter.toString(), codeOffset.toString(), tokenType.toString(),
            id.toString(), operation, boundedPath, boundedResult
        ).joinToString("|")
        val previous = fileAccessAttemptRecords[key]
        if (previous != null) {
            fileAccessAttemptRecords[key] = previous.copy(occurrences = previous.occurrences + 1L)
        } else if (fileAccessAttemptRecords.size < MAX_FILE_ACCESS_ATTEMPT_RECORDS) {
            fileAccessAttemptRecords[key] = Hsp3VmFileAccessAttempt(
                programCounter, codeOffset, tokenType, id, operation, boundedPath, boundedResult
            )
        } else {
            fileAccessAttemptsDropped += 1L
        }
    }

    private inline fun <T> withFileAccessAttempt(operation: String, path: String, block: () -> T): T {
        if (!collectRuntimeDiagnostics) return block()
        return try {
            val value = block()
            recordFileAccessAttempt(operation, path, if (value == null) "not_found" else "opened")
            value
        } catch (error: Exception) {
            recordFileAccessAttempt(
                operation, path,
                "error:${error.javaClass.simpleName}:${error.message ?: "no message"}"
            )
            throw error
        }
    }

    /**
     * Creates a public diagnostic snapshot. The frame runner requests only the
     * scalar control fields; copying the VM's growing variable/array maps every
     * frame would add O(state-size) work and garbage to the gameplay hot path.
     */
    fun snapshot(includeState: Boolean = true): Hsp3VmSnapshot {
        if (!includeState) {
            return Hsp3VmSnapshot(
                programCounter = programCounter,
                executedInstructions = executedInstructions,
                status = status,
                variables = emptyMap(),
                errorMessage = errorMessage,
                values = emptyMap(),
                yieldDelayMillis = yieldDelayMillis,
                arrayValues = emptyMap(),
                diagnostics = if (collectRuntimeDiagnostics) vmDiagnostics.toList() else emptyList(),
                runtimeDiagnostics = runtimeDiagnosticRecords.values.toList(),
                instructionTrace = if (collectRuntimeDiagnostics) instructionTrace.toList() else emptyList(),
                fileAccessAttempts = if (collectRuntimeDiagnostics) fileAccessAttemptRecords.values.toList() else emptyList(),
                fileAccessAttemptsTotal = if (collectRuntimeDiagnostics) fileAccessAttemptsTotal else 0L,
                fileAccessAttemptsDropped = if (collectRuntimeDiagnostics) fileAccessAttemptsDropped else 0L,
                virtualObjects = virtualObjectSnapshots(),
                menu = virtualMenuSnapshot()
            )
        }

        val numericValues = variables.mapValues { (_, value) -> value.asInt() }
        return Hsp3VmSnapshot(
            programCounter = programCounter,
            executedInstructions = executedInstructions,
            status = status,
            variables = numericValues,
            errorMessage = errorMessage,
            values = variables.toMap(),
            yieldDelayMillis = yieldDelayMillis,
            arrayValues = arrayValues.toMap(),
            diagnostics = vmDiagnostics.toList(),
            runtimeDiagnostics = runtimeDiagnosticRecords.values.toList(),
            instructionTrace = if (collectRuntimeDiagnostics) instructionTrace.toList() else emptyList(),
            fileAccessAttempts = if (collectRuntimeDiagnostics) fileAccessAttemptRecords.values.toList() else emptyList(),
            fileAccessAttemptsTotal = if (collectRuntimeDiagnostics) fileAccessAttemptsTotal else 0L,
            fileAccessAttemptsDropped = if (collectRuntimeDiagnostics) fileAccessAttemptsDropped else 0L,
            virtualObjects = virtualObjectSnapshots(),
            menu = virtualMenuSnapshot()
        )
    }


    private fun createVirtualObject(
        type: Hsp3VmObjectType,
        text: String,
        width: Int,
        height: Int,
        variableReference: Hsp3VariableReference? = null,
        callbackCodeOffset: Int? = null,
        callbackGosub: Boolean = false,
        items: List<String> = emptyList(),
        maxLength: Int = -1,
        readOnly: Boolean = false,
        selectedIndex: Int = 0,
        dropDownHeight: Int = 0
    ): Int {
        val position = graphics.currentPosition()
        val id = nextVirtualObjectId++
        val boundedHeight = height.coerceIn(1, 4096)
        virtualObjects[id] = VirtualHspObject(
            id = id,
            type = type,
            x = position.first,
            y = position.second,
            width = width.coerceIn(1, 4096),
            height = boundedHeight,
            text = text,
            variableReference = variableReference,
            callbackCodeOffset = callbackCodeOffset,
            callbackGosub = callbackGosub,
            items = items,
            maxLength = maxLength,
            readOnly = readOnly,
            selectedIndex = selectedIndex,
            dropDownHeight = dropDownHeight.coerceAtLeast(0)
        )
        graphics.pos(position.first, position.second + maxOf(boundedHeight, objectMinY))
        hspStat = id
        statValue = id
        return id
    }

    private fun virtualObjectSnapshots(): List<Hsp3VmObjectSnapshot> =
        virtualObjects.values.map { obj ->
            val boundValue = obj.variableReference?.let { reference ->
                readVariable(
                    reference.index,
                    reference.indices.map { evaluate(it).asInt() }
                )
            }
            val selectedIndex = boundValue?.asInt() ?: obj.selectedIndex
            val text = when (obj.type) {
                Hsp3VmObjectType.INPUT, Hsp3VmObjectType.MESBOX ->
                    boundValue?.asString() ?: obj.text
                Hsp3VmObjectType.LISTBOX, Hsp3VmObjectType.COMBOBOX ->
                    obj.items.getOrNull(selectedIndex).orEmpty()
                Hsp3VmObjectType.BUTTON -> obj.text
            }
            Hsp3VmObjectSnapshot(
                id = obj.id,
                type = obj.type,
                x = obj.x,
                y = obj.y,
                width = obj.width,
                height = obj.height,
                text = text,
                items = obj.items,
                selectedIndex = selectedIndex,
                variableIndex = obj.variableReference?.index,
                readOnly = obj.readOnly,
                enabled = obj.enabled,
                visible = obj.visible,
                maxLength = obj.maxLength,
                passwordChar = obj.passwordChar,
                dropDownHeight = obj.dropDownHeight
            )
        }

    private fun virtualMenuSnapshot(): Hsp3VmMenuSnapshot {
        val root = attachedMenuHandle ?: return Hsp3VmMenuSnapshot()
        val flattened = mutableListOf<Hsp3VmMenuItemSnapshot>()
        fun append(handle: Int, level: Int, visited: MutableSet<Int>) {
            if (level > 6 || !visited.add(handle)) return
            virtualMenus[handle].orEmpty().forEach { entry ->
                when {
                    entry.separator -> flattened += Hsp3VmMenuItemSnapshot(
                        id = -1, text = "", separator = true, level = level
                    )
                    entry.submenuHandle != null -> {
                        flattened += Hsp3VmMenuItemSnapshot(
                            id = -1,
                            text = entry.text,
                            enabled = entry.enabled,
                            checked = entry.checked,
                            level = level
                        )
                        append(entry.submenuHandle, level + 1, visited)
                    }
                    else -> flattened += Hsp3VmMenuItemSnapshot(
                        id = entry.id,
                        text = entry.text,
                        enabled = entry.enabled,
                        checked = entry.checked,
                        level = level
                    )
                }
            }
            visited.remove(handle)
        }
        append(root, 0, mutableSetOf())
        return Hsp3VmMenuSnapshot(attached = true, items = flattened)
    }

    private fun drainPendingHostEvents(instructionCount: Int) {
        var processed = 0
        while (processed < MAX_PENDING_HOST_EVENTS) {
            val event = pendingHostEvents.poll() ?: break
            processed += 1
            when (event) {
                is PendingHostEvent.TextChanged -> {
                    virtualObjects[event.objectId]?.let { obj ->
                        if (!obj.readOnly) setVirtualObjectBoundValue(
                            obj,
                            if (obj.maxLength >= 0) event.text.take(obj.maxLength) else event.text
                        )
                    }
                }
                is PendingHostEvent.SelectionChanged -> {
                    virtualObjects[event.objectId]?.let { obj ->
                        if (obj.type == Hsp3VmObjectType.LISTBOX ||
                            obj.type == Hsp3VmObjectType.COMBOBOX
                        ) setVirtualObjectSelection(obj, event.selectedIndex)
                    }
                }
                is PendingHostEvent.ObjectActivated -> {
                    virtualObjects[event.objectId]?.let { obj ->
                        if (obj.enabled && obj.visible) {
                            obj.callbackCodeOffset?.let { target ->
                                jumpToCodeOffset(target, obj.callbackGosub, instructionCount)
                            }
                        }
                    }
                }
                is PendingHostEvent.MenuCommand -> dispatchWin32Message(
                    WM_COMMAND, event.commandId and 0xFFFF, 0, instructionCount
                )
            }
        }
        if (pendingHostEvents.isNotEmpty()) {
            vmDiagnostics += "HSP UI event queue reached its per-frame processing limit."
        }
    }

    private fun setVirtualObjectBoundValue(obj: VirtualHspObject, text: String) {
        val reference = obj.variableReference ?: return
        val indices = reference.indices.map { evaluate(it).asInt() }
        val current = readVariable(reference.index, indices)
        val updated = when (current) {
            is Hsp3RuntimeValue.IntegerValue ->
                Hsp3RuntimeValue.IntegerValue(text.toIntOrNull() ?: 0)
            is Hsp3RuntimeValue.DoubleValue ->
                Hsp3RuntimeValue.DoubleValue(text.toDoubleOrNull() ?: 0.0)
            else -> Hsp3RuntimeValue.StringValue(text)
        }
        writeVariable(reference.index, indices, updated)
        virtualObjects[obj.id] = obj.copy(text = text)
    }

    private fun setVirtualObjectSelection(obj: VirtualHspObject, index: Int) {
        val selected = if (obj.items.isEmpty()) -1 else index.coerceIn(-1, obj.items.lastIndex)
        obj.variableReference?.let { reference ->
            val indices = reference.indices.map { evaluate(it).asInt() }
            writeVariable(
                reference.index, indices,
                Hsp3RuntimeValue.IntegerValue(selected)
            )
        }
        virtualObjects[obj.id] = obj.copy(selectedIndex = selected)
        hspStat = selected
        statValue = selected
    }

    private fun jumpToCodeOffset(
        codeOffset: Int,
        gosub: Boolean,
        instructionCount: Int
    ): Boolean {
        val target = instructionAddressMap[codeOffset]
            ?: if (instructionAddressMap.keys.maxOrNull()?.let { codeOffset > it } == true) {
                instructionCount
            } else null
        if (target == null) {
            vmDiagnostics += "HSP UI callback target CS+0x${codeOffset.toString(16)} is not decoded."
            return false
        }
        if (gosub) {
            if (callStack.size >= maxCallDepth) {
                vmDiagnostics += "HSP UI callback was ignored because the gosub stack is full."
                return false
            }
            callStack.addLast(programCounter)
        }
        programCounter = checkedTarget(target, instructionCount)
        pendingAwaitDeadlineMillis = null
        yieldDelayMillis = 0L
        status = Hsp3VmStatus.READY
        return true
    }

    private fun dispatchWin32Message(
        message: Int,
        wParam: Int,
        lParam: Int,
        instructionCount: Int
    ) {
        iparamValue = message
        wparamValue = wParam
        lparamValue = lParam
        val target = commandEventTargets[message] ?: return
        jumpToCodeOffset(
            target,
            commandEventGosubModes[message] == true,
            instructionCount
        )
    }

    private fun virtualObjectInfo(objectId: Int, field: Int): Int {
        val obj = virtualObjects[objectId] ?: return 0
        return when (field) {
            0 -> 0
            1 -> Hsp3ExternalCallShim.VIRTUAL_MAIN_WINDOW_HANDLE.toInt()
            2 -> VIRTUAL_OBJECT_HANDLE_BASE + objectId
            3 -> if (obj.type == Hsp3VmObjectType.LISTBOX ||
                obj.type == Hsp3VmObjectType.COMBOBOX
            ) obj.variableReference?.let { reference ->
                readVariable(
                    reference.index,
                    reference.indices.map { evaluate(it).asInt() }
                ).asInt()
            } ?: obj.selectedIndex else 0
            4 -> obj.maxLength
            else -> 0
        }
    }

    private fun readVirtualStringPointer(address: Int): String? {
        val reference = variablePointerHandles.entries.firstOrNull { it.value == address }?.key
            ?: return null
        return runCatching {
            readVariable(reference.first, reference.second).asString()
        }.getOrNull()
    }

    private fun executeVirtualSendMessage(arguments: List<Hsp3RuntimeValue?>) {
        fun arg(index: Int, default: Int = 0): Int =
            arguments.getOrNull(index)?.asInt() ?: default
        fun stringArg(index: Int): String? =
            (arguments.getOrNull(index) as? Hsp3RuntimeValue.StringValue)?.value
                ?: arguments.getOrNull(index)?.asInt()?.let(::readVirtualStringPointer)

        val handle = arg(0)
        val message = arg(1)
        val wParam = arg(2)
        val lParam = arg(3)
        var result = 0
        if (handle == Hsp3ExternalCallShim.VIRTUAL_MAIN_WINDOW_HANDLE.toInt() &&
            message == WM_COMMAND
        ) {
            dispatchWin32Message(WM_COMMAND, wParam and 0xFFFF, lParam, activeInstructions.size)
        } else {
            val objectId = handle - VIRTUAL_OBJECT_HANDLE_BASE
            val obj = virtualObjects[objectId]
            if (obj != null) {
                result = when (message) {
                    WM_SETTEXT -> {
                        val value = stringArg(3) ?: stringArg(2).orEmpty()
                        // readOnly constrains user edits, not programmatic WM_SETTEXT.
                        setVirtualObjectBoundValue(obj, value)
                        1
                    }
                    WM_GETTEXTLENGTH -> {
                        val live = virtualObjects[objectId] ?: obj
                        live.variableReference?.let { reference ->
                            readVariable(
                                reference.index,
                                reference.indices.map { evaluate(it).asInt() }
                            ).asString().length
                        } ?: live.text.length
                    }
                    WM_GETTEXT -> {
                        val live = virtualObjects[objectId] ?: obj
                        val value = live.variableReference?.let { reference ->
                            readVariable(
                                reference.index,
                                reference.indices.map { evaluate(it).asInt() }
                            ).asString()
                        } ?: live.text
                        val maxChars = if (wParam > 0) (wParam - 1).coerceAtLeast(0) else value.length
                        val copied = value.take(maxChars)
                        val destination = variablePointerHandles.entries
                            .firstOrNull { it.value == lParam }?.key
                        if (destination != null) {
                            writeVariable(
                                destination.first,
                                destination.second,
                                Hsp3RuntimeValue.StringValue(copied)
                            )
                        }
                        referenceString = copied
                        copied.length
                    }
                    EM_SETPASSWORDCHAR -> {
                        val char = stringArg(2)?.firstOrNull()
                            ?: wParam.toChar().takeIf { wParam != 0 }
                        virtualObjects[objectId] = obj.copy(passwordChar = char)
                        0
                    }
                    EM_SETREADONLY -> {
                        virtualObjects[objectId] = obj.copy(readOnly = wParam != 0)
                        1
                    }
                    EM_LIMITTEXT -> {
                        virtualObjects[objectId] = obj.copy(maxLength = wParam.coerceAtLeast(0))
                        0
                    }
                    EM_GETLIMITTEXT -> obj.maxLength
                    EM_SETSEL -> {
                        virtualObjects[objectId] = obj.copy(
                            selectionStart = wParam.coerceAtLeast(0),
                            selectionEnd = lParam.coerceAtLeast(0)
                        )
                        0
                    }
                    WM_ENABLE -> {
                        virtualObjects[objectId] = obj.copy(enabled = wParam != 0)
                        1
                    }
                    WM_SHOWWINDOW -> {
                        virtualObjects[objectId] = obj.copy(visible = wParam != 0)
                        0
                    }
                    CB_GETCURSEL, LB_GETCURSEL -> virtualObjectInfo(objectId, 3)
                    CB_SETCURSEL, LB_SETCURSEL -> {
                        setVirtualObjectSelection(obj, wParam)
                        wParam
                    }
                    CB_ADDSTRING, LB_ADDSTRING -> {
                        val value = stringArg(3) ?: stringArg(2).orEmpty()
                        val updated = obj.items + value
                        virtualObjects[objectId] = obj.copy(items = updated)
                        updated.lastIndex
                    }
                    CB_RESETCONTENT, LB_RESETCONTENT -> {
                        virtualObjects[objectId] = obj.copy(items = emptyList(), selectedIndex = -1)
                        0
                    }
                    else -> 0
                }
            }
        }
        hspStat = result
        statValue = result
        val key = "sendmsg:$handle:$message"
        if (handledExternalCallKeys.add(key)) {
            vmDiagnostics += "Virtual HSP sendmsg(${arguments.size} args) handled HWND=0x${handle.toString(16)} WM=0x${message.toString(16)} result=$result."
        }
    }

    private fun invokeVirtualWin32MenuApi(
        libraryName: String,
        functionName: String,
        arguments: List<Hsp3RuntimeValue?>
    ): Hsp3RuntimeValue? {
        val library = libraryName.substringAfterLast('/').substringAfterLast('\\').lowercase()
        val name = functionName.filter { it.isLetterOrDigit() }.lowercase()
        val supportedNames = setOf(
            "createmenu", "createpopupmenu", "appendmenua", "appendmenuw",
            "setmenu", "getmenu", "destroymenu", "drawmenubar",
            "enablemenuitem", "checkmenuitem"
        )
        if ((library != "user32.dll" && library != "user32") || name !in supportedNames) {
            return null
        }
        fun value(index: Int, default: Int = 0): Int =
            arguments.getOrNull(index)?.asInt() ?: default
        fun text(index: Int): String =
            (arguments.getOrNull(index) as? Hsp3RuntimeValue.StringValue)?.value
                ?: arguments.getOrNull(index)?.asInt()?.let(::readVirtualStringPointer)
                ?: ""

        var result = 0
        when (name) {
            "createmenu", "createpopupmenu" -> {
                val handle = nextVirtualMenuHandle++
                virtualMenus[handle] = mutableListOf()
                result = handle
            }
            "appendmenua", "appendmenuw" -> {
                val menuHandle = value(0)
                val flags = value(1)
                val itemOrSubmenu = value(2)
                val entries = virtualMenus[menuHandle]
                if (entries != null) {
                    val separator = flags and MF_SEPARATOR != 0
                    val submenuHandle = itemOrSubmenu.takeIf {
                        flags and MF_POPUP != 0 && virtualMenus.containsKey(it)
                    }
                    entries += VirtualMenuEntry(
                        id = if (submenuHandle == null) itemOrSubmenu and 0xFFFF else -1,
                        text = if (separator) "" else text(3),
                        enabled = flags and (MF_DISABLED or MF_GRAYED) == 0,
                        checked = flags and MF_CHECKED != 0,
                        separator = separator,
                        submenuHandle = submenuHandle
                    )
                    result = 1
                }
            }
            "setmenu" -> {
                val menuHandle = value(1)
                attachedMenuHandle = menuHandle.takeIf { virtualMenus.containsKey(it) }
                result = if (attachedMenuHandle != null) 1 else 0
            }
            "getmenu" -> result = attachedMenuHandle ?: 0
            "destroymenu" -> {
                val handle = value(0)
                virtualMenus.remove(handle)
                if (attachedMenuHandle == handle) attachedMenuHandle = null
                result = 1
            }
            "drawmenubar" -> result = 1
            "enablemenuitem", "checkmenuitem" -> {
                val menuHandle = value(0)
                val itemId = value(1) and 0xFFFF
                val flags = value(2)
                virtualMenus[menuHandle]?.indices?.forEach { index ->
                    val entry = virtualMenus[menuHandle]?.get(index) ?: return@forEach
                    if (entry.id == itemId) {
                        val updated = if (name == "enablemenuitem") {
                            entry.copy(enabled = flags and (MF_DISABLED or MF_GRAYED) == 0)
                        } else {
                            entry.copy(checked = flags and MF_CHECKED != 0)
                        }
                        virtualMenus[menuHandle]?.set(index, updated)
                    }
                }
                result = 1
            }
        }
        hspStat = result
        statValue = result
        return Hsp3RuntimeValue.IntegerValue(result)
    }

    private fun advanceRepeat(frame: RepeatFrame, instructionCount: Int): Int {
        frame.current += 1
        return if (frame.endCount != null && frame.current.toLong() >= frame.endCount) {
            repeatStack.removeLast()
            checkedTarget(frame.exitInstruction, instructionCount)
        } else {
            checkedTarget(frame.bodyStart, instructionCount)
        }
    }

    private fun executeNative(command: Hsp3Instruction.NativeCommand) {
        val args = command.arguments
        val evaluated = arrayOfNulls<Hsp3RuntimeValue>(args.size)
        val wasEvaluated = BooleanArray(args.size)
        fun resolved(index: Int): Hsp3RuntimeValue? {
            if (index !in args.indices) return null
            if (!wasEvaluated[index]) {
                evaluated[index] = args[index]?.let(::evaluate)
                wasEvaluated[index] = true
            }
            return evaluated[index]
        }
        fun arg(index: Int, default: Hsp3RuntimeValue = Hsp3RuntimeValue.IntegerValue(0)) =
            resolved(index) ?: default
        fun intArg(index: Int, default: Int = 0) =
            arg(index, Hsp3RuntimeValue.IntegerValue(default)).asInt()
        fun surfaceDimensions(): Pair<Int, Int> {
            // Match OpenHSP code_getdi defaults: 640x480 apply only when an
            // operand is omitted. An explicitly encoded zero must not silently
            // inherit the primary Android surface dimensions.
            return intArg(1, 640) to intArg(2, 480)
        }
        fun stringArg(index: Int, default: String = "") =
            arg(index, Hsp3RuntimeValue.StringValue(default)).asString()
        fun doubleArg(index: Int, default: Double = 0.0) =
            arg(index, Hsp3RuntimeValue.DoubleValue(default)).asDouble()
        fun resolvedArguments(): List<Hsp3RuntimeValue?> = args.indices.map(::resolved)

        if (command.commandType == Hsp3BytecodeDecoder.TYPE_INTCMD) {
            when (command.commandId) {
                Hsp3BytecodeDecoder.INTCMD_SETEASE -> {
                    val start = resolved(0)?.asDouble()
                        ?: throw IOException("HSP setease requires a starting value.")
                    val end = resolved(1)?.asDouble()
                        ?: throw IOException("HSP setease requires an ending value.")
                    setEase(intArg(2, easeType), start, end)
                }
                Hsp3BytecodeDecoder.INTCMD_NOTESEL -> {
                    val target = requiredVariable(args.getOrNull(0), "notesel destination")
                    previousNoteReference = selectedNoteReference
                    selectedNoteReference = target
                    if (readVariable(target.index, target.indices.map { evaluate(it).asInt() })
                            !is Hsp3RuntimeValue.StringValue
                    ) writeSelectedNote("")
                }
                Hsp3BytecodeDecoder.INTCMD_NOTEADD -> {
                    val lineText = stringArg(0)
                    val lines = selectedNoteLines()
                    val index = intArg(1, -1)
                    if (index < 0) lines += lineText
                    else lines.add(index.coerceAtMost(lines.size), lineText)
                    writeSelectedNote(lines.joinToString("\n"))
                    statValue = lines.size
                }
                Hsp3BytecodeDecoder.INTCMD_NOTEDEL -> {
                    val lines = selectedNoteLines()
                    val index = intArg(0)
                    if (index !in lines.indices) {
                        throw IOException("HSP notedel line index is outside the selected note buffer.")
                    }
                    lines.removeAt(index)
                    writeSelectedNote(lines.joinToString("\n"))
                    statValue = lines.size
                }
                Hsp3BytecodeDecoder.INTCMD_NOTELOAD -> {
                    val name = stringArg(0)
                    val payload = fileStorage.read(name)
                        ?: throw IOException("HSP noteload file was not found: " + name)
                    val limit = intArg(1, -1)
                    val count = if (limit < 0) payload.size else minOf(limit, payload.size)
                    val text = String(payload, 0, count, Hsp3StringEncoding.WINDOWS_31J)
                    writeSelectedNote(text)
                    stringSize = count
                }
                Hsp3BytecodeDecoder.INTCMD_NOTESAVE -> {
                    val name = stringArg(0)
                    val payload = selectedNoteText().toByteArray(Hsp3StringEncoding.WINDOWS_31J)
                    fileStorage.write(name, 0, payload)
                    stringSize = payload.size
                }
                Hsp3BytecodeDecoder.INTCMD_NOTEUNSEL -> {
                    selectedNoteReference = previousNoteReference
                    previousNoteReference = null
                }
                Hsp3BytecodeDecoder.INTCMD_NOTEGET -> {
                    val destination = requiredVariable(args.getOrNull(0), "noteget destination")
                    val line = selectedNoteLines().getOrNull(intArg(1, 0)) ?: ""
                    writeVariable(
                        destination.index,
                        destination.indices.map { evaluate(it).asInt() },
                        Hsp3RuntimeValue.StringValue(line)
                    )
                }
                Hsp3BytecodeDecoder.INTCMD_DELETE -> {
                    val name = stringArg(0)
                    if (!fileStorage.delete(name)) vmDiagnostics += "HSP delete could not remove '$name'."
                }
                Hsp3BytecodeDecoder.INTCMD_MKDIR -> {
                    val name = stringArg(0)
                    if (!fileStorage.mkdir(name)) vmDiagnostics += "HSP mkdir could not create '$name'."
                }
                Hsp3BytecodeDecoder.INTCMD_CHDIR -> {
                    val name = stringArg(0)
                    if (!fileStorage.chdir(name)) vmDiagnostics += "HSP chdir could not change to '$name'."
                }
                Hsp3BytecodeDecoder.INTCMD_DIRLIST -> {
                    val destination = requiredVariable(args.getOrNull(0), "dirlist destination")
                    val listing = fileStorage.dirlist(stringArg(1), "*", intArg(2, 0))
                    writeVariable(destination.index, destination.indices.map { evaluate(it).asInt() },
                        Hsp3RuntimeValue.StringValue(listing))
                    stringSize = listing.toByteArray(Hsp3StringEncoding.WINDOWS_31J).size
                }
                Hsp3BytecodeDecoder.INTCMD_BCOPY -> {
                    val source = stringArg(0)
                    val target = stringArg(1)
                    if (!fileStorage.copy(source, target)) vmDiagnostics += "HSP bcopy source '$source' was not found."
                }
                Hsp3BytecodeDecoder.INTCMD_ONCMD -> {
                    val label = resolved(0) as? Hsp3RuntimeValue.LabelValue
                    if (label != null) {
                        commandEventTargets[intArg(1)] = label.codeOffsetBytes
                    } else if (intArg(0) == 0) {
                        commandEventTargets.remove(intArg(1))
                    }
                }
                Hsp3BytecodeDecoder.INTCMD_MEMCPY -> {
                    val destination = requiredVariable(args.getOrNull(0), "memcpy destination")
                    val source = requiredVariable(args.getOrNull(1), "memcpy source")
                    if (destination.indices.isNotEmpty() || source.indices.isNotEmpty()) {
                        throw IOException("HSP memcpy requires base buffer variables.")
                    }
                    copyVariableBytes(
                        destination.index,
                        source.index,
                        intArg(2, 0),
                        intArg(3, 0),
                        intArg(4, 0)
                    )
                }
                Hsp3BytecodeDecoder.INTCMD_MEMSET -> {
                    val destination = requiredVariable(args.getOrNull(0), "memset destination")
                    if (destination.indices.isNotEmpty()) {
                        throw IOException("HSP memset requires a base buffer variable.")
                    }
                    fillVariableBytes(
                        destination.index,
                        intArg(1, 0),
                        intArg(2, 0),
                        intArg(3, 0)
                    )
                }
                else -> throw IOException("Unsupported HSP intcmd ID " + command.commandId + ".")
            }
            return
        }

        if (command.commandType == Hsp3BytecodeDecoder.TYPE_DLLCTRL) {
            executeDllControlCommand(command.commandId, resolvedArguments())
            return
        }

        if (command.commandType == Hsp3BytecodeDecoder.TYPE_MODCMD) {
            invokeExternalFunction(command.commandType, command.commandId, resolvedArguments())
            return
        }

        if (command.commandType == Hsp3BytecodeDecoder.TYPE_DLLFUNC ||
            command.commandType in Hsp3BytecodeDecoder.TYPE_USERDEF..0x0FFF
        ) {
            invokeExternalFunction(command.commandType, command.commandId, resolvedArguments())
            return
        }

        if (command.commandType == Hsp3BytecodeDecoder.TYPE_EXTCMD) {
            when (command.commandId) {
                Hsp3CommandIds.MMLOAD -> {
                    val fileName = stringArg(0)
                    val bank = intArg(1, 0)
                    val mode = intArg(2, 0)
                    optionalHostOperation("mmload") {
                        val encodedAudio = withFileAccessAttempt("mmload", fileName) {
                            fileStorage.read(fileName)
                        } ?: throw IOException("HSP mmload audio resource '$fileName' was not found.")
                        audio.load(bank, encodedAudio, mode)
                        hspStat = bank
                        statValue = bank
                    }
                }
                Hsp3CommandIds.MMPLAY -> optionalHostOperation("mmplay") { audio.play(intArg(0, 0)) }
                Hsp3CommandIds.MMSTOP -> optionalHostOperation("mmstop") { audio.stop(intArg(0, -1)) }
                Hsp3CommandIds.MES -> {
                    val message = stringArg(0)
                    graphics.mes(message, intArg(1))
                    stringSize = message.toByteArray(Hsp3StringEncoding.WINDOWS_31J).size
                }
                Hsp3CommandIds.TITLE -> optionalHostOperation("title") { graphics.title(stringArg(0)) }
                Hsp3CommandIds.POS -> {
                    val pos = graphics.currentPosition()
                    graphics.pos(intArg(0, pos.first), intArg(1, pos.second))
                }
                Hsp3CommandIds.OBJSIZE -> {
                    objectWidth = intArg(0, objectWidth).coerceIn(1, 4096)
                    objectHeight = intArg(1, objectHeight).coerceIn(1, 4096)
                    objectMinY = intArg(2, objectMinY).coerceIn(0, 4096)
                }
                Hsp3CommandIds.CLS -> graphics.cls(intArg(0))
                Hsp3CommandIds.FONT -> graphics.font(stringArg(0), intArg(1, 12), intArg(2, 0))
                Hsp3CommandIds.PICLOAD -> {
                    val fileName = stringArg(0)
                    optionalHostOperation("picload") {
                        withFileAccessAttempt("picload", fileName) {
                            graphics.picload(fileName, intArg(1))
                        }
                    }
                }
                Hsp3CommandIds.COLOR -> graphics.color(intArg(0), intArg(1), intArg(2))
                Hsp3CommandIds.PALCOLOR, Hsp3CommandIds.PALETTE ->
                    graphics.palette(resolvedArguments())
                // OpenHSP stores fl_udraw as p1 & 1: values 0/2 disable,
                // values 1/3 enable presentation.
                Hsp3CommandIds.REDRAW -> graphics.redraw(intArg(0, 1) and 1 != 0)
                Hsp3CommandIds.WIDTH -> {
                    val size = graphics.currentSurfaceSize()
                    graphics.width(
                        intArg(0, size.first).takeIf { it > 0 } ?: size.first,
                        intArg(1, size.second).takeIf { it > 0 } ?: size.second
                    )
                }
                Hsp3CommandIds.GSEL -> graphics.gsel(intArg(0))
                Hsp3CommandIds.GCOPY -> {
                    val pos = graphics.currentPosition()
                    val size = graphics.copySize()
                    graphics.gcopy(intArg(0), intArg(1), intArg(2),
                        intArg(3, size.first), intArg(4, size.second), pos.first, pos.second)
                }
                Hsp3CommandIds.GZOOM -> {
                    val dst = graphics.currentSurfaceSize()
                    val src = graphics.copySize()
                    graphics.gzoom(
                        intArg(0, dst.first), intArg(1, dst.second), intArg(2),
                        intArg(3), intArg(4), intArg(5, src.first), intArg(6, src.second), intArg(7)
                    )
                }
                Hsp3CommandIds.GMODE -> graphics.gmode(
                    intArg(0), intArg(1, 32), intArg(2, 32), intArg(3, 0)
                )
                Hsp3CommandIds.HSVCOLOR -> graphics.hsvcolor(intArg(0), intArg(1, 255), intArg(2, 255))
                Hsp3CommandIds.CIRCLE -> graphics.circle(intArg(0), intArg(1), intArg(2), intArg(3), intArg(4) != 0)
                Hsp3CommandIds.LINE -> graphics.line(intArg(0), intArg(1), intArg(2), intArg(3))
                Hsp3CommandIds.GRADF -> graphics.gradf(intArg(0), intArg(1), intArg(2), intArg(3), intArg(4), intArg(5), intArg(6))
                Hsp3CommandIds.BMPSAVE -> optionalHostOperation("bmpsave") { graphics.bmpsave(stringArg(0)) }
                Hsp3CommandIds.GETKEY -> {
                    val destination = requiredVariable(args.getOrNull(0), "getkey destination")
                    writeVariable(
                        destination.index,
                        destination.indices.map { evaluate(it).asInt() },
                        Hsp3RuntimeValue.IntegerValue(if (input.isKeyDown(intArg(1, 1))) 1 else 0)
                    )
                }
                Hsp3CommandIds.BUFFER -> {
                    val (width, height) = surfaceDimensions()
                    graphics.buffer(intArg(0), width, height)
                }
                Hsp3CommandIds.SCREEN -> {
                    val screenId = intArg(0)
                    val (requestedWidth, requestedHeight) = surfaceDimensions()
                    val mode = intArg(3, 0)
                    // OpenHSP permits hidden windows (mode bit 1) to be created
                    // without a drawable client area. Android Bitmap cannot be
                    // zero-sized, so retain a private 1x1 backing surface for
                    // this non-presented window instead of aborting the VM.
                    val isZeroSizedHiddenWindow =
                        requestedWidth == 0 && requestedHeight == 0 && (mode and 2) != 0
                    val width = if (isZeroSizedHiddenWindow) 1 else requestedWidth
                    val height = if (isZeroSizedHiddenWindow) 1 else requestedHeight
                    try {
                        graphics.screen(screenId, width, height)
                    } catch (error: IllegalArgumentException) {
                        val operandTrace = args.indices.take(8).joinToString(", ") { index ->
                            val raw = args[index]
                            val value = resolved(index)
                            "arg[$index]=" + if (raw == null) "<omitted>" else value?.asString() ?: "<null>"
                        }
                        throw IllegalArgumentException(
                            (error.message ?: "Invalid HSP screen dimensions.") +
                                "; decoded operands: [$operandTrace]",
                            error
                        )
                    }
                }
                Hsp3CommandIds.BGSCREEN -> {
                    val (width, height) = surfaceDimensions()
                    graphics.buffer(intArg(0), width, height)
                }
                Hsp3CommandIds.BOXF -> if (args.isEmpty()) graphics.boxf()
                    else graphics.boxf(intArg(0), intArg(1), intArg(2), intArg(3))
                Hsp3CommandIds.STICK -> {
                    val destination = requiredVariable(args.getOrNull(0), "stick destination")
                    readStick(
                        destination.index,
                        destination.indices.map { evaluate(it).asInt() },
                        intArg(1),
                        intArg(2, 1) != 0
                    )
                }
                Hsp3CommandIds.GRECT -> {
                    val size = graphics.currentSurfaceSize()
                    graphics.grect(
                        intArg(0), intArg(1), doubleArg(2),
                        intArg(3, size.first), intArg(4, size.second)
                    )
                }
                Hsp3CommandIds.GROTATE -> {
                    val size = graphics.copySize()
                    graphics.grotate(
                        intArg(0), intArg(1), intArg(2), doubleArg(3),
                        intArg(4, size.first), intArg(5, size.second)
                    )
                }
                Hsp3CommandIds.CELLLOAD -> {
                    val fileName = stringArg(0)
                    optionalHostOperation("celload") {
                        hspStat = withFileAccessAttempt("celload", fileName) {
                            graphics.celload(fileName, intArg(1, -2), intArg(2))
                        }
                        statValue = hspStat
                    }
                }
                Hsp3CommandIds.CELDIV -> graphics.celdiv(
                    intArg(0, 1), intArg(1), intArg(2), intArg(3), intArg(4)
                )
                Hsp3CommandIds.CELPUT -> graphics.celput(
                    intArg(0, 1), intArg(1), doubleArg(2, 1.0), doubleArg(3, 1.0), doubleArg(4)
                )
                0x03 -> {
                    val result = graphics.dialog(stringArg(0), intArg(1), stringArg(2))
                    hspStat = result
                    statValue = result
                }
                0x0E -> graphics.syscolor(intArg(0))
                Hsp3CommandIds.BUTTON -> {
                    val caption = args.firstNotNullOfOrNull { expression ->
                        (expression?.constantValueOrNull() as? Hsp3RuntimeValue.StringValue)?.value
                    }.orEmpty()
                    val callback = args.firstNotNullOfOrNull { expression ->
                        (expression?.constantValueOrNull() as? Hsp3RuntimeValue.LabelValue)?.codeOffsetBytes
                    }
                    val callbackGosub = command.buttonUsesGosub ||
                        args.any { expression ->
                            val opaque = expression?.root as? Hsp3ExpressionNode.Opaque
                            opaque != null &&
                                opaque.tokenType == Hsp3BytecodeDecoder.TYPE_PROGCMD &&
                                opaque.tokenValue == Hsp3BytecodeDecoder.PROGCMD_GOSUB
                        } || (args.firstOrNull()?.constantValueOrNull() as? Hsp3RuntimeValue.IntegerValue)
                            ?.value == Hsp3BytecodeDecoder.PROGCMD_GOSUB
                    createVirtualObject(
                        type = Hsp3VmObjectType.BUTTON,
                        text = caption,
                        width = objectWidth,
                        height = objectHeight,
                        callbackCodeOffset = callback,
                        callbackGosub = callbackGosub
                    )
                }
                Hsp3CommandIds.INPUT -> {
                    val reference = requiredVariable(args.getOrNull(0), "input destination")
                    val current = readVariable(
                        reference.index,
                        reference.indices.map { evaluate(it).asInt() }
                    )
                    createVirtualObject(
                        type = Hsp3VmObjectType.INPUT,
                        text = current.asString(),
                        width = intArg(1, objectWidth),
                        height = intArg(2, objectHeight),
                        variableReference = reference,
                        maxLength = intArg(3, -1).coerceAtLeast(-1)
                    )
                }
                Hsp3CommandIds.MESBOX -> {
                    val reference = requiredVariable(args.getOrNull(0), "mesbox destination")
                    val current = readVariable(
                        reference.index,
                        reference.indices.map { evaluate(it).asInt() }
                    )
                    val flags = intArg(3, 1)
                    createVirtualObject(
                        type = Hsp3VmObjectType.MESBOX,
                        text = current.asString(),
                        width = intArg(1, objectWidth),
                        height = intArg(2, objectHeight),
                        variableReference = reference,
                        maxLength = intArg(4, -1).coerceAtLeast(-1),
                        readOnly = flags and 1 == 0
                    )
                }
                Hsp3CommandIds.LISTBOX -> {
                    val reference = requiredVariable(args.getOrNull(0), "listbox destination")
                    val choices = stringArg(2).split('\n').map { it.removeSuffix("\r") }
                        .filter { it.isNotEmpty() }
                    val current = readVariable(
                        reference.index,
                        reference.indices.map { evaluate(it).asInt() }
                    )
                    createVirtualObject(
                        type = Hsp3VmObjectType.LISTBOX,
                        text = choices.getOrNull(current.asInt()).orEmpty(),
                        width = objectWidth,
                        height = intArg(1, 100).coerceIn(1, 4096),
                        variableReference = reference,
                        items = choices,
                        selectedIndex = current.asInt()
                    )
                }
                Hsp3CommandIds.COMBOX -> {
                    val reference = requiredVariable(args.getOrNull(0), "combox destination")
                    val choices = stringArg(2).split('\n').map { it.removeSuffix("\r") }
                        .filter { it.isNotEmpty() }
                    val current = readVariable(
                        reference.index,
                        reference.indices.map { evaluate(it).asInt() }
                    )
                    createVirtualObject(
                        type = Hsp3VmObjectType.COMBOBOX,
                        text = choices.getOrNull(current.asInt()).orEmpty(),
                        width = objectWidth,
                        height = objectHeight,
                        variableReference = reference,
                        items = choices,
                        selectedIndex = current.asInt(),
                        dropDownHeight = intArg(1, 100).coerceIn(1, 4096)
                    )
                }
                Hsp3CommandIds.OBJPRM -> {
                    val objectId = intArg(0, -1)
                    val obj = virtualObjects[objectId]
                    if (obj != null) {
                        val value = resolved(1)
                        when (obj.type) {
                            Hsp3VmObjectType.INPUT, Hsp3VmObjectType.MESBOX ->
                                setVirtualObjectBoundValue(obj, value?.asString().orEmpty())
                            Hsp3VmObjectType.LISTBOX, Hsp3VmObjectType.COMBOBOX ->
                                setVirtualObjectSelection(obj, value?.asInt() ?: 0)
                            Hsp3VmObjectType.BUTTON ->
                                virtualObjects[objectId] = obj.copy(text = value?.asString().orEmpty())
                        }
                    }
                }
                0x30 -> {
                    val start = intArg(0, 0)
                    val end = intArg(1, -1).let {
                        if (it < 0) virtualObjects.keys.maxOrNull() ?: -1 else it
                    }
                    virtualObjects.keys.filter { it in start..end }.forEach(virtualObjects::remove)
                    graphics.clrobj(start, end)
                }
                0x33 -> graphics.objmode(intArg(0), intArg(1))
                else -> throw IOException("Unsupported HSP graphics command ID ${command.commandId}.")
            }
            return
        }
        throw IOException(
            "Unsupported HSP command token type ${command.commandType}, command ID ${command.commandId}."
        )
    }

    private inline fun optionalHostOperation(label: String, operation: () -> Unit) {
        try {
            operation()
        } catch (error: Exception) {
            vmDiagnostics += "Optional HSP host operation $label failed: ${error.message ?: error.javaClass.simpleName}"
            if (collectRuntimeDiagnostics) {
                recordRuntimeDiagnostic(
                    programCounter,
                    activeInstructions.getOrNull(programCounter),
                    error
                )
            }
        }
    }

    private fun executeFileTransfer(instruction: Hsp3Instruction.FileTransfer) {
        val fileName = evaluate(instruction.fileName).asString()
        if (fileName.isBlank()) throw IOException("HSP bload/bsave filename is empty.")
        val sourceOffset = (instruction.fileOffset?.let { evaluate(it).asInt() } ?: 0)
            .coerceAtLeast(0)
        val capacity = variableBytes(instruction.destinationVariable)
        val requested = instruction.size?.let { evaluate(it).asInt() } ?: -1
        val transferSize = if (requested < 0) capacity.size else minOf(requested, capacity.size)
        if (instruction.commandId == Hsp3BytecodeDecoder.INTCMD_BLOAD) {
            val fileBytes = withFileAccessAttempt("bload", fileName) {
                fileStorage.read(fileName)
            } ?: throw IOException("HSP bload file was not found: " + fileName)
            val start = sourceOffset.coerceAtMost(fileBytes.size)
            val count = minOf(transferSize, fileBytes.size - start)
            val loaded = fileBytes.copyOfRange(start, start + count)
            writeVariableBytes(instruction.destinationVariable, loaded, count)
            stringSize = count
        } else if (instruction.commandId == Hsp3BytecodeDecoder.INTCMD_BSAVE) {
            fileStorage.write(fileName, sourceOffset, capacity.copyOfRange(0, transferSize))
        } else {
            throw IOException("Unsupported HSP file command ID " + instruction.commandId)
        }
    }

    private fun copyVariableBytes(
        destination: Int,
        source: Int,
        length: Int,
        destinationOffset: Int,
        sourceOffset: Int
    ) {
        if (length < 0 || destinationOffset < 0 || sourceOffset < 0) {
            throw IOException("HSP memcpy offsets and length must be non-negative.")
        }
        val destinationBytes = variableBytes(destination)
        val sourceBytes = variableBytes(source)
        if (destinationOffset > destinationBytes.size - length ||
            sourceOffset > sourceBytes.size - length
        ) {
            throw IOException("HSP memcpy exceeds a source or destination buffer.")
        }
        if (length == 0) return
        val updated = destinationBytes.copyOf()
        sourceBytes.copyInto(
            destination = updated,
            destinationOffset = destinationOffset,
            startIndex = sourceOffset,
            endIndex = sourceOffset + length
        )
        writeVariableBytes(destination, updated, updated.size)
    }

    private fun fillVariableBytes(
        destination: Int,
        value: Int,
        length: Int,
        offset: Int
    ) {
        if (length < 0 || offset < 0) {
            throw IOException("HSP memset offset and length must be non-negative.")
        }
        val current = variableBytes(destination)
        if (offset > current.size - length) {
            throw IOException("HSP memset exceeds its destination buffer.")
        }
        if (length == 0) return
        val updated = current.copyOf()
        updated.fill(value.toByte(), offset, offset + length)
        writeVariableBytes(destination, updated, updated.size)
    }

    private fun variableBytes(index: Int): ByteArray {
        stringBuffers[index]?.let { return it.copyOf() }
        stringArrayBufferSizes[index]?.let { initialCapacity ->
            val dimensions = arrayDimensions[index]
                ?: throw IOException("HSP sdim array has no declared dimensions.")
            val firstElement = List(dimensions.size) { 0 }
            return stringArrayBuffers[index to firstElement]?.copyOf() ?: ByteArray(initialCapacity)
        }
        val dimensions = arrayDimensions[index]
        if (dimensions != null) {
            val count = dimensions.fold(1L) { total, size -> total * size.toLong() }
            if (count > MAX_ARRAY_ELEMENTS) throw IOException("HSP array byte buffer exceeds its configured bound.")
            val output = ByteBuffer.allocate(count.toInt() * Int.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            repeat(count.toInt()) { linearIndex ->
                val indices = linearIndexToIndices(linearIndex, dimensions)
                output.putInt((arrayValues[index to indices] ?: Hsp3RuntimeValue.IntegerValue(0)).asInt())
            }
            return output.array()
        }
        return when (val value = valueOf(index)) {
            is Hsp3RuntimeValue.StringValue -> value.value.toByteArray(Hsp3StringEncoding.WINDOWS_31J) + byteArrayOf(0)
            is Hsp3RuntimeValue.DoubleValue -> ByteBuffer.allocate(java.lang.Double.BYTES)
                .order(ByteOrder.LITTLE_ENDIAN).putDouble(value.value).array()
            is Hsp3RuntimeValue.IntegerValue -> ByteBuffer.allocate(Int.SIZE_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN).putInt(value.value).array()
            is Hsp3RuntimeValue.LabelValue -> ByteBuffer.allocate(Int.SIZE_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN).putInt(value.codeOffsetBytes).array()
            is Hsp3RuntimeValue.ModuleValue ->
                throw IOException("HSP module instances cannot be used as byte buffers.")
        }
    }

    private fun writeVariableBytes(index: Int, source: ByteArray, count: Int) {
        val boundedCount = count.coerceIn(0, source.size)
        stringBuffers[index]?.let { buffer ->
            writeStringBufferBytes(index, emptyList(), source, boundedCount, buffer.size)
            return
        }
        stringArrayBufferSizes[index]?.let { initialCapacity ->
            val dimensions = arrayDimensions[index]
                ?: throw IOException("HSP sdim array has no declared dimensions.")
            val firstElement = List(dimensions.size) { 0 }
            writeStringBufferBytes(index, firstElement, source, boundedCount, initialCapacity)
            return
        }
        val dimensions = arrayDimensions[index]
        if (dimensions != null) {
            val inputBytes = ByteBuffer.wrap(source).order(ByteOrder.LITTLE_ENDIAN)
            val elementCount = dimensions.fold(1L) { total, size -> total * size.toLong() }.toInt()
            repeat(elementCount) { linearIndex ->
                val value = if (inputBytes.remaining() >= Int.SIZE_BYTES) inputBytes.int else 0
                arrayValues[index to linearIndexToIndices(linearIndex, dimensions)] =
                    Hsp3RuntimeValue.IntegerValue(value)
            }
            return
        }
        when (valueOf(index)) {
            is Hsp3RuntimeValue.StringValue -> {
                variables[index] = Hsp3RuntimeValue.StringValue(decodeStringBuffer(source.copyOf(count)))
            }
            is Hsp3RuntimeValue.DoubleValue -> {
                val merged = variableBytes(index)
                source.copyInto(merged, endIndex = minOf(count, merged.size))
                if (merged.size >= java.lang.Double.BYTES) {
                    variables[index] = Hsp3RuntimeValue.DoubleValue(
                        ByteBuffer.wrap(merged).order(ByteOrder.LITTLE_ENDIAN).double
                    )
                }
            }
            else -> {
                val merged = variableBytes(index)
                source.copyInto(merged, endIndex = minOf(count, merged.size))
                if (merged.size >= Int.SIZE_BYTES) {
                    variables[index] = Hsp3RuntimeValue.IntegerValue(
                        ByteBuffer.wrap(merged).order(ByteOrder.LITTLE_ENDIAN).int
                    )
                }
            }
        }
    }

    private fun selectedNoteText(): String {
        val reference = selectedNoteReference
            ?: throw IOException("HSP note command requires a prior notesel.")
        val indices = reference.indices.map { evaluate(it).asInt() }
        return readVariable(reference.index, indices).asString()
    }

    private fun selectedNoteLines(): MutableList<String> {
        val text = selectedNoteText()
        if (text.isEmpty()) return mutableListOf()
        val lines = mutableListOf<String>()
        var start = 0
        for (index in text.indices) {
            if (text[index] == '\n') {
                lines += text.substring(start, index).removeSuffix("\r")
                start = index + 1
            }
        }
        if (start < text.length || !text.endsWith('\n')) {
            lines += text.substring(start).removeSuffix("\r")
        }
        return lines
    }

    private fun writeSelectedNote(text: String) {
        val reference = selectedNoteReference
            ?: throw IOException("HSP note command requires a prior notesel.")
        val indices = reference.indices.map { evaluate(it).asInt() }
        writeVariable(reference.index, indices, Hsp3RuntimeValue.StringValue(text))
    }

    /** Returns the bytecode target registered by oncmd, if any. */
    fun commandEventTarget(commandId: Int): Int? = commandEventTargets[commandId]

    /** True when the registered oncmd handler uses gosub rather than goto. */
    fun commandEventUsesGosub(commandId: Int): Boolean? = commandEventGosubModes[commandId]

    /** UI callbacks are queued and applied by the VM thread at the next runSlice boundary. */
    fun updateVirtualObjectText(objectId: Int, text: String) {
        pendingHostEvents.add(PendingHostEvent.TextChanged(objectId, text))
    }

    fun selectVirtualObjectItem(objectId: Int, selectedIndex: Int) {
        pendingHostEvents.add(PendingHostEvent.SelectionChanged(objectId, selectedIndex))
    }

    fun activateVirtualObject(objectId: Int) {
        pendingHostEvents.add(PendingHostEvent.ObjectActivated(objectId))
    }

    /** Emulates the WM_COMMAND notification generated by a native menu selection. */
    fun dispatchVirtualMenuCommand(commandId: Int) {
        pendingHostEvents.add(PendingHostEvent.MenuCommand(commandId and 0xFFFF))
    }

    private fun linearIndexToIndices(linearIndex: Int, dimensions: List<Int>): List<Int> {
        var remaining = linearIndex
        val result = MutableList(dimensions.size) { 0 }
        for (dimension in dimensions.indices.reversed()) {
            result[dimension] = remaining % dimensions[dimension]
            remaining /= dimensions[dimension]
        }
        return result
    }

    private fun decodeStringBuffer(bytes: ByteArray): String {
        val terminator = bytes.indexOf(0)
        return String(bytes, 0, if (terminator >= 0) terminator else bytes.size, Hsp3StringEncoding.WINDOWS_31J)
    }

    private fun readStick(
        destination: Int,
        indices: List<Int>,
        nonTriggerMask: Int,
        activeWindowCheck: Boolean
    ) {
        val current = input.stickMask(activeWindowCheck)
        val triggered = (current xor previousStickMask) and current
        previousStickMask = current
        val result = triggered or (current and nonTriggerMask)
        writeVariable(destination, indices, Hsp3RuntimeValue.IntegerValue(result))
    }

    private fun requiredVariable(expression: Hsp3Expression?, label: String): Hsp3VariableReference =
        expression?.variableReferenceOrNull()
            ?: throw IOException("The HSP $label must be a variable reference.")

    private fun evaluate(expression: Hsp3Expression): Hsp3RuntimeValue =
        expression.evaluate(
            variable = ::valueOf,
            systemVariable = ::systemValue,
            function = ::evaluateFunction,
            arrayVariable = ::arrayValueOf,
            externalSystemVariable = ::externalSystemValue,
            externalFunction = ::invokeExternalFunction,
            moduleField = ::readModuleField,
            moduleFunction = { commandType, functionIndex, arguments, targetOffset ->
                if (commandType != Hsp3BytecodeDecoder.TYPE_MODCMD) {
                    Hsp3RuntimeValue.IntegerValue(0)
                } else {
                    invokeModuleFunctionInline(functionIndex, arguments, targetOffset)
                }
            },
            functionReference = ::evaluateFunctionWithReferences
        )

    private fun defaultModuleFieldValue(memberType: Int): Hsp3RuntimeValue = when (memberType) {
        2 -> Hsp3RuntimeValue.StringValue("")
        3 -> Hsp3RuntimeValue.DoubleValue(0.0)
        else -> Hsp3RuntimeValue.IntegerValue(0)
    }

    private fun createModuleInstance(instruction: Hsp3Instruction.ModuleCreate) {
        val tag = externalLibraries.moduleParameters.getOrNull(instruction.structTagParameterIndex)
            ?: throw IOException("HSP newmod references missing MINFO[${instruction.structTagParameterIndex}].")
        if (tag.memberType != MPTYPE_STRUCTTAG) {
            throw IOException("HSP newmod MINFO[${instruction.structTagParameterIndex}] is not a module tag.")
        }
        val structInfo = externalLibraries.functionAt(tag.subId)
            ?: throw IOException("HSP newmod references missing module FINFO[${tag.subId}].")
        if (structInfo.libraryIndex != STRUCTDAT_INDEX_STRUCT) {
            throw IOException("HSP newmod FINFO[${tag.subId}] is not a module structure.")
        }
        val instance = Hsp3RuntimeValue.ModuleValue(tag.subId)
        // OpenHSP stores the MPTYPE_STRUCTTAG descriptor as the first
        // MINFO entry in a structure's parameter range; actual fields follow it.
        val memberCount = (structInfo.parameterCount - 1).coerceAtLeast(0)
        val fields = externalLibraries.moduleParameters
            .drop(structInfo.parameterIndex + 1)
            .take(memberCount)
        fields.forEachIndexed { argumentIndex, field ->
            val initialValue = instruction.initializers.getOrNull(argumentIndex)?.let(::evaluate)
                ?: defaultModuleFieldValue(field.memberType)
            instance.fields[field.index] = initialValue
        }
        variables[instruction.destinationVariable] = instance
    }

    private fun deleteModuleInstance(destinationVariable: Int) {
        val instance = variables[destinationVariable] as? Hsp3RuntimeValue.ModuleValue
        instance?.fields?.clear()
        variables[destinationVariable] = Hsp3RuntimeValue.IntegerValue(0)
    }

    private fun createModuleFrame(
        functionIndex: Int,
        arguments: List<Hsp3Expression?>,
        returnInstruction: Int
    ): ModuleFrame {
        val functionInfo = externalLibraries.functionAt(functionIndex)
            ?: throw IOException("HSP module call references missing FINFO[$functionIndex].")
        if (functionInfo.libraryIndex != STRUCTDAT_INDEX_FUNC &&
            functionInfo.libraryIndex != STRUCTDAT_INDEX_CFUNC
        ) {
            throw IOException("FINFO[$functionIndex] is not an HSP user function.")
        }
        val localValues = linkedMapOf<Int, Hsp3RuntimeValue>()
        var moduleInstance: Hsp3RuntimeValue.ModuleValue? = null
        val parameters = externalLibraries.moduleParameters
            .drop(functionInfo.parameterIndex)
            .take(functionInfo.parameterCount)
        parameters.forEachIndexed { argumentIndex, parameter ->
            val value = arguments.getOrNull(argumentIndex)?.let(::evaluate)
                ?: defaultModuleFieldValue(parameter.memberType)
            localValues[parameter.index] = value
            if (parameter.memberType == MPTYPE_MODULEVAR) {
                moduleInstance = value as? Hsp3RuntimeValue.ModuleValue
                    ?: throw IOException("HSP module method parameter MINFO[${parameter.index}] is not a module instance.")
            }
        }
        return ModuleFrame(
            functionIndex = functionIndex,
            returnInstruction = returnInstruction,
            callDepthAtEntry = callStack.size,
            localValues = localValues,
            instance = moduleInstance
        )
    }

    private fun readModuleField(parameterIndex: Int): Hsp3RuntimeValue {
        val parameter = externalLibraries.moduleParameters.getOrNull(parameterIndex)
            ?: throw IOException("TYPE_STRUCT references missing MINFO[$parameterIndex].")
        val frame = moduleCallStack.lastOrNull()
            ?: throw IOException("TYPE_STRUCT MINFO[$parameterIndex] was evaluated outside a module function.")
        if (parameter.subId == STRUCTPRM_SUBID_STACK) {
            return frame.localValues[parameterIndex] ?: defaultModuleFieldValue(parameter.memberType)
        }
        val instance = frame.instance
            ?: throw IOException("TYPE_STRUCT MINFO[$parameterIndex] requires an active module instance.")
        if (parameter.subId != instance.typeId) {
            throw IOException("TYPE_STRUCT MINFO[$parameterIndex] belongs to module ${parameter.subId}, not ${instance.typeId}.")
        }
        return instance.fields[parameterIndex] ?: defaultModuleFieldValue(parameter.memberType)
    }

    private fun writeModuleField(parameterIndex: Int, value: Hsp3RuntimeValue) {
        val parameter = externalLibraries.moduleParameters.getOrNull(parameterIndex)
            ?: throw IOException("TYPE_STRUCT references missing MINFO[$parameterIndex].")
        val frame = moduleCallStack.lastOrNull()
            ?: throw IOException("TYPE_STRUCT MINFO[$parameterIndex] was assigned outside a module function.")
        if (parameter.subId == STRUCTPRM_SUBID_STACK) {
            frame.localValues[parameterIndex] = value
            return
        }
        val instance = frame.instance
            ?: throw IOException("TYPE_STRUCT MINFO[$parameterIndex] requires an active module instance.")
        if (parameter.subId != instance.typeId) {
            throw IOException("TYPE_STRUCT MINFO[$parameterIndex] belongs to module ${parameter.subId}, not ${instance.typeId}.")
        }
        instance.fields[parameterIndex] = value
    }

    private fun invokeModuleFunctionInline(
        functionIndex: Int,
        arguments: List<Hsp3RuntimeValue?>,
        targetCodeOffsetBytes: Int
    ): Hsp3RuntimeValue {
        val entry = instructionAddressMap[targetCodeOffsetBytes]
            ?: throw IOException("defcfunc FINFO[$functionIndex] target is not a decoded command boundary.")
        val frame = createModuleFrame(
            functionIndex,
            arguments.map { value ->
                value?.let { captured ->
                    Hsp3Expression(Hsp3ExpressionNode.Literal(captured))
                }
            },
            activeInstructions.size
        )
        if (moduleCallStack.size >= maxCallDepth) {
            throw IOException("HSP defcfunc call stack exceeded its configured depth.")
        }
        val outerCounter = programCounter
        val outerStatus = status
        val outerYieldDelay = yieldDelayMillis
        moduleCallStack.addLast(frame)
        programCounter = entry
        status = Hsp3VmStatus.READY
        val snapshot = runSlice(activeInstructions, instructionBudget = MAX_INLINE_FUNCTION_BUDGET)
        val result = frame.returnValue
        if (moduleCallStack.lastOrNull() === frame) moduleCallStack.removeLast()
        programCounter = outerCounter
        status = outerStatus
        yieldDelayMillis = outerYieldDelay
        if (snapshot.status == Hsp3VmStatus.FAILED) {
            throw IOException(snapshot.errorMessage ?: "HSP defcfunc FINFO[$functionIndex] failed.")
        }
        if (snapshot.status != Hsp3VmStatus.ENDED) {
            throw IOException("HSP defcfunc FINFO[$functionIndex] did not return within the inline execution budget.")
        }
        return result ?: throw IOException("HSP defcfunc FINFO[$functionIndex] returned no value.")
    }

    /**
     * OpenHSP assigns TYPE_DLLCTRL to its built-in DLL/COM control dispatcher.
     * Values 0x06 and 0x07 are winobj/sendmsg, not FINFO row indexes. COM
     * interface methods use the separate TYPE_OFFSET_COMOBJ (0x1000) bias.
     */
    private fun executeDllControlCommand(commandId: Int, arguments: List<Hsp3RuntimeValue?>) {
        if (commandId == 0x07) {
            executeVirtualSendMessage(arguments)
            return
        }
        val message = when (commandId) {
            0x06 -> "OpenHSP TYPE_DLLCTRL winobj (id=0x06) is a Windows-only window operation; Android virtual host skipped it."
            in TYPE_OFFSET_COMOBJ..Int.MAX_VALUE -> {
                val functionIndex = commandId - TYPE_OFFSET_COMOBJ
                val function = externalLibraries.functionAt(functionIndex)
                when {
                    function == null ->
                        "OpenHSP TYPE_DLLCTRL COM method maps to FINFO[$functionIndex], but that row is not present; returned 0."
                    function.subId != STRUCTPRM_SUBID_COMOBJ ->
                        "OpenHSP TYPE_DLLCTRL COM method points to FINFO[$functionIndex], but subId=${function.subId} is not COMOBJ; returned 0."
                    else ->
                        "OpenHSP TYPE_DLLCTRL COM method maps to FINFO[$functionIndex] " +
                            "(${function.libraryName}!${function.name}); COM invocation is unavailable on Android and returned 0."
                }
            }
            else -> "Unsupported OpenHSP TYPE_DLLCTRL command id=0x${commandId.toString(16)}; Android virtual host returned 0."
        }
        val key = "DLLCTRL:$commandId"
        if (handledExternalCallKeys.add(key)) vmDiagnostics += message
        hspStat = 0
        statValue = 0
    }

    private fun invokeDllControlFunction(commandId: Int): Hsp3RuntimeValue {
        val message = if (commandId >= TYPE_OFFSET_COMOBJ) {
            val functionIndex = commandId - TYPE_OFFSET_COMOBJ
            val function = externalLibraries.functionAt(functionIndex)
            when {
                function == null ->
                    "OpenHSP TYPE_DLLCTRL COM function maps to missing FINFO[$functionIndex]; returned 0."
                function.subId != STRUCTPRM_SUBID_COMOBJ ->
                    "OpenHSP TYPE_DLLCTRL COM function FINFO[$functionIndex] has non-COM subId=${function.subId}; returned 0."
                else ->
                    "OpenHSP TYPE_DLLCTRL COM function maps to FINFO[$functionIndex] " +
                        "(${function.libraryName}!${function.name}); COM invocation is unavailable on Android and returned 0."
            }
        } else {
            "OpenHSP TYPE_DLLCTRL expression function id=0x${commandId.toString(16)} is not implemented by the Android host; returned 0."
        }
        val key = "DLLCTRL:function:$commandId"
        if (handledExternalCallKeys.add(key)) vmDiagnostics += message
        hspStat = 0
        statValue = 0
        return Hsp3RuntimeValue.IntegerValue(0)
    }

    /**
     * HMM.DLL is a legacy HSP 2.x multimedia plugin. Its declared exports are
     * DirectSound/DirectMusic/DirectInput and legacy graphics/media helpers.
     * Android cannot provide those Win32/DirectX devices, so known APIs are
     * accepted as silent virtual operations rather than failing game startup.
     */
    private fun invokeHmmPluginFunction(
        libraryName: String,
        functionName: String,
        arguments: List<Hsp3RuntimeValue?>
    ): Hsp3RuntimeValue? {
        val library = libraryName.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .lowercase()
        if (library != "hmm.dll" && library != "hmmdll.dll") return null

        // hmm.as commonly spells these exports without underscores; accepting
        // underscore-separated names keeps the same dispatch compatible with
        // token/FINFO producers that normalize HSP identifiers differently.
        val normalized = functionName.filter { it.isLetterOrDigit() }.lowercase()
        if (normalized !in HMM_PLUGIN_FUNCTIONS) return null

        val returnValue = if (normalized in HMM_QUERY_FUNCTIONS) 0 else 1
        val message = "HMM.DLL virtual stub: $functionName(${arguments.size} args) " +
            "accepted without DirectX/audio side effects; returned $returnValue."
        val key = "HMM:$normalized"
        if (handledExternalCallKeys.add(key)) vmDiagnostics += message
        hspStat = returnValue
        statValue = returnValue
        return Hsp3RuntimeValue.IntegerValue(returnValue)
    }

    private fun invokeExternalFunction(
        commandType: Int,
        commandId: Int,
        arguments: List<Hsp3RuntimeValue?>
    ): Hsp3RuntimeValue {
        if (commandType == Hsp3BytecodeDecoder.TYPE_DLLCTRL) {
            return invokeDllControlFunction(commandId)
        }
        if (commandType == Hsp3BytecodeDecoder.TYPE_EXTSYSVAR) {
            fun parameter(index: Int, default: Int = 0): Int =
                arguments.getOrNull(index)?.asInt() ?: default

            // Match OpenHSP reffunc_sysvar(): IDs below 0x100 are system
            // variables; IDs with bit 0x100 set are extended system functions.
            // The same resolver is used by bare TYPE_EXTSYSVAR tokens below.
            if ((commandId and 0x100) == 0) {
                return externalSystemValue(commandId)
            }

            return when (commandId and 0xFF) {
                0x00 -> Hsp3RuntimeValue.IntegerValue(graphics.info(parameter(0))) // ginfo
                0x01 -> {
                    val objectId = parameter(0)
                    val field = parameter(1)
                    Hsp3RuntimeValue.IntegerValue(virtualObjectInfo(objectId, field))
                }
                0x02 -> Hsp3RuntimeValue.StringValue(fileStorage.directoryInfo(parameter(0))) // dirinfo
                0x03 -> {
                    vmDiagnostics += "HSP sysinfo is not implemented by the Android host."
                    Hsp3RuntimeValue.StringValue("")
                }
                else -> {
                    vmDiagnostics += "Unsupported HSP extended system function 0x${commandId.toString(16)}."
                    Hsp3RuntimeValue.IntegerValue(0)
                }
            }
        }
        if (commandType in Hsp3BytecodeDecoder.TYPE_USERDEF..0x0FFF) {
            // OpenHSP indexes HPIDAT by registered type, not by the plugin-local
            // command ID stored in the token value.
            val pluginIndex = commandType - Hsp3BytecodeDecoder.TYPE_USERDEF
            val plugin = externalLibraries.plugins.getOrNull(pluginIndex)
            val result = if (plugin != null) {
                externalCallShim.invokeHpiPluginCommand(
                    pluginIndex = pluginIndex,
                    pluginType = commandType,
                    libraryName = plugin.libraryName,
                    initializerFunction = plugin.functionName,
                    commandId = commandId,
                    arguments = arguments
                )
            } else {
                val hpiMetadata = externalLibraries.diagnostics
                    .firstOrNull { it.contains("HSPHED HPIDAT metadata") }
                    ?.let { " " + it } ?: ""
                Hsp3ExternalCallShim.Result(
                    returnValue = 0L,
                    recognized = false,
                    diagnostic = "Unresolved HSP HPI command: token type=$commandType maps to " +
                        "HPIDAT[$pluginIndex], command ID=$commandId (${arguments.size} args); " +
                        "decoded HPIDAT records=${externalLibraries.plugins.size}." + hpiMetadata
                )
            }
            if (plugin != null &&
                (plugin.libraryName.startsWith("dmm", ignoreCase = true) ||
                    plugin.functionName.startsWith("dmm", ignoreCase = true))
            ) {
                recordFileAccessAttempt(
                    "dmm_external",
                    arguments.firstOrNull()?.asString() ?: "<no path argument>",
                    "native_plugin_unavailable"
                )
            }
            val key = "HPI:$pluginIndex:$commandId"
            if (handledExternalCallKeys.add(key)) vmDiagnostics += result.diagnostic
            hspStat = result.returnValue.toInt()
            statValue = result.returnValue.toInt()
            return Hsp3RuntimeValue.IntegerValue(result.returnValue.toInt())
        }

        val import = when (commandType) {
            Hsp3BytecodeDecoder.TYPE_DLLFUNC -> externalLibraries.functionAt(commandId)
                ?.let { it.libraryName to it.name }
                ?: ("<FINFO #$commandId>" to "<unknown function>")
            Hsp3BytecodeDecoder.TYPE_MODCMD -> externalLibraries.functionAt(commandId)
                ?.let { "<HSP module>" to it.name }
                ?: ("<module #$commandId>" to "<unknown module function>")
            else -> ("<unknown external type $commandType>" to "<unknown function>")
        }
        invokeHmmPluginFunction(import.first, import.second, arguments)?.let { return it }
        invokeVirtualWin32MenuApi(import.first, import.second, arguments)?.let { return it }
        if (import.second.startsWith("dmm", ignoreCase = true)) {
            recordFileAccessAttempt(
                "dmm_external",
                arguments.firstOrNull()?.asString() ?: "<no path argument>",
                "native_handler_unavailable:${import.first}!${import.second}"
            )
        }
        val result = externalCallShim.invoke(import.first, import.second, arguments)
        val key = "$commandType:${import.first}!${import.second}"
        if (handledExternalCallKeys.add(key)) vmDiagnostics += result.diagnostic
        hspStat = result.returnValue.toInt()
        statValue = result.returnValue.toInt()
        return Hsp3RuntimeValue.IntegerValue(result.returnValue.toInt())
    }

    /** Executes the common built-ins defined by OpenHSP's TYPE_INTFUNC table. */
    private fun evaluateFunction(
        functionId: Int,
        arguments: List<Hsp3RuntimeValue?>
    ): Hsp3RuntimeValue {
        fun value(index: Int): Hsp3RuntimeValue =
            arguments.getOrNull(index)
                ?: throw IOException("HSP function $functionId is missing argument ${index + 1}.")
        fun int(index: Int): Int = value(index).asInt()
        fun intDefault(index: Int, default: Int): Int =
            arguments.getOrNull(index)?.asInt() ?: default
        fun double(index: Int): Double = value(index).asDouble()
        fun doubleDefault(index: Int, default: Double): Double =
            arguments.getOrNull(index)?.asDouble() ?: default
        fun string(index: Int): String = value(index).asString()

        return when (functionId) {
            0x000 -> Hsp3RuntimeValue.IntegerValue(int(0)) // int()
            0x001 -> {
                val upperBound = int(0)
                if (upperBound == 0) throw IOException("rnd() requires a non-zero upper bound.")
                val bound = kotlin.math.abs(upperBound.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                Hsp3RuntimeValue.IntegerValue(randomGenerator.nextInt(bound))
            }
            0x002 -> Hsp3RuntimeValue.IntegerValue(string(0).toByteArray(Hsp3StringEncoding.WINDOWS_31J).size) // strlen()
            0x00E -> {
                val mode = intDefault(0, 0)
                val lines = selectedNoteLines()
                when (mode) {
                    0 -> Hsp3RuntimeValue.IntegerValue(lines.size)
                    1 -> Hsp3RuntimeValue.IntegerValue(
                        selectedNoteText().toByteArray(Hsp3StringEncoding.WINDOWS_31J).size
                    )
                    else -> throw IOException("noteinfo() mode must be 0 or 1.")
                }
            }
            0x013 -> {
                val needle = string(0)
                val start = intDefault(1, 0).coerceAtLeast(0)
                val lines = selectedNoteLines()
                val found = (start until lines.size).firstOrNull { lines[it].contains(needle) } ?: -1
                Hsp3RuntimeValue.IntegerValue(found)
            }
            0x00F -> {
                val source = string(0).toByteArray(Hsp3StringEncoding.WINDOWS_31J)
                val start = intDefault(1, 0)
                val target = string(2)
                if (start < 0 || start > source.size) Hsp3RuntimeValue.IntegerValue(-1)
                else {
                    val suffix = String(source, start, source.size - start, Hsp3StringEncoding.WINDOWS_31J)
                    val found = suffix.indexOf(target)
                    val result = if (found < 0) -1
                        else start + suffix.substring(0, found).toByteArray(Hsp3StringEncoding.WINDOWS_31J).size
                    Hsp3RuntimeValue.IntegerValue(result)
                }
            }
            0x008 -> Hsp3RuntimeValue.IntegerValue(readTimePart(int(0))) // gettime()
            0x010 -> Hsp3RuntimeValue.IntegerValue(abs(int(0))) // abs()
            0x011 -> {
                val source = int(0)
                val lower = intDefault(1, Int.MIN_VALUE)
                val upper = intDefault(2, Int.MAX_VALUE)
                // Match OpenHSP's ordered lower/upper checks. A reversed range is
                // invalid as a mathematical interval, but must not throw at runtime.
                val limited = when {
                    source < lower -> lower
                    source > upper -> upper
                    else -> source
                }
                Hsp3RuntimeValue.IntegerValue(limited)
            }
            0x012 -> Hsp3RuntimeValue.IntegerValue(getEaseInt(int(0), intDefault(1, -1))) // getease()
            0x100 -> Hsp3RuntimeValue.StringValue(string(0)) // str()
            0x101 -> {
                val source = string(0).toByteArray(Hsp3StringEncoding.WINDOWS_31J)
                var start = int(1)
                val length = int(2)
                if (start < 0) start = (source.size - length).coerceAtLeast(0)
                if (start >= source.size || length <= 0) Hsp3RuntimeValue.StringValue("")
                else {
                    val end = (start.toLong() + length.toLong()).coerceAtMost(source.size.toLong()).toInt()
                    Hsp3RuntimeValue.StringValue(String(source, start, end - start, Hsp3StringEncoding.WINDOWS_31J))
                }
            }
            0x180 -> Hsp3RuntimeValue.DoubleValue(sin(doubleDefault(0, 0.0)))
            0x181 -> Hsp3RuntimeValue.DoubleValue(cos(doubleDefault(0, 0.0)))
            0x182 -> Hsp3RuntimeValue.DoubleValue(tan(doubleDefault(0, 0.0)))
            0x183 -> Hsp3RuntimeValue.DoubleValue(
                atan2(double(0), doubleDefault(1, 1.0))
            )
            0x184 -> {
                val operand = doubleDefault(0, 0.0)
                if (operand < 0.0) throw IOException("sqrt() cannot accept a negative value.")
                Hsp3RuntimeValue.DoubleValue(sqrt(operand))
            }
            0x185 -> Hsp3RuntimeValue.DoubleValue(value(0).asDouble())
            0x186 -> Hsp3RuntimeValue.DoubleValue(abs(double(0)))
            0x187 -> Hsp3RuntimeValue.DoubleValue(exp(double(0)))
            0x188 -> {
                val operand = double(0)
                if (operand <= 0.0) throw IOException("logf() requires a positive value.")
                Hsp3RuntimeValue.DoubleValue(ln(operand))
            }
            0x189 -> {
                val source = double(0)
                val lower = doubleDefault(1, Double.NEGATIVE_INFINITY)
                val upper = doubleDefault(2, Double.POSITIVE_INFINITY)
                val limited = when {
                    source < lower -> lower
                    source > upper -> upper
                    else -> source
                }
                Hsp3RuntimeValue.DoubleValue(limited)
            }
            0x18A -> Hsp3RuntimeValue.DoubleValue(double(0).pow(double(1)))
            else -> throw IOException("Unsupported HSP built-in function ID $functionId.")
        }
    }

    private fun evaluateFunctionWithReferences(
        functionId: Int,
        variableReferences: List<Hsp3VariableReference?>,
        arguments: List<Hsp3RuntimeValue?>
    ): Hsp3RuntimeValue {
        if (functionId == 0x00C) {
            val reference = variableReferences.firstOrNull()
                ?: throw IOException("HSP varptr() requires a variable reference.")
            val indices = reference.indices.map { evaluate(it).asInt() }
            val dimensions = arrayDimensions[reference.index]
            val resolvedIndices = when {
                indices.isNotEmpty() -> resolveArrayIndices(reference.index, indices)
                dimensions != null -> List(dimensions.size) { 0 }
                else -> emptyList()
            }
            val currentValue = if (dimensions == null && resolvedIndices.isEmpty()) {
                valueOf(reference.index)
            } else {
                readVariable(reference.index, resolvedIndices)
            }
            val blockSize = variableElementByteSize(reference.index, resolvedIndices, currentValue)
            stringSize = blockSize
            return Hsp3RuntimeValue.IntegerValue(
                virtualVariablePointer(reference.index, resolvedIndices, blockSize)
            )
        }
        if (functionId in 0x003..0x006) {
            val reference = variableReferences.firstOrNull()
                ?: throw IOException("HSP length() requires a variable reference.")
            if (reference.indices.isNotEmpty()) {
                throw IOException("HSP length() requires an unindexed PVal variable.")
            }
            val dimensionIndex = functionId - 0x003
            val length = arrayDimensions[reference.index]?.getOrNull(dimensionIndex) ?: 0
            return Hsp3RuntimeValue.IntegerValue(length)
        }
        return evaluateFunction(functionId, arguments)
    }

    /**
     * OpenHSP exposes a native PVal address. In this sandbox a deterministic
     * virtual handle preserves varptr's value/strsize contract without leaking
     * JVM pointers or allowing native code to dereference host memory.
     */
    private fun virtualVariablePointer(index: Int, indices: List<Int>, byteSize: Int): Int {
        val key = index to indices.toList()
        return variablePointerHandles.getOrPut(key) {
            val address = nextVariablePointerHandle
            val stride = maxOf(16L, ((byteSize.toLong() + 15L) / 16L) * 16L)
            if (address.toLong() + stride > Int.MAX_VALUE.toLong()) {
                throw IOException("HSP virtual varptr address space is exhausted.")
            }
            nextVariablePointerHandle = (address.toLong() + stride).toInt()
            address
        }
    }

    private fun variableElementByteSize(
        index: Int,
        indices: List<Int>,
        value: Hsp3RuntimeValue
    ): Int {
        if (indices.isEmpty()) stringBuffers[index]?.let { return it.size }
        val key = index to indices.toList()
        stringArrayBuffers[key]?.let { return it.size }
        stringArrayBufferSizes[index]?.let { return it }
        return when (value) {
            is Hsp3RuntimeValue.StringValue ->
                value.value.toByteArray(Hsp3StringEncoding.WINDOWS_31J).size + 1
            is Hsp3RuntimeValue.DoubleValue -> java.lang.Double.BYTES
            is Hsp3RuntimeValue.IntegerValue, is Hsp3RuntimeValue.LabelValue -> Int.SIZE_BYTES
            is Hsp3RuntimeValue.ModuleValue ->
                throw IOException("HSP varptr() does not expose module instances as byte buffers.")
        }
    }

    private fun setEase(type: Int, start: Double, end: Double) {
        easeType = type
        easeReverse = 0
        easeStartOriginal = start
        easeStart = start
        easeDiffOriginal = end - start
        easeDiff = easeDiffOriginal
    }

    private fun getEaseInt(value: Int, maxValue: Int): Int {
        val progress = if (maxValue > 0) {
            value.toDouble() / maxValue.toDouble()
        } else {
            ease4096 * value.toDouble()
        }
        return getEaseValue(progress).toInt()
    }

    private fun getEaseValue(value: Double): Double {
        var t = value
        val type = easeType and (EASE_LOOP - 1)
        val reverse = if ((easeType and EASE_LOOP) != 0) {
            val integralPart = t.toInt()
            t -= integralPart.toDouble()
            integralPart and 1
        } else {
            t = t.coerceIn(0.0, 1.0)
            0
        }

        if (easeReverse != reverse) {
            easeReverse = reverse
            if (reverse != 0) {
                easeStart = easeStartOriginal + easeDiffOriginal
                easeDiff = -easeDiffOriginal
            } else {
                easeStart = easeStartOriginal
                easeDiff = easeDiffOriginal
            }
        }

        return when (type) {
            1 -> easeDiff * t * t + easeStart
            2 -> -easeDiff * t * (t - 2.0) + easeStart
            3 -> {
                val doubled = t * 2.0
                if (doubled < 1.0) {
                    easeDiff * 0.5 * doubled * doubled + easeStart
                } else {
                    val adjusted = doubled - 1.0
                    -easeDiff * 0.5 * (adjusted * (adjusted - 2.0) - 1.0) + easeStart
                }
            }
            4 -> easeDiff * t * t * t + easeStart
            5 -> {
                val adjusted = t - 1.0
                easeDiff * (adjusted * adjusted * adjusted + 1.0) + easeStart
            }
            6 -> {
                val doubled = t * 2.0
                if (doubled < 1.0) {
                    easeDiff * 0.5 * doubled * doubled * doubled + easeStart
                } else {
                    val adjusted = doubled - 2.0
                    easeDiff * 0.5 * (adjusted * adjusted * adjusted + 2.0) + easeStart
                }
            }
            7 -> easeDiff * t * t * t * t + easeStart
            8 -> {
                val adjusted = t - 1.0
                -easeDiff * (adjusted * adjusted * adjusted * adjusted - 1.0) + easeStart
            }
            9 -> {
                val doubled = t * 2.0
                if (doubled < 1.0) {
                    easeDiff * 0.5 * doubled * doubled * doubled * doubled + easeStart
                } else {
                    val adjusted = doubled - 2.0
                    -easeDiff * 0.5 * (adjusted * adjusted * adjusted * adjusted - 2.0) + easeStart
                }
            }
            10 -> easeDiff - easeBounce(1.0 - t) + easeStart
            11 -> easeBounce(t) + easeStart
            12 -> if (t < 0.5) {
                (easeDiff - easeBounce(1.0 - t * 2.0)) * 0.5 + easeStart
            } else {
                easeBounce(t * 2.0 - 1.0) * 0.5 + easeDiff * 0.5 + easeStart
            }
            13 -> {
                val adjusted = 1.0 - t
                (easeDiff * easeShake(adjusted)) * adjusted - easeDiff * 0.5 * adjusted + easeStart
            }
            14 -> (easeDiff * easeShake(t)) * t - easeDiff * 0.5 * t + easeStart
            15 -> {
                val doubled = t * 2.0
                if (doubled < 1.0) {
                    val adjusted = 1.0 - doubled
                    (easeDiff * easeShake(adjusted)) * adjusted - easeDiff * 0.5 * adjusted + easeStart
                } else {
                    val adjusted = doubled - 1.0
                    (easeDiff * easeShake(adjusted)) * adjusted - easeDiff * 0.5 * adjusted + easeStart
                }
            }
            else -> easeDiff * t + easeStart
        }
    }

    private fun easeBounce(progress: Double): Double {
        var t = progress
        return when {
            t < (1.0 / 2.75) -> easeDiff * (7.5625 * t * t)
            t < (2.0 / 2.75) -> {
                t -= 1.5 / 2.75
                easeDiff * (7.5625 * t * t + 0.75)
            }
            t < (2.5 / 2.75) -> {
                t -= 2.25 / 2.75
                easeDiff * (7.5625 * t * t + 0.9375)
            }
            else -> {
                t -= 2.625 / 2.75
                easeDiff * (7.5625 * t * t + 0.984375)
            }
        }
    }

    private fun easeShake(progress: Double): Double {
        val scaled = progress * progress * 8.0
        val pulse = scaled.toInt()
        val fraction = scaled - pulse.toDouble()
        return if ((pulse and 1) != 0) 1.0 - fraction else fraction
    }

    private fun readTimePart(index: Int): Int {
        val now = Calendar.getInstance()
        return when (index) {
            0 -> now.get(Calendar.YEAR)
            1 -> now.get(Calendar.MONTH) + 1
            2 -> now.get(Calendar.DAY_OF_WEEK) - 1
            3 -> now.get(Calendar.DAY_OF_MONTH)
            4 -> now.get(Calendar.HOUR_OF_DAY)
            5 -> now.get(Calendar.MINUTE)
            6 -> now.get(Calendar.SECOND)
            7 -> now.get(Calendar.MILLISECOND)
            else -> throw IOException("gettime() type must be between 0 and 7.")
        }
    }

    private fun valueOf(index: Int): Hsp3RuntimeValue {
        val dimensions = arrayDimensions[index]
        if (dimensions != null) {
            if (dimensions.any { it <= 0 }) return defaultArrayValue(index)
            val firstElement = List(dimensions.size) { 0 }
            return arrayValues[index to firstElement] ?: defaultArrayValue(index)
        }
        return variables[index] ?: Hsp3RuntimeValue.IntegerValue(0)
    }

    private fun defaultArrayValue(index: Int): Hsp3RuntimeValue =
        arrayDefaultValues[index] ?: if (stringArrayBufferSizes.containsKey(index)) {
            Hsp3RuntimeValue.StringValue("")
        } else {
            Hsp3RuntimeValue.IntegerValue(0)
        }

    private fun arrayValueOf(index: Int, indices: List<Int>): Hsp3RuntimeValue =
        readVariable(index, indices)

    private fun readVariable(index: Int, indices: List<Int>): Hsp3RuntimeValue {
        if (indices.isEmpty()) return valueOf(index)
        val resolvedIndices = resolveArrayIndices(index, indices)
        return arrayValues[index to resolvedIndices] ?: defaultArrayValue(index)
    }

    /**
     * Mirrors OpenHSP's HSPVAR_SUPPORT_FLEXARRAY expansion in code_arrayint2:
     * un-dimensioned scalar values can become arrays on indexed access, while
     * only the final allocated axis may grow. Reallocation retains old elements.
     */
    private fun resolveArrayIndices(index: Int, requestedIndices: List<Int>): List<Int> {
        if (requestedIndices.size > 5 ||
            requestedIndices.any { it !in 0 until MAX_ARRAY_DIMENSION }
        ) {
            throw IOException("HSP array index exceeds the supported PVal dimensions.")
        }

        var indices = requestedIndices
        val existingDimensions = arrayDimensions[index]
        if (existingDimensions == null) {
            if (indices.isEmpty()) return emptyList()
            val initialValue = variables[index] ?: Hsp3RuntimeValue.IntegerValue(0)
            if (initialValue is Hsp3RuntimeValue.ModuleValue ||
                initialValue is Hsp3RuntimeValue.LabelValue
            ) {
                throw IOException("HSP variable $index does not support FLEXARRAY indexing.")
            }
        } else {
            if (indices.isEmpty()) indices = List(existingDimensions.size) { 0 }
            if (indices.size < existingDimensions.size) {
                throw IOException("HSP array index count does not match its declared dimensions.")
            }
        }

        val dimensions = existingDimensions?.toMutableList()
            ?: MutableList(indices.size) { 0 }
        if (indices.size > dimensions.size) {
            dimensions.addAll(List(indices.size - dimensions.size) { 0 })
        }

        for (dimensionIndex in indices.indices) {
            val requestedIndex = indices[dimensionIndex]
            val lastAllocatedDimension = dimensions.indexOfLast { it > 0 }
            if (requestedIndex >= dimensions[dimensionIndex]) {
                // OpenHSP code_arrayint2 may extend this axis only if it is
                // the last allocated axis or all following axes are unallocated.
                if (dimensionIndex < lastAllocatedDimension) {
                    throw IOException("HSP array index is outside the declared dimensions.")
                }
                dimensions[dimensionIndex] = requestedIndex + 1
                var elementCount = 1L
                for (dimension in dimensions) {
                    if (dimension > 0) {
                        if (elementCount > MAX_ARRAY_ELEMENTS / dimension.toLong()) {
                            throw IOException("HSP array dimensions exceed the configured bounds.")
                        }
                        elementCount *= dimension.toLong()
                    }
                }
            }
        }

        if (existingDimensions == null) {
            val initialValue = variables[index] ?: Hsp3RuntimeValue.IntegerValue(0)
            arrayDefaultValues[index] = zeroValueLike(initialValue)
            val firstElement = List(indices.size) { 0 }
            val scalarBuffer = stringBuffers.remove(index)
            if (scalarBuffer != null) {
                stringArrayBufferSizes[index] = scalarBuffer.size
                stringArrayBuffers[index to firstElement] = scalarBuffer
                arrayValues[index to firstElement] =
                    Hsp3RuntimeValue.StringValue(decodeStringBuffer(scalarBuffer))
            } else {
                arrayValues[index to firstElement] = initialValue
            }
            variables.remove(index)
        }
        arrayDimensions[index] = dimensions
        return indices.toList()
    }

    private fun zeroValueLike(value: Hsp3RuntimeValue): Hsp3RuntimeValue = when (value) {
        is Hsp3RuntimeValue.StringValue -> Hsp3RuntimeValue.StringValue("")
        is Hsp3RuntimeValue.DoubleValue -> Hsp3RuntimeValue.DoubleValue(0.0)
        is Hsp3RuntimeValue.ModuleValue, is Hsp3RuntimeValue.LabelValue ->
            Hsp3RuntimeValue.IntegerValue(0)
        is Hsp3RuntimeValue.IntegerValue -> Hsp3RuntimeValue.IntegerValue(0)
    }

    private fun writeVariable(index: Int, indices: List<Int>, value: Hsp3RuntimeValue) {
        if (indices.isEmpty() && arrayDimensions[index] == null) {
            val scalarStringBuffer = stringBuffers[index]
            variables[index] = if (scalarStringBuffer != null) {
                writeStringBufferValue(index, emptyList(), value, scalarStringBuffer.size)
            } else {
                value
            }
            return
        }
        val resolvedIndices = resolveArrayIndices(index, indices)
        val storedValue = stringArrayBufferSizes[index]?.let { initialCapacity ->
            writeStringBufferValue(index, resolvedIndices, value, initialCapacity)
        } ?: value
        arrayValues[index to resolvedIndices.toList()] = storedValue
    }

    /**
     * Copies binary input without treating embedded NUL bytes as the end of
     * the stored buffer. OpenHSP's bload writes raw bytes into the selected
     * flex buffer; the visible HSP string is still terminated at the first NUL.
     */
    private fun writeStringBufferBytes(
        index: Int,
        indices: List<Int>,
        source: ByteArray,
        count: Int,
        initialCapacity: Int
    ) {
        val key = index to indices.toList()
        val scalar = indices.isEmpty() && stringBuffers.containsKey(index)
        val existing = if (scalar) stringBuffers[index] else stringArrayBuffers[key]
        val capacity = existing?.size ?: initialCapacity
        val target = existing ?: ByteArray(capacity)
        target.fill(0)
        source.copyInto(target, endIndex = minOf(count, target.size))
        val value = Hsp3RuntimeValue.StringValue(decodeStringBuffer(target))
        if (scalar) {
            stringBuffers[index] = target
            variables[index] = value
        } else {
            stringArrayBuffers[key] = target
            arrayValues[key] = value
        }
    }

    /**
     * Mirrors OpenHSP's StrAlloc-backed string elements: each array slot has
     * its own byte buffer, and assigning a longer value grows only that slot.
     */
    private fun writeStringBufferValue(
        index: Int,
        indices: List<Int>,
        value: Hsp3RuntimeValue,
        initialCapacity: Int
    ): Hsp3RuntimeValue.StringValue {
        val encoded = value.asString().toByteArray(Hsp3StringEncoding.WINDOWS_31J)
        val requiredCapacity = encoded.size + 1
        if (requiredCapacity > MAX_STRING_BUFFER_BYTES) {
            throw IOException("HSP string element exceeds the configured buffer limit.")
        }

        val key = index to indices.toList()
        val scalar = indices.isEmpty() && stringBuffers.containsKey(index)
        val existing = if (scalar) stringBuffers[index] else stringArrayBuffers[key]
        var capacity = (existing?.size ?: initialCapacity).coerceAtLeast(1)
        while (capacity < requiredCapacity) {
            capacity = (capacity.toLong() * 2L)
                .coerceAtMost(MAX_STRING_BUFFER_BYTES.toLong()).toInt()
            if (capacity < requiredCapacity && capacity == MAX_STRING_BUFFER_BYTES) {
                throw IOException("HSP string element exceeds the configured buffer limit.")
            }
        }

        val target = if (existing != null && existing.size == capacity) {
            existing
        } else {
            existing?.copyOf(capacity) ?: ByteArray(capacity)
        }
        target.fill(0)
        encoded.copyInto(target)
        if (scalar) stringBuffers[index] = target else stringArrayBuffers[key] = target
        return Hsp3RuntimeValue.StringValue(decodeStringBuffer(target))
    }

    private fun systemValue(index: Int): Hsp3RuntimeValue = when (index) {
        0 -> Hsp3RuntimeValue.IntegerValue(0) // system
        1 -> Hsp3RuntimeValue.IntegerValue(hspStat) // hspstat
        2 -> Hsp3RuntimeValue.IntegerValue(0x301) // hspver
        3 -> Hsp3RuntimeValue.IntegerValue(statValue) // stat
        4 -> Hsp3RuntimeValue.IntegerValue(repeatStack.lastOrNull()?.current ?: 0) // cnt
        5 -> Hsp3RuntimeValue.IntegerValue(hspError) // err
        6 -> Hsp3RuntimeValue.IntegerValue(stringSize) // strsize
        7 -> Hsp3RuntimeValue.IntegerValue(repeatStack.size) // looplev
        8 -> Hsp3RuntimeValue.IntegerValue(callStack.size) // sublev
        9 -> Hsp3RuntimeValue.IntegerValue(iparamValue)
        10 -> Hsp3RuntimeValue.IntegerValue(wparamValue)
        11 -> Hsp3RuntimeValue.IntegerValue(lparamValue)
        12 -> Hsp3RuntimeValue.StringValue(referenceString) // refstr
        13 -> Hsp3RuntimeValue.DoubleValue(referenceDouble) // refdval
        else -> {
            vmDiagnostics += "Unsupported HSP system variable ID $index; defaulted to 0."
            Hsp3RuntimeValue.IntegerValue(0)
        }
    }

    private fun externalSystemValue(index: Int): Hsp3RuntimeValue {
        val p = input.mousePosition()
        return when (index) {
            0 -> Hsp3RuntimeValue.IntegerValue(p.first) // mousex
            1 -> Hsp3RuntimeValue.IntegerValue(p.second) // mousey
            2 -> Hsp3RuntimeValue.IntegerValue(0) // mousew; Android touch host has no wheel
            3 -> Hsp3RuntimeValue.IntegerValue(Hsp3ExternalCallShim.VIRTUAL_MAIN_WINDOW_HANDLE.toInt()) // hwnd
            4 -> Hsp3RuntimeValue.IntegerValue(Hsp3ExternalCallShim.VIRTUAL_INSTANCE_HANDLE.toInt()) // hinstance
            5 -> Hsp3RuntimeValue.IntegerValue(Hsp3ExternalCallShim.VIRTUAL_DEVICE_CONTEXT_HANDLE.toInt()) // hdc
            else -> {
                vmDiagnostics += "Unsupported HSP external system variable ID $index; defaulted to 0."
                Hsp3RuntimeValue.IntegerValue(0)
            }
        }
    }

    private fun calculate(
        operator: Int,
        left: Hsp3RuntimeValue,
        right: Hsp3RuntimeValue
    ): Hsp3RuntimeValue {
        val expr = Hsp3Expression(
            Hsp3ExpressionNode.Binary(
                operator,
                Hsp3ExpressionNode.Literal(left),
                Hsp3ExpressionNode.Literal(right)
            )
        )
        return expr.evaluate({ Hsp3RuntimeValue.IntegerValue(0) }, { Hsp3RuntimeValue.IntegerValue(0) })
    }

    private fun checkedTarget(target: Int, instructionCount: Int): Int {
        if (target !in 0..instructionCount) {
            throw IOException("HSP branch target is outside the decoded instruction stream.")
        }
        return target
    }

    private fun findMatchingLoop(instructions: List<Hsp3Instruction>, start: Int): Int {
        var depth = 0
        for (index in start until instructions.size) {
            when (instructions[index]) {
                is Hsp3Instruction.Repeat -> depth += 1
                Hsp3Instruction.Loop -> {
                    if (depth == 0) return index
                    depth -= 1
                }
                else -> Unit
            }
        }
        throw IOException("HSP repeat block has no matching loop instruction.")
    }

    companion object {
        private const val EASE_LOOP = 4096
        private const val DEFAULT_MAX_CALL_DEPTH = 4096
        private const val DEFAULT_MAX_LOOP_DEPTH = 4096
        private const val DEFAULT_INSTRUCTION_BUDGET = 10_000
        private const val DEFAULT_WAIT_MS = 100L
        private const val BUDGET_YIELD_MS = 1L
        private const val MAX_WAIT_MS = 60_000L
        private const val MAX_ARRAY_DIMENSION = 65_536
        private const val MAX_ARRAY_ELEMENTS = 1_000_000L
        private const val DEFAULT_STRING_BUFFER_SIZE = 64
        private const val MAX_STRING_BUFFER_BYTES = 16 * 1024 * 1024
        private const val MAX_INLINE_FUNCTION_BUDGET = 100_000
        private const val MAX_INSTRUCTION_TRACE_ENTRIES = 25
        private const val MAX_TRACE_ARGUMENT_CHARS = 512
        private const val MAX_FILE_ACCESS_ATTEMPT_RECORDS = 2_048
        private const val MAX_FILE_ACCESS_PATH_CHARS = 512
        private const val MAX_FILE_ACCESS_RESULT_CHARS = 256
        private const val MAX_PENDING_HOST_EVENTS = 256
        private const val VIRTUAL_OBJECT_HANDLE_BASE = 0x52000000
        private const val VIRTUAL_MENU_HANDLE_BASE = 0x53000000
        private const val WM_COMMAND = 0x0111
        private const val WM_SETTEXT = 0x000C
        private const val WM_GETTEXT = 0x000D
        private const val WM_GETTEXTLENGTH = 0x000E
        private const val WM_ENABLE = 0x000A
        private const val WM_SHOWWINDOW = 0x0018
        private const val EM_SETSEL = 0x00B1
        private const val EM_SETREADONLY = 0x00CF
        private const val EM_LIMITTEXT = 0x00C5
        private const val EM_GETLIMITTEXT = 0x00D5
        private const val EM_SETPASSWORDCHAR = 0x00CC
        private const val CB_GETCURSEL = 0x0147
        private const val CB_SETCURSEL = 0x014E
        private const val CB_ADDSTRING = 0x0143
        private const val CB_RESETCONTENT = 0x014B
        private const val LB_GETCURSEL = 0x0188
        private const val LB_SETCURSEL = 0x0186
        private const val LB_ADDSTRING = 0x0180
        private const val LB_RESETCONTENT = 0x0184
        private const val MF_GRAYED = 0x0001
        private const val MF_DISABLED = 0x0002
        private const val MF_CHECKED = 0x0008
        private const val MF_POPUP = 0x0010
        private const val MF_SEPARATOR = 0x0800
        private const val TYPE_OFFSET_COMOBJ = 0x1000
        private const val STRUCTPRM_SUBID_COMOBJ = -7
        private const val MPTYPE_STRING = 2
        private const val MPTYPE_DNUM = 3
        private const val MPTYPE_INUM = 4
        private const val MPTYPE_STRUCTTAG = -5
        private const val MPTYPE_MODULEVAR = -7
        private const val STRUCTPRM_SUBID_STACK = -1
        private const val STRUCTDAT_INDEX_FUNC = -1
        private const val STRUCTDAT_INDEX_CFUNC = -2
        private const val STRUCTDAT_INDEX_STRUCT = -3
        private val HMM_PLUGIN_FUNCTIONS = setOf(
            "hmminit", "hmmend",
            "dsinit", "dsend", "dsrelease", "dsloadfname", "dsloadfname2",
            "dsloadmemory", "dsplay", "dsstop", "dsgetvolume", "dssetvolume",
            "dsgetmastervolume", "dssetmastervolume", "dssetmasterformat",
            "dscheckplay", "checkplay", "dsduplicate",
            "dminit", "dmend", "dmloadfname", "dmloadmemory", "dmplay", "dmstop",
            "diinit", "diend", "digetjoynum", "digetjoystate", "digetpastjoystate",
            "digetkeepjoystate", "digetmomentjoystate", "digetkeystate",
            "digetpastkeystate", "digetkeepkeystate", "digetmomentkeystate",
            "distick", "diplayeffect", "distopeffect",
            "hmmbiton", "hmmbitoff", "hmmbitcheck", "hmmgetfps", "hmmgetsin",
            "hmmhitcheck", "hmmhitchecksetindex",
            "ddinit", "ddscreen", "ddgsel", "ddloadfname", "ddbuffer", "ddsetrect",
            "ddgcopy", "ddboxf", "ddcolor", "ddprint", "dddrawtext", "ddredraw",
            "ddsetrenewaltiming", "ddend", "ddblendgcopy", "ddreverse", "ddaddgcopy",
            "ddsubgcopy", "ddloadmemory", "ddgzoom", "ddpos", "ddrotategcopy",
            "ddgcopy2", "ddaddgcopyall", "ddbgcopy", "ddpaintgcopy",
            "dginit", "dgend", "dgscreen", "dgcolor", "dgclear", "dgrenewaltiming",
            "dgredraw", "dggsel", "dgbuffer", "dgloadfname", "dgloadmemory",
            "dgpos", "dgrect", "dgscaleandangle", "dgblendmode", "dggcopy",
            "dgfont", "dgdrawtext", "dgbmpsave", "dgtexture", "dgaddprimitive",
            "dgdrawprimitive", "dgcreateprimitive", "dgline",
            "dshinit", "dshend", "dshloadfname", "dshplay", "dshstop", "dshpause",
            "dshsetfullscreen", "dshsetseek", "dshsetrate", "dshsetvideoparam",
            "dshgetoriginalvideosize", "dshcheckplay", "dshsetvolume",
            "dshgetplayposition", "dshsetvideovisible", "dshsetmovietodgbuffer"
        )
        private val HMM_QUERY_FUNCTIONS = setOf(
            "dsgetvolume", "dsgetmastervolume", "dscheckplay", "checkplay",
            "digetjoynum", "digetjoystate", "digetpastjoystate", "digetkeepjoystate",
            "digetmomentjoystate", "digetkeystate", "digetpastkeystate",
            "digetkeepkeystate", "digetmomentkeystate", "hmmbitcheck", "hmmgetfps",
            "hmmgetsin", "hmmhitcheck", "hmmhitchecksetindex",
            "dshcheckplay", "dshgetoriginalvideosize", "dshgetplayposition"
        )
    }
}
