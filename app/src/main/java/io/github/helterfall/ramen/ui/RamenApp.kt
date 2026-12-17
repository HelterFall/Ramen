package io.github.helterfall.ramen.ui

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.helterfall.ramen.importer.HtmlFileImporter
import io.github.helterfall.ramen.importer.SafFolderImporter
import io.github.helterfall.ramen.importer.ZipGameImporter
import io.github.helterfall.ramen.inspection.DirectoryInventoryScanner
import io.github.helterfall.ramen.inspection.DirectoryInventoryTextWriter
import io.github.helterfall.ramen.runtime.html5.Html5PlayerActivity
import io.github.helterfall.ramen.runtime.resources.ResourceInspectorActivity
import io.github.helterfall.ramen.runtime.systemnnn.SystemNnnPlayerActivity
import io.github.helterfall.ramen.runtime.systemnnn.SystemNnnFullGameAuditService
import io.github.helterfall.ramen.runtime.systemnnn.SystemNnnFullGameAuditStateStore
import io.github.helterfall.ramen.library.ExternalGameDirectoryRepository
import io.github.helterfall.ramen.library.GameRecord
import io.github.helterfall.ramen.library.GameStorage
import io.github.helterfall.ramen.library.LibraryRepository
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import io.github.helterfall.ramen.library.GameLaunchPolicy
import io.github.helterfall.ramen.nscripter.NscripterPlayerActivity
import io.github.helterfall.ramen.nscripter.NscripterScanReport
import io.github.helterfall.ramen.nscripter.NscripterStaticScanner
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlinx.coroutines.delay

private val RamenBackground = Color(0xFF101216)
private val RamenSurface = Color(0xFF1A1E25)
private val RamenSurfaceRaised = Color(0xFF222832)
private val RamenAccent = Color(0xFFF2B766)
private val RamenText = Color(0xFFF4F1EA)
private val RamenMuted = Color(0xFFA8ADB7)


private fun structureDocumentName(title: String): String {
    val safeBase = title
        .map { character ->
            if (character.isLetterOrDigit() || character in " ._-") character else '_'
        }
        .joinToString("")
        .trim()
        .trim('.')
        .take(72)
        .ifBlank { "visual-novel" }
    return "$safeBase-structure.txt"
}

private fun fullGameAuditDocumentName(title: String): String {
    val safeBase = title
        .map { character ->
            if (character.isLetterOrDigit() || character in " ._-") character else '_'
        }
        .joinToString("")
        .trim()
        .trim('.')
        .take(64)
        .ifBlank { "visual-novel" }
    return "$safeBase-full-game-audit.json"
}

