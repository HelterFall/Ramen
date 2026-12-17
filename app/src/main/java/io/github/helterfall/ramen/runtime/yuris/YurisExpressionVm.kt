package io.github.helterfall.ramen.runtime.yuris

import io.github.helterfall.ramen.parser.yuris.YurisExpressionInstruction
import io.github.helterfall.ramen.parser.yuris.YurisYstbOperand
import io.github.helterfall.ramen.parser.yuris.YurisVariableDefinition
import io.github.helterfall.ramen.parser.yuris.YurisVariableType
import io.github.helterfall.ramen.parser.yuris.YurisYsvrTable
import io.github.helterfall.ramen.parser.yuris.YurisYscdSystemVariable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

sealed class YurisValue {
    data class NumberValue(val value: Double) : YurisValue()
    data class StringValue(val value: String) : YurisValue()

    fun asNumber(): Double = when (this) {
        is NumberValue -> value
        is StringValue -> value.toDoubleOrNull() ?: 0.0
    }

    fun asString(): String = when (this) {
        is NumberValue -> if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
        is StringValue -> value
    }

    fun isTruthy(): Boolean = when (this) {
        is NumberValue -> value != 0.0 && !value.isNaN()
        is StringValue -> value.isNotEmpty()
    }

    companion object {
        val ZERO = NumberValue(0.0)
        val EMPTY = StringValue("")
    }
}

data class YurisVariableKey(val tag: Int, val id: Int) {
    val printable: String get() = tag.toString(16) + ":" + id
}

data class YurisVariableArray(
    val definition: YurisVariableDefinition,
    val values: MutableList<YurisValue>
)

/**
 * Runtime variable namespace backed by YSVR declarations. The original game directory is
 * never used as a write target; mutable values exist only in this in-memory store.
 */
