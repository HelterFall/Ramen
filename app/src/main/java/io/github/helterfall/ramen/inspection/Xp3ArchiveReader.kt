package io.github.helterfall.ramen.inspection

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

private val XP3_MAGIC = byteArrayOf(
    0x58, 0x50, 0x33, 0x0D, 0x0A, 0x20, 0x0A, 0x1A, 0x8B.toByte(), 0x67, 0x01
)

enum class Xp3SegmentCompression { RAW, ZLIB }

data class Xp3ParserLimits(
    val maxPackedIndexBytes: Long = 64L * 1024 * 1024,
    val maxUnpackedIndexBytes: Long = 128L * 1024 * 1024,
    val maxEntries: Int = 100_000,
    val maxIndexBlocks: Int = 32,
    val maxSegmentsPerFile: Int = 4_096,
    val maxFileBytes: Long = 1024L * 1024 * 1024,
    val maxNameBytes: Int = 64 * 1024
) {
    init {
        require(maxPackedIndexBytes > 0)
        require(maxUnpackedIndexBytes in 1..Int.MAX_VALUE.toLong())
        require(maxEntries > 0 && maxIndexBlocks > 0 && maxSegmentsPerFile > 0)
        require(maxFileBytes > 0 && maxNameBytes > 0)
    }
}

data class Xp3ArchiveHeader(
    /** 1: original pointer header; 2: extended 0x80 pointer used by XP3 v2/v3. */
    val pointerHeaderVersion: Int,
    val hasExtendedIndexPointer: Boolean,
    val indexPointerPosition: Long,
    val firstIndexOffset: Long
)

data class Xp3Segment(
    val compression: Xp3SegmentCompression,
    /** Absolute byte position in the source archive. */
    val offset: Long,
    val unpackedSize: Long,
    val packedSize: Long
)

data class Xp3Entry(
    val name: String,
    val flags: Long,
    val unpackedSize: Long,
    val packedSize: Long,
    val segments: List<Xp3Segment>,
    val adlr: Long?,
    /** Raw 64-bit time-chunk value; its epoch is not interpreted here. */
    val timestampRaw: Long?
) {
    val isEncrypted: Boolean get() = flags != 0L
}

data class Xp3ArchiveIndex(
    val header: Xp3ArchiveHeader,
    val entries: List<Xp3Entry>,
    val hasFilenameHashTable: Boolean,
    val indexBlockCount: Int
)

/**
 * Read-only XP3 index parser and segmented-file extractor.
 *
 * The layout follows KiriKiriZ and GARbro. Game-specific encryption, EXE-embedded archive
 * discovery, LZ4/custom codecs and script execution are intentionally outside this parser.
 * The caller owns [source]; parsing and extraction never close it.
 */
