package io.github.helterfall.ramen.library

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Resolves game sources without ever creating or modifying files below an external game root.
 * Persistent app-owned data lives beside the shared games directory under Documents/RamenData.
 */
object GameStorage {
    private const val GAMES_DIRECTORY = "RamenGames"
    private const val DATA_DIRECTORY = "Documents/RamenData"
    private const val LIBRARY_INDEX = "library.json"
    private const val MAX_DATA_DIRECTORY_NAME = 80

    fun hasExternalStorageAccess(context: Context): Boolean = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> Environment.isExternalStorageManager()
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P ->
            context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED &&
                context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        else -> false
    }

    fun externalStorageRoot(): File = Environment.getExternalStorageDirectory().canonicalFile

    fun defaultGamesDirectory(context: Context): File {
        requireExternalStorageAccess(context)
        return File(externalStorageRoot(), GAMES_DIRECTORY)
    }

    fun dataRootDirectory(context: Context): File {
        requireExternalStorageAccess(context)
        return ensureDirectory(File(externalStorageRoot(), DATA_DIRECTORY))
    }

    fun libraryIndexFile(context: Context): File =
        File(dataRootDirectory(context), LIBRARY_INDEX)

    fun dataDirectory(context: Context, game: GameRecord): File {
        if (game.externalDirectory != null && !hasExternalStorageAccess(context)) {
            throw IOException("Для внешней игры требуется доступ к общей памяти.")
        }
        return dataDirectoryForName(context, game.title)
    }

    fun dataDirectoryForName(context: Context, gameName: String): File {
        // Android 10 does not offer MANAGE_EXTERNAL_STORAGE. Preserve legacy private imports
        // there; on Android 11+ all game-owned writes go to shared Documents/RamenData.
        val root = if (hasExternalStorageAccess(context)) {
            dataRootDirectory(context)
        } else {
            ensureDirectory(File(context.filesDir, "ramen-data"))
        }
        val child = File(root, safeGameDataDirectoryName(gameName))
        if (Files.isSymbolicLink(child.toPath())) {
            throw IOException("Папка данных игры не может быть символической ссылкой.")
        }
        val canonical = child.canonicalFile
        if (canonical.parentFile != root.canonicalFile) {
            throw IOException("Путь к данным игры выходит за пределы RamenData.")
        }
        return ensureDirectory(canonical)
    }

    /**
     * Resolve the selected game folder as a direct File path. Private imports remain supported
     * as a fallback, but external game roots are strictly read-only.
     */
    fun resolveGameDirectory(context: Context, game: GameRecord): File {
        val externalPath = game.externalDirectory
        if (!externalPath.isNullOrBlank()) {
            requireExternalStorageAccess(context)
            return validateExternalDirectoryPath(externalPath)
        }

        val relative = game.relativeDirectory
        if (relative.isBlank() || File(relative).isAbsolute ||
            relative.split('/').any { it.isBlank() || it == "." || it == ".." }
        ) {
            throw IOException("Путь к импортированной игре некорректен.")
        }
        val requested = File(context.filesDir, relative)
        if (Files.isSymbolicLink(requested.toPath())) {
            throw IOException("Папка игры не может быть символической ссылкой.")
        }
        val gamesRoot = File(context.filesDir, "games").canonicalFile
        val root = requested.canonicalFile
        if (!root.isDirectory || root == gamesRoot ||
            !root.toPath().startsWith(gamesRoot.toPath())
        ) {
            throw IOException("Папка импортированной игры недоступна.")
        }
        return root
    }

    fun validateExternalDirectoryPath(path: String): File {
        if (path.isBlank() || !File(path).isAbsolute ||
            path.split(File.separatorChar).any { it == ".." }
        ) {
            throw IOException("Путь внешней игры некорректен.")
        }
        val requested = File(path)
        if (Files.isSymbolicLink(requested.toPath())) {
            throw IOException("Внешняя папка игры не может быть символической ссылкой.")
        }
        val root = externalStorageRoot()
        val canonical = requested.canonicalFile
        if (!canonical.isDirectory || canonical == root ||
            !canonical.toPath().startsWith(root.toPath())
        ) {
            throw IOException("Выбранная папка должна находиться в общей памяти Android.")
        }
        return canonical
    }

    /**
     * The Android external-storage DocumentsProvider exposes stable volume:path IDs.
     * Only that provider can be converted to a real shared-storage File path. Other providers
     * should continue through the legacy SAF-copy importer.
     */
    fun directoryFromTreeUri(context: Context, treeUri: Uri): File {
        if (treeUri.authority != EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY ||
            !DocumentsContract.isTreeUri(treeUri)
        ) {
            throw IOException("Выбери папку в общей памяти устройства, а не облачный провайдер.")
        }
        val documentId = runCatching {
            DocumentsContract.getTreeDocumentId(treeUri)
        }.getOrElse { failure ->
            throw IOException("Не удалось определить путь выбранной папки.", failure)
        }
        val separator = documentId.indexOf(':')
        if (separator <= 0) throw IOException("Android вернул неизвестный идентификатор папки.")
        val volume = documentId.substring(0, separator)
        val relative = Uri.decode(documentId.substring(separator + 1)).trimStart('/')
        if (relative.split('/').any { it == ".." }) {
            throw IOException("Выбранная папка содержит небезопасный путь.")
        }
        val volumeRoot = if (volume.equals("primary", ignoreCase = true)) {
            Environment.getExternalStorageDirectory()
        } else {
            File("/storage", volume)
        }
        val selected = if (relative.isBlank()) volumeRoot else File(volumeRoot, relative)
        return validateExternalDirectoryPath(selected.path)
    }

    fun safeGameDataDirectoryName(rawName: String): String {
        val safe = rawName
            .map { character ->
                if (character.isLetterOrDigit() || character in " ._-") character else '_'
            }
            .joinToString("")
            .trim()
            .trim('.')
            .take(MAX_DATA_DIRECTORY_NAME)
        return safe.ifBlank { "game" }
    }

    private fun requireExternalStorageAccess(context: Context) {
        if (!hasExternalStorageAccess(context)) {
            throw IOException("Для прямого доступа к общей памяти разреши Ramen управление всеми файлами.")
        }
        if (Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) {
            throw IOException("Общая память Android сейчас недоступна.")
        }
    }

    private fun ensureDirectory(directory: File): File {
        if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Не удалось создать папку данных Ramen: ${directory.path}")
        }
        if (!directory.isDirectory || Files.isSymbolicLink(directory.toPath())) {
            throw IOException("Путь данных Ramen не является обычной папкой.")
        }
        return directory.canonicalFile
    }

    private const val EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY =
        "com.android.externalstorage.documents"
}
