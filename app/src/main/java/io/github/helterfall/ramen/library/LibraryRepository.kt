package io.github.helterfall.ramen.library

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class LibraryRepository(context: Context) {
    private val applicationContext = context.applicationContext
    private val preferences = applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    fun load(): List<GameRecord> {
        val privateRecords = parseRecords(preferences.getString(KEY_GAMES, "[]") ?: "[]")
        val sharedRecords = if (GameStorage.hasExternalStorageAccess(applicationContext)) {
            runCatching {
                val index = GameStorage.libraryIndexFile(applicationContext)
                if (index.isFile) parseRecords(index.readText(Charsets.UTF_8)) else emptyList()
            }.getOrDefault(emptyList())
        } else emptyList()

        // The shared catalog survives reinstall. Merge private preferences too so a ZIP/legacy
        // import made before storage permission was granted is not silently lost.
        return (privateRecords + sharedRecords)
            .associateBy(GameRecord::id)
            .values
            .sortedByDescending(GameRecord::importedAtEpochMillis)
    }

    fun save(games: List<GameRecord>) {
        val array = encodeRecords(games)
        val serialized = array.toString()
        check(preferences.edit().putString(KEY_GAMES, serialized).commit()) {
            "Could not save the game library."
        }

        if (GameStorage.hasExternalStorageAccess(applicationContext)) {
            val destination = GameStorage.libraryIndexFile(applicationContext)
            val temporary = File(destination.parentFile, ".$LIBRARY_INDEX.tmp")
            try {
                FileOutputStream(temporary, false).use { output ->
                    output.write(serialized.toByteArray(Charsets.UTF_8))
                    output.fd.sync()
                }
                if (destination.exists() && !destination.delete()) {
                    throw IOException("Could not replace the shared game library index.")
                }
                if (!temporary.renameTo(destination)) {
                    throw IOException("Could not finalize the shared game library index.")
                }
            } catch (failure: Exception) {
                temporary.delete()
                throw failure
            }
        }
    }

    private fun parseRecords(raw: String): List<GameRecord> = runCatching {
        val array = JSONArray(raw)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val relativeDirectory = item.optString("relativeDirectory")
                val externalDirectory = item.optString("externalDirectory")
                    .takeIf { it.isNotBlank() && it != "null" }

                val validPrivatePath = relativeDirectory.startsWith("games/") &&
                    relativeDirectory.split('/').none { it == ".." || it.isBlank() }
                val validExternalPath = externalDirectory?.let { path ->
                    runCatching { GameStorage.validateExternalDirectoryPath(path) }.isSuccess
                } == true
                if (!validPrivatePath && !validExternalPath) continue

                add(
                    GameRecord(
                        id = item.optString("id"),
                        title = item.optString("title", "Visual novel"),
                        relativeDirectory = if (validPrivatePath) relativeDirectory else "",
                        engineId = item.optString("engineId", "unknown"),
                        engineLabel = item.optString("engineLabel", "Неизвестный движок"),
                        compatibilityStatus = item.optString("compatibilityStatus", "UNKNOWN"),
                        evidence = item.optString("evidence"),
                        importedAtEpochMillis = item.optLong("importedAtEpochMillis"),
                        externalDirectory = externalDirectory.takeIf { validExternalPath }
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun encodeRecords(games: List<GameRecord>): JSONArray = JSONArray().apply {
        games.forEach { game ->
            put(
                JSONObject()
                    .put("id", game.id)
                    .put("title", game.title)
                    .put("relativeDirectory", game.relativeDirectory)
                    .put("externalDirectory", game.externalDirectory)
                    .put("engineId", game.engineId)
                    .put("engineLabel", game.engineLabel)
                    .put("compatibilityStatus", game.compatibilityStatus)
                    .put("evidence", game.evidence)
                    .put("importedAtEpochMillis", game.importedAtEpochMillis)
            )
        }
    }

    companion object {
        private const val PREFERENCES_NAME = "ramen_library"
        private const val KEY_GAMES = "games"
        private const val LIBRARY_INDEX = "library.json"
    }
}