@Composable
fun RamenApp() {
    val context = LocalContext.current
    val repository = remember { LibraryRepository(context.applicationContext) }
    val games = remember {
        mutableStateListOf<GameRecord>().apply {
            addAll(repository.load())
        }
    }
    var isImporting by remember { mutableStateOf(false) }
    var isExportingStructure by remember { mutableStateOf(false) }
    var pendingScanTitle by rememberSaveable { mutableStateOf("") }
    var pendingScanGameId by rememberSaveable { mutableStateOf("") }
    var pendingStructureExport by remember { mutableStateOf<GameRecord?>(null) }
    var scanGame by remember { mutableStateOf<GameRecord?>(null) }
    var isScanning by remember { mutableStateOf(false) }
    var scanReport by remember { mutableStateOf<NscripterScanReport?>(null) }
    var scanJson by remember { mutableStateOf<String?>(null) }
    var scanOutputPath by remember { mutableStateOf<String?>(null) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var auditSnapshot by remember {
        mutableStateOf(SystemNnnFullGameAuditStateStore.read(context))
    }
    val fullGameAuditStagingFile = remember(context, auditSnapshot.title) {
        runCatching {
            SystemNnnFullGameAuditStateStore.stagingFile(
                context, auditSnapshot.title.ifBlank { "System-NNN" }
            )
        }.getOrNull()
    }
    val isFullAuditBusy = auditSnapshot.isRunning
    val stagedAuditReady = auditSnapshot.hasStagedReport &&
        fullGameAuditStagingFile?.let { it.isFile && it.length() > 0L } == true
    // Do not let a second scan overwrite a completed report awaiting export.
    val isBusy = isImporting || isExportingStructure || isFullAuditBusy || stagedAuditReady || isScanning
    var statusMessage by remember {
        mutableStateOf("Добавь ZIP, HTML-файл или выбери папку с визуальной новеллой.")
    }

    val executor = remember { Executors.newSingleThreadExecutor() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    // The worker and its progress live in the service, not in this Compose
    // lifetime. Polling only refreshes the screen after rotation/resume.
    LaunchedEffect(context) {
        while (true) {
            auditSnapshot = SystemNnnFullGameAuditStateStore.read(context)
            delay(500)
        }
    }

    DisposableEffect(executor) {
        onDispose {
            executor.shutdown()
        }
    }

    fun startNscripterScan(game: GameRecord) {
        if (isBusy || isScanning) {
            statusMessage = "Дождись окончания текущей операции."
            return
        }

        scanGame = game
        isScanning = true
        scanReport = null
        scanJson = null
        scanOutputPath = null
        scanError = null
        statusMessage = "Сканирую ${game.title}…"

        executor.execute {
            try {
                val scanner = NscripterStaticScanner()
                val gameDirectory = GameStorage.resolveGameDirectory(context.applicationContext, game)
                val outputFile = File(
                    GameStorage.dataDirectory(context.applicationContext, game),
                    "reports/nscripter/${game.id}-scan.json"
                )
                val report = scanner.writeJson(gameDirectory, outputFile)
                val json = outputFile.readText(Charsets.UTF_8)
                val reportPath = outputFile.absolutePath

                mainHandler.post {
                    scanReport = report
                    scanJson = json
                    scanOutputPath = reportPath
                    isScanning = false
                    statusMessage = if (report.parseErrors.isEmpty()) {
                        "Сканирование ${game.title} завершено."
                    } else {
                        "Сканирование завершено с ошибками: ${report.parseErrors.size}."
                    }
                }
            } catch (failure: Exception) {
                val message = failure.message ?: failure.javaClass.simpleName
                mainHandler.post {
                    scanError = message
                    isScanning = false
                    statusMessage = "Сканирование не завершено: $message"
                }
            }
        }
    }

    fun enqueueImport(
        uri: Uri,
        progressMessage: String,
        releaseReadPermission: Boolean = false,
        importOperation: (Uri) -> GameRecord
    ) {
        if (isBusy) return

        isImporting = true
        statusMessage = progressMessage

        executor.execute {
            var importedGame: GameRecord? = null

            try {
                val game = importOperation(uri)
                importedGame = game

                val updatedLibrary = repository.load().toMutableList().apply {
                    add(0, game)
                }
                repository.save(updatedLibrary)

                mainHandler.post {
                    games.clear()
                    games.addAll(updatedLibrary)
                    isImporting = false
                    statusMessage = "Добавлено в библиотеку: " + game.title
                }
            } catch (error: Exception) {
                importedGame?.let { game ->
                    if (game.externalDirectory == null && game.relativeDirectory.isNotBlank()) {
                        File(context.filesDir, game.relativeDirectory).deleteRecursively()
                    }
                }

                mainHandler.post {
                    isImporting = false
                    statusMessage = error.message ?: "Не удалось импортировать игру."
                }
            } finally {
                if (releaseReadPermission) {
                    runCatching {
                        context.contentResolver.releasePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                }
            }
        }
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            statusMessage = "Импорт ZIP отменён."
        } else {
            enqueueImport(
                uri = uri,
                progressMessage = "Проверяю и распаковываю ZIP…"
            ) { selectedUri ->
                ZipGameImporter(context.applicationContext).import(selectedUri)
            }
        }
    }

    val htmlFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            statusMessage = "Импорт HTML отменён."
        } else {
            enqueueImport(
                uri = uri,
                progressMessage = "Копирую выбранный HTML-файл…"
            ) { selectedUri ->
                HtmlFileImporter(context.applicationContext).import(selectedUri)
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) {
            statusMessage = "Выбор папки отменён."
        } else if (isBusy) {
            statusMessage = "Дождись окончания текущей операции."
        } else {
            val permissionTaken = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }.isSuccess

            if (!permissionTaken) {
                statusMessage = "Android не предоставил постоянный доступ к папке."
            } else {
                enqueueImport(
                    uri = uri,
                    progressMessage = "Копирую выбранную папку в приватное хранилище…",
                    releaseReadPermission = true
                ) { selectedUri ->
                    SafFolderImporter(context.applicationContext).import(selectedUri)
                }
            }
        }
    }

    var hasExternalStorageAccess by remember {
        mutableStateOf(GameStorage.hasExternalStorageAccess(context))
    }
    var pendingExternalAction by rememberSaveable { mutableStateOf("") }
    var initialExternalDiscoveryDone by rememberSaveable { mutableStateOf(false) }

    fun launchLibraryGame(game: GameRecord) {
        val intent = when (game.engineId) {
            "system-nnn-spt" ->
                Intent(context, SystemNnnPlayerActivity::class.java)
                    .putExtra(SystemNnnPlayerActivity.EXTRA_GAME_ID, game.id)
            "nscripter" ->
                Intent(context, NscripterPlayerActivity::class.java)
                    .putExtra(NscripterPlayerActivity.EXTRA_GAME_ID, game.id)
            "html5" ->
                Intent(context, Html5PlayerActivity::class.java)
                    .putExtra(Html5PlayerActivity.EXTRA_GAME_ID, game.id)
            else -> {
                statusMessage = "Для этого формата запуск пока не подключён."
                return
            }
        }
        context.startActivity(intent)
    }

    val externalFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) {
            statusMessage = "Подключение папки отменено."
        } else if (isBusy) {
            statusMessage = "Дождись окончания текущей операции."
        } else {
            isImporting = true
            statusMessage = "Подключаю игровую папку без копирования…"
            executor.execute {
                try {
                    val selectedDirectory = GameStorage.directoryFromTreeUri(context, uri)
                    val game = ExternalGameDirectoryRepository().connect(selectedDirectory)
                    val updated = repository.load().toMutableList().apply {
                        removeAll { it.id == game.id }
                        add(0, game)
                    }
                    repository.save(updated)
                    mainHandler.post {
                        games.clear()
                        games.addAll(updated)
                        isImporting = false
                        statusMessage = "Папка подключена напрямую: ${game.title}"
                    }
                } catch (failure: Exception) {
                    mainHandler.post {
                        isImporting = false
                        statusMessage = failure.message ?: "Не удалось подключить внешнюю папку."
                    }
                }
            }
        }
    }

    var externalScanAction: (String) -> Unit = {}

    fun performExternalAction(action: String) {
        when {
            action == "discover" -> {
                if (isBusy) return
                isImporting = true
                statusMessage = "Ищу игры в /storage/emulated/0/RamenGames/…"
                executor.execute {
                    try {
                        val discovered = ExternalGameDirectoryRepository().discoverDefaultGames(
                            GameStorage.defaultGamesDirectory(context)
                        )
                        val updated = repository.load().toMutableList()
                        discovered.forEach { game ->
                            updated.removeAll { it.id == game.id }
                            updated.add(0, game)
                        }
                        repository.save(updated)
                        mainHandler.post {
                            games.clear()
                            games.addAll(updated)
                            isImporting = false
                            statusMessage = if (discovered.isEmpty()) {
                                "В RamenGames пока не найдено распознаваемых игр."
                            } else {
                                "Подключено игр без копирования: ${discovered.size}."
                            }
                        }
                    } catch (failure: Exception) {
                        mainHandler.post {
                            isImporting = false
                            statusMessage = failure.message ?: "Не удалось просканировать RamenGames."
                        }
                    }
                }
            }
            action == "pick" -> externalFolderPicker.launch(null)
            action.startsWith("launch:") -> {
                val gameId = action.substringAfter("launch:")
                games.firstOrNull { it.id == gameId }?.let(::launchLibraryGame)
            }
            action.startsWith("scan:") -> {
                val gameId = action.substringAfter("scan:")
                externalScanAction(gameId)
            }
        }
    }

    val allFilesAccessLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        hasExternalStorageAccess = GameStorage.hasExternalStorageAccess(context)
        val action = pendingExternalAction
        pendingExternalAction = ""
        if (hasExternalStorageAccess) {
            performExternalAction(action)
        } else {
            statusMessage = "Для прямого подключения и сохранения данных нужно разрешить Ramen доступ ко всем файлам."
        }
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasExternalStorageAccess = GameStorage.hasExternalStorageAccess(context)
        val action = pendingExternalAction
        pendingExternalAction = ""
        if (hasExternalStorageAccess) {
            performExternalAction(action)
        } else {
            statusMessage = "Не выданы разрешения на чтение и запись общей памяти."
        }
    }

    fun requestExternalStorageAccess(action: String) {
        hasExternalStorageAccess = GameStorage.hasExternalStorageAccess(context)
        if (hasExternalStorageAccess) {
            performExternalAction(action)
            return
        }
        pendingExternalAction = action
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                )
                try {
                    allFilesAccessLauncher.launch(settingsIntent)
                } catch (_: Exception) {
                    allFilesAccessLauncher.launch(
                        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                    )
                }
            }
            Build.VERSION.SDK_INT <= Build.VERSION_CODES.P -> {
                legacyStoragePermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    )
                )
            }
            else -> {
                pendingExternalAction = ""
                statusMessage = "На Android 10 прямой файловый доступ ограничен системой. Используй резервный импорт папки ниже."
            }
        }
    }

    fun removeGameFromLibrary(game: GameRecord) {
        if (isBusy) return
        val updated = games.filterNot { it.id == game.id }
        try {
            repository.save(updated)
            games.clear()
            games.addAll(updated)
            statusMessage = "Карточка удалена из библиотеки. Файлы игры не изменены."
        } catch (failure: Exception) {
            statusMessage = failure.message ?: "Не удалось обновить библиотеку."
        }
    }

    LaunchedEffect(hasExternalStorageAccess) {
        if (hasExternalStorageAccess && !initialExternalDiscoveryDone) {
            initialExternalDiscoveryDone = true
            performExternalAction("discover")
        }
    }

    val fullGameAuditDocumentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) {
            // Cancelling the Android picker must not throw away a completed scan.
            val title = auditSnapshot.title.ifBlank { "System-NNN" }
            val message = "Выбор места экспорта отменён. JSON остался в Documents/RamenData/${GameStorage.safeGameDataDirectoryName(title)}/."
            SystemNnnFullGameAuditStateStore.update(
                context,
                SystemNnnFullGameAuditStateStore.STATUS_READY,
                title,
                message,
                1f,
                (fullGameAuditStagingFile?.length() ?: 0L)
            )
            auditSnapshot = SystemNnnFullGameAuditStateStore.read(context)
            statusMessage = message
        } else {
            val title = auditSnapshot.title.ifBlank { "System-NNN" }
            try {
                SystemNnnFullGameAuditStateStore.update(
                    context,
                    SystemNnnFullGameAuditStateStore.STATUS_EXPORTING,
                    title,
                    "Передаю готовый JSON фоновой службе…",
                    0f,
                    (fullGameAuditStagingFile?.length() ?: 0L)
                )
                auditSnapshot = SystemNnnFullGameAuditStateStore.read(context)
                val uriGrantFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, uriGrantFlags)
                }
                context.startForegroundService(
                    Intent(context, SystemNnnFullGameAuditService::class.java).apply {
                        action = SystemNnnFullGameAuditService.ACTION_EXPORT_REPORT
                        putExtra(SystemNnnFullGameAuditService.EXTRA_DESTINATION_URI, uri.toString())
                        putExtra(SystemNnnFullGameAuditService.EXTRA_TITLE, title)
                        clipData = ClipData.newRawUri("SCAN JSON destination", uri)
                        addFlags(uriGrantFlags)
                    }
                )
                statusMessage = "Сохраняю и проверяю JSON в фоне…"
            } catch (failure: Exception) {
                SystemNnnFullGameAuditStateStore.update(
                    context,
                    SystemNnnFullGameAuditStateStore.STATUS_READY,
                    title,
                    "Не удалось запустить сохранение: " +
                        (failure.message ?: failure.javaClass.simpleName) +
                        ". JSON остался в Documents/RamenData/${GameStorage.safeGameDataDirectoryName(title)}/.",
                    1f,
                    (fullGameAuditStagingFile?.length() ?: 0L)
                )
                auditSnapshot = SystemNnnFullGameAuditStateStore.read(context)
            }
        }
    }

    fun launchStagedAuditSave() {
        if (!stagedAuditReady) {
            auditSnapshot = SystemNnnFullGameAuditStateStore.read(context)
            statusMessage = "Готовый JSON ещё не подготовлен или уже сохранён."
            return
        }
        try {
            fullGameAuditDocumentPicker.launch(fullGameAuditDocumentName(auditSnapshot.title))
        } catch (failure: Exception) {
            statusMessage = "Не удалось открыть окно сохранения JSON: " +
                (failure.message ?: failure.javaClass.simpleName)
        }
    }

    fun launchFullGameAuditService(
        title: String,
        gameId: String,
        notificationsGranted: Boolean
    ) {
        val message = if (notificationsGranted) {
            "SCAN запущен. Можно свернуть Ramen или выключить экран. Прогресс будет в уведомлении; расход батареи может увеличиться."
        } else {
            "SCAN запущен в фоне. Можно заниматься другими делами, но уведомления отключены; прогресс будет виден после возвращения. Расход батареи может увеличиться."
        }
        SystemNnnFullGameAuditStateStore.update(
            context,
            SystemNnnFullGameAuditStateStore.STATUS_RUNNING,
            title,
            "Запускаю фоновый анализ…",
            null
        )
        auditSnapshot = SystemNnnFullGameAuditStateStore.read(context)
        try {
            context.startForegroundService(
                Intent(context, SystemNnnFullGameAuditService::class.java).apply {
                    action = SystemNnnFullGameAuditService.ACTION_START_SCAN
                    putExtra(SystemNnnFullGameAuditService.EXTRA_GAME_ID, gameId)
                    putExtra(SystemNnnFullGameAuditService.EXTRA_TITLE, title)
                }
            )
            statusMessage = message
        } catch (failure: Exception) {
            val safeMessage = failure.message ?: failure.javaClass.simpleName
            SystemNnnFullGameAuditStateStore.update(
                context,
                SystemNnnFullGameAuditStateStore.STATUS_FAILED,
                title,
                "Не удалось запустить фоновый SCAN: $safeMessage"
            )
            auditSnapshot = SystemNnnFullGameAuditStateStore.read(context)
            statusMessage = "Не удалось запустить фоновый SCAN: $safeMessage"
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val title = pendingScanTitle
        val gameId = pendingScanGameId
        pendingScanTitle = ""
        pendingScanGameId = ""
        if (title.isNotBlank() && gameId.isNotBlank()) {
            launchFullGameAuditService(title, gameId, granted)
        }
    }

    fun startFullGameAudit(game: GameRecord) {
        if (isBusy) {
            statusMessage = "Дождись завершения текущей операции."
            return
        }
        if (game.engineId != "system-nnn-spt") {
            statusMessage = "Полный SCAN доступен только для игр System-NNN."
            return
        }
        if (game.externalDirectory != null && !GameStorage.hasExternalStorageAccess(context)) {
            requestExternalStorageAccess("scan:${game.id}")
            return
        }
        try {
            GameStorage.resolveGameDirectory(context, game)
        } catch (failure: Exception) {
            statusMessage = "Не удалось открыть папку игры для SCAN: " +
                (failure.message ?: failure.javaClass.simpleName)
            return
        }

        pendingScanTitle = game.title
        pendingScanGameId = game.id
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            SystemNnnFullGameAuditStateStore.update(
                context,
                SystemNnnFullGameAuditStateStore.STATUS_RUNNING,
                game.title,
                "Запрашиваю разрешение на уведомление о фоновой проверке…"
            )
            auditSnapshot = SystemNnnFullGameAuditStateStore.read(context)
            try {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (failure: Exception) {
                pendingScanTitle = ""
                pendingScanGameId = ""
                SystemNnnFullGameAuditStateStore.update(
                    context,
                    SystemNnnFullGameAuditStateStore.STATUS_FAILED,
                    game.title,
                    "Не удалось запросить уведомления: " +
                        (failure.message ?: failure.javaClass.simpleName)
                )
                auditSnapshot = SystemNnnFullGameAuditStateStore.read(context)
            }
        } else {
            pendingScanTitle = ""
            pendingScanGameId = ""
            launchFullGameAuditService(
                game.title,
                game.id,
                notificationsGranted = true
            )
        }
    }

    externalScanAction = { gameId ->
        games.firstOrNull { it.id == gameId }?.let { game ->
            if (game.engineId == "nscripter") startNscripterScan(game)
            else startFullGameAudit(game)
        }
    }

    fun cancelFullGameAudit() {
        try {
            context.startService(
                Intent(context, SystemNnnFullGameAuditService::class.java).apply {
                    action = SystemNnnFullGameAuditService.ACTION_CANCEL
                }
            )
        } catch (failure: Exception) {
            statusMessage = "Не удалось отправить команду отмены SCAN: " +
                (failure.message ?: failure.javaClass.simpleName)
        }
    }

    val structureDocumentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val game = pendingStructureExport
        pendingStructureExport = null

        when {
            uri == null -> statusMessage = "Сохранение структуры отменено."
            game == null -> statusMessage = "Не удалось определить выбранную новеллу."
            isBusy -> statusMessage = "Дождись окончания текущей операции."
            else -> {
                isExportingStructure = true
                statusMessage = "Составляю дерево папок и файлов: ${game.title}…"
                executor.execute {
                    try {
                        val root = GameStorage.resolveGameDirectory(context, game)
                        val report = DirectoryInventoryScanner().scanStructure(root).copy(rootName = game.title)
                        val persistentReport = File(
                            GameStorage.dataDirectory(context, game),
                            structureDocumentName(game.title)
                        )
                        persistentReport.outputStream().buffered().use {
                            DirectoryInventoryTextWriter().write(report, it)
                        }
                        val output = context.contentResolver.openOutputStream(uri)
                            ?: throw IOException("Android could not open the selected report file.")
                        output.use {
                            persistentReport.inputStream().buffered().use { input -> input.copyTo(it) }
                        }

                        mainHandler.post {
                            isExportingStructure = false
                            statusMessage = "Текстовая структура сохранена: ${game.title}."
                        }
                    } catch (error: Exception) {
                        mainHandler.post {
                            isExportingStructure = false
                            statusMessage = error.message ?: "Не удалось создать отчёт структуры."
                        }
                    }
                }
            }
        }
    }

    val onExportStructureClick: (GameRecord) -> Unit = { game ->
        if (isBusy) {
            statusMessage = "Дождись окончания текущей операции."
        } else {
            pendingStructureExport = game
            structureDocumentPicker.launch(structureDocumentName(game.title))
        }
    }

    val onImportClick: () -> Unit = {
        if (!isBusy) {
            documentPicker.launch(
                arrayOf(
                    "application/zip",
                    "application/x-zip-compressed",
                    "application/x-zip",
                    "application/octet-stream"
                )
            )
        }
    }

    val onImportFolderClick: () -> Unit = {
        if (!isBusy) {
            folderPicker.launch(null)
        }
    }

    val onImportHtmlClick: () -> Unit = {
        if (!isBusy) {
            // Some providers label .html as text/plain or octet-stream,
            // so accept the selection broadly and validate it in HtmlFileImporter.
            htmlFilePicker.launch(arrayOf("*/*"))
        }
    }

    val colors = darkColorScheme(
        primary = RamenAccent,
        onPrimary = Color(0xFF2B1D0A),
        secondary = Color(0xFFB8CBBE),
        background = RamenBackground,
        surface = RamenSurface,
        surfaceVariant = RamenSurfaceRaised,
        onSurface = RamenText,
        onSurfaceVariant = RamenMuted
    )

    MaterialTheme(colorScheme = colors) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = colors.background
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(
                    horizontal = 22.dp,
                    vertical = 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                item { BrandHeader() }
                item {
                    ExternalGamesCard(
                        hasAccess = hasExternalStorageAccess,
                        isBusy = isBusy,
                        onGrantAccess = { requestExternalStorageAccess("discover") },
                        onDiscover = { requestExternalStorageAccess("discover") },
                        onPickFolder = { requestExternalStorageAccess("pick") }
                    )
                }
                item {
                    ResourceInspectorShortcut {
                        context.startActivity(
                            Intent(context, ResourceInspectorActivity::class.java)
                        )
                    }
                }

                if (games.isEmpty()) {
                    item {
                        EmptyLibraryCard(
                            isImporting = isBusy,
                            onImportClick = onImportClick,
                            onImportFolderClick = onImportFolderClick,
                            onImportHtmlClick = onImportHtmlClick
                        )
                    }
                } else {
                    item {
                        LibrarySummaryCard(
                            gameCount = games.size,
                            isImporting = isBusy,
                            onImportClick = onImportClick,
                            onImportFolderClick = onImportFolderClick,
                            onImportHtmlClick = onImportHtmlClick
                        )
                    }
                    if (isFullAuditBusy || stagedAuditReady) {
                        item {
                            FullGameScanProgressCard(
                                title = auditSnapshot.title.ifBlank { "System-NNN" },
                                message = auditSnapshot.message,
                                progress = auditSnapshot.progress,
                                onRetrySave = if (stagedAuditReady && !isFullAuditBusy) {
                                    ::launchStagedAuditSave
                                } else null,
                                onCancel = if (isFullAuditBusy) ::cancelFullGameAudit else null
                            )
                        }
                    }
                    item { SectionHeading("ТВОЯ БИБЛИОТЕКА") }
                    items(games, key = { it.id }) { game ->
                        GameCard(
                            game = game,
                            isBusy = isBusy,
                            isScanning = isScanning && scanGame?.id == game.id,
                            scanEnabled = !isBusy && !isScanning,
                            onScan = {
                                if (game.externalDirectory == null) startNscripterScan(game)
                                else requestExternalStorageAccess("scan:${game.id}")
                            },
                            onExportStructure = { onExportStructureClick(game) },
                            onFullGameAudit = { startFullGameAudit(game) },
                            onInspectResources = {
                                val intent = Intent(context, ResourceInspectorActivity::class.java)
                                    .putExtra(
                                        ResourceInspectorActivity.EXTRA_GAME_ID,
                                        game.id
                                    )
                                context.startActivity(intent)
                            },
                            onLaunch = {
                                if (game.externalDirectory == null) {
                                    launchLibraryGame(game)
                                } else {
                                    requestExternalStorageAccess("launch:${game.id}")
                                }
                            },
                            onRemoveFromLibrary = { removeGameFromLibrary(game) }
                        )
                    }
                }

                item {
                    ImportStatusCard(
                        message = if (auditSnapshot.status != SystemNnnFullGameAuditStateStore.STATUS_IDLE &&
                            auditSnapshot.message.isNotBlank()
                        ) auditSnapshot.message else statusMessage,
                        isImporting = isImporting
                    )
                }
                item { ComingNextSection() }
                item { BuildFooter() }
            }
            scanGame?.let { game ->
                NscripterScanDialog(
                    gameTitle = game.title,
                    isScanning = isScanning,
                    report = scanReport,
                    jsonOutputPath = scanOutputPath,
                    error = scanError,
                    onCopyJson = {
                        scanJson?.let { json ->
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("NScripter scan", json))
                            Toast.makeText(context, "JSON скопирован", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDismiss = { scanGame = null }
                )
            }
        }
    }
}

