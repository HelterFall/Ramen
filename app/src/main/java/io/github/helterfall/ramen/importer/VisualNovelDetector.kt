package io.github.helterfall.ramen.importer

import io.github.helterfall.ramen.inspection.FileRandomAccessSource
import io.github.helterfall.ramen.inspection.YurisYpfArchiveParser
import io.github.helterfall.ramen.parser.SystemNnnScriptLoader
import io.github.helterfall.ramen.parser.yuris.YurisYscfgParser
import io.github.helterfall.ramen.parser.yuris.YurisYscmParser
import io.github.helterfall.ramen.parser.yuris.YurisYstbBytecodeParser
import io.github.helterfall.ramen.parser.yuris.YurisYstbHeaderParser
import java.io.File

data class GameDetection(
    val engineId: String,
    val engineLabel: String,
    val compatibilityStatus: String,
    val evidence: String
)

class VisualNovelDetector {
    fun detect(gameDirectory: File): GameDetection {
        if (!gameDirectory.isDirectory) {
            return unknown("The imported directory is unavailable.")
        }

        val scannedFiles = gameDirectory
            .walkTopDown()
            .maxDepth(MAX_SCAN_DEPTH)
            .filter { it.isFile }
            .take(MAX_SCANNED_FILES)
            .toList()

        val files = scannedFiles.map { file ->
            file.relativeTo(gameDirectory).invariantSeparatorsPath.lowercase()
        }

        val sptScript = scannedFiles.asSequence()
            .filter { file ->
                file.extension.equals("spt", ignoreCase = true) &&
                    SystemNnnScriptLoader.hasValidHeader(file)
            }
            .mapNotNull { file ->
                runCatching { SystemNnnScriptLoader().load(file) }.getOrNull()
            }
            .firstOrNull()

        if (sptScript != null) {
            return GameDetection(
                engineId = "system-nnn-spt",
                engineLabel = "System-NNN SPT (парсер доступен)",
                compatibilityStatus = "PARSER_AVAILABLE",
                evidence = "Validated XOR-masked SPTHEADER[0-9] at 0x30; " +
                    "${sptScript.offsetTables.size} table descriptors, " +
                    "${sptScript.commandByteCount} raw command-region bytes and " +
                    "${sptScript.allTextEntries.size} records across both indexed pools parsed. " +
                    "The available player supports only a verified subset of commands; full game compatibility is not confirmed."
            )
        }

        val yurisYpf = scannedFiles.asSequence()
            .filter { it.extension.equals("ypf", ignoreCase = true) }
            .mapNotNull { file ->
                runCatching {
                    FileRandomAccessSource(file).use { source ->
                        YurisYpfArchiveParser().parse(source)
                    }
                }.getOrNull()
            }
            .firstOrNull()

        if (yurisYpf != null) {
            return GameDetection(
                engineId = "yu-ris",
                engineLabel = "YU-RIS (YPF parser available)",
                compatibilityStatus = "PARSER_AVAILABLE",
                evidence = "Validated YPF version ${yurisYpf.version} with " +
                    "${yurisYpf.entries.size} indexed entries. YPF extraction and standard asset routing are available; " +
                    "full script runtime compatibility is not confirmed."
            )
        }

        val yurisYpfHeader = scannedFiles.asSequence()
            .filter { it.extension.equals("ypf", ignoreCase = true) }
            .mapNotNull(::inspectYpfHeader)
            .firstOrNull()
        if (yurisYpfHeader != null) {
            return unsupported(
                engineId = "yu-ris",
                engineLabel = "YU-RIS (YPF archive detected)",
                evidence = "Found a structurally plausible YPF v${yurisYpfHeader.version} index " +
                    "with ${yurisYpfHeader.entryCount} entries, but the complete directory could not be validated."
            )
        }

        val yurisYbnFiles = scannedFiles.filter { file ->
            file.extension.equals("ybn", ignoreCase = true) ||
                file.extension.equals("ystb", ignoreCase = true)
        }

        val yscmTable = yurisYbnFiles.asSequence()
            .filter { readMagic(it) == "YSCM" }
            .mapNotNull { file ->
                val bytes = readBoundedBytes(file, MAX_YSCM_BYTES) ?: return@mapNotNull null
                runCatching { YurisYscmParser().parse(bytes) }.getOrNull()
            }
            .firstOrNull()

        for (file in yurisYbnFiles) {
            if (readMagic(file) != "YSTB") continue
            val header = runCatching {
                FileRandomAccessSource(file).use { source ->
                    YurisYstbHeaderParser().parse(source)
                }
            }.getOrNull() ?: continue

            val program = if (yscmTable == null) {
                null
            } else {
                runCatching {
                    FileRandomAccessSource(file).use { source ->
                        YurisYstbBytecodeParser().parse(source, yscmTable)
                    }
                }.getOrNull()
            }

            val scriptEvidence = if (program != null) {
                "Decoded ${program.instructions.size} YSTB commands using the matching YSCM table; " +
                    "an experimental player implements a limited subset of expressions, control flow and media commands."
            } else {
                "Validated YSTB version ${header.version}, layout ${header.layout} and section boundaries. " +
                    "A matching YSCM table was not available or the command stream could not be decoded."
            }

            return GameDetection(
                engineId = "yu-ris",
                engineLabel = "YU-RIS (YSTB parser available)",
                compatibilityStatus = "PARSER_AVAILABLE",
                evidence = "$scriptEvidence Full E-ris compatibility, cross-script routing and title-specific extensions are not confirmed."
            )
        }

        val yscfgFile = yurisYbnFiles.firstOrNull { readMagic(it) == "YSCF" }
        if (yscfgFile != null) {
            val config = readBoundedBytes(yscfgFile, MAX_YSCFG_BYTES)
                ?.let { bytes -> runCatching { YurisYscfgParser().parse(bytes) }.getOrNull() }
            if (config != null) {
                return GameDetection(
                    engineId = "yu-ris",
                    engineLabel = "YU-RIS (YSCF configuration parser available)",
                    compatibilityStatus = "PARSER_AVAILABLE",
                    evidence = "Validated YSCF version ${config.version}, screen ${config.screenWidth}x${config.screenHeight}, " +
                        "and CP932 caption. Runtime settings application is not implemented."
                )
            }
        }

        if (yscmTable != null) {
            return GameDetection(
                engineId = "yu-ris",
                engineLabel = "YU-RIS (YSCM command table parser available)",
                compatibilityStatus = "PARSER_AVAILABLE",
                evidence = "Parsed ${yscmTable.commands.size} command definitions and their parameter metadata. " +
                    "Script execution is not implemented."
            )
        }

        for (file in yurisYbnFiles) {
            val magic = readMagic(file) ?: continue
            if (magic in YURIS_YBN_MAGICS) {
                return unsupported(
                    engineId = "yu-ris",
                    engineLabel = "YU-RIS",
                    evidence = "Found a YU-RIS binary marker $magic in " +
                        file.relativeTo(gameDirectory).invariantSeparatorsPath
                )
            }
        }

        val renpyScript = files.firstOrNull { path ->
            path.endsWith(".rpy") &&
                (path.startsWith("game/") || path.contains("/game/"))
        }
        if (renpyScript != null) {
            return unsupported(
                engineId = "renpy",
                engineLabel = "Ren'Py",
                evidence = "Found a Ren'Py script: $renpyScript"
            )
        }

        val kirikiriMarker = files.firstOrNull { path ->
            path.endsWith(".xp3") ||
                path.endsWith("/startup.tjs") ||
                path == "startup.tjs" ||
                path.endsWith("/default.tjs") ||
                path == "default.tjs"
        }
        if (kirikiriMarker != null) {
            return unsupported(
                engineId = "kirikiri",
                engineLabel = "KiriKiri",
                evidence = "Found a TJS or XP3 marker: $kirikiriMarker"
            )
        }

        val indexHtml = files.firstOrNull { it == "index.html" }
        if (indexHtml != null) {
            val tyranoMarker = files.firstOrNull { path ->
                path.endsWith("/tyrano.js") ||
                    path == "tyrano.js" ||
                    path.endsWith("/tyrano/tyrano.js")
            }

            if (tyranoMarker != null) {
                return unsupported(
                    engineId = "tyranoscript",
                    engineLabel = "TyranoScript / HTML5",
                    evidence = "Found $indexHtml and $tyranoMarker"
                )
            }

            return GameDetection(
                engineId = "html5",
                engineLabel = "HTML5 (ограниченная поддержка)",
                compatibilityStatus = "SUPPORTED_LIMITED",
                evidence = "Found the root HTML entry point: index.html"
            )
        }

        return unknown("No known visual-novel engine markers were found.")
    }

