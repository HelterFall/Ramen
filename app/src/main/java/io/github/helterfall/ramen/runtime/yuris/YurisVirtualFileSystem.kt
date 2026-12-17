package io.github.helterfall.ramen.runtime.yuris

import io.github.helterfall.ramen.inspection.FileRandomAccessSource
import io.github.helterfall.ramen.inspection.ReadOnlyRandomAccessSource
import io.github.helterfall.ramen.inspection.YurisYpfArchive
import io.github.helterfall.ramen.inspection.YurisYpfArchiveParser
import java.io.File
import java.io.IOException
import java.util.Locale

data class YurisVirtualFileSystemMount(
    /** Original loose game directory; archive entries are exposed through [resources]. */
    val roots: List<File>,
    /** Ordered catalog: loose files, update patches, standalone archives, executable overlays. */
    val resources: List<YurisMountedResource>,
    val archiveLog: List<String>
)

/**
 * File-like resource backed either by a loose file or by a range inside a YPF archive.
 * Archive-backed payloads remain on disk until readPrefix/readBytes is called.
 */
class YurisMountedResource internal constructor(
    val relativePath: String,
    val sizeBytes: Long,
    private val prefixReader: (Int) -> ByteArray,
    private val contentReader: (Long) -> ByteArray
) {
    private var cachedSignaturePrefix: ByteArray? = null

    val fileName: String
        get() = relativePath.substringAfterLast('/')

    @Throws(IOException::class)
    fun readPrefix(maxBytes: Int): ByteArray {
        if (maxBytes !in 0..MAX_MOUNTED_RESOURCE_PREFIX_BYTES) {
            throw IOException("A resource prefix length is outside the supported range.")
        }
        if (maxBytes == 0) return ByteArray(0)
        if (maxBytes <= 4) {
            val cached = synchronized(this) {
                cachedSignaturePrefix ?: prefixReader(4).also { cachedSignaturePrefix = it.copyOf() }
            }
            if (cached.size > 4) throw IOException("A resource reader returned an oversized signature.")
            return cached.copyOf(minOf(maxBytes, cached.size))
        }
        val bytes = prefixReader(maxBytes)
        if (bytes.size > maxBytes) throw IOException("A resource reader returned an oversized prefix.")
        return bytes
    }

    @Throws(IOException::class)
    fun readBytes(maxBytes: Long): ByteArray {
        if (maxBytes < 0L || sizeBytes < 0L || sizeBytes > maxBytes ||
            sizeBytes > Int.MAX_VALUE.toLong()
        ) {
            throw IOException("The resource exceeds the requested read budget.")
        }
        val bytes = contentReader(maxBytes)
        if (bytes.size.toLong() != sizeBytes || bytes.size.toLong() > maxBytes) {
            throw IOException("The resource size changed or does not match its catalog entry.")
        }
        return bytes
    }
}

private const val MAX_MOUNTED_RESOURCE_PREFIX_BYTES = 64 * 1024

/**
 * Mounts loose game files, standalone YPF archives and YPF archives appended to PE executables.
 *
 * Executables are never copied or modified. Embedded and standalone archives are indexed in
 * memory and their payloads are read positionally only when a game resource is requested.
 */
