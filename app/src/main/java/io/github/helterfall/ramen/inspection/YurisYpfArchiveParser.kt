package io.github.helterfall.ramen.inspection

import io.github.helterfall.ramen.storage.StorageGuardedOutputStream
import io.github.helterfall.ramen.storage.StorageSpaceGuard
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.InflaterInputStream

data class YurisYpfEntry(
    val nameHash: Long,
    val name: String,
    val fileType: Int,
    val compression: Int,
    val uncompressedSizeBytes: Long,
    val storedSizeBytes: Long,
    val dataOffsetBytes: Long,
    val dataHash: Long
)

data class YurisYpfArchive(
    val version: Long,
    val headerSizeBytes: Long,
    val dataRegionOffsetBytes: Long,
    val nameXorKey: Int,
    val entries: List<YurisYpfEntry>
)

data class YurisYpfExtractionSummary(
    val fileCount: Int,
    val totalBytes: Long
)

/**
 * Bounded reader and streaming extractor for the public YU-RIS YPF container.
 *
 * This is an independent Kotlin implementation. The documented public layout was
 * cross-checked against the YU-RIS format notes and GARbro's MIT-licensed reader.
 */
class YurisYpfArchiveParser(
    private val maxEntryCount: Int = DEFAULT_MAX_ENTRY_COUNT,
    private val maxPathDepth: Int = DEFAULT_MAX_PATH_DEPTH,
    private val nameXorKey: Int? = null
) {
    init {
        require(maxEntryCount > 0) { "maxEntryCount must be positive." }
        require(maxPathDepth > 0) { "maxPathDepth must be positive." }
        require(nameXorKey == null || nameXorKey in 0..0xFF) {
            "nameXorKey must be a byte value."
        }
    }

    @Throws(IOException::class)
    fun parse(
        source: ReadOnlyRandomAccessSource,
        baseOffsetBytes: Long = 0L
    ): YurisYpfArchive {
        if (baseOffsetBytes < 0L ||
            baseOffsetBytes > source.sizeBytes ||
            HEADER_SIZE_BYTES > source.sizeBytes - baseOffsetBytes
        ) {
            throw IOException("The YPF fixed header is outside the source.")
        }

        val header = ByteArray(HEADER_SIZE_BYTES.toInt())
        source.readFullyAt(baseOffsetBytes, header)
        if (!header.copyOfRange(0, 4).contentEquals(MAGIC)) {
            throw IOException("The YPF signature is missing.")
        }

        val version = uint32(header, 4)
        if (version !in MIN_PUBLIC_VERSION..MAX_PUBLIC_VERSION) {
            throw IOException("Unsupported YPF version: $version")
        }

        val entryCountValue = uint32(header, 8)
        val headerSize = uint32(header, 12)
        if (entryCountValue > maxEntryCount.toLong()) {
            throw IOException("The YPF archive contains too many entries.")
        }

        // Older versions store the directory length; newer versions store its end offset.
        val relativeDataRegionOffset = if (version < VERSION_300) {
            checkedAdd(HEADER_SIZE_BYTES, headerSize, "YPF header size overflows.")
        } else {
            headerSize
        }
        if (relativeDataRegionOffset < HEADER_SIZE_BYTES) {
            throw IOException("The YPF directory boundary precedes its fixed header.")
        }
        val dataRegionOffset = checkedAdd(
            baseOffsetBytes,
            relativeDataRegionOffset,
            "YPF data region offset overflows."
        )
        if (dataRegionOffset > source.sizeBytes) {
            throw IOException("The YPF directory boundary is outside the source.")
        }

        val offsetWidth = entryDataOffsetWidth(version)
        val extraRecordBytes = extraRecordBytes(version)
        val tailBytes = BASE_ENTRY_TAIL_BYTES + (offsetWidth - 4) + extraRecordBytes
        val directoryStart = checkedAdd(baseOffsetBytes, HEADER_SIZE_BYTES, "YPF directory offset overflows.")
        val directoryLength = dataRegionOffset - directoryStart
        val minimumDirectoryLength = entryCountValue * (5L + tailBytes.toLong())
        if (minimumDirectoryLength > directoryLength) {
            throw IOException("The YPF directory is too small for its declared entry count.")
        }

        val parsedEntries = ArrayList<YurisYpfEntry>(entryCountValue.toInt())
        var cursor = directoryStart
        // Some commercial builds (including titles reporting v490) use a per-title
        // filename XOR byte. Recover it from a known extension before decoding any names.
        val detectedNameXorKey = nameXorKey ?: guessNameXorKey(
            source = source,
            directoryStart = directoryStart,
            entryCount = entryCountValue.toInt(),
            directoryEnd = dataRegionOffset,
            tailBytes = tailBytes,
            version = version,
            baseOffsetBytes = baseOffsetBytes,
            dataRegionOffset = dataRegionOffset
        )
        val resolvedNameXorKey = nameXorKey ?: detectedNameXorKey ?: defaultNameXorKey(version)

        repeat(entryCountValue.toInt()) {
            requireRange(cursor, 5L, dataRegionOffset, "The YPF entry header is truncated.")
            val nameHash = readUInt32(source, cursor)
            val encryptedNameLength = readUInt8(source, cursor + 4L)
            val nameLength = resolveNameLength(
                source = source,
                recordOffset = cursor,
                encryptedLength = encryptedNameLength,
                version = version,
                tailBytes = tailBytes,
                directoryEnd = dataRegionOffset,
                baseOffsetBytes = baseOffsetBytes,
                dataRegionOffset = dataRegionOffset,
                nameXorKey = resolvedNameXorKey
            )

            if (nameLength == 0) {
                throw IOException("A YPF entry has an empty file name.")
            }

            cursor += 5L
            requireRange(
                cursor,
                nameLength.toLong() + tailBytes.toLong(),
                dataRegionOffset,
                "A YPF entry extends beyond the directory."
            )

            val encryptedName = ByteArray(nameLength)
            source.readFullyAt(cursor, encryptedName)
            cursor += nameLength.toLong()

            val plainName = ByteArray(encryptedName.size) { index ->
                (encryptedName[index].toInt() xor resolvedNameXorKey).toByte()
            }
            val name = CP932.decode(ByteBuffer.wrap(plainName)).toString()
            if (name.isBlank() || name.any { it == '\u0000' || it.isISOControl() }) {
                throw IOException("A YPF entry contains an invalid file name.")
            }

            val fileType = readUInt8(source, cursor)
            val compression = readUInt8(source, cursor + 1L)
            val uncompressedSize = readUInt32(source, cursor + 2L)
            val storedSize = readUInt32(source, cursor + 6L)
            // v473-v476 store a uint32 data offset immediately followed by its
            // uint32 content CRC. Only v477+ widens the offset to uint64.
            val (relativeDataOffset, dataHash) = readEntryDataOffsetAndHash(
                source = source,
                offset = cursor + 10L,
                version = version
            )
            val dataOffset = checkedAdd(
                baseOffsetBytes,
                relativeDataOffset,
                "YPF entry data offset overflows."
            )
            cursor += tailBytes.toLong()

            if (dataOffset < dataRegionOffset || dataOffset > source.sizeBytes ||
                storedSize > source.sizeBytes - dataOffset
            ) {
                throw IOException("A YPF entry points outside the data region.")
            }
            if (compression !in SUPPORTED_COMPRESSION) {
                throw IOException("Unsupported YPF compression method: $compression")
            }

            parsedEntries += YurisYpfEntry(
                nameHash = nameHash,
                name = name,
                fileType = fileType,
                compression = compression,
                uncompressedSizeBytes = uncompressedSize,
                storedSizeBytes = storedSize,
                dataOffsetBytes = dataOffset,
                dataHash = dataHash
            )
        }

        return YurisYpfArchive(
            version = version,
            headerSizeBytes = headerSize,
            dataRegionOffsetBytes = dataRegionOffset,
            nameXorKey = resolvedNameXorKey,
            entries = parsedEntries
        )
    }

    /**
     * Copies one entry without closing the caller-owned output stream or source.
     * Compression method 1 is zlib-wrapped DEFLATE.
     */
    @Throws(IOException::class)
    fun copyEntry(
        source: ReadOnlyRandomAccessSource,
        entry: YurisYpfEntry,
        destination: OutputStream
    ): Long {
        if (entry.dataOffsetBytes < 0L || entry.storedSizeBytes < 0L ||
            entry.dataOffsetBytes > source.sizeBytes ||
            entry.storedSizeBytes > source.sizeBytes - entry.dataOffsetBytes
        ) {
            throw IOException("The requested YPF entry range is outside the source.")
        }

        val rawInput = ReadOnlySourceRangeInputStream(
            source,
            entry.dataOffsetBytes,
            entry.storedSizeBytes
        )
        val decodedInput = when (entry.compression) {
            COMPRESSION_NONE -> rawInput
            COMPRESSION_ZLIB_DEFLATE -> InflaterInputStream(rawInput)
            else -> {
                rawInput.close()
                throw IOException("Unsupported YPF compression method: " + entry.compression)
            }
        }

        var copied = 0L
        decodedInput.use { input ->
            val buffer = ByteArray(COPY_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue

                val nextTotal = try {
                    Math.addExact(copied, read.toLong())
                } catch (overflow: ArithmeticException) {
                    throw IOException("Expanded YPF entry size exceeds the supported range.", overflow)
                }
                if (nextTotal > entry.uncompressedSizeBytes) {
                    throw IOException("A YPF entry expands beyond its declared size.")
                }
                destination.write(buffer, 0, read)
                copied = nextTotal
            }
        }

        if (copied != entry.uncompressedSizeBytes) {
            throw IOException("A YPF entry does not match its declared uncompressed size.")
        }
        return copied
    }

    /** Reads only a bounded decoded prefix, without expanding an entire archive entry. */
    @Throws(IOException::class)
    fun readEntryPrefix(
        source: ReadOnlyRandomAccessSource,
        entry: YurisYpfEntry,
        maxPrefixBytes: Int
    ): ByteArray {
        if (maxPrefixBytes !in 0..MAX_PREFIX_BYTES) {
            throw IOException("The requested YPF prefix exceeds the supported limit.")
        }
        validateEntryRange(source, entry)
        if (maxPrefixBytes == 0 || entry.uncompressedSizeBytes == 0L) return ByteArray(0)

        val rawInput = ReadOnlySourceRangeInputStream(source, entry.dataOffsetBytes, entry.storedSizeBytes)
        val decodedInput = when (entry.compression) {
            COMPRESSION_NONE -> rawInput
            COMPRESSION_ZLIB_DEFLATE -> InflaterInputStream(rawInput)
            else -> {
                rawInput.close()
                throw IOException("Unsupported YPF compression method: " + entry.compression)
            }
        }
        decodedInput.use { input ->
            val prefix = ByteArray(minOf(maxPrefixBytes.toLong(), entry.uncompressedSizeBytes).toInt())
            var cursor = 0
            while (cursor < prefix.size) {
                val read = input.read(prefix, cursor, prefix.size - cursor)
                if (read < 0) break
                if (read == 0) continue
                cursor += read
            }
            return if (cursor == prefix.size) prefix else prefix.copyOf(cursor)
        }
    }

    /** Expands one entry only when requested, enforcing the caller's byte budget first. */
    @Throws(IOException::class)
    fun readEntryBytes(
        source: ReadOnlyRandomAccessSource,
        entry: YurisYpfEntry,
        maxBytes: Long
    ): ByteArray {
        if (maxBytes < 0L || entry.uncompressedSizeBytes > maxBytes ||
            entry.uncompressedSizeBytes > Int.MAX_VALUE.toLong()
        ) {
            throw IOException("The YPF entry exceeds the requested read budget.")
        }
        val output = ByteArrayOutputStream(
            minOf(entry.uncompressedSizeBytes, COPY_BUFFER_SIZE.toLong()).toInt()
        )
        copyEntry(source, entry, output)
        return output.toByteArray()
    }

    private fun validateEntryRange(source: ReadOnlyRandomAccessSource, entry: YurisYpfEntry) {
        if (entry.dataOffsetBytes < 0L || entry.storedSizeBytes < 0L ||
            entry.dataOffsetBytes > source.sizeBytes ||
            entry.storedSizeBytes > source.sizeBytes - entry.dataOffsetBytes
        ) {
            throw IOException("The requested YPF entry range is outside the source.")
        }
    }

    /**
     * Extracts all entries into a fresh directory, rejecting traversal and duplicate paths.
     * Files are streamed and storage headroom is checked while writing.
     */
    @Throws(IOException::class)
    fun extractAll(
        source: ReadOnlyRandomAccessSource,
        archive: YurisYpfArchive,
        destination: File
    ): YurisYpfExtractionSummary {
        if (archive.entries.isEmpty()) {
            throw IOException("The YPF archive does not contain any files.")
        }
        if (destination.exists() && !destination.deleteRecursively()) {
            throw IOException("Could not prepare the YPF extraction directory.")
        }
        if (!destination.mkdirs() && !destination.isDirectory) {
            throw IOException("Could not create the YPF extraction directory.")
        }

        val canonicalRoot = destination.canonicalFile
        val rootPath = canonicalRoot.toPath()
        val seenPaths = HashSet<String>()
        var totalBytes = 0L
        var fileCount = 0

        try {
            for (entry in archive.entries) {
                val relativePath = normalizeEntryName(entry.name)
                if (!seenPaths.add(relativePath.lowercase(Locale.ROOT))) {
                    throw IOException("The YPF archive contains duplicate file paths.")
                }

                val outputFile = File(canonicalRoot, relativePath).canonicalFile
                val outputPath = outputFile.toPath()
                if (!outputPath.startsWith(rootPath) || outputPath == rootPath) {
                    throw IOException("The YPF archive contains an unsafe file path.")
                }

                val parent = outputFile.parentFile
                    ?: throw IOException("A YPF entry has no parent directory.")
                if (!parent.mkdirs() && !parent.isDirectory) {
                    throw IOException("Could not create a YPF entry directory.")
                }

                val entryBytes = StorageGuardedOutputStream(
                    delegate = BufferedOutputStream(FileOutputStream(outputFile, false)),
                    guard = StorageSpaceGuard(canonicalRoot)
                ).use { output ->
                    copyEntry(source, entry, output)
                }

                try {
                    totalBytes = Math.addExact(totalBytes, entryBytes)
                } catch (overflow: ArithmeticException) {
                    throw IOException("Total expanded YPF size exceeds the supported range.", overflow)
                }
                fileCount += 1
            }
        } catch (error: Exception) {
            destination.deleteRecursively()
            if (error is IOException) throw error
            throw IOException("Could not extract the YPF archive.", error)
        }

        return YurisYpfExtractionSummary(fileCount = fileCount, totalBytes = totalBytes)
    }

    fun normalizeEntryName(rawName: String): String {
        if (rawName.isBlank() || rawName.length > MAX_PATH_LENGTH) {
            throw IOException("The YPF archive contains an invalid file name.")
        }
        if (rawName.startsWith('/') || rawName.startsWith('\\') ||
            WINDOWS_DRIVE_PREFIX.containsMatchIn(rawName)
        ) {
            throw IOException("Absolute paths are not allowed in YPF entries.")
        }
        if (rawName.any { it == '\u0000' || it.isISOControl() }) {
            throw IOException("A YPF entry path contains control characters.")
        }

        val normalized = rawName.replace('\\', '/')
        val segments = normalized.split('/')
        if (segments.any { it == ".." }) {
            throw IOException("Path traversal is not allowed in YPF entries.")
        }
        val safeSegments = segments.filter { it.isNotEmpty() && it != "." }
        if (safeSegments.isEmpty() || safeSegments.size > maxPathDepth ||
            safeSegments.any { it.contains(':') }
        ) {
            throw IOException("A YPF entry path is invalid or nested too deeply.")
        }
        return safeSegments.joinToString("/")
    }

    private fun resolveNameLength(
        source: ReadOnlyRandomAccessSource,
        recordOffset: Long,
        encryptedLength: Int,
        version: Long,
        tailBytes: Int,
        directoryEnd: Long,
        baseOffsetBytes: Long,
        dataRegionOffset: Long,
        nameXorKey: Int?
    ): Int {
        val encoded = encryptedLength xor 0xFF
        val swaps = nameLengthSwapTable(version)
        val candidates = LinkedHashSet<Int>()
        for (index in swaps.indices step 2) {
            val first = swaps[index]
            val second = swaps[index + 1]
            if (encoded == first) candidates += second
            if (encoded == second) candidates += first
        }
        candidates += encoded

        return candidates.firstOrNull { candidate ->
            isPlausibleEntryNameLength(
                source = source,
                recordOffset = recordOffset,
                nameLength = candidate,
                version = version,
                tailBytes = tailBytes,
                directoryEnd = directoryEnd,
                baseOffsetBytes = baseOffsetBytes,
                dataRegionOffset = dataRegionOffset,
                nameXorKey = nameXorKey
            )
        } ?: throw IOException("A YPF entry has an invalid or ambiguous filename length.")
    }

    private fun isPlausibleEntryNameLength(
        source: ReadOnlyRandomAccessSource,
        recordOffset: Long,
        nameLength: Int,
        version: Long,
        tailBytes: Int,
        directoryEnd: Long,
        baseOffsetBytes: Long,
        dataRegionOffset: Long,
        nameXorKey: Int?
    ): Boolean {
        if (nameLength !in 1..MAX_PATH_LENGTH) return false
        return try {
            val nameOffset = checkedAdd(recordOffset, 5L, "YPF name offset overflows.")
            requireRange(
                nameOffset,
                nameLength.toLong() + tailBytes.toLong(),
                directoryEnd,
                "A YPF candidate name length extends beyond the directory."
            )
            val encryptedName = ByteArray(nameLength)
            source.readFullyAt(nameOffset, encryptedName)
            if (nameXorKey != null) {
                val plainName = ByteArray(nameLength) { index ->
                    (encryptedName[index].toInt() xor nameXorKey).toByte()
                }
                val decodedName = CP932.decode(ByteBuffer.wrap(plainName)).toString()
                if (decodedName.isBlank() || decodedName.any { it == '\u0000' || it.isISOControl() }) {
                    return false
                }
            }

            val tailOffset = nameOffset + nameLength.toLong()
            val compression = readUInt8(source, tailOffset + 1L)
            if (compression !in SUPPORTED_COMPRESSION) return false
            val storedSize = readUInt32(source, tailOffset + 6L)
            val (relativeDataOffset, _) = readEntryDataOffsetAndHash(
                source = source,
                offset = tailOffset + 10L,
                version = version
            )
            val dataOffset = checkedAdd(
                baseOffsetBytes,
                relativeDataOffset,
                "YPF candidate entry data offset overflows."
            )
            dataOffset >= dataRegionOffset &&
                dataOffset <= source.sizeBytes &&
                storedSize <= source.sizeBytes - dataOffset
        } catch (_: IOException) {
            false
        }
    }

    /**
     * v474 applies the observed byte-pair permutation after byte complement.
     * v473, v475 and v476 use only the byte complement; other generations
     * retain their documented filename-length permutations.
     */
    private fun nameLengthSwapTable(version: Long): IntArray = when {
        version == VERSION_500 -> SWAP_TABLE_500
        version == 474L -> SWAP_TABLE_474
        version in VERSION_473 until VERSION_477 -> NO_NAME_LENGTH_SWAP
        version < VERSION_256 -> SWAP_TABLE_04
        version in VERSION_300 until VERSION_406 -> SWAP_TABLE_10
        else -> SWAP_TABLE_DEFAULT
    }

    private fun guessNameXorKey(
        source: ReadOnlyRandomAccessSource,
        directoryStart: Long,
        entryCount: Int,
        directoryEnd: Long,
        tailBytes: Int,
        version: Long,
        baseOffsetBytes: Long,
        dataRegionOffset: Long
    ): Int? {
        var cursor = directoryStart
        repeat(entryCount) {
            requireRange(cursor, 5L, directoryEnd, "The YPF entry header is truncated.")
            val nameLength = resolveNameLength(
                source = source,
                recordOffset = cursor,
                encryptedLength = readUInt8(source, cursor + 4L),
                version = version,
                tailBytes = tailBytes,
                directoryEnd = directoryEnd,
                baseOffsetBytes = baseOffsetBytes,
                dataRegionOffset = dataRegionOffset,
                nameXorKey = null
            )
            cursor += 5L
            requireRange(
                cursor,
                nameLength.toLong() + tailBytes.toLong(),
                directoryEnd,
                "A YPF entry extends beyond the directory."
            )
            val encryptedName = ByteArray(nameLength)
            source.readFullyAt(cursor, encryptedName)
            guessNameXorKey(encryptedName)?.let { return it }
            cursor += nameLength.toLong() + tailBytes.toLong()
        }
        return null
    }

    private fun guessNameXorKey(encryptedName: ByteArray): Int? {
        for (extension in KNOWN_FILE_EXTENSIONS) {
            val dotOffset = encryptedName.size - extension.length - 1
            if (dotOffset < 0) continue
            val key = ((encryptedName[dotOffset].toInt() and 0xFF) xor '.'.code) and 0xFF
            val decodedBytes = ByteArray(encryptedName.size) { index ->
                ((encryptedName[index].toInt() and 0xFF) xor key).toByte()
            }
            val decoded = runCatching {
                CP932.decode(ByteBuffer.wrap(decodedBytes)).toString()
            }.getOrNull() ?: continue
            if (decoded.endsWith(".$extension", ignoreCase = true) &&
                decoded.none { it == '\uFFFD' || it.isISOControl() }
            ) {
                return key
            }
        }
        return null
    }

    private fun defaultNameXorKey(version: Long): Int = when (version) {
        VERSION_290 -> 0xBF
        VERSION_500 -> 0xC9
        else -> STANDARD_NAME_XOR_KEY
    }

    /**
     * v473-v476 use a four-byte unsigned data offset followed immediately by
     * the four-byte content CRC. The eight-byte offset layout starts at v477.
     */
    private fun entryDataOffsetWidth(version: Long): Int = when {
        version in VERSION_473 until VERSION_477 -> UINT32_BYTES
        version >= VERSION_477 -> UINT64_BYTES
        else -> UINT32_BYTES
    }

    private fun readEntryDataOffsetAndHash(
        source: ReadOnlyRandomAccessSource,
        offset: Long,
        version: Long
    ): Pair<Long, Long> = when {
        version in VERSION_473 until VERSION_477 -> {
            val dataOffset = readUInt32(source, offset)
            val dataCrc = readUInt32(source, offset + UINT32_BYTES)
            dataOffset to dataCrc
        }
        version >= VERSION_477 -> {
            val dataOffset = readUInt64(source, offset)
            val dataHash = readUInt32(source, offset + UINT64_BYTES)
            dataOffset to dataHash
        }
        else -> {
            val dataOffset = readUInt32(source, offset)
            val dataHash = readUInt32(source, offset + UINT32_BYTES)
            dataOffset to dataHash
        }
    }

    /**
     * The v473-v476 32-bit entry ends with its four-byte data CRC. The CRC is
     * already part of BASE_ENTRY_TAIL_BYTES; there is no trailer after it.
     */
    private fun extraRecordBytes(version: Long): Int =
        if (version == VERSION_222) 8 else 0

    private fun requireRange(offset: Long, length: Long, boundary: Long, message: String) {
        if (offset < 0L || length < 0L || offset > boundary || length > boundary - offset) {
            throw IOException(message)
        }
    }

    private fun checkedAdd(left: Long, right: Long, message: String): Long {
        return try {
            Math.addExact(left, right)
        } catch (overflow: ArithmeticException) {
            throw IOException(message, overflow)
        }
    }

    private fun readUInt8(source: ReadOnlyRandomAccessSource, offset: Long): Int {
        val value = ByteArray(1)
        source.readFullyAt(offset, value)
        return value[0].toInt() and 0xFF
    }

    private fun readUInt32(source: ReadOnlyRandomAccessSource, offset: Long): Long {
        val value = ByteArray(4)
        source.readFullyAt(offset, value)
        return uint32(value, 0)
    }

    private fun readUInt64(source: ReadOnlyRandomAccessSource, offset: Long): Long {
        val value = ByteArray(8)
        source.readFullyAt(offset, value)
        var decoded = 0L
        for (index in value.indices) {
            decoded = decoded or ((value[index].toLong() and 0xFFL) shl (index * 8))
        }
        if (decoded < 0L) {
            throw IOException("A YPF data offset exceeds the supported signed 64-bit range.")
        }
        return decoded
    }

    private fun uint32(bytes: ByteArray, offset: Int): Long {
        return (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
    }

    companion object {
        private const val HEADER_SIZE_BYTES = 0x20L
        private const val UINT32_BYTES = 4
        private const val UINT64_BYTES = 8
        private const val BASE_ENTRY_TAIL_BYTES = 18
        private const val DEFAULT_MAX_ENTRY_COUNT = 100_000
        private const val DEFAULT_MAX_PATH_DEPTH = 64
        private const val MAX_PATH_LENGTH = 4_096
        private const val COPY_BUFFER_SIZE = 64 * 1024
        private const val MAX_PREFIX_BYTES = 64 * 1024
        private const val MIN_PUBLIC_VERSION = 200L
        private const val MAX_PUBLIC_VERSION = 550L
        private const val VERSION_256 = 256L
        private const val VERSION_406 = 406L
        private const val STANDARD_NAME_XOR_KEY = 0xFF
        private const val COMPRESSION_NONE = 0
        private const val COMPRESSION_ZLIB_DEFLATE = 1
        private const val VERSION_222 = 0xDEL
        private const val VERSION_290 = 290L
        private const val VERSION_300 = 300L
        private const val VERSION_473 = 0x1D9L
        private const val VERSION_477 = 477L
        private const val VERSION_500 = 500L
        private val SUPPORTED_COMPRESSION = setOf(COMPRESSION_NONE, COMPRESSION_ZLIB_DEFLATE)
        private val MAGIC = byteArrayOf('Y'.code.toByte(), 'P'.code.toByte(), 'F'.code.toByte(), 0)
        private val CP932: Charset = Charset.forName("windows-31j")
        private val WINDOWS_DRIVE_PREFIX = Regex("^[A-Za-z]:")
        private val KNOWN_FILE_EXTENSIONS = setOf(
            "ybn", "ystb", "bmp", "png", "jpg", "jpeg", "gif", "wav",
            "ogg", "psd", "ycg", "psb", "avi", "txt", "dat", "bin"
        )
        private val NO_NAME_LENGTH_SWAP = intArrayOf()
        // Observed YPF v474 game archives use this reduced permutation set.
        // GARbro's generic SwapTable00 contains additional pairs not present here.
        private val SWAP_TABLE_474 = intArrayOf(
            0x03, 0x48,
            0x06, 0x35,
            0x09, 0x0B,
            0x0C, 0x10,
            0x0D, 0x13,
            0x11, 0x19,
            0x15, 0x1B,
            0x1C, 0x1E,
            0x20, 0x23,
            0x26, 0x29,
            0x2C, 0x2F,
            0x32, 0x2E,
            0x74, 0x1C
        )
        private val SWAP_TABLE_04 = intArrayOf(
            0x0C, 0x10, 0x11, 0x19, 0x1C, 0x1E, 0x09, 0x0B,
            0x0D, 0x13, 0x15, 0x1B, 0x20, 0x23, 0x26, 0x29,
            0x2C, 0x2F, 0x2E, 0x32
        )
        private val SWAP_TABLE_10 = intArrayOf(
            0x09, 0x0B, 0x0D, 0x13, 0x15, 0x1B, 0x20, 0x23,
            0x26, 0x29, 0x2C, 0x2F, 0x2E, 0x32
        )
        private val SWAP_TABLE_DEFAULT = intArrayOf(
            0x03, 0x48, 0x06, 0x35, 0x0C, 0x10, 0x11, 0x19,
            0x1C, 0x1E, 0x09, 0x0B, 0x0D, 0x13, 0x15, 0x1B,
            0x20, 0x23, 0x26, 0x29, 0x2C, 0x2F, 0x2E, 0x32
        )
        private val SWAP_TABLE_500 = intArrayOf(
            0x03, 0x0A, 0x11, 0x18, 0x14, 0x2E, 0x06, 0x35,
            0x09, 0x0B, 0x0C, 0x10, 0x0D, 0x13, 0x15, 0x1B,
            0x1C, 0x1E, 0x20, 0x23, 0x26, 0x29, 0x2C, 0x2F
        )
    }
}
