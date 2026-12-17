package io.github.helterfall.ramen.importer

import io.github.helterfall.ramen.parser.SystemNnnScriptLoader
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

        // Root entry markers must never be hidden by the recursive scan cap:
        // large game folders can contain more than MAX_SCANNED_FILES resources.
        val rootFiles = gameDirectory.listFiles().orEmpty()
            .filter { it.isFile }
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


        val rootEntryScript = rootFiles.firstOrNull { file ->
            file.name.lowercase() in ROOT_ENTRY_SCRIPT_MARKERS
        }?.name?.lowercase()
        // Archive names are corroborating evidence for a recognized root script,
        // not standalone engine signatures (many unrelated games use .nsa/.sar).
        val rootResourceArchives = rootFiles.map { it.name.lowercase() }
            .filter { path ->
                path == "arc.sar" || path == "arc.nsa" || STANDARD_NSA_PATTERN.matches(path)
            }
            .distinct()
            .sorted()
        val archiveEvidence = rootResourceArchives.joinToString()
        val protectedNscripterMarker = files.firstOrNull { path ->
            path == "nscript.___" || path == "onscript.nt3" ||
                path == "arc.___" || ENCRYPTED_NSA_PATTERN.matches(path)
        }
        if (protectedNscripterMarker != null && rootEntryScript == null) {
            return GameDetection(
                engineId = "nscripter",
                engineLabel = "NScripter / ONScripter (обнаружен защищённый формат)",
                compatibilityStatus = "DETECTED_UNSUPPORTED",
                evidence = "Found '$protectedNscripterMarker'; this executable-keyed or NT3/archive variant " +
                    "is recognized but not decoded by the current runtime." +
                    if (archiveEvidence.isNotBlank()) " Resource archives: $archiveEvidence." else ""
            )
        }

        if (rootEntryScript != null) {
            return GameDetection(
                engineId = "nscripter",
                engineLabel = "NScripter / ONScripter (встроенный плеер доступен)",
                compatibilityStatus = "PARSER_AVAILABLE",
                evidence = "Found NScripter marker '$rootEntryScript'. " +
                    (if (archiveEvidence.isNotBlank()) "Found resource archives: $archiveEvidence. " else "") +
                    "UTF-8 script decoding, SAR/NSA/SPB resource loading and the native player entry point " +
                    "are available; per-command compatibility depends on the game script."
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
        private val ROOT_ENTRY_SCRIPT_MARKERS = setOf(
            "0.utf", "0.txt", "00.txt", "nscr_sec.dat", "nscript.dat", "onscript.nt2"
        )
        private val ENCRYPTED_NSA_PATTERN = Regex("^arc[1-9]\\.___$")
        private val STANDARD_NSA_PATTERN = Regex("^arc[1-9]\\.nsa$")
    }
}
