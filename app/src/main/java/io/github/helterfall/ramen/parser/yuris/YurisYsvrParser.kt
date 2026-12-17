package io.github.helterfall.ramen.parser.yuris

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

enum class YurisVariableType(val code: Int) {
    NONE(0), INTEGER(1), FLOAT(2), STRING(3);

    companion object {
        fun fromCode(code: Int): YurisVariableType =
            entries.firstOrNull { it.code == code } ?: NONE
    }
}

data class YurisVariableDefinition(
    val scope: Int,
    val scopeExtension: Int?,
    val scriptId: Int,
    val variableId: Int,
    val type: YurisVariableType,
    val dimensions: List<Long>,
    val initialInteger: Long? = null,
    val initialFloat: Double? = null,
    val initialStringExpression: ByteArray? = null
)

data class YurisYsvrTable(
    val version: Long,
    val variables: List<YurisVariableDefinition>
)

/** Bounded parser for the public YSVR variable declaration table. */
class YurisYsvrParser(
    private val maxVariables: Int = 100_000,
    private val maxDimensions: Int = 8,
    private val maxArrayElements: Long = 1_000_000L,
    private val maxStringExpressionBytes: Int = 64 * 1024
) {
    init {
        require(maxVariables > 0)
        require(maxDimensions > 0)
        require(maxArrayElements > 0L)
        require(maxStringExpressionBytes > 0)
    }

    @Throws(IOException::class)
    fun parse(bytes: ByteArray): YurisYsvrTable {
        val reader = Reader(bytes)
        if (!reader.readBytes(4).contentEquals(MAGIC)) {
            throw IOException("The YSVR signature is missing.")
        }
        val version = reader.readUInt32()
        val count = reader.readUInt16()
        if (count > maxVariables) throw IOException("The YSVR variable count exceeds the configured limit.")

        val variables = ArrayList<YurisVariableDefinition>(count)
        repeat(count) {
            val scope = reader.readUInt8()
            // Commercial YU-RIS 490 titles such as Fraternite retain the public
            // pre-481 YSVR record layout despite the higher numeric version.
            val scopeExtension = if (version >= VERSION_SCOPE_EXTENSION && version != VERSION_V490_PRE_481) {
                reader.readUInt8()
            } else null
            val scriptId = reader.readUInt16()
            val variableId = reader.readUInt16()
            val typeCode = reader.readUInt8()
            val type = YurisVariableType.fromCode(typeCode)
            if (type.code != typeCode) throw IOException("The YSVR contains an unknown variable type.")
            val dimensionCount = reader.readUInt8()
            if (dimensionCount > maxDimensions) {
                throw IOException("The YSVR array has too many dimensions.")
            }
            val dimensions = List(dimensionCount) { reader.readUInt32() }
            var elementCount = 1L
            for (dimension in dimensions) {
                if (dimension == 0L || dimension > maxArrayElements ||
                    elementCount > maxArrayElements / dimension
                ) {
                    throw IOException("The YSVR array dimensions exceed the configured limit.")
                }
                elementCount *= dimension
            }

            var integer: Long? = null
            var float: Double? = null
            var stringExpression: ByteArray? = null
            when (type) {
                YurisVariableType.NONE -> Unit
                YurisVariableType.INTEGER -> integer = reader.readInt64()
                YurisVariableType.FLOAT -> {
                    float = reader.readFloat64()
                    if (!float.isFinite()) throw IOException("The YSVR contains a non-finite initial float.")
                }
                YurisVariableType.STRING -> {
                    val size = reader.readUInt16()
                    if (size > maxStringExpressionBytes) {
                        throw IOException("The YSVR initial string expression is too large.")
                    }
                    stringExpression = reader.readBytes(size)
                }
            }
            variables += YurisVariableDefinition(
                scope, scopeExtension, scriptId, variableId, type, dimensions,
                integer, float, stringExpression
            )
        }
        if (reader.remaining() != 0) {
            throw IOException("The YSVR contains unexpected trailing bytes.")
        }
        return YurisYsvrTable(version, variables)
    }

    private class Reader(private val bytes: ByteArray) {
        private var cursor = 0
        fun remaining() = bytes.size - cursor
        fun readUInt8(): Int {
            ensure(1)
            return bytes[cursor++].toInt() and 0xFF
        }
        fun readUInt16(): Int {
            ensure(2)
            val value = (bytes[cursor].toInt() and 0xFF) or
                ((bytes[cursor + 1].toInt() and 0xFF) shl 8)
            cursor += 2
            return value
        }
        fun readUInt32(): Long {
            ensure(4)
            val value = (bytes[cursor].toLong() and 0xFFL) or
                ((bytes[cursor + 1].toLong() and 0xFFL) shl 8) or
                ((bytes[cursor + 2].toLong() and 0xFFL) shl 16) or
                ((bytes[cursor + 3].toLong() and 0xFFL) shl 24)
            cursor += 4
            return value
        }
        fun readInt64(): Long {
            ensure(8)
            val value = ByteBuffer.wrap(bytes, cursor, 8).order(ByteOrder.LITTLE_ENDIAN).long
            cursor += 8
            return value
        }
        fun readFloat64(): Double {
            ensure(8)
            val value = ByteBuffer.wrap(bytes, cursor, 8).order(ByteOrder.LITTLE_ENDIAN).double
            cursor += 8
            return value
        }
        fun readBytes(count: Int): ByteArray {
            ensure(count)
            return bytes.copyOfRange(cursor, cursor + count).also { cursor += count }
        }
        private fun ensure(count: Int) {
            if (count < 0 || count > remaining()) throw IOException("The YSVR file is truncated.")
        }
    }

    companion object {
        private const val VERSION_SCOPE_EXTENSION = 481L
        private const val VERSION_V490_PRE_481 = 490L
        private val MAGIC = "YSVR".toByteArray(Charsets.US_ASCII)
    }
}