@Composable
private fun ExternalGamesCard(
    hasAccess: Boolean,
    isBusy: Boolean,
    onGrantAccess: () -> Unit,
    onDiscover: () -> Unit,
    onPickFolder: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = RamenSurfaceRaised,
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "ОБЩАЯ ПАПКА С ИГРАМИ",
                color = RamenAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp
            )
            Text(
                text = "/storage/emulated/0/RamenGames/",
                color = RamenText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (hasAccess) {
                    "Игры подключаются напрямую. Исходные папки остаются только для чтения; данные Ramen хранятся в Documents/RamenData."
                } else {
                    "Для прямого подключения Android запросит доступ ко всем файлам. ZIP и резервный импорт папки ниже работают отдельно."
                },
                color = RamenMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
            if (!hasAccess) {
                Button(
                    onClick = onGrantAccess,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Разрешить доступ к общей памяти")
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onDiscover,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Найти игры")
                    }
                    Button(
                        onClick = onPickFolder,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Выбрать папку")
                    }
                }
            }
        }
    }
}

@Composable
private fun ResourceInspectorShortcut(onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(17.dp)),
        color = RamenSurfaceRaised,
        shape = RoundedCornerShape(17.dp)
    ) {
        Row(
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 15.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "ИНСПЕКТОР РЕСУРСОВ",
                    color = RamenAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Text(
                    text = "Проверка GPK/GTB и VPK/VTB",
                    color = RamenText,
                    fontSize = 12.sp
                )
            }
            Text(
                text = "ОТКРЫТЬ  ›",
                color = RamenAccent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun BrandHeader() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(RamenAccent),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "R",
                color = Color(0xFF24190B),
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }

        Spacer(modifier = Modifier.size(13.dp))

        Column {
            Text(
                text = "RAMEN",
                color = RamenText,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp
            )
            Text(
                text = "VISUAL NOVEL PLAYER",
                color = RamenMuted,
                fontSize = 10.sp,
                letterSpacing = 1.3.sp
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        Surface(
            color = RamenSurfaceRaised,
            shape = RoundedCornerShape(50)
        ) {
            Text(
                text = "0.1.0",
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                color = RamenMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun EmptyLibraryCard(
    isImporting: Boolean,
    onImportClick: () -> Unit,
    onImportFolderClick: () -> Unit,
    onImportHtmlClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = RamenSurface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.padding(23.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "ТВОЯ БИБЛИОТЕКА",
                color = RamenAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp
            )

            Text(
                text = "Истории\nначинаются здесь.",
                color = RamenText,
                fontSize = 30.sp,
                lineHeight = 35.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = "Добавь ZIP, отдельный HTML-файл или выбери папку целиком. Для игры с CSS, JavaScript, изображениями и звуком лучше импортировать всю папку.",
                color = RamenMuted,
                fontSize = 14.sp,
                lineHeight = 21.sp
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(RamenSurfaceRaised)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "0",
                        color = RamenText,
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "игр добавлено",
                        color = RamenMuted,
                        fontSize = 12.sp
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                Text(
                    text = "ZIP\nIMPORT",
                    color = RamenAccent,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onImportClick,
                    enabled = !isImporting,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RamenAccent,
                        contentColor = Color(0xFF24190B)
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        text = if (isImporting) "Импорт…" else "ZIP-архив",
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(
                    onClick = onImportFolderClick,
                    enabled = !isImporting,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Выбрать папку")
                }
            }

            OutlinedButton(
                onClick = onImportHtmlClick,
                enabled = !isImporting,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("HTML-файл (только одна страница)")
            }
        }
    }
}

@Composable
private fun LibrarySummaryCard(
    gameCount: Int,
    isImporting: Boolean,
    onImportClick: () -> Unit,
    onImportFolderClick: () -> Unit,
    onImportHtmlClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = RamenSurface,
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(
                        text = gameCount.toString(),
                        color = RamenText,
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (gameCount == 1) "игра в библиотеке" else "игр в библиотеке",
                        color = RamenMuted,
                        fontSize = 12.sp
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onImportClick,
                    enabled = !isImporting,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RamenAccent,
                        contentColor = Color(0xFF24190B)
                    ),
                    shape = RoundedCornerShape(13.dp)
                ) {
                    Text(if (isImporting) "Импорт…" else "ZIP")
                }
                OutlinedButton(
                    onClick = onImportFolderClick,
                    enabled = !isImporting,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(13.dp)
                ) {
                    Text("Папка")
                }
            }

            OutlinedButton(
                onClick = onImportHtmlClick,
                enabled = !isImporting,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(13.dp)
            ) {
                Text("HTML-файл")
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        color = RamenAccent,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.5.sp
    )
}

@Composable
private fun GameCard(
    game: GameRecord,
    isBusy: Boolean,
    isScanning: Boolean,
    scanEnabled: Boolean,
    onScan: () -> Unit,
    onExportStructure: () -> Unit,
    onFullGameAudit: () -> Unit,
    onInspectResources: () -> Unit,
    onLaunch: () -> Unit,
    onRemoveFromLibrary: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = RamenSurface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.padding(17.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = game.title,
                color = RamenText,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (game.externalDirectory != null) {
                    "ОБЩАЯ ПАМЯТЬ · ПРЯМОЕ ПОДКЛЮЧЕНИЕ · ТОЛЬКО ЧТЕНИЕ"
                } else {
                    "КОПИЯ В ПАМЯТИ ПРИЛОЖЕНИЯ"
                },
                color = RamenMuted,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Text(
                text = if (GameLaunchPolicy.canLaunch(game) && game.engineId == "nscripter") {
                    "NScripter / ONScripter (встроенный плеер доступен)"
                } else {
                    game.engineLabel
                },
                color = RamenAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = when {
                    game.engineId == "nscripter" &&
                        game.compatibilityStatus == "PARSER_AVAILABLE" ->
                        "Доступен встроенный NScripter-плеер; поддержка команд и ресурсов зависит от сценария."
                    game.compatibilityStatus == "PARSER_AVAILABLE" &&
                        game.engineId == "system-nnn-spt" ->
                        "Экспериментальный запуск System-NNN: поддерживается только часть команд, полная совместимость не подтверждена."
                    game.compatibilityStatus == "PARSER_AVAILABLE" ->
                        "Формат сценария распознан; запуск пока не подключён."
                    game.compatibilityStatus == "SUPPORTED_LIMITED" ->
                        "Доступен ограниченный автономный HTML5-запуск."
                    game.compatibilityStatus == "UNKNOWN" ->
                        "Движок пока не определён. Запуск недоступен."
                    else ->
                        "Движок распознан, но игровой модуль пока не подключён."
                },
                color = RamenMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
            Text(
                text = if (game.engineId == "nscripter" &&
                    game.compatibilityStatus == "PARSER_AVAILABLE"
                ) {
                    "Загрузка UTF-8/NScripter-сценария и ресурсов из папки игры/NSA."
                } else {
                    game.evidence
                },
                color = RamenMuted,
                fontSize = 10.sp,
                lineHeight = 14.sp
            )
            OutlinedButton(
                onClick = onInspectResources,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(13.dp)
            ) {
                Text("Просмотреть GPK/GTB и VPK/VTB")
            }
            if (game.engineId == "nscripter") {
                OutlinedButton(
                    onClick = onScan,
                    enabled = scanEnabled,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(13.dp)
                ) {
                    Text(if (isScanning) "Сканирование…" else "Сканировать NScripter")
                }
            }
            OutlinedButton(
                onClick = onExportStructure,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(13.dp)
            ) {
                Text("Сохранить структуру (.txt)")
            }
            if (game.engineId == "system-nnn-spt") {
                OutlinedButton(
                    onClick = onFullGameAudit,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(13.dp)
                ) {
                    Text("Полный SCAN · сохранить JSON")
                }
            }
            if (GameLaunchPolicy.canLaunch(game)) {
                Button(
                    onClick = onLaunch,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RamenAccent,
                        contentColor = Color(0xFF24190B)
                    )
                ) {
                    Text(
                        if (game.engineId == "system-nnn-spt") "Пробный запуск" else "Запустить",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            OutlinedButton(
                onClick = onRemoveFromLibrary,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(13.dp)
            ) {
                Text("Убрать карточку из библиотеки")
            }
        }
    }
}

@Composable
private fun FullGameScanProgressCard(
    title: String,
    message: String,
    progress: Float?,
    onRetrySave: (() -> Unit)? = null,
    onCancel: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = RamenSurfaceRaised,
        shape = RoundedCornerShape(17.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "SCAN",
                    color = RamenAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp
                )
                Spacer(modifier = Modifier.size(9.dp))
                Text(
                    text = title,
                    color = RamenText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = progress?.let { "${(it.coerceIn(0f, 1f) * 100).toInt()}%" } ?: "…",
                    color = RamenAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = message,
                color = RamenMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
            if (progress == null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (onRetrySave != null) {
                OutlinedButton(
                    onClick = onRetrySave,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Сохранить готовый JSON")
                }
            }
            if (onCancel != null) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Отменить SCAN")
                }
            }
        }
    }
}

@Composable
private fun NscripterScanDialog(
    gameTitle: String,
    isScanning: Boolean,
    report: NscripterScanReport?,
    jsonOutputPath: String?,
    error: String?,
    onCopyJson: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Статический скан: $gameTitle") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 540.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                if (isScanning) {
                    CircularProgressIndicator()
                    Text("Читаю сценарии, индексы NSA/SAR и инвентаризирую ресурсы…")
                } else if (error != null) {
                    Text(
                        text = "Сканирование не удалось",
                        color = Color(0xFFFF9D91),
                        fontWeight = FontWeight.Bold
                    )
                    Text(error, color = RamenText)
                } else if (report != null) {
                    Text(
                        text = "Найдено файлов: ${report.scannedFileCount}",
                        color = RamenText,
                        fontWeight = FontWeight.SemiBold
                    )
                    ScanReportLine("Скрипты", report.scriptFiles.joinToString().ifBlank { "Не найдены" })
                    ScanReportLine(
                        "Архивы",
                        report.archives.joinToString("; ") {
                            "${it.path} (${it.format}, ${it.entryCount} записей, SPB BMP: ${it.decodedSpbBitmapCount})"
                        }.ifBlank { "Не найдены" }
                    )
                    ScanReportLine(
                        "Частоты команд",
                        report.commandCounts.entries
                            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                            .joinToString(", ") { "${it.key}: ${it.value}" }
                            .ifBlank { "Команды не обнаружены" }
                    )
                    ScanReportLine(
                        "Форматы графики",
                        report.graphicsFormats.entries.joinToString(", ") { "${it.key}: ${it.value}" }
                            .ifBlank { "Не обнаружены" }
                    )
                    ScanReportLine(
                        "Форматы аудио",
                        report.audioFormats.entries.joinToString(", ") { "${it.key}: ${it.value}" }
                            .ifBlank { "Не обнаружены" }
                    )

                    if (report.unsupportedDirectives.isNotEmpty()) {
                        Text(
                            text = "Неизвестные директивы",
                            color = RamenAccent,
                            fontWeight = FontWeight.Bold
                        )
                        report.unsupportedDirectives.forEach { directive ->
                            Text(
                                text = "${directive.file}: ${directive.directive} — ${directive.count}, строки ${directive.lineNumbers.joinToString()}",
                                color = RamenMuted,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }
                    } else {
                        ScanReportLine("Неизвестные директивы", "Не обнаружены")
                    }

                    Text(
                        text = "Ошибки разбора (${report.parseErrors.size})",
                        color = if (report.parseErrors.isEmpty()) RamenAccent else Color(0xFFFF9D91),
                        fontWeight = FontWeight.Bold
                    )
                    if (report.parseErrors.isEmpty()) {
                        Text("Ошибок нет.", color = RamenMuted, fontSize = 12.sp)
                    } else {
                        report.parseErrors.forEach { parseError ->
                            Text(
                                text = "• $parseError",
                                color = Color(0xFFFFB4A9),
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }
                    if (!jsonOutputPath.isNullOrBlank()) {
                        ScanReportLine("JSON сохранён", jsonOutputPath)
                        Text(
                            "Полный JSON можно скопировать кнопкой ниже.",
                            color = RamenMuted,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (report != null) {
                TextButton(onClick = onCopyJson) { Text("Копировать JSON") }
            } else {
                TextButton(onClick = onDismiss) { Text("Закрыть") }
            }
        },
        dismissButton = {
            if (report != null) {
                TextButton(onClick = onDismiss) { Text("Готово") }
            }
        }
    )
}

@Composable
private fun ScanReportLine(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            color = RamenAccent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = value,
            color = RamenText,
            fontSize = 12.sp,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun ImportStatusCard(
    message: String,
    isImporting: Boolean
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = RamenSurfaceRaised,
        shape = RoundedCornerShape(15.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isImporting) "…" else "•",
                color = RamenAccent,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.size(10.dp))
            Text(
                text = message,
                color = RamenMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }
    }
}


@Composable
private fun ImportStatusCard(
    message: String,
    isImporting: Boolean
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = RamenSurfaceRaised,
        shape = RoundedCornerShape(15.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isImporting) "…" else "•",
                color = RamenAccent,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.size(10.dp))
            Text(
                text = message,
                color = RamenMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun ComingNextSection() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Что появится дальше",
            color = RamenText,
            fontSize = 19.sp,
            fontWeight = FontWeight.SemiBold
        )

        FeatureRow(
            number = "01",
            title = "Игровые модули",
            description = "Запуск распознанных форматов"
        )
        FeatureRow(
            number = "02",
            title = "Сохранения и прогресс",
            description = "Возвращайся к истории с нужного места"
        )
    }
}

@Composable
private fun FeatureRow(
    number: String,
    title: String,
    description: String
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = RamenSurface,
        shape = RoundedCornerShape(18.dp)
    ) {
        Row(
            modifier = Modifier.padding(15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(RamenSurfaceRaised),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = number,
                    color = RamenAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.size(13.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = RamenText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = description,
                    color = RamenMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }

            Text(
                text = "СКОРО",
                color = RamenMuted,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
        }
    }
}

@Composable
private fun BuildFooter() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(RamenSurfaceRaised)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "СДЕЛАНО ДЛЯ ИСТОРИЙ",
            color = RamenMuted,
            fontSize = 9.sp,
            letterSpacing = 1.8.sp
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun RamenAppPreview() {
    RamenApp()
}
