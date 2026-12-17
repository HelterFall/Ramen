package io.github.helterfall.ramen.parser.yuris

import java.io.IOException
import java.nio.charset.Charset

data class YurisYscdParameter(val name: String, val opaqueBytes: ByteArray)
data class YurisYscdCommand(val name: String, val parameters: List<YurisYscdParameter>)
data class YurisYscdSystemVariable(
    val index: Int,
    val name: String,
    val type: Int,
    val dimensions: List<Long>
)
data class YurisYscdTable(
    val version: Long,
    val commands: List<YurisYscdCommand>,
    val systemVariables: List<YurisYscdSystemVariable>,
    val messages: List<String>,
    val errorMessages: List<String>,
    val opaqueBytes: ByteArray,
    val trailingBytes: ByteArray
)

/** Bounded parser for the official SDK command/system-variable catalog YSCD (YSCom.ycd). */
class YurisYscdParser(
    private val maxCommands: Int = 65_536,
    private val maxSystemVariables: Int = 65_536,
    private val maxMessages: Int = 65_536,
    private val maxStringBytes: Int = 64 * 1024,
    private val maxOpaqueBytes: Long = 16L * 1024L * 1024L,
    private val charset: Charset = CP932
) {
    init {
        require(maxCommands > 0 && maxSystemVariables > 0 && maxMessages > 0)
        require(maxStringBytes > 0 && maxOpaqueBytes >= 0L)
    }

    @Throws(IOException::class)
    fun parse(bytes: ByteArray): YurisYscdTable {
        val reader = Reader(bytes, charset, maxStringBytes)
        if (!reader.readBytes(4).contentEquals(MAGIC)) throw IOException("The YSCD signature is missing.")
        val version = reader.readUInt32()
        val commandCount = reader.readCount(maxCommands, "command")
        if (reader.readUInt32() != 0L) throw IOException("The YSCD command-table padding is nonzero.")
        val commands = List(commandCount) {
            val name = reader.readCString()
            if (name.isBlank()) throw IOException("The YSCD contains an empty command name.")
            val parameterCount = reader.readUInt8()
            val parameters = List(parameterCount) {
                YurisYscdParameter(reader.readCString(), reader.readBytes(4))
            }
            YurisYscdCommand(name, parameters)
        }

        val systemCount = reader.readCount(maxSystemVariables, "system variable")
        if (reader.readUInt32() != 0L) throw IOException("The YSCD system-variable padding is nonzero.")
        val systemVariables = List(systemCount) { index ->
            val name = reader.readCString()
            if (name.isBlank()) throw IOException("The YSCD contains an empty system-variable name.")
            val type = reader.readUInt8()
            val dimensionsCount = reader.readUInt8()
            if (dimensionsCount > MAX_DIMENSIONS) throw IOException("The YSCD system variable has too many dimensions.")
            val dimensions = List(dimensionsCount) { reader.readUInt32() }
            var elementCount = 1L
            dimensions.forEach { dimension ->
                if (dimension == 0L || dimension > MAX_ARRAY_ELEMENTS ||
                    elementCount > MAX_ARRAY_ELEMENTS / dimension
                ) throw IOException("The YSCD system-variable array exceeds the configured limit.")
                elementCount *= dimension
            }
            YurisYscdSystemVariable(index, name, type, dimensions)
        }

        val messageCount = reader.readCount(maxMessages, "message")
        if (reader.readUInt32() != 0L) throw IOException("The YSCD message padding is nonzero.")
        val messages = List(messageCount) { reader.readCString() }
        val errors = List(FIXED_ERROR_COUNT) { reader.readCString() }
        val squareSize = reader.readUInt32()
        if (reader.readUInt32() != 0L) throw IOException("The YSCD opaque-data padding is nonzero.")
        if (squareSize > MAX_SQUARE_DIMENSION) throw IOException("The YSCD opaque-data dimension is too large.")
        val opaqueSize = squareSize * squareSize + FIXED_OPAQUE_TAIL
        if (opaqueSize > maxOpaqueBytes || opaqueSize > Int.MAX_VALUE.toLong()) {
            throw IOException("The YSCD opaque data exceeds the configured limit.")
        }
        val opaque = reader.readBytes(opaqueSize.toInt())
        return YurisYscdTable(
            version,
            commands,
            systemVariables,
            messages,
            errors,
            opaque,
            reader.readBytes(reader.remaining())
        )
    }

    private class Reader(
        private val bytes: ByteArray,
        private val charset: Charset,
        private val maxStringBytes: Int
    ) {
        private var position = 0
        fun remaining() = bytes.size - position

        fun readUInt8(): Int {
            ensure(1)
            return bytes[position++].toInt() and 0xFF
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

        fun readCount(max: Int, field: String): Int {
            val count = readUInt32()
            if (count > max.toLong()) throw IOException("The YSCD $field count exceeds the configured limit.")
            return count.toInt()
        }

        fun readCString(): String {
            val start = position
            val endLimit = minOf(bytes.size, start + maxStringBytes + 1)
            while (position < endLimit && bytes[position].toInt() != 0) position++
            if (position >= endLimit) throw IOException("A YSCD string is unterminated or too long.")
            val value = charset.decode(java.nio.ByteBuffer.wrap(bytes, start, position - start)).toString()
            position++
            return value
        }

        fun readBytes(count: Int): ByteArray {
            ensure(count)
            return bytes.copyOfRange(position, position + count).also { position += count }
        }

        private fun ensure(count: Int) {
            if (count < 0 || count > remaining()) throw IOException("The YSCD file is truncated.")
        }
    }

    companion object {
        private const val FIXED_ERROR_COUNT = 37
        private const val FIXED_OPAQUE_TAIL = 0x800L
        private const val MAX_SQUARE_DIMENSION = 4_096L
        private const val MAX_DIMENSIONS = 8
        private const val MAX_ARRAY_ELEMENTS = 1_000_000L
        private val MAGIC = "YSCD".toByteArray(Charsets.US_ASCII)
        private val CP932 = Charset.forName("windows-31j")
    }
}