class YurisVirtualFileSystem(
    private val maxArchives: Int = DEFAULT_MAX_ARCHIVES,
    private val maxDepth: Int = DEFAULT_MAX_DEPTH,
    private val maxExecutables: Int = DEFAULT_MAX_EXECUTABLES,
    private val maxIndexedResources: Int = DEFAULT_MAX_INDEXED_RESOURCES
) {
    init {
        require(maxArchives > 0) { "maxArchives must be positive." }
        require(maxDepth >= 0) { "maxDepth must not be negative." }
        require(maxExecutables > 0) { "maxExecutables must be positive." }
        require(maxIndexedResources > 0) { "maxIndexedResources must be positive." }
    }

    @Throws(IOException::class)
    fun mount(gameDirectory: File, cacheDirectory: File, gameId: String): YurisVirtualFileSystemMount {
        if (!gameDirectory.isDirectory) {
            throw IOException("The YU-RIS game directory is unavailable.")
        }

        val log = mutableListOf<String>()
        cleanupLegacyArchiveCache(cacheDirectory, gameId, log)

        // Index loose files once. Archive payloads themselves are never copied to cache.
        val allFiles = gameDirectory.walkTopDown()
            .maxDepth(maxDepth)
            .filter { it.isFile }
            .toList()
        val allArchives = allFiles.filter { it.extension.equals("ypf", ignoreCase = true) }
        val archives = allArchives
            .sortedWith(
                compareBy<File> { if (patchArchiveNumber(it) != null) 0 else 1 }
                    .thenByDescending { patchArchiveNumber(it) ?: -1L }
                    .thenBy { relativeName(it, gameDirectory).lowercase(Locale.ROOT) }
            )
            .take(maxArchives)

        val resources = ArrayList<YurisMountedResource>(minOf(maxIndexedResources, allFiles.size + 64))
        allFiles.take(maxIndexedResources).forEach { file ->
            resources += createLooseResource(gameDirectory, file)
        }
        if (allFiles.size > maxIndexedResources) {
            log += "WARN: resource catalog limit is $maxIndexedResources; ${allFiles.size - maxIndexedResources} loose file(s) were not indexed."
        }

        val parser = YurisYpfArchiveParser()
        log += "INFO: VFS priority is loose files > update*.ypf patches (newest first) > standalone YPF > executable overlays."
        if (allArchives.isEmpty()) {
            log += "INFO: no .ypf files found; scanning loose game files."
        } else {
            log += "INFO: found ${allArchives.size} .ypf file(s); indexing catalogs without extracting payloads."
        }
        if (allArchives.size > maxArchives) {
            log += "WARN: archive scan limit is $maxArchives; ${allArchives.size - maxArchives} file(s) were not scanned."
        }

        archives.forEach { archiveFile ->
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
                            val availableSlots = (maxIndexedResources - resources.size).coerceAtLeast(0)
                            val indexed = createArchiveResources(archiveFile, archive, parser, availableSlots)
                            resources += indexed
                            log += describeArchive(
                                name = relativePath,
                                archive = archive,
                                indexedCount = indexed.size,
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

        val allExecutables = allFiles.filter { it.extension.equals("exe", ignoreCase = true) }
        if (allExecutables.size > maxExecutables) {
            log += "WARN: executable scan limit is $maxExecutables; ${allExecutables.size - maxExecutables} file(s) were not scanned."
        }
        allExecutables.take(maxExecutables).forEach { executable ->
            val relativePath = relativeName(executable, gameDirectory)
            try {
                val embedded = FileRandomAccessSource(executable).use { source ->
                    findEmbeddedYpfArchive(source)
                }
                if (embedded == null) {
                    log += "INFO: $relativePath scanned; no structurally valid embedded YPF overlay found."
                } else {
                    val availableSlots = (maxIndexedResources - resources.size).coerceAtLeast(0)
                    val indexed = createArchiveResources(executable, embedded.archive, parser, availableSlots)
                    resources += indexed
                    log += describeArchive(
                        name = relativePath,
                        archive = embedded.archive,
                        indexedCount = indexed.size,
                        sourceLabel = "embedded YPF overlay at 0x${embedded.offset.toString(16)} (${embedded.offset})"
                    )
                }
            } catch (failure: Exception) {
                log += "WARN: $relativePath executable scan failed: ${failure.message ?: failure.javaClass.simpleName}."
            }
        }

        if (resources.size >= maxIndexedResources) {
            log += "WARN: resource catalog reached its $maxIndexedResources-entry limit; remaining archive entries were not indexed."
        }
        return YurisVirtualFileSystemMount(
            roots = listOf(gameDirectory),
            resources = resources,
            archiveLog = log
        )
    }

    private fun createLooseResource(root: File, file: File): YurisMountedResource {
        val path = relativeName(file, root)
        return YurisMountedResource(
            relativePath = path,
            sizeBytes = file.length(),
            prefixReader = { maxBytes ->
                val length = minOf(maxBytes.toLong(), file.length()).toInt()
                val prefix = ByteArray(length)
                if (length > 0) {
                    FileRandomAccessSource(file).use { source -> source.readFullyAt(0L, prefix) }
                }
                prefix
            },
            contentReader = { maxBytes ->
                val currentSize = file.length()
                if (currentSize > maxBytes || currentSize > Int.MAX_VALUE.toLong()) {
                    throw IOException("The loose resource exceeds the requested read budget.")
                }
                file.readBytes()
            }
        )
    }

    private fun createArchiveResources(
        archiveFile: File,
        archive: YurisYpfArchive,
        parser: YurisYpfArchiveParser,
        availableSlots: Int
    ): List<YurisMountedResource> {
        val resources = ArrayList<YurisMountedResource>(minOf(availableSlots, archive.entries.size))
        val seen = HashSet<String>()
        archive.entries.forEach { entry ->
            val relativePath = parser.normalizeEntryName(entry.name)
            if (!seen.add(relativePath.lowercase(Locale.ROOT))) {
                throw IOException("The YPF archive contains duplicate file paths.")
            }
            if (resources.size < availableSlots) {
                resources += YurisMountedResource(
                    relativePath = relativePath,
                    sizeBytes = entry.uncompressedSizeBytes,
                    prefixReader = { prefixBytes ->
                        FileRandomAccessSource(archiveFile).use { source ->
                            parser.readEntryPrefix(source, entry, prefixBytes)
                        }
                    },
                    contentReader = { maxBytes ->
                        FileRandomAccessSource(archiveFile).use { source ->
                            parser.readEntryBytes(source, entry, maxBytes)
                        }
                    }
                )
            }
        }
        return resources
    }

    private fun cleanupLegacyArchiveCache(cacheDirectory: File, gameId: String, log: MutableList<String>) {
        if (!cacheDirectory.isDirectory) return
        val prefixes = listOf("yuris-$gameId-standalone-", "yuris-$gameId-exe-")
        cacheDirectory.listFiles().orEmpty()
            .filter { child -> prefixes.any { child.name.startsWith(it) } }
            .forEach { child ->
                if (child.deleteRecursively()) {
                    log += "INFO: removed legacy expanded archive cache '${child.name}'."
                } else {
                    log += "WARN: could not remove legacy expanded archive cache '${child.name}'."
                }
            }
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
        indexedCount: Int,
        sourceLabel: String
    ): String =
        "OK: $name — $sourceLabel, YPF v${archive.version}, ${archive.entries.size} entries; " +
            "indexed $indexedCount path(s), payloads read lazily; name XOR 0x${archive.nameXorKey.toString(16).padStart(2, '0')}."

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
        private const val DEFAULT_MAX_INDEXED_RESOURCES = 30_000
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