    private data class YpfHeaderEvidence(
        val version: Long,
        val entryCount: Long
    )

    /** Validates the bounded fixed header before using it as secondary engine evidence. */
    private fun inspectYpfHeader(file: File): YpfHeaderEvidence? {
        return try {
            FileRandomAccessSource(file).use { source ->
                if (source.sizeBytes < YPF_FIXED_HEADER_BYTES) return@use null
                val header = ByteArray(16)
                source.readFullyAt(0L, header)
                if (!header.copyOfRange(0, 4).contentEquals(YPF_MAGIC)) return@use null

                val version = readUInt32LittleEndian(header, 4)
                val entryCount = readUInt32LittleEndian(header, 8)
                val headerSize = readUInt32LittleEndian(header, 12)
                if (version !in MIN_YPF_VERSION..MAX_YPF_VERSION ||
                    entryCount !in 1L..MAX_YPF_ENTRY_COUNT
                ) {
                    return@use null
                }

                val dataRegionEnd = if (version < YPF_VERSION_300) {
                    YPF_FIXED_HEADER_BYTES + headerSize
                } else {
                    headerSize
                }
                val extraRecordBytes = when {
                    version == YPF_VERSION_222 -> 8L
                    version in YPF_VERSION_473 until YPF_VERSION_477 -> 4L
                    else -> 0L
                }
                val offsetExtension = if (version >= YPF_VERSION_477) 4L else 0L
                val minimumDirectoryBytes = entryCount * (5L + 18L + extraRecordBytes + offsetExtension)
                if (dataRegionEnd < YPF_FIXED_HEADER_BYTES ||
                    dataRegionEnd > source.sizeBytes ||
                    minimumDirectoryBytes > dataRegionEnd - YPF_FIXED_HEADER_BYTES
                ) {
                    return@use null
                }
                YpfHeaderEvidence(version, entryCount)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readUInt32LittleEndian(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

    private fun readBoundedBytes(file: File, maxBytes: Int): ByteArray? {
        val length = file.length()
        if (length < 0L || length > maxBytes.toLong()) return null
        return runCatching { file.inputStream().use { it.readBytes() } }.getOrNull()
    }

    private fun readMagic(file: File): String? {
        return runCatching {
            file.inputStream().use { input ->
                val bytes = ByteArray(4)
                var read = 0
                while (read < bytes.size) {
                    val count = input.read(bytes, read, bytes.size - read)
                    if (count < 0) return null
                    if (count == 0) continue
                    read += count
                }
                bytes.toString(Charsets.US_ASCII)
            }
        }.getOrNull()
    }

    private fun unsupported(
        engineId: String,
        engineLabel: String,
        evidence: String
    ) = GameDetection(
        engineId = engineId,
        engineLabel = engineLabel,
        compatibilityStatus = "DETECTED_UNSUPPORTED",
        evidence = evidence
    )

    private fun unknown(evidence: String) = GameDetection(
        engineId = "unknown",
        engineLabel = "Неизвестный движок",
        compatibilityStatus = "UNKNOWN",
        evidence = evidence
    )

    companion object {
        private const val MAX_SCAN_DEPTH = 4
        private const val YPF_FIXED_HEADER_BYTES = 32L
        private const val MIN_YPF_VERSION = 200L
        private const val MAX_YPF_VERSION = 550L
        private const val MAX_YPF_ENTRY_COUNT = 100_000L
        private const val YPF_VERSION_222 = 0xDEL
        private const val YPF_VERSION_300 = 300L
        private const val YPF_VERSION_473 = 0x1D9L
        private const val YPF_VERSION_477 = 477L
        private val YPF_MAGIC = byteArrayOf('Y'.code.toByte(), 'P'.code.toByte(), 'F'.code.toByte(), 0)
        private const val MAX_SCANNED_FILES = 10_000
        private const val MAX_YSCM_BYTES = 16 * 1024 * 1024
        private const val MAX_YSCFG_BYTES = 1024 * 1024
        private val YURIS_YBN_MAGICS = setOf(
            "YSCM", "YSCF", "YSER", "YSTD", "YSLB", "YSVR", "YSTL", "YSTB", "YSVF"
        )
    }
}
