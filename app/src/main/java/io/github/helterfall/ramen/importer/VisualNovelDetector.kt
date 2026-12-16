package io.github.helterfall.ramen.importer

import io.github.helterfall.ramen.inspection.FileRandomAccessSource
import io.github.helterfall.ramen.inspection.YurisYpfArchiveParser
import io.github.helterfall.ramen.parser.SystemNnnScriptLoader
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

        // Parse valid SPT candidates before assigning a parser-available status.
        // A signature alone is used for fast filtering; load() validates bounds.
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

        val yurisArchive = scannedFiles.asSequence()
            .filter { it.extension.equals("ypf", ignoreCase = true) }
            .mapNotNull { file ->
                runCatching {
                    FileRandomAccessSource(file).use { source ->
                        YurisYpfArchiveParser().parse(source)
                    }
                }.getOrNull()
            }
            .firstOrNull()

        if (yurisArchive != null) {
            return GameDetection(
                engineId = "yu-ris",
                engineLabel = "YU-RIS (YPF parser available)",
                compatibilityStatus = "PARSER_AVAILABLE",
                evidence = "Validated YPF version ${yurisArchive.version} with " +
                    "${yurisArchive.entries.size} indexed entries. Archive extraction is available; " +
                    "YSTB command execution and full runtime compatibility are not implemented."
            )
        }

        val yurisYbnFiles = scannedFiles.filter { file ->
            file.extension.equals("ybn", ignoreCase = true) ||
                file.extension.equals("ystb", ignoreCase = true)
        }
        for (file in yurisYbnFiles) {
            val magic = readMagic(file) ?: continue
            if (magic !in YURIS_YBN_MAGICS) continue

            if (magic == "YSTB") {
                val header = runCatching {
                    FileRandomAccessSource(file).use { source ->
                        YurisYstbHeaderParser().parse(source)
                    }
                }.getOrNull()
                if (header != null) {
                    return GameDetection(
                        engineId = "yu-ris",
                        engineLabel = "YU-RIS (YSTB header parser available)",
                        compatibilityStatus = "PARSER_AVAILABLE",
                        evidence = "Validated YSTB version ${header.version}, layout ${header.layout} and section boundaries. " +
                            "Script decryption, command decoding and runtime execution are not implemented."
                    )
                }
            }

            return unsupported(
                engineId = "yu-ris",
                engineLabel = "YU-RIS",
                evidence = "Found a YU-RIS binary marker ${magic} in " +
                    file.relativeTo(gameDirectory).invariantSeparatorsPath
            )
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
        private const val MAX_SCANNED_FILES = 10_000
        private val YURIS_YBN_MAGICS = setOf(
            "YSCM", "YSCF", "YSER", "YSTD", "YSLB", "YSVR", "YSTL", "YSTB"
        )
    }
}
