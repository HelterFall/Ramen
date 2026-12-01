package io.github.helterfall.ramen.library

import io.github.helterfall.ramen.importer.VisualNovelDetector
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Creates library cards that point at existing shared-storage folders without copying them. */
class ExternalGameDirectoryRepository(
    private val detector: VisualNovelDetector = VisualNovelDetector()
) {
    fun connect(directory: File): GameRecord {
        val root = GameStorage.validateExternalDirectoryPath(directory.path)
        val detection = detector.detect(root)
        return GameRecord(
            id = stableId(root),
            title = root.name.ifBlank { "Visual novel" },
            relativeDirectory = "",
            engineId = detection.engineId,
            engineLabel = detection.engineLabel,
            compatibilityStatus = detection.compatibilityStatus,
            evidence = detection.evidence + " Источник подключён напрямую; файлы игры не копируются и не изменяются.",
            importedAtEpochMillis = System.currentTimeMillis(),
            externalDirectory = root.canonicalPath
        )
    }

    fun discoverDefaultGames(gamesDirectory: File): List<GameRecord> {
        if (!gamesDirectory.exists() && !gamesDirectory.mkdirs() && !gamesDirectory.isDirectory) {
            throw IOException("Не удалось создать общую папку RamenGames.")
        }
        if (!gamesDirectory.isDirectory) {
            throw IOException("RamenGames не является папкой.")
        }
        return gamesDirectory.listFiles()
            .orEmpty()
            .asSequence()
            .filter { it.isDirectory && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
            .sortedBy { it.name.lowercase() }
            .mapNotNull { directory ->
                runCatching { connect(directory) }.getOrNull()
            }
            .filter { it.engineId != "unknown" }
            .toList()
    }

    private fun stableId(directory: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(directory.canonicalPath.toByteArray(Charsets.UTF_8))
        return "external-" + digest.take(12).joinToString("") { byte ->
            "%02x".format(byte)
        }
    }
}