class Xp3ArchiveReader(
    private val source: ReadOnlyRandomAccessSource,
    private val limits: Xp3ParserLimits = Xp3ParserLimits()
) {
    private data class IndexPayload(val flags: Int, val bytes: ByteArray, val nextPointerPosition: Long)

    private data class RawEntry(
        var name: String? = null,
        var flags: Long? = null,
        var unpackedSize: Long? = null,
        var packedSize: Long? = null,
        var segments: List<Xp3Segment>? = null,
        var adlr: Long? = null,
        var timestampRaw: Long? = null
    )

    @Throws(IOException::class)
    fun parse(): Xp3ArchiveIndex {
        val header = readHeader()
        val entries = ArrayList<Xp3Entry>()
        var pointerPosition = header.indexPointerPosition
        var blockCount = 0
        var hasFilenameHashTable = false

        while (true) {
            if (++blockCount > limits.maxIndexBlocks) fail("XP3 index continuation exceeds the configured block limit.")
            val relativeOffset = readLongAt(pointerPosition)
            if (relativeOffset < 0) fail("XP3 index offset is negative.")
            val indexOffset = checkedAdd(0L, relativeOffset, "index offset")
            val payload = readIndexPayload(indexOffset)
            val parsed = parseIndexChunks(payload.bytes)
            hasFilenameHashTable = hasFilenameHashTable || parsed.second
            if (entries.size.toLong() + parsed.first.size > limits.maxEntries.toLong()) {
                fail("XP3 archive contains more entries than the configured limit.")
            }
            entries.addAll(parsed.first)

            if ((payload.flags and INDEX_CONTINUE_FLAG) == 0) break
            pointerPosition = payload.nextPointerPosition
            requireRange(pointerPosition, LONG_BYTES.toLong(), source.sizeBytes, "continued index pointer")
        }

        return Xp3ArchiveIndex(
            header = header,
            entries = entries,
            hasFilenameHashTable = hasFilenameHashTable,
            indexBlockCount = blockCount
        )
    }

    /** Writes decoded bytes in segment order. Encrypted entries require a title-specific cipher. */
    @Throws(IOException::class)
    fun extract(entry: Xp3Entry, output: OutputStream) {
        if (entry.isEncrypted) {
            throw IOException("XP3 entry '" + entry.name + "' is encrypted; no game-specific cipher is configured.")
        }
        if (entry.unpackedSize < 0 || entry.unpackedSize > limits.maxFileBytes) {
            fail("XP3 entry '" + entry.name + "' exceeds the configured extraction limit.")
        }

        val buffer = ByteArray(COPY_BUFFER_BYTES)
        var totalWritten = 0L
        for (segment in entry.segments) {
            validateSegment(segment)
            val expectedTotal = checkedAdd(totalWritten, segment.unpackedSize, "file output size")
            if (expectedTotal > entry.unpackedSize || expectedTotal > limits.maxFileBytes) {
                fail("XP3 segments exceed the declared output size for '" + entry.name + "'.")
            }

            val boundedInput = SourceSliceInputStream(source, segment.offset, segment.packedSize)
            val decoded = when (segment.compression) {
                Xp3SegmentCompression.RAW -> boundedInput
                Xp3SegmentCompression.ZLIB -> InflaterInputStream(
                    boundedInput,
                    Inflater(false),
                    COPY_BUFFER_BYTES
                )
            }

            decoded.use { input ->
                var segmentWritten = 0L
                while (segmentWritten < segment.unpackedSize) {
                    val wanted = minOf(buffer.size.toLong(), segment.unpackedSize - segmentWritten).toInt()
                    val count = input.read(buffer, 0, wanted)
                    if (count < 0) throw EOFException("XP3 segment ended before its declared uncompressed size.")
                    if (count == 0) continue
                    output.write(buffer, 0, count)
                    segmentWritten += count
                }
                if (input.read() != -1) fail("XP3 segment expands beyond its declared uncompressed size.")
                totalWritten += segmentWritten
            }
        }

        if (totalWritten != entry.unpackedSize) {
            fail("XP3 segments produced " + totalWritten + " bytes; expected " + entry.unpackedSize + ".")
        }
    }

    private fun readHeader(): Xp3ArchiveHeader {
        requireRange(0, XP3_MAGIC.size.toLong() + LONG_BYTES, source.sizeBytes, "XP3 header")
        if (!readBytesAt(0, XP3_MAGIC.size).contentEquals(XP3_MAGIC)) {
            fail("The source does not start with the standard 11-byte XP3 signature.")
        }

        val initialOffset = readLongAt(XP3_MAGIC.size.toLong())
        if (initialOffset < 0 || initialOffset >= source.sizeBytes) {
            fail("XP3 index pointer offset is outside the source archive.")
        }

        if (source.sizeBytes - initialOffset >= EXTENDED_POINTER_HEADER_BYTES) {
            if (readUInt32At(initialOffset) == EXTENDED_POINTER_MARKER) {
                val pointerPosition = checkedAdd(initialOffset, EXTENDED_POINTER_HEADER_BYTES, "extended pointer position")
                requireRange(pointerPosition, LONG_BYTES.toLong(), source.sizeBytes, "extended XP3 index pointer")
                val firstIndexOffset = readLongAt(pointerPosition)
                if (firstIndexOffset < 0 || firstIndexOffset >= source.sizeBytes) {
                    fail("Extended XP3 index pointer points outside the source archive.")
                }
                return Xp3ArchiveHeader(2, true, pointerPosition, firstIndexOffset)
            }
        }

        return Xp3ArchiveHeader(1, false, XP3_MAGIC.size.toLong(), initialOffset)
    }

    private fun readIndexPayload(indexOffset: Long): IndexPayload {
        requireRange(indexOffset, 1, source.sizeBytes, "XP3 index block")
        val flags = readUnsignedByteAt(indexOffset)
        val method = flags and INDEX_METHOD_MASK
        val packedSize: Long
        val unpackedSize: Long
        val dataOffset: Long

        when (method) {
            INDEX_METHOD_RAW -> {
                unpackedSize = readLongAt(checkedAdd(indexOffset, 1, "raw index size"))
                packedSize = unpackedSize
                dataOffset = checkedAdd(indexOffset, 9, "raw index data")
            }
            INDEX_METHOD_ZLIB -> {
                packedSize = readLongAt(checkedAdd(indexOffset, 1, "packed index size"))
                unpackedSize = readLongAt(checkedAdd(indexOffset, 9, "unpacked index size"))
                dataOffset = checkedAdd(indexOffset, 17, "compressed index data")
            }
            else -> fail("XP3 index uses unsupported compression method " + method + ".")
        }

        if (packedSize < 0 || packedSize > limits.maxPackedIndexBytes) {
            fail("XP3 packed index size is invalid or exceeds the configured limit.")
        }
        if (unpackedSize < 0 || unpackedSize > limits.maxUnpackedIndexBytes || unpackedSize > Int.MAX_VALUE) {
            fail("XP3 unpacked index size is invalid or exceeds the configured limit.")
        }
        requireRange(dataOffset, packedSize, source.sizeBytes, "XP3 index payload")

        val packed = readBytesAt(dataOffset, packedSize.toInt())
        val unpacked = if (method == INDEX_METHOD_RAW) {
            if (packedSize != unpackedSize) fail("Raw XP3 index has inconsistent packed and unpacked sizes.")
            packed
        } else {
            inflateExactly(packed, unpackedSize.toInt(), "XP3 index")
        }

        return IndexPayload(
            flags,
            unpacked,
            checkedAdd(dataOffset, packedSize, "next XP3 index pointer")
        )
    }

    private fun parseIndexChunks(index: ByteArray): Pair<List<Xp3Entry>, Boolean> {
        val cursor = ByteCursor(index)
        val rawEntries = ArrayList<RawEntry>()
        val filenameByHash = HashMap<Long, String>()
        var hasFilenameHashTable = false

        while (cursor.remaining > 0) {
            if (cursor.remaining < CHUNK_HEADER_BYTES) fail("XP3 index ends with a partial top-level chunk header.")
            val tag = cursor.readTag()
            val size = cursor.readLong()
            if (size < 0 || size > cursor.remaining.toLong()) {
                fail("XP3 top-level chunk '" + tag + "' extends beyond the index buffer.")
            }
            val chunk = cursor.readSubCursor(size.toInt())

            when (tag) {
                "File" -> {
                    if (rawEntries.size >= limits.maxEntries) fail("XP3 entry count exceeds the configured limit.")
                    rawEntries.add(parseFileChunk(chunk))
                }
                "hnfn" -> {
                    hasFilenameHashTable = true
                    if (chunk.remaining < 6) fail("XP3 hnfn filename-hash record is truncated.")
                    val hash = chunk.readUInt32()
                    val nameLength = chunk.readUInt16()
                    val byteLength = nameLength.toLong() * 2L
                    if (byteLength > chunk.remaining || byteLength > limits.maxNameBytes) {
                        fail("XP3 hnfn filename length is outside the record bounds.")
                    }
                    val name = chunk.readUtf16Le(byteLength.toInt())
                    if (name.isNotBlank()) filenameByHash[hash] = name
                }
                else -> Unit // Unknown vendor metadata is intentionally skipped.
            }
        }

        val entries = rawEntries.mapIndexed { indexInArchive, raw ->
            val rawName = raw.name ?: fail("XP3 File entry #" + indexInArchive + " is missing its info chunk.")
            val flags = raw.flags ?: fail("XP3 entry '" + rawName + "' is missing info flags.")
            val unpacked = raw.unpackedSize ?: fail("XP3 entry '" + rawName + "' is missing its uncompressed size.")
            val packed = raw.packedSize ?: fail("XP3 entry '" + rawName + "' is missing its packed size.")
            val segments = raw.segments ?: fail("XP3 entry '" + rawName + "' is missing its segm chunk.")
            val hash = raw.adlr
            val name = if (hash == null) rawName else filenameByHash[hash] ?: rawName

            if (name.isBlank()) fail("XP3 entry #" + indexInArchive + " has an empty name.")
            if (unpacked < 0 || unpacked > limits.maxFileBytes || packed < 0) {
                fail("XP3 entry '" + name + "' declares invalid sizes.")
            }
            if (segments.isEmpty() || segments.size > limits.maxSegmentsPerFile) {
                fail("XP3 entry '" + name + "' has an invalid segment count.")
            }
            val segmentUnpacked = segments.fold(0L) { total, segment ->
                checkedAdd(total, segment.unpackedSize, "segment uncompressed-size sum")
            }
            val segmentPacked = segments.fold(0L) { total, segment ->
                checkedAdd(total, segment.packedSize, "segment packed-size sum")
            }
            if (segmentUnpacked != unpacked || segmentPacked != packed) {
                fail("XP3 entry '" + name + "' segment sizes do not match its info chunk.")
            }
            segments.forEach { validateSegment(it) }

            Xp3Entry(name, flags, unpacked, packed, segments, hash, raw.timestampRaw)
        }
        return Pair(entries, hasFilenameHashTable)
    }

    private fun parseFileChunk(chunk: ByteCursor): RawEntry {
        val raw = RawEntry()
        var sawInfo = false
        var sawSegments = false

        while (chunk.remaining > 0) {
            if (chunk.remaining < CHUNK_HEADER_BYTES) fail("XP3 File chunk ends with a partial subchunk header.")
            val tag = chunk.readTag()
            val size = chunk.readLong()
            if (size < 0 || size > chunk.remaining.toLong()) {
                fail("XP3 File subchunk '" + tag + "' exceeds its parent File chunk.")
            }
            val sub = chunk.readSubCursor(size.toInt())

            when (tag) {
                "info" -> {
                    if (sawInfo) fail("XP3 File entry contains duplicate info chunks.")
                    sawInfo = true
                    if (sub.remaining < INFO_FIXED_BYTES) fail("XP3 info chunk is shorter than its fixed fields.")
                    raw.flags = sub.readUInt32()
                    raw.unpackedSize = sub.readLong()
                    raw.packedSize = sub.readLong()
                    val nameLength = sub.readUInt16()
                    val nameBytes = nameLength.toLong() * 2L
                    if (nameBytes > sub.remaining || nameBytes > limits.maxNameBytes) {
                        fail("XP3 info filename length is outside the chunk bounds.")
                    }
                    raw.name = sub.readUtf16Le(nameBytes.toInt())
                }
                "segm" -> {
                    if (sawSegments) fail("XP3 File entry contains duplicate segm chunks.")
                    sawSegments = true
                    if (sub.remaining == 0 || sub.remaining % SEGMENT_RECORD_BYTES != 0) {
                        fail("XP3 segm chunk has an invalid record length.")
                    }
                    val count = sub.remaining / SEGMENT_RECORD_BYTES
                    if (count > limits.maxSegmentsPerFile) fail("XP3 segm chunk exceeds the segment limit.")
                    val segments = ArrayList<Xp3Segment>(count)
                    repeat(count) {
                        val flags = sub.readUInt32().toInt()
                        val relativeOffset = sub.readLong()
                        val unpackedSize = sub.readLong()
                        val packedSize = sub.readLong()
                        if (relativeOffset < 0 || unpackedSize < 0 || packedSize < 0) {
                            fail("XP3 segm contains a negative offset or size.")
                        }
                        val compression = when (flags and SEGMENT_METHOD_MASK) {
                            SEGMENT_METHOD_RAW -> Xp3SegmentCompression.RAW
                            SEGMENT_METHOD_ZLIB -> Xp3SegmentCompression.ZLIB
                            else -> fail("XP3 segment uses unsupported compression method " + (flags and SEGMENT_METHOD_MASK) + ".")
                        }
                        if (compression == Xp3SegmentCompression.RAW && unpackedSize != packedSize) {
                            fail("Raw XP3 segment has inconsistent packed and unpacked sizes.")
                        }
                        segments.add(Xp3Segment(
                            compression,
                            checkedAdd(0L, relativeOffset, "segment offset"),
                            unpackedSize,
                            packedSize
                        ))
                    }
                    raw.segments = segments
                }
                "adlr" -> {
                    if (sub.remaining != UINT32_BYTES) fail("XP3 adlr chunk must contain exactly one 32-bit value.")
                    raw.adlr = sub.readUInt32()
                }
                "time" -> {
                    if (sub.remaining != LONG_BYTES) fail("XP3 time chunk must contain exactly one 64-bit value.")
                    raw.timestampRaw = sub.readLong()
                }
                else -> Unit // Unknown per-file metadata is retained as opaque input by skipping it.
            }
        }

        if (!sawInfo || !sawSegments) fail("XP3 File chunk is missing its required info or segm chunk.")
        return raw
    }

    private fun validateSegment(segment: Xp3Segment) {
        if (segment.offset < 0 || segment.unpackedSize < 0 || segment.packedSize < 0) {
            fail("XP3 segment has a negative offset or size.")
        }
        if (segment.unpackedSize > limits.maxFileBytes) fail("XP3 segment exceeds the extraction-size limit.")
        if (segment.compression == Xp3SegmentCompression.RAW && segment.unpackedSize != segment.packedSize) {
            fail("Raw XP3 segment has inconsistent packed and unpacked sizes.")
        }
        requireRange(segment.offset, segment.packedSize, source.sizeBytes, "XP3 file segment")
    }

    private fun inflateExactly(packed: ByteArray, expectedSize: Int, description: String): ByteArray {
        val output = ByteArrayOutputStream(minOf(expectedSize, DEFAULT_INDEX_INITIAL_CAPACITY))
        InflaterInputStream(ByteArrayInputStream(packed), Inflater(false), COPY_BUFFER_BYTES).use { input ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                if (count > expectedSize - total) fail(description + " expands beyond its declared uncompressed size.")
                output.write(buffer, 0, count)
                total += count
            }
            if (total != expectedSize) {
                fail(description + " expanded to " + total + " bytes; expected " + expectedSize + ".")
            }
        }
        return output.toByteArray()
    }

    private fun readLongAt(position: Long): Long {
        val bytes = readBytesAt(position, LONG_BYTES)
        var value = 0L
        repeat(LONG_BYTES) { index ->
            value = value or ((bytes[index].toLong() and 0xFFL) shl (index * 8))
        }
        return value
    }

    private fun readUInt32At(position: Long): Long {
        val bytes = readBytesAt(position, UINT32_BYTES)
        return (bytes[0].toLong() and 0xFF) or
            ((bytes[1].toLong() and 0xFF) shl 8) or
            ((bytes[2].toLong() and 0xFF) shl 16) or
            ((bytes[3].toLong() and 0xFF) shl 24)
    }

    private fun readUnsignedByteAt(position: Long): Int = readBytesAt(position, 1)[0].toInt() and 0xFF

    private fun readBytesAt(position: Long, size: Int): ByteArray {
        requireRange(position, size.toLong(), source.sizeBytes, "XP3 read")
        return ByteArray(size).also { source.readFullyAt(position, it) }
    }

    private fun requireRange(offset: Long, length: Long, limit: Long, description: String) {
        if (offset < 0 || length < 0 || offset > limit || length > limit - offset) {
            fail(description + " lies outside the available source.")
        }
    }

    private fun checkedAdd(left: Long, right: Long, description: String): Long {
        if (left < 0 || right < 0 || left > Long.MAX_VALUE - right) {
            fail("XP3 " + description + " overflows a signed 64-bit offset.")
        }
        return left + right
    }

    private fun fail(message: String): Nothing = throw IOException(message)

    private class ByteCursor(private val bytes: ByteArray) {
        var position: Int = 0
            private set
        val remaining: Int get() = bytes.size - position

        fun readTag(): String = String(readBytes(4), StandardCharsets.US_ASCII)

        fun readUInt16(): Int {
            ensure(2)
            val value = (bytes[position].toInt() and 0xFF) or
                ((bytes[position + 1].toInt() and 0xFF) shl 8)
            position += 2
            return value
        }

        fun readUInt32(): Long {
            ensure(4)
            val value = (bytes[position].toLong() and 0xFF) or
                ((bytes[position + 1].toLong() and 0xFF) shl 8) or
                ((bytes[position + 2].toLong() and 0xFF) shl 16) or
                ((bytes[position + 3].toLong() and 0xFF) shl 24)
            position += 4
            return value
        }

        fun readLong(): Long {
            ensure(8)
            var value = 0L
            repeat(8) { index ->
                value = value or ((bytes[position + index].toLong() and 0xFFL) shl (index * 8))
            }
            position += 8
            return value
        }

        fun readUtf16Le(size: Int): String = String(readBytes(size), StandardCharsets.UTF_16LE)

        fun readSubCursor(size: Int): ByteCursor = ByteCursor(readBytes(size))

        private fun readBytes(size: Int): ByteArray {
            ensure(size)
            return bytes.copyOfRange(position, position + size).also { position += size }
        }

        private fun ensure(size: Int) {
            if (size < 0 || size > remaining) throw EOFException("XP3 index chunk is truncated.")
        }
    }

    private class SourceSliceInputStream(
        private val source: ReadOnlyRandomAccessSource,
        private val start: Long,
        private val length: Long
    ) : InputStream() {
        private var position = 0L

        override fun read(): Int {
            if (position >= length) return -1
            val one = ByteArray(1)
            source.readFullyAt(start + position, one)
            position++
            return one[0].toInt() and 0xFF
        }

        override fun read(buffer: ByteArray, offset: Int, requested: Int): Int {
            if (requested == 0) return 0
            if (position >= length) return -1
            val count = minOf(requested.toLong(), length - position).toInt()
            source.readFullyAt(start + position, buffer, offset, count)
            position += count
            return count
        }

        override fun close() {
            // The archive source is owned by the caller.
        }
    }

    companion object {
        private const val LONG_BYTES = 8
        private const val UINT32_BYTES = 4
        private const val CHUNK_HEADER_BYTES = 12
        private const val INFO_FIXED_BYTES = 22
        private const val SEGMENT_RECORD_BYTES = 28
        private const val COPY_BUFFER_BYTES = 32 * 1024
        private const val DEFAULT_INDEX_INITIAL_CAPACITY = 256 * 1024
        private const val EXTENDED_POINTER_HEADER_BYTES = 9L
        private const val EXTENDED_POINTER_MARKER = 0x80L
        private const val INDEX_METHOD_MASK = 0x07
        private const val INDEX_METHOD_RAW = 0
        private const val INDEX_METHOD_ZLIB = 1
        private const val INDEX_CONTINUE_FLAG = 0x80
        private const val SEGMENT_METHOD_MASK = 0x07
        private const val SEGMENT_METHOD_RAW = 0
        private const val SEGMENT_METHOD_ZLIB = 1
    }
}
