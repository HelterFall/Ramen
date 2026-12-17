package io.github.helterfall.ramen.parser.yuris

import io.github.helterfall.ramen.inspection.ReadOnlyRandomAccessSource
import java.io.IOException

enum class YurisYstbLayout {
    LEGACY_COMMAND_STREAM,
    SPLIT_COMMAND_ARGUMENT_TABLES
}

data class YurisYstbHeader(
    val version: Long,
    val layout: YurisYstbLayout,
    val commandCount: Long?,
    val commandSectionOffsetBytes: Long,
    val commandSectionSizeBytes: Long,
    val argumentSectionOffsetBytes: Long?,
    val argumentSectionSizeBytes: Long,
    val expressionSectionOffsetBytes: Long,
    val expressionSectionSizeBytes: Long,
    val lineNumberSectionOffsetBytes: Long?,
    val lineNumberSectionSizeBytes: Long,
    val fileSizeBytes: Long
)

/**
 * Validates the fixed YSTB header and section boundaries only.
 *
 * Script sections may be XOR encrypted independently. Decryption and command interpretation
 * are intentionally separate from this structural parser.
 */
class YurisYstbHeaderParser(
    private val maxCommandCount: Long = DEFAULT_MAX_COMMAND_COUNT
) {
    init {
        require(maxCommandCount > 0L) { "maxCommandCount must be positive." }
    }

    @Throws(IOException::class)
    fun parse(source: ReadOnlyRandomAccessSource): YurisYstbHeader {
        if (source.sizeBytes < HEADER_SIZE_BYTES) {
            throw IOException("The YSTB file is shorter than its fixed header.")
        }
        val header = ByteArray(HEADER_SIZE_BYTES.toInt())
        source.readFullyAt(0L, header)
        return parseHeader(header, source.sizeBytes)
    }

    @Throws(IOException::class)
    fun parse(data: ByteArray): YurisYstbHeader {
        if (data.size < HEADER_SIZE_BYTES.toInt()) {
            throw IOException("The YSTB file is shorter than its fixed header.")
        }
        return parseHeader(data.copyOfRange(0, HEADER_SIZE_BYTES.toInt()), data.size.toLong())
    }

    @Throws(IOException::class)
    fun parseHeader(header: ByteArray, fileSizeBytes: Long): YurisYstbHeader {
        if (header.size < HEADER_SIZE_BYTES.toInt() || fileSizeBytes < HEADER_SIZE_BYTES) {
            throw IOException("The YSTB fixed header is incomplete.")
        }
        if (!header.copyOfRange(0, 4).contentEquals(MAGIC)) {
            throw IOException("The YSTB signature is missing.")
        }

        val version = uint32(header, 4)
        return if (version < VERSION_300) {
            parseLegacyHeader(header, version, fileSizeBytes)
        } else {
            parseSplitHeader(header, version, fileSizeBytes)
        }
    }

    private fun parseLegacyHeader(
        header: ByteArray,
        version: Long,
        fileSizeBytes: Long
    ): YurisYstbHeader {
        val commandSize = uint32(header, 8)
        val expressionSize = uint32(header, 12)
        val expressionOffset = uint32(header, 16)
        val expectedExpressionOffset = checkedAdd(HEADER_SIZE_BYTES, commandSize)

        if (uint32(header, 20) != 0L || uint32(header, 24) != 0L || uint32(header, 28) != 0L) {
            throw IOException("The legacy YSTB header padding is nonzero.")
        }
        if (expressionOffset != expectedExpressionOffset ||
            expressionOffset > fileSizeBytes ||
            expressionSize > fileSizeBytes - expressionOffset ||
            expressionOffset + expressionSize != fileSizeBytes
        ) {
            throw IOException("The legacy YSTB section sizes or offsets are inconsistent.")
        }

        return YurisYstbHeader(
            version = version,
            layout = YurisYstbLayout.LEGACY_COMMAND_STREAM,
            commandCount = null,
            commandSectionOffsetBytes = HEADER_SIZE_BYTES,
            commandSectionSizeBytes = commandSize,
            argumentSectionOffsetBytes = null,
            argumentSectionSizeBytes = 0L,
            expressionSectionOffsetBytes = expressionOffset,
            expressionSectionSizeBytes = expressionSize,
            lineNumberSectionOffsetBytes = null,
            lineNumberSectionSizeBytes = 0L,
            fileSizeBytes = fileSizeBytes
        )
    }

    private fun parseSplitHeader(
        header: ByteArray,
        version: Long,
        fileSizeBytes: Long
    ): YurisYstbHeader {
        val commandCount = uint32(header, 8)
        val commandSize = uint32(header, 12)
        val argumentSize = uint32(header, 16)
        val expressionSize = uint32(header, 20)
        val lineNumberSize = uint32(header, 24)
        val padding = uint32(header, 28)

        if (commandCount > maxCommandCount) {
            throw IOException("The YSTB file declares too many commands.")
        }
        val expectedCommandSize = commandCount * BYTES_PER_COMMAND
        if (commandSize != expectedCommandSize || lineNumberSize != expectedCommandSize) {
            throw IOException("The YSTB command or line-number table size does not match its command count.")
        }
        if (argumentSize % BYTES_PER_ARGUMENT != 0L) {
            throw IOException("The YSTB argument table is not a whole number of records.")
        }
        if (padding != 0L) {
            throw IOException("The split YSTB header padding is nonzero.")
        }

        val argumentsOffset = checkedAdd(HEADER_SIZE_BYTES, commandSize)
        val expressionsOffset = checkedAdd(argumentsOffset, argumentSize)
        val lineNumbersOffset = checkedAdd(expressionsOffset, expressionSize)
        val expectedFileSize = checkedAdd(lineNumbersOffset, lineNumberSize)
        if (expectedFileSize != fileSizeBytes) {
            throw IOException("The split YSTB section sizes do not match the file length.")
        }

        return YurisYstbHeader(
            version = version,
            layout = YurisYstbLayout.SPLIT_COMMAND_ARGUMENT_TABLES,
            commandCount = commandCount,
            commandSectionOffsetBytes = HEADER_SIZE_BYTES,
            commandSectionSizeBytes = commandSize,
            argumentSectionOffsetBytes = argumentsOffset,
            argumentSectionSizeBytes = argumentSize,
            expressionSectionOffsetBytes = expressionsOffset,
            expressionSectionSizeBytes = expressionSize,
            lineNumberSectionOffsetBytes = lineNumbersOffset,
            lineNumberSectionSizeBytes = lineNumberSize,
            fileSizeBytes = fileSizeBytes
        )
    }

    private fun checkedAdd(left: Long, right: Long): Long {
        return try {
            Math.addExact(left, right)
        } catch (overflow: ArithmeticException) {
            throw IOException("YSTB section offsets overflow the supported range.", overflow)
        }
    }

    private fun uint32(bytes: ByteArray, offset: Int): Long {
        return (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
    }

    companion object {
        private const val HEADER_SIZE_BYTES = 0x20L
        private const val BYTES_PER_COMMAND = 4L
        private const val BYTES_PER_ARGUMENT = 3L * 4L // Three little-endian DWORDs per argument record.
        private const val VERSION_300 = 300L
        private const val DEFAULT_MAX_COMMAND_COUNT = 2_000_000L
        private val MAGIC = byteArrayOf('Y'.code.toByte(), 'S'.code.toByte(), 'T'.code.toByte(), 'B'.code.toByte())
    }
}
