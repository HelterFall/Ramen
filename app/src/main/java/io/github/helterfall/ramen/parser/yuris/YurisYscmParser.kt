package io.github.helterfall.ramen.parser.yuris

import java.io.IOException
import java.nio.charset.Charset

data class YurisYscmParameter(
    val name: String,
    val typeCode: Int,
    val flags: Int
)

data class YurisYscmCommand(
    val index: Int,
    val name: String,
    val parameters: List<YurisYscmParameter>
)

data class YurisYscmTable(
    val version: Long,
    val commands: List<YurisYscmCommand>,
    val errorMessages: List<String>,
    val reservedBytes: ByteArray,
    val trailingBytes: ByteArray
) {
    fun command(index: Int): YurisYscmCommand? = commands.getOrNull(index)
}

/**
 * Parser for YSCM command metadata. Command indices are the opcode values in YSTB;
 * parameter ids in YSTB descriptors index the corresponding command's parameter list.
 */
class YurisYscmParser(
    private val maxCommands: Int = DEFAULT_MAX_COMMANDS,
    private val maxParametersPerCommand: Int = DEFAULT_MAX_PARAMETERS,
    private val maxStringBytes: Int = DEFAULT_MAX_STRING_BYTES,
    private val charset: Charset = CP932
) {
    init {
        require(maxCommands > 0)
        require(maxParametersPerCommand > 0)
        require(maxStringBytes > 0)
    }

    @Throws(IOException::class)
    fun parse(bytes: ByteArray): YurisYscmTable {
        if (bytes.size < HEADER_SIZE_BYTES + RESERVED_BYTES) {
            throw IOException("The YSCM file is shorter than its fixed header.")
        }
        val reader = Reader(bytes, charset, maxStringBytes)
        val magic = reader.readBytes(4)
        if (!magic.contentEquals(MAGIC)) {
            throw IOException("The YSCM signature is missing.")
        }
        val version = reader.readUInt32()
        val count = reader.readUInt32()
        val padding = reader.readUInt32()
        if (padding != 0L) throw IOException("The YSCM reserved header field is nonzero.")
        if (count > maxCommands.toLong()) throw IOException("The YSCM command count is too large.")

        val commands = ArrayList<YurisYscmCommand>(count.toInt())
        repeat(count.toInt()) { commandIndex ->
            val name = reader.readCString()
            if (name.isBlank()) throw IOException("The YSCM contains an empty command name.")
            val parameterCount = reader.readUInt8()
            if (parameterCount > maxParametersPerCommand) {
                throw IOException("A YSCM command contains too many parameters.")
            }
            val parameters = ArrayList<YurisYscmParameter>(parameterCount)
            repeat(parameterCount) {
                val parameterName = reader.readCString()
                val typeCode = reader.readUInt8()
                val flags = reader.readUInt8()
                parameters += YurisYscmParameter(parameterName, typeCode, flags)
            }
            commands += YurisYscmCommand(commandIndex, name, parameters)
        }

        // The public YSCM layout contains 37 zero-terminated error strings followed by 256 opaque bytes.
        val errors = List(ERROR_MESSAGE_COUNT) { reader.readCString() }
        val reserved = reader.readBytes(RESERVED_BYTES)
        val trailing = reader.readBytes(reader.remaining())
        return YurisYscmTable(version, commands, errors, reserved, trailing)
    }

    private class Reader(
        private val bytes: ByteArray,
        private val charset: Charset,
        private val maxStringBytes: Int
    ) {
        var position: Int = 0
            private set

        fun remaining(): Int = bytes.size - position

        fun readUInt8(): Int {
            ensureAvailable(1)
            return bytes[position++].toInt() and 0xFF
        }

        fun readUInt32(): Long {
            ensureAvailable(4)
            val value = (bytes[position].toLong() and 0xFFL) or
                ((bytes[position + 1].toLong() and 0xFFL) shl 8) or
                ((bytes[position + 2].toLong() and 0xFFL) shl 16) or
                ((bytes[position + 3].toLong() and 0xFFL) shl 24)
            position += 4
            return value
        }

        fun readCString(): String {
            val start = position
            val limit = minOf(bytes.size, start + maxStringBytes + 1)
            while (position < limit && bytes[position].toInt() != 0) position++
            if (position >= limit) {
                throw IOException("A YSCM string is unterminated or exceeds the configured length.")
            }
            val value = charset.decode(java.nio.ByteBuffer.wrap(bytes, start, position - start)).toString()
            position++
            return value
        }

        fun readBytes(count: Int): ByteArray {
            if (count < 0) throw IOException("A YSCM byte count is negative.")
            ensureAvailable(count)
            return bytes.copyOfRange(position, position + count).also { position += count }
        }

        private fun ensureAvailable(count: Int) {
            if (count < 0 || count > remaining()) throw IOException("The YSCM file is truncated.")
        }
    }

    companion object {
        private const val HEADER_SIZE_BYTES = 16
        private const val ERROR_MESSAGE_COUNT = 37
        private const val RESERVED_BYTES = 0x100
        private const val DEFAULT_MAX_COMMANDS = 65_536
        private const val DEFAULT_MAX_PARAMETERS = 255
        private const val DEFAULT_MAX_STRING_BYTES = 64 * 1024
        private val MAGIC = byteArrayOf('Y'.code.toByte(), 'S'.code.toByte(), 'C'.code.toByte(), 'M'.code.toByte())
        private val CP932 = Charset.forName("windows-31j")
    }
}
