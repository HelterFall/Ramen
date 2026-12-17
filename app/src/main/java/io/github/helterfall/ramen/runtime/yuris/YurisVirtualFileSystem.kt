package io.github.helterfall.ramen.runtime.yuris

import io.github.helterfall.ramen.inspection.FileRandomAccessSource
import io.github.helterfall.ramen.inspection.ReadOnlyRandomAccessSource
import io.github.helterfall.ramen.inspection.YurisYpfArchive
import io.github.helterfall.ramen.inspection.YurisYpfArchiveParser
import java.io.File
import java.io.IOException
import java.util.Locale

data class YurisVirtualFileSystemMount(
    /**
     * Search precedence: loose game files, update*.ypf patches, other standalone YPF archives,
     * then YPF overlays embedded in executables. Earlier roots win on duplicate paths.
     */
    val roots: List<File>,
    val archiveLog: List<String>
)

/**
 * Mounts loose game files, standalone YPF archives and YPF archives appended to PE executables.
 *
 * Executables are never copied or modified. Embedded archives are read positionally from the
 * executable and extracted into the app cache in the same way as ordinary YPF containers.
 */
class YurisVirtualFileSystem(
    private val maxArchives: Int = DEFAULT_MAX_ARCHIVES,
    private val maxDepth: Int = DEFAULT_MAX_DEPTH,
    private val maxExecutables: Int = DEFAULT_MAX_EXECUTABLES
) {
    init {
        require(maxArchives > 0) { "maxArchives must be positive." }
        require(maxDepth >= 0) { "maxDepth must not be negative." }
        require(maxExecutables > 0) { "maxExecutables must be positive." }
    }

    @Throws(IOException::class)
    fun mount(gameDirectory: File, cacheDirectory: File, gameId: String): YurisVirtualFileSystemMount {
        if (!gameDirectory.isDirectory) {
            throw IOException("The YU-RIS game directory is unavailable.")
        }
        if (!cacheDirectory.exists() && !cacheDirectory.mkdirs() && !cacheDirectory.isDirectory) {
            throw IOException("Could not create the YU-RIS archive cache directory.")
        }

        val allArchives = gameDirectory.walkTopDown()
            .maxDepth(maxDepth)
            .filter { it.isFile && it.extension.equals("ypf", ignoreCase = true) }
            .toList()
        val archives = allArchives
            .sortedWith(
                compareBy<File> { if (patchArchiveNumber(it) != null) 0 else 1 }
                    .thenByDescending { patchArchiveNumber(it) ?: -1L }
                    .thenBy { relativeName(it, gameDirectory).lowercase(Locale.ROOT) }
            )
            .take(maxArchives)
        val archiveRoots = mutableListOf<File>()
        val embeddedRoots = mutableListOf<File>()
        val log = mutableListOf<String>()
        val parser = YurisYpfArchiveParser()

        log += "INFO: VFS priority is loose files > update*.ypf patches (newest first) > standalone YPF > executable overlays."
        if (allArchives.isEmpty()) {
            log += "INFO: no .ypf files found; scanning loose game files."
        } else {
            log += "INFO: found ${allArchives.size} .ypf file(s); checking YPF\\0 signatures."
        }
        if (allArchives.size > maxArchives) {
            log += "WARN: archive scan limit is $maxArchives; ${allArchives.size - maxArchives} file(s) were not scanned."
        }

        archives.forEachIndexed { index, archiveFile ->
            val relativePath = relativeName(archiveFile, gameDirectory)
            try {
                FileRandomAccessSource(archiveFile).use { source ->
                    val magic = readPrefix(source, YPF_MAGIC.size)
                    when {
                        magic == null -> {
                            log += "WARN: $relativePath skipped (empty/truncated; YPF\\0 signature absent)."
                        }
                        magic.contentEquals(YPF_MAGIC) -> {
                            val archive = parser.parse(source)
                            val destination = File(cacheDirectory, "yuris-$gameId-standalone-$index")
                            val summary = parser.extractAll(source, archive, destination)
                            archiveRoots += destination
                            log += describeArchive(
                                name = relativePath,
                                archive = archive,
                                fileCount = summary.fileCount,
                                bytes = summary.totalBytes,
                                sourceLabel = "YPF"
                            )
                        }
                        magic.contentEquals(MPEG1_PROGRAM_STREAM_MAGIC) -> {
                            log += "INFO: $relativePath skipped as YPF (MPEG-1 program stream detected; kept as a loose video resource)."
                        }
                        else -> {
                            log += "WARN: $relativePath skipped (not a YPF container; magic mismatch)."
                        }
                    }
                }
            } catch (failure: Exception) {
                log += "WARN: $relativePath skipped (invalid/unreadable YPF: ${failure.message ?: failure.javaClass.simpleName})."
            }
        }

        val allExecutables = gameDirectory.walkTopDown()
            .maxDepth(maxDepth)
            .filter { it.isFile && it.extension.equals("exe", ignoreCase = true) }
            .toList()
        val executables = allExecutables.take(maxExecutables)
        if (allExecutables.size > maxExecutables) {
            log += "WARN: executable scan limit is $maxExecutables; ${allExecutables.size - maxExecutables} file(s) were not scanned."
        }

        executables.forEachIndexed { index, executable ->
            val relativePath = relativeName(executable, gameDirectory)
            try {
                FileRandomAccessSource(executable).use { source ->
                    val embedded = findEmbeddedYpfArchive(source)
                    if (embedded == null) {
                        log += "INFO: $relativePath scanned; no structurally valid embedded YPF overlay found."
                    } else {
                        val destination = File(cacheDirectory, "yuris-$gameId-exe-$index")
                        val summary = parser.extractAll(source, embedded.archive, destination)
                        embeddedRoots += destination
                        log += describeArchive(
                            name = relativePath,
                            archive = embedded.archive,
                            fileCount = summary.fileCount,
                            bytes = summary.totalBytes,
                            sourceLabel = "embedded YPF overlay at 0x${embedded.offset.toString(16)} (${embedded.offset})"
                        )
                    }
                }
            } catch (failure: Exception) {
                log += "WARN: $relativePath executable scan failed: ${failure.message ?: failure.javaClass.simpleName}."
            }
        }

        return YurisVirtualFileSystemMount(
            roots = listOf(gameDirectory) + archiveRoots + embeddedRoots,
            archiveLog = log
        )
    }

    private data class EmbeddedYpfArchive(
        val offset: Long,
        val archive: YurisYpfArchive
    )

    /**
     * Mirrors GARbro's YU-RIS opener: use the PE overlay, honour a nearby YSER header-size
     * hint when present, then scan for YPF\\0 and accept only a fully parsed, plausible index.
     */
    private fun findEmbeddedYpfArchive(source: ReadOnlyRandomAccessSource): EmbeddedYpfArchive? {
        if (source.sizeBytes < YPF_HEADER_SIZE_BYTES) return null
        val peOverlayStart = findPeOverlayStart(source)
        val scanStarts = listOfNotNull(peOverlayStart, 0L).distinct()
        val triedOffsets = HashSet<Long>()
        val parser = YurisYpfArchiveParser()

        fun validateCandidate(offset: Long): EmbeddedYpfArchive? {
            if (!triedOffsets.add(offset) || offset < 0L ||
                offset > source.sizeBytes ||
                YPF_HEADER_SIZE_BYTES > source.sizeBytes - offset
            ) {
                return null
            }
            val archive = runCatching { parser.parse(source, offset) }.getOrNull() ?: return null
            if (archive.version !in MIN_EMBEDDED_YPF_VERSION..MAX_EMBEDDED_YPF_VERSION ||
                archive.entries.isEmpty()
            ) {
                return null
            }
            return EmbeddedYpfArchive(offset, archive)
        }

        for (scanStart in scanStarts) {
            if (scanStart >= source.sizeBytes) continue

            findYserBasedYpfOffset(source, scanStart)?.let { hintedOffset ->
                validateCandidate(hintedOffset)?.let { return it }
            }

            for (candidateOffset in findYpfMagicOffsets(source, scanStart)) {
                validateCandidate(candidateOffset)?.let { return it }
            }
        }
        return null
    }

    /**
     * GARbro locates YSER within the first 0x10 bytes of the PE overlay, reads the DWORD
     * following the signature as the YSER header size, then adds it to the YSER position.
     */
    private fun findYserBasedYpfOffset(
        source: ReadOnlyRandomAccessSource,
        overlayStart: Long
    ): Long? {
        val searchEnd = minOf(source.sizeBytes, overlayStart + YSER_PREFIX_SEARCH_BYTES)
        var position = overlayStart
        while (position + 8L <= searchEnd) {
            if (hasMagicAt(source, position, YSER_MAGIC)) {
                val headerSize = readUInt32At(source, position + 4L) ?: return null
                if (headerSize < YSER_MIN_HEADER_SIZE || headerSize > MAX_EXECUTABLE_SCAN_BYTES) {
                    return null
                }
                val candidate = runCatching { Math.addExact(position, headerSize) }.getOrNull()
                    ?: return null
                return candidate.takeIf {
                    it >= position + YSER_MIN_HEADER_SIZE && it <= source.sizeBytes - YPF_HEADER_SIZE_BYTES
                }
            }
            position++
        }
        return null
    }

    /**
     * Find the beginning of the PE overlay as max(SizeOfHeaders, PointerToRawData + SizeOfRawData)
     * over all PE sections. Invalid/non-PE files return null and are still covered by raw scanning.
     */
    private fun findPeOverlayStart(source: ReadOnlyRandomAccessSource): Long? {
        if (source.sizeBytes < DOS_HEADER_MIN_BYTES ||
            !hasMagicAt(source, 0L, DOS_MAGIC)
        ) {
            return null
        }
        val peOffset = readUInt32At(source, PE_POINTER_OFFSET) ?: return null
        if (peOffset > source.sizeBytes - PE_FIXED_HEADER_BYTES) return null
        if (!hasMagicAt(source, peOffset, PE_MAGIC)) return null

        val sectionCount = readUInt16At(source, peOffset + PE_SECTION_COUNT_OFFSET) ?: return null
        val optionalHeaderSize = readUInt16At(source, peOffset + PE_OPTIONAL_HEADER_SIZE_OFFSET) ?: return null
        if (sectionCount !in 1..MAX_PE_SECTIONS || optionalHeaderSize < PE_SIZE_OF_HEADERS_OFFSET + 4) {
            return null
        }

        val optionalHeaderOffset = peOffset + PE_FIXED_HEADER_BYTES
        if (optionalHeaderOffset > source.sizeBytes - optionalHeaderSize) return null
        val sizeOfHeaders = readUInt32At(source, optionalHeaderOffset + PE_SIZE_OF_HEADERS_OFFSET)
            ?: return null
        val sectionTableOffset = optionalHeaderOffset + optionalHeaderSize.toLong()
        val sectionTableBytes = sectionCount.toLong() * PE_SECTION_HEADER_BYTES
        if (sectionTableOffset > source.sizeBytes ||
            sectionTableBytes > source.sizeBytes - sectionTableOffset
        ) {
            return null
        }

        var overlayStart = sizeOfHeaders.coerceAtMost(source.sizeBytes)
        repeat(sectionCount) { index ->
            val sectionOffset = sectionTableOffset + index.toLong() * PE_SECTION_HEADER_BYTES
            val rawSize = readUInt32At(source, sectionOffset + PE_SECTION_RAW_SIZE_OFFSET) ?: return null
            val rawPointer = readUInt32At(source, sectionOffset + PE_SECTION_RAW_POINTER_OFFSET) ?: return null
            if (rawSize > 0L) {
                val sectionEnd = runCatching { Math.addExact(rawPointer, rawSize) }.getOrNull()
                    ?: return null
                if (sectionEnd > source.sizeBytes) return null
                overlayStart = maxOf(overlayStart, sectionEnd)
            }
        }
        return overlayStart.coerceAtMost(source.sizeBytes)
    }

    /** Searches in bounded overlapping chunks; only candidate offsets are retained in memory. */
    private fun findYpfMagicOffsets(
        source: ReadOnlyRandomAccessSource,
        scanStart: Long
    ): Sequence<Long> = sequence {
        val scanEnd = minOf(source.sizeBytes, safeAdd(scanStart, MAX_EXECUTABLE_SCAN_BYTES))
        var position = scanStart
        val yielded = HashSet<Long>()
        while (position + YPF_MAGIC.size <= scanEnd && yielded.size < MAX_YPF_CANDIDATES) {
            val readLength = minOf(
                SEARCH_CHUNK_BYTES + YPF_MAGIC.size - 1L,
                scanEnd - position
            ).toInt()
            if (readLength < YPF_MAGIC.size) break
            val chunk = ByteArray(readLength)
            source.readFullyAt(position, chunk)
            for (index in 0..chunk.size - YPF_MAGIC.size) {
                if (matchesMagic(chunk, index, YPF_MAGIC)) {
                    val absoluteOffset = position + index.toLong()
                    if (yielded.add(absoluteOffset)) yield(absoluteOffset)
                }
            }
            position += minOf(SEARCH_CHUNK_BYTES, scanEnd - position)
        }
    }

    private fun describeArchive(
        name: String,
        archive: YurisYpfArchive,
        fileCount: Int,
        bytes: Long,
        sourceLabel: String
    ): String =
        "OK: $name — $sourceLabel, YPF v${archive.version}, ${archive.entries.size} entries; " +
            "extracted $fileCount file(s), $bytes bytes; name XOR 0x${archive.nameXorKey.toString(16).padStart(2, '0')}."

    private fun patchArchiveNumber(file: File): Long? {
        val match = UPDATE_ARCHIVE_PATTERN.matchEntire(file.nameWithoutExtension) ?: return null
        return match.groupValues[1].takeIf { it.isNotEmpty() }?.toLongOrNull() ?: 0L
    }

    private fun relativeName(file: File, root: File): String =
        runCatching { file.relativeTo(root).invariantSeparatorsPath }.getOrDefault(file.name)

    private fun readPrefix(source: ReadOnlyRandomAccessSource, count: Int): ByteArray? {
        if (source.sizeBytes < count.toLong()) return null
        return ByteArray(count).also { source.readFullyAt(0L, it) }
    }

    private fun hasMagicAt(source: ReadOnlyRandomAccessSource, offset: Long, magic: ByteArray): Boolean {
        if (offset < 0L || offset > source.sizeBytes ||
            magic.size.toLong() > source.sizeBytes - offset
        ) {
            return false
        }
        val bytes = ByteArray(magic.size)
        source.readFullyAt(offset, bytes)
        return bytes.contentEquals(magic)
    }

    private fun matchesMagic(bytes: ByteArray, offset: Int, magic: ByteArray): Boolean {
        if (offset < 0 || offset > bytes.size - magic.size) return false
        return magic.indices.all { index -> bytes[offset + index] == magic[index] }
    }

    private fun readUInt16At(source: ReadOnlyRandomAccessSource, offset: Long): Int? {
        if (offset < 0L || offset > source.sizeBytes - 2L) return null
        val bytes = ByteArray(2)
        source.readFullyAt(offset, bytes)
        return (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
    }

    private fun readUInt32At(source: ReadOnlyRandomAccessSource, offset: Long): Long? {
        if (offset < 0L || offset > source.sizeBytes - 4L) return null
        val bytes = ByteArray(4)
        source.readFullyAt(offset, bytes)
        return (bytes[0].toLong() and 0xFFL) or
            ((bytes[1].toLong() and 0xFFL) shl 8) or
            ((bytes[2].toLong() and 0xFFL) shl 16) or
            ((bytes[3].toLong() and 0xFFL) shl 24)
    }

    private fun safeAdd(left: Long, right: Long): Long =
        runCatching { Math.addExact(left, right) }.getOrDefault(Long.MAX_VALUE)

    companion object {
        private const val DEFAULT_MAX_ARCHIVES = 24
        private const val DEFAULT_MAX_DEPTH = 3
        private const val DEFAULT_MAX_EXECUTABLES = 12
        private const val MAX_EXECUTABLE_SCAN_BYTES = 256L * 1024L * 1024L
        private const val MAX_YPF_CANDIDATES = 128
        private const val SEARCH_CHUNK_BYTES = 64L * 1024L
        private const val YPF_HEADER_SIZE_BYTES = 32L
        private const val YSER_MIN_HEADER_SIZE = 8L
        private const val YSER_PREFIX_SEARCH_BYTES = 0x10L
        private const val MIN_EMBEDDED_YPF_VERSION = 200L
        private const val MAX_EMBEDDED_YPF_VERSION = 550L
        private val UPDATE_ARCHIVE_PATTERN = Regex("^update(\\d*)$", RegexOption.IGNORE_CASE)
        private const val DOS_HEADER_MIN_BYTES = 0x40L
        private const val PE_FIXED_HEADER_BYTES = 24L
        private const val PE_POINTER_OFFSET = 0x3CL
        private const val PE_SECTION_COUNT_OFFSET = 6L
        private const val PE_OPTIONAL_HEADER_SIZE_OFFSET = 20L
        private const val PE_SIZE_OF_HEADERS_OFFSET = 60L
        private const val PE_SECTION_HEADER_BYTES = 40L
        private const val PE_SECTION_RAW_SIZE_OFFSET = 16L
        private const val PE_SECTION_RAW_POINTER_OFFSET = 20L
        private const val MAX_PE_SECTIONS = 96
        private val DOS_MAGIC = byteArrayOf('M'.code.toByte(), 'Z'.code.toByte())
        private val PE_MAGIC = byteArrayOf('P'.code.toByte(), 'E'.code.toByte(), 0, 0)
        private val YSER_MAGIC = byteArrayOf('Y'.code.toByte(), 'S'.code.toByte(), 'E'.code.toByte(), 'R'.code.toByte())
        private val YPF_MAGIC = byteArrayOf('Y'.code.toByte(), 'P'.code.toByte(), 'F'.code.toByte(), 0)
        private val MPEG1_PROGRAM_STREAM_MAGIC = byteArrayOf(0, 0, 1, 0xBA.toByte())
    }
}
