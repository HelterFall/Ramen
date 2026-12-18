package io.github.helterfall.ramen.nscripter

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.charset.Charset
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

data class NscripterArchiveEntry(
    val name: String,
    val compressionType: Int,
    val dataOffset: Long,
    val packedSize: Long,
    val unpackedSize: Long
)

data class NscripterArchiveIndex(
    val format: String,
    val baseOffset: Long,
    val entries: List<NscripterArchiveEntry>
)

/**
 * Read-only index reader for the big-endian NScripter SAR and NSA containers.
 *
 * SAR entries are stored verbatim. NSA entries record a codec byte plus packed
 * and unpacked sizes. Supports stored (0), SPB (1), LZSS (2), and NBZ/BZip2 (4).
 */
class NscripterArchiveReader(
    private val spbDecoder: NscripterSpbDecoder = NscripterSpbDecoder()
) {
    private val shiftJis: Charset = Charset.forName("Shift_JIS")

    @Throws(IOException::class)
    fun readIndex(file: File): NscripterArchiveIndex {
        if (!file.isFile) throw IOException("Archive does not exist: ${file.path}")
        val format = when (file.extension.lowercase()) {
            "sar" -> "SAR"
            "nsa" -> "NSA"
            else -> throw IOException("Unsupported NScripter archive extension: ${file.extension}")
        }

        RandomAccessFile(file, "r").use { input ->
            val length = input.length()
            if (length < HEADER_SIZE) malformed("Archive is shorter than its header.")

            val count = readU16(input, 0L)
            if (count == 0) {
                malformed("NS2 extended archive headers are not supported by the classic SAR/NSA reader.")
            }
            val baseOffset = readU32(input, 2L)
            if (baseOffset < HEADER_SIZE || baseOffset > length) {
                malformed("Archive base offset is outside the file or overlaps its header.")
            }

            var cursor = HEADER_SIZE
            val entries = ArrayList<NscripterArchiveEntry>(count)
            repeat(count) { index ->
                if (cursor >= baseOffset) {
                    malformed("Archive directory ended before entry $index.")
                }

                val (name, nameBytesRead) = readName(input, cursor, baseOffset - cursor)
                cursor += nameBytesRead

                val descriptorSize = if (format == "SAR") SAR_DESCRIPTOR_SIZE else NSA_DESCRIPTOR_SIZE
                if (cursor > baseOffset || descriptorSize > baseOffset - cursor) {
                    malformed("Archive entry $index has a truncated directory descriptor.")
                }

                val compressionType: Int
                val relativeOffset: Long
                val packedSize: Long
                val unpackedSize: Long
                if (format == "SAR") {
                    compressionType = 0
                    relativeOffset = readU32(input, cursor)
                    packedSize = readU32(input, cursor + 4L)
                    unpackedSize = packedSize
                } else {
                    compressionType = readU8(input, cursor)
                    relativeOffset = readU32(input, cursor + 1L)
                    packedSize = readU32(input, cursor + 5L)
                    unpackedSize = readU32(input, cursor + 9L)
                }
                cursor += descriptorSize

                val dataOffset = checkedAdd(baseOffset, relativeOffset, "entry data offset")
                if (dataOffset > length || packedSize > length - dataOffset) {
                    malformed("Archive entry '$name' points outside the archive.")
                }
                if (format == "SAR" && unpackedSize != packedSize) {
                    malformed("SAR entry '$name' has inconsistent stored sizes.")
                }

                entries += NscripterArchiveEntry(
                    name = name,
                    compressionType = compressionType,
                    dataOffset = dataOffset,
                    packedSize = packedSize,
                    unpackedSize = unpackedSize
                )
            }

            if (cursor > baseOffset) {
                malformed("Archive directory overlaps its data section.")
            }

            return NscripterArchiveIndex(
                format = format,
                baseOffset = baseOffset,
                entries = entries
            )
        }
    }

    /**
     * Reads stored entries and decompresses SPB, LZSS and NBZ archive entries.
     */
    @Throws(IOException::class)
    fun readEntry(
        archiveFile: File,
        entry: NscripterArchiveEntry,
        maxBytes: Long = DEFAULT_MAX_ENTRY_BYTES
    ): ByteArray {
        if (!archiveFile.isFile) throw IOException("Archive does not exist: ${archiveFile.path}")
        if (entry.compressionType !in SUPPORTED_COMPRESSION_TYPES) {
            throw UnsupportedNscripterCompressionException(entry.compressionType)
        }
        if (entry.packedSize > maxBytes || entry.packedSize > Int.MAX_VALUE) {
            throw IOException("Packed archive entry exceeds the configured read limit: ${entry.name}")
        }
        // NBZ carries its authoritative output size in the four-byte stream
        // prefix; some valid NSA indexes store zero in the directory size field.
        if (entry.compressionType != SPB_COMPRESSION && entry.compressionType != NBZ_COMPRESSION &&
            (entry.unpackedSize <= 0L || entry.unpackedSize > maxBytes || entry.unpackedSize > Int.MAX_VALUE)
        ) {
            throw IOException("Unpacked archive entry exceeds the configured read limit: ${entry.name}")
        }
        if (entry.compressionType == NBZ_COMPRESSION && entry.unpackedSize > maxBytes) {
            throw IOException("NBZ archive entry exceeds the configured read limit: ${entry.name}")
        }

        val packed = RandomAccessFile(archiveFile, "r").use { input ->
            val length = input.length()
            if (entry.dataOffset < 0L || entry.dataOffset > length ||
                entry.packedSize > length - entry.dataOffset
            ) {
                malformed("Archive entry '${entry.name}' is outside the current archive file.")
            }
            ByteArray(entry.packedSize.toInt()).also { bytes ->
                input.seek(entry.dataOffset)
                input.readFully(bytes)
            }
        }

        return when (entry.compressionType) {
            0 -> {
                if (entry.packedSize != entry.unpackedSize) {
                    throw IOException(
                        "Stored NSA entry has mismatched packed/unpacked sizes: ${entry.name}"
                    )
                }
                packed
            }
            SPB_COMPRESSION -> spbDecoder.decode(
                packed = packed,
                // ONScripter derives SPB's BMP size from the dimensions in its stream
                // and does not use the archive's original-size field for this codec.
                expectedUnpackedSize = null,
                maxOutputBytes = maxBytes
            )
            LZSS_COMPRESSION -> decodeLzss(packed, entry.unpackedSize.toInt(), maxBytes)
            NBZ_COMPRESSION -> decodeNbz(packed, entry.unpackedSize, maxBytes)
            else -> throw UnsupportedNscripterCompressionException(entry.compressionType)
        }
    }


    /**
     * NScripter's LZSS stream is MSB-first with N=256, EI=8, EJ=4, P=1,
     * and an initial ring-buffer cursor at N-F (239).
     */
    private fun decodeLzss(packed: ByteArray, expectedSize: Int, maxBytes: Long): ByteArray {
        if (expectedSize <= 0 || expectedSize.toLong() > maxBytes) throw IOException("Invalid LZSS output size.")
        val output = ByteArray(expectedSize)
        val ring = ByteArray(LZSS_WINDOW_SIZE)
        var ringPosition = LZSS_WINDOW_SIZE - LZSS_LOOKAHEAD
        val bits = MsbBitReader(packed)
        var outputPosition = 0
        while (outputPosition < expectedSize) {
            if (bits.readBits(1) != 0) {
                val value = bits.readBits(8)
                output[outputPosition++] = value.toByte()
                ring[ringPosition] = value.toByte()
                ringPosition = (ringPosition + 1) and (LZSS_WINDOW_SIZE - 1)
            } else {
                val sourceOffset = bits.readBits(8)
                val matchLength = bits.readBits(4) + 2
                if (matchLength > expectedSize - outputPosition) {
                    malformed("LZSS match extends beyond the declared output size.")
                }
                repeat(matchLength) { index ->
                    val value = ring[(sourceOffset + index) and (LZSS_WINDOW_SIZE - 1)].toInt() and 0xFF
                    output[outputPosition++] = value.toByte()
                    ring[ringPosition] = value.toByte()
                    ringPosition = (ringPosition + 1) and (LZSS_WINDOW_SIZE - 1)
                }
            }
        }
        return output
    }

    /** NBZ is a four-byte big-endian size followed by a standard BZip2 stream. */
    private fun decodeNbz(packed: ByteArray, archiveDeclaredSize: Long, maxBytes: Long): ByteArray {
        if (packed.size < NBZ_SIZE_PREFIX_BYTES + 4) {
            malformed("NBZ entry is shorter than its size prefix and BZip2 header.")
        }
        val declaredSize = readU32(packed, 0)
        if (declaredSize <= 0L || declaredSize > maxBytes || declaredSize > Int.MAX_VALUE.toLong()) {
            malformed("NBZ declared output size exceeds the configured limit.")
        }
        if (archiveDeclaredSize > 0L && archiveDeclaredSize != declaredSize) {
            malformed("NBZ size prefix disagrees with the NSA directory.")
        }
        val decoded = ByteArrayOutputStream(declaredSize.toInt())
        try {
            BZip2CompressorInputStream(
                ByteArrayInputStream(packed, NBZ_SIZE_PREFIX_BYTES, packed.size - NBZ_SIZE_PREFIX_BYTES)
            ).use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (decoded.size().toLong() + count > declaredSize) {
                        malformed("NBZ stream expands beyond its declared output size.")
                    }
                    decoded.write(buffer, 0, count)
                }
            }
        } catch (failure: IOException) {
            throw IOException("Could not decode NBZ/BZip2 archive entry.", failure)
        }
        if (decoded.size().toLong() != declaredSize) {
            malformed("NBZ stream ended before its declared output size.")
        }
        return decoded.toByteArray()
    }

    private fun readU32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFFL) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 8) or
            (bytes[offset + 3].toLong() and 0xFFL)

    private class MsbBitReader(private val bytes: ByteArray) {
        private var bitOffset = 0
        fun readBits(count: Int): Int {
            if (count !in 1..24 || bitOffset > bytes.size * 8 - count) {
                throw IOException("LZSS bit stream ended unexpectedly.")
            }
            var result = 0
            repeat(count) {
                val byteIndex = bitOffset ushr 3
                val bitInByte = 7 - (bitOffset and 7)
                result = (result shl 1) or ((bytes[byteIndex].toInt() ushr bitInByte) and 1)
                bitOffset++
            }
            return result
        }
    }

    private fun readName(
        input: RandomAccessFile,
        start: Long,
        availableBytes: Long
    ): Pair<String, Long> {
        val bytes = ByteArrayOutputStream()
        input.seek(start)
        var consumed = 0L
        var terminated = false
        while (consumed < availableBytes && consumed <= MAX_NAME_BYTES) {
            val value = input.readUnsignedByte()
            consumed++
            if (value == 0) {
                terminated = true
                break
            }
            bytes.write(value)
        }
        if (!terminated) {
            malformed("Archive entry name is unterminated or exceeds $MAX_NAME_BYTES bytes.")
        }
        if (bytes.size() == 0) malformed("Archive contains an empty entry name.")

        val name = try {
            shiftJis.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString()
        } catch (error: Exception) {
            throw IOException("Archive entry name is not valid Shift-JIS.", error)
        }
        return name to consumed
    }

    private fun readU8(input: RandomAccessFile, offset: Long): Int {
        input.seek(offset)
        return input.readUnsignedByte()
    }

    private fun readU16(input: RandomAccessFile, offset: Long): Int {
        input.seek(offset)
        return input.readUnsignedShort()
    }

    private fun readU32(input: RandomAccessFile, offset: Long): Long {
        input.seek(offset)
        return input.readInt().toLong() and 0xFFFFFFFFL
    }

    private fun checkedAdd(left: Long, right: Long, description: String): Long {
        if (right > Long.MAX_VALUE - left) malformed("Overflow in $description.")
        return left + right
    }

    private fun malformed(message: String): Nothing = throw IOException(message)

    companion object {
        private const val SPB_COMPRESSION = 1
        private const val LZSS_COMPRESSION = 2
        private const val NBZ_COMPRESSION = 4
        private const val NBZ_SIZE_PREFIX_BYTES = 4
        private const val LZSS_WINDOW_SIZE = 256
        private const val LZSS_LOOKAHEAD = 17
        private val SUPPORTED_COMPRESSION_TYPES = setOf(0, SPB_COMPRESSION, LZSS_COMPRESSION, NBZ_COMPRESSION)
        private const val HEADER_SIZE = 6L
        private const val SAR_DESCRIPTOR_SIZE = 8L
        private const val NSA_DESCRIPTOR_SIZE = 13L
        private const val MAX_NAME_BYTES = 4096L
        const val DEFAULT_MAX_ENTRY_BYTES = 64L * 1024L * 1024L
    }
}

class UnsupportedNscripterCompressionException(
    val compressionType: Int
) : IOException(
    "NSA compression type $compressionType is indexed but not decoded by this scanner " +
        "(supported types: 0=stored, 1=SPB, 2=LZSS, 4=NBZ)."
)