class YurisVariableStore(
    table: YurisYsvrTable? = null,
    activeScriptId: Int? = null,
    private val systemVariableIds: Map<String, Int> = emptyMap(),
    systemVariableDefinitions: List<YurisYscdSystemVariable> = emptyList()
) {
    private val normalizedSystemVariableIds = systemVariableIds.mapKeys { normalizeSystemName(it.key) }
    private val arrays = LinkedHashMap<YurisVariableKey, YurisVariableArray>()

    init {
        val selected = table?.variables.orEmpty().filter { definition ->
            definition.scope == SCOPE_GLOBAL ||
                activeScriptId == null ||
                definition.scope != SCOPE_STATIC ||
                definition.scriptId == activeScriptId
        }
        selected.forEach { definition ->
            val tag = when (definition.type) {
                YurisVariableType.STRING -> STRING_TAG
                YurisVariableType.INTEGER, YurisVariableType.FLOAT -> NUMBER_TAG
                YurisVariableType.NONE -> if (definition.scopeExtension == 0) NUMBER_TAG else NUMBER_TAG
            }
            val count = definition.dimensions.fold(1L) { acc, size ->
                if (acc > MAX_RUNTIME_ARRAY_ELEMENTS / size) throw IllegalArgumentException("YSVR array too large.")
                acc * size
            }.coerceAtLeast(1L).toInt()
            val defaultValue = when (definition.type) {
                YurisVariableType.STRING -> YurisValue.EMPTY
                else -> YurisValue.ZERO
            }
            val values = MutableList(count) { defaultValue }
            when (definition.type) {
                YurisVariableType.INTEGER -> values[0] = YurisValue.NumberValue(definition.initialInteger!!.toDouble())
                YurisVariableType.FLOAT -> values[0] = YurisValue.NumberValue(definition.initialFloat!!)
                YurisVariableType.STRING -> Unit
                YurisVariableType.NONE -> Unit
            }
            val variableArray = YurisVariableArray(definition, values)
            val key = YurisVariableKey(tag, definition.variableId)
            arrays[key] = variableArray
            if (definition.type == YurisVariableType.STRING) {
                val raw = definition.initialStringExpression
                if (raw != null) {
                    val initial = runCatching {
                        YurisExpressionVm(this).evaluate(YurisExpressionVm.decodeExpression(raw))
                    }.getOrNull()
                    variableArray.values[0] = initial
                        ?: YurisValue.StringValue(CP932.decode(ByteBuffer.wrap(raw)).toString())
                }
            }
        }

        // YSCD is the authoritative name/index/dimension table for engine-provided variables.
        // YSVR entries take precedence when the title also includes a runtime declaration.
        systemVariableDefinitions.forEach { system ->
            val type = YurisVariableType.fromCode(system.type)
            if (type == YurisVariableType.NONE) return@forEach
            val tag = if (type == YurisVariableType.STRING) STRING_TAG else NUMBER_TAG
            val key = YurisVariableKey(tag, system.index)
            if (arrays.containsKey(key)) return@forEach
            var count = 1L
            system.dimensions.forEach { dimension ->
                if (dimension <= 0L || count > MAX_RUNTIME_ARRAY_ELEMENTS / dimension) {
                    throw IllegalArgumentException("YSCD system-variable array exceeds the runtime limit.")
                }
                count *= dimension
            }
            val initial = when (type) {
                YurisVariableType.STRING -> YurisValue.EMPTY
                else -> YurisValue.ZERO
            }
            val size = count.coerceAtLeast(1L).toInt()
            val definition = YurisVariableDefinition(
                scope = SCOPE_SYSTEM,
                scopeExtension = 0,
                scriptId = 0,
                variableId = system.index,
                type = type,
                dimensions = system.dimensions,
                initialInteger = 0L,
                initialFloat = 0.0,
                initialStringExpression = null
            )
            arrays[key] = YurisVariableArray(definition, MutableList(size) { initial })
        }
    }

    fun get(tag: Int, id: Int, indexes: List<Int> = emptyList()): YurisValue {
        val key = YurisVariableKey(normalizeTag(tag), id)
        val array = arrays[key] ?: return if (key.tag == STRING_TAG) YurisValue.EMPTY else YurisValue.ZERO
        val index = flattenIndex(array.definition.dimensions, indexes)
        return array.values.getOrElse(index) { YurisValue.ZERO }
    }

    fun set(tag: Int, id: Int, value: YurisValue, indexes: List<Int> = emptyList()) {
        val key = YurisVariableKey(normalizeTag(tag), id)
        val array = arrays[key] ?: run {
            val type = if (key.tag == STRING_TAG) YurisVariableType.STRING else YurisVariableType.FLOAT
            val definition = YurisVariableDefinition(
                scope = SCOPE_LOCAL, scopeExtension = null, scriptId = 0, variableId = id,
                type = type, dimensions = emptyList()
            )
            YurisVariableArray(definition, mutableListOf(if (type == YurisVariableType.STRING) YurisValue.EMPTY else YurisValue.ZERO))
                .also { arrays[key] = it }
        }
        val index = flattenIndex(array.definition.dimensions, indexes)
        if (index !in array.values.indices) throw IndexOutOfBoundsException("YU-RIS variable array index is out of range.")
        array.values[index] = value
    }

    fun systemVariableId(name: String): Int? =
        normalizedSystemVariableIds[normalizeSystemName(name)]

    fun setSystemVariable(name: String, oneBasedIndex: Int?, value: YurisValue): Boolean {
        val id = systemVariableId(name) ?: return false
        val tag = if (value is YurisValue.StringValue) STRING_TAG else NUMBER_TAG
        val indexes = if (oneBasedIndex == null) {
            emptyList()
        } else {
            if (oneBasedIndex <= 0) throw IndexOutOfBoundsException("System-variable indices are one-based.")
            val array = arrays[YurisVariableKey(normalizeTag(tag), id)]
            val dimensions = array?.definition?.dimensions.orEmpty()
            if (dimensions.isEmpty()) {
                if (oneBasedIndex != 1) return false
                emptyList()
            } else {
                if (dimensions.size != 1) return false
                listOf(oneBasedIndex - 1)
            }
        }
        set(tag, id, value, indexes)
        return true
    }

    fun applyAssignment(tag: Int, id: Int, operator: Int, value: YurisValue) {
        val current = get(tag, id)
        val result = when (operator) {
            0 -> value
            1 -> if (current is YurisValue.StringValue || value is YurisValue.StringValue) {
                YurisValue.StringValue(current.asString() + value.asString())
            } else YurisValue.NumberValue(current.asNumber() + value.asNumber())
            2 -> YurisValue.NumberValue(current.asNumber() - value.asNumber())
            3 -> YurisValue.NumberValue(current.asNumber() * value.asNumber())
            4 -> {
                val divisor = value.asNumber()
                if (divisor == 0.0) throw ArithmeticException("Division by zero in YU-RIS variable assignment.")
                YurisValue.NumberValue(current.asNumber() / divisor)
            }
            5 -> {
                val divisor = value.asNumber()
                if (divisor == 0.0) throw ArithmeticException("Modulo by zero in YU-RIS variable assignment.")
                YurisValue.NumberValue(current.asNumber() % divisor)
            }
            6 -> YurisValue.NumberValue((current.asNumber().toLong() and value.asNumber().toLong()).toDouble())
            7 -> YurisValue.NumberValue((current.asNumber().toLong() or value.asNumber().toLong()).toDouble())
            8 -> YurisValue.NumberValue((current.asNumber().toLong() xor value.asNumber().toLong()).toDouble())
            else -> throw UnsupportedOperationException("Unknown YU-RIS assignment operator: " + operator)
        }
        set(tag, id, result)
    }

    fun snapshot(): Map<String, String> = buildMap {
        arrays.forEach { (key, array) ->
            array.values.forEachIndexed { index, value ->
                put(key.printable + ":" + index, if (value is YurisValue.StringValue) "S" + value.value else "N" + value.asString())
            }
        }
    }

    fun restore(values: Map<String, String>) {
        values.forEach { (rawKey, encoded) ->
            val parts = rawKey.split(':')
            if (parts.size != 3) return@forEach
            val tag = parts[0].toIntOrNull(16) ?: return@forEach
            val id = parts[1].toIntOrNull() ?: return@forEach
            val index = parts[2].toIntOrNull() ?: return@forEach
            if (index < 0 || index.toLong() >= MAX_RUNTIME_ARRAY_ELEMENTS || encoded.isEmpty()) return@forEach
            val key = YurisVariableKey(normalizeTag(tag), id)
            var array = arrays[key]
            if (array == null) {
                val type = if (key.tag == STRING_TAG) YurisVariableType.STRING else YurisVariableType.FLOAT
                val dimensions = if (index == 0) emptyList() else listOf(index.toLong() + 1L)
                val defaultValue = if (type == YurisVariableType.STRING) YurisValue.EMPTY else YurisValue.ZERO
                val valuesForSlot = MutableList(index + 1) { defaultValue }
                val definition = YurisVariableDefinition(
                    scope = SCOPE_LOCAL,
                    scopeExtension = null,
                    scriptId = 0,
                    variableId = id,
                    type = type,
                    dimensions = dimensions
                )
                array = YurisVariableArray(definition, valuesForSlot)
                arrays[key] = array
            }
            if (index !in array.values.indices) return@forEach
            array.values[index] = if (encoded[0] == 'S') {
                YurisValue.StringValue(encoded.substring(1))
            } else {
                YurisValue.NumberValue(encoded.substring(1).toDoubleOrNull() ?: 0.0)
            }
        }
    }

    private fun flattenIndex(dimensions: List<Long>, indexes: List<Int>): Int {
        if (dimensions.isEmpty()) return if (indexes.isEmpty()) 0 else throw IndexOutOfBoundsException("Scalar YU-RIS variable cannot be indexed.")
        if (indexes.size != dimensions.size) throw IndexOutOfBoundsException("YU-RIS array index dimension mismatch.")
        var flat = 0L
        dimensions.forEachIndexed { position, size ->
            val value = indexes[position]
            if (value < 0 || value.toLong() >= size) throw IndexOutOfBoundsException("YU-RIS array index out of range.")
            flat = flat * size + value
        }
        return flat.toInt()
    }

    private fun normalizeSystemName(name: String): String =
        name.trim().removePrefix("@").removePrefix("$").removePrefix("_").uppercase()

    private fun normalizeTag(tag: Int): Int = when (tag) {
        STRING_TAG, 0x23 -> STRING_TAG
        NUMBER_TAG, 0x60 -> NUMBER_TAG
        else -> tag
    }

    companion object {
        const val NUMBER_TAG = 0x40
        const val STRING_TAG = 0x24
        private const val SCOPE_GLOBAL = 1
        private const val SCOPE_STATIC = 2
        private const val SCOPE_LOCAL = 0
        private const val SCOPE_SYSTEM = 4
        private const val MAX_RUNTIME_ARRAY_ELEMENTS = 1_000_000L
        private val CP932 = Charset.forName("windows-31j")
    }
}

