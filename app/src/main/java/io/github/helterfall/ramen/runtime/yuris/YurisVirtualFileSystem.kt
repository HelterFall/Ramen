package io.github.helterfall.ramen.runtime.yuris

import io.github.helterfall.ramen.inspection.FileRandomAccessSource
import io.github.helterfall.ramen.inspection.YurisYpfArchiveParser
import java.io.File
import java.io.IOException

data class YurisVirtualFileSystemMount(
    val roots: List<File>,
    val archiveLog: List<String>
)

/**
 * Mounts loose game files and individually validated YPF archives.
 *
 * A game directory can contain helper files named *.ypf that are not YPF containers.
 * They are ignored after a four-byte magic check, and a malformed archive never prevents
 * other valid archives (or loose files) from being mounted.
 */
class YurisVirtualFileSystem(
    private val maxArchives: Int = DEFAULT_MAX_ARCHIVES,
    private val maxDepth: Int = DEFAULT_MAX_DEPTH
) {
    init {
        require(maxArchives > 0) { "maxArchives must be positive." }
        require(maxDepth >= 0) { "maxDepth must not be negative." }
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
        val archives = allArchives.take(maxArchives)
        val roots = mutableListOf(gameDirectory)
        val log = mutableListOf<String>()

        if (allArchives.isEmpty()) {
            log += "INFO: no .ypf archives found; scanning loose game files."
        } else {
            log += "INFO: found ${allArchives.size} .ypf file(s); checking YPF\\0 signatures."
        }
        if (allArchives.size > maxArchives) {
            log += "WARN: archive scan limit is $maxArchives; ${allArchives.size - maxArchives} file(s) were not scanned."
        }

        archives.forEachIndexed { index, archiveFile ->
            val relativePath = runCatching {
                archiveFile.relativeTo(gameDirectory).invariantSeparatorsPath
            }.getOrDefault(archiveFile.name)
            var entryLog: String? = null
            try {
                FileRandomAccessSource(archiveFile).use { source ->
                    if (source.sizeBytes < YPF_MAGIC.size) {
                        entryLog = "WARN: $relativePath skipped (empty/truncated; YPF\\0 signature absent)."
                        return@use
                    }
                    val magic = ByteArray(YPF_MAGIC.size)
                    source.readFullyAt(0L, magic)
                    if (!magic.contentEquals(YPF_MAGIC)) {
                        entryLog = "WARN: $relativePath skipped (not a YPF container; magic mismatch)."
                        return@use
                    }

                    val parser = YurisYpfArchiveParser()
                    val archive = parser.parse(source)
                    val destination = File(cacheDirectory, "yuris-$gameId-$index")
                    val extraction = parser.extractAll(source, archive, destination)
                    roots += destination
                    entryLog = "OK: $relativePath — YPF v${archive.version}, " +
                        "${archive.entries.size} entries; extracted ${extraction.fileCount} file(s), " +
                        "${extraction.totalBytes} bytes; name XOR 0x${archive.nameXorKey.toString(16).padStart(2, '0')}."
                }
            } catch (failure: Exception) {
                entryLog = "WARN: $relativePath skipped (invalid/unreadable YPF: " +
                    "${failure.message ?: failure.javaClass.simpleName})."
            }
            log += entryLog ?: "WARN: $relativePath skipped (no scan result)."
        }

        return YurisVirtualFileSystemMount(roots = roots, archiveLog = log)
    }

    companion object {
        private const val DEFAULT_MAX_ARCHIVES = 24
        private const val DEFAULT_MAX_DEPTH = 3
        private val YPF_MAGIC = byteArrayOf('Y'.code.toByte(), 'P'.code.toByte(), 'F'.code.toByte(), 0)
    }
}