/** Stack expression interpreter for the documented public YU-RIS expression VM subset. */
class YurisExpressionVm(
    private val variables: YurisVariableStore,
    private val maxStackDepth: Int = 4096
) {
    init { require(maxStackDepth > 0) }

    @Throws(IOException::class)
    fun evaluate(instructions: List<YurisExpressionInstruction>): YurisValue {
        val stack = ArrayList<YurisValue>()
        var prepared: Triple<Int, Int, Int>? = null

        fun push(value: YurisValue) {
            if (stack.size >= maxStackDepth) throw IOException("The YU-RIS expression stack limit was exceeded.")
            stack += value
        }
        fun pop(): YurisValue {
            if (stack.isEmpty()) throw IOException("The YU-RIS expression stack underflowed.")
            return stack.removeAt(stack.lastIndex)
        }
        fun binary(operation: (YurisValue, YurisValue) -> YurisValue) {
            val right = pop()
            val left = pop()
            push(operation(left, right))
        }

        instructions.forEach { instruction ->
            val data = instruction.operandBytes
            when (instruction.opcode) {
                0x2C -> Unit
                0x42 -> push(YurisValue.NumberValue(readSigned(data, 1).toDouble()))
                0x57 -> push(YurisValue.NumberValue(readSigned(data, 2).toDouble()))
                0x49 -> push(YurisValue.NumberValue(readSigned(data, 4).toDouble()))
                0x4C -> push(YurisValue.NumberValue(readSigned(data, 8).toDouble()))
                0x46 -> push(YurisValue.NumberValue(readDouble(data)))
                0x4D -> push(YurisValue.StringValue(decodeQuotedString(data)))
                0x48 -> {
                    val ref = readVariableRef(data)
                    push(variables.get(ref.first, ref.second))
                }
                0x56 -> {
                    val ref = readVariableRef(data)
                    prepared = Triple(ref.first, ref.second, stack.size)
                }
                0x29 -> {
                    val ref = prepared ?: throw IOException("YU-RIS array access has no prepared variable.")
                    val indexes = stack.subList(ref.third, stack.size).map { it.asNumber().toInt() }
                    repeat(stack.size - ref.third) { stack.removeAt(stack.lastIndex) }
                    push(variables.get(ref.first, ref.second, indexes))
                    prepared = null
                }
                0x76 -> {
                    val ref = readVariableRef(data)
                    push(YurisValue.StringValue("ARRAY:" + ref.first + ":" + ref.second))
                }
                0x2B -> binary { a, b ->
                    if (a is YurisValue.StringValue || b is YurisValue.StringValue) {
                        YurisValue.StringValue(a.asString() + b.asString())
                    } else YurisValue.NumberValue(a.asNumber() + b.asNumber())
                }
                0x2D -> binary { a, b -> YurisValue.NumberValue(a.asNumber() - b.asNumber()) }
                0x2A -> binary { a, b -> YurisValue.NumberValue(a.asNumber() * b.asNumber()) }
                0x2F -> binary { a, b ->
                    val divisor = b.asNumber()
                    if (divisor == 0.0) throw IOException("Division by zero in YU-RIS expression.")
                    YurisValue.NumberValue(a.asNumber() / divisor)
                }
                0x25 -> binary { a, b ->
                    val divisor = b.asNumber()
                    if (divisor == 0.0) throw IOException("Modulo by zero in YU-RIS expression.")
                    YurisValue.NumberValue(a.asNumber() % divisor)
                }
                0x52 -> push(YurisValue.NumberValue(-pop().asNumber()))
                0x21 -> binary { a, b -> bool(a.asString() != b.asString() || a is YurisValue.NumberValue && b is YurisValue.NumberValue && a.value != b.value) }
                0x3D -> binary { a, b ->
                    val equal = if (a is YurisValue.StringValue || b is YurisValue.StringValue) a.asString() == b.asString()
                    else a.asNumber() == b.asNumber()
                    bool(equal)
                }
                0x3C -> binary { a, b -> bool(compare(a, b) < 0) }
                0x3E -> binary { a, b -> bool(compare(a, b) > 0) }
                0x53 -> binary { a, b -> bool(compare(a, b) <= 0) }
                0x5A -> binary { a, b -> bool(compare(a, b) >= 0) }
                0x26 -> binary { a, b -> bool(a.isTruthy() && b.isTruthy()) }
                0x7C -> binary { a, b -> bool(a.isTruthy() || b.isTruthy()) }
                0x41 -> binary { a, b -> YurisValue.NumberValue((a.asNumber().toLong() and b.asNumber().toLong()).toDouble()) }
                0x4F -> binary { a, b -> YurisValue.NumberValue((a.asNumber().toLong() or b.asNumber().toLong()).toDouble()) }
                0x5E -> binary { a, b -> YurisValue.NumberValue((a.asNumber().toLong() xor b.asNumber().toLong()).toDouble()) }
                0x69 -> {
                    val value = pop()
                    push(YurisValue.NumberValue(value.asString().toDoubleOrNull() ?: value.asNumber()))
                }
                0x73 -> push(YurisValue.StringValue(pop().asString()))
                else -> throw UnsupportedOperationException(
                    "Unsupported YU-RIS expression opcode 0x" + instruction.opcode.toString(16)
                )
            }
        }
        return stack.lastOrNull() ?: YurisValue.ZERO
    }

    private fun readVariableRef(data: ByteArray): Pair<Int, Int> {
        if (data.size != 3) throw IOException("Invalid YU-RIS variable-reference operand.")
        val tag = data[0].toInt() and 0xFF
        val id = (data[1].toInt() and 0xFF) or ((data[2].toInt() and 0xFF) shl 8)
        return tag to id
    }

    private fun decodeQuotedString(data: ByteArray): String {
        val raw = CP932.decode(ByteBuffer.wrap(data)).toString()
        val body = if (raw.length >= 2 && raw.first() == '"' && raw.last() == '"') raw.substring(1, raw.length - 1) else raw
        return body.replace("\\n", "\n").replace("\\t", "\t").replace("\\\\", "\\")
    }

    private fun readSigned(data: ByteArray, size: Int): Long {
        if (data.size != size) throw IOException("Invalid integer literal in YU-RIS expression.")
        val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        return when (size) {
            1 -> buffer.get().toLong()
            2 -> buffer.short.toLong()
            4 -> buffer.int.toLong()
            8 -> buffer.long
            else -> throw IOException("Unsupported YU-RIS integer width.")
        }
    }

    private fun readDouble(data: ByteArray): Double {
        if (data.size != 8) throw IOException("Invalid double literal in YU-RIS expression.")
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).double
    }

    private fun compare(a: YurisValue, b: YurisValue): Int =
        if (a is YurisValue.StringValue || b is YurisValue.StringValue) {
            a.asString().compareTo(b.asString())
        } else a.asNumber().compareTo(b.asNumber())

    private fun bool(value: Boolean) = YurisValue.NumberValue(if (value) 1.0 else 0.0)

    companion object {
        private val CP932 = Charset.forName("windows-31j")

        fun decodeExpression(bytes: ByteArray): List<YurisExpressionInstruction> {
            val result = ArrayList<YurisExpressionInstruction>()
            var cursor = 0
            while (cursor < bytes.size) {
                if (bytes.size - cursor < 3) throw IOException("Truncated YU-RIS expression header.")
                val opcode = bytes[cursor].toInt() and 0xFF
                val length = (bytes[cursor + 1].toInt() and 0xFF) or ((bytes[cursor + 2].toInt() and 0xFF) shl 8)
                cursor += 3
                if (length > bytes.size - cursor) throw IOException("Truncated YU-RIS expression operand.")
                val operand = bytes.copyOfRange(cursor, cursor + length)
                cursor += length
                result += YurisExpressionInstruction(opcode, "OP_" + opcode.toString(16), operand)
                if (result.size > 1_000_000) throw IOException("Too many YU-RIS expression operations.")
            }
            return result
        }

    }
}

