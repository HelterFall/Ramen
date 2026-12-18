package io.github.helterfall.ramen.runtime.yuris

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.widget.Toast
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.helterfall.ramen.inspection.ImageEncoding
import io.github.helterfall.ramen.inspection.YurisAssetDecoder
import io.github.helterfall.ramen.inspection.YurisDecodedAsset
import io.github.helterfall.ramen.inspection.YurisYcgDecoder
import io.github.helterfall.ramen.library.GameRecord
import io.github.helterfall.ramen.library.GameStorage
import io.github.helterfall.ramen.library.LibraryRepository
import io.github.helterfall.ramen.parser.yuris.YurisYscmParser
import io.github.helterfall.ramen.parser.yuris.YurisYscfgParser
import io.github.helterfall.ramen.parser.yuris.YurisYsvrParser
import io.github.helterfall.ramen.parser.yuris.YurisYscdParser
import io.github.helterfall.ramen.parser.yuris.YurisYstbBytecodeParser
import io.github.helterfall.ramen.parser.yuris.YurisYstlParser
import io.github.helterfall.ramen.parser.yuris.YurisYstdParser
import io.github.helterfall.ramen.parser.yuris.YurisYsvrTable
import io.github.helterfall.ramen.runtime.resources.AndroidYurisAudioDataSource
import io.github.helterfall.ramen.runtime.resources.AndroidYurisImageDecoder
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

private data class YurisRenderedLayer(
    val bitmap: Bitmap,
    val x: Double = 0.0,
    val y: Double = 0.0,
    val z: Int = 0,
    val width: Int? = null,
    val height: Int? = null,
    val opacity: Int = 256,
    val rotationDegrees: Double = 0.0,
    val saturation: Int = 256,
    val brightness: Int = 256,
    val transitionAlpha: Int = 256,
    val transitionMode: Int = 0,
    val blendMode: Int = 0
)

private data class YurisPlayerUiState(
    val status: String = "Подготовка игры…",
    val message: String = "",
    val speaker: String? = null,
    val layers: Map<String, YurisRenderedLayer> = emptyMap(),
    val choices: List<YurisMenuOption> = emptyList(),
    val history: List<String> = emptyList(),
    val showHistory: Boolean = false,
    val flashColor: Int? = null,
    val waitingForInput: Boolean = false,
    val finished: Boolean = false,
    val error: String? = null,
    val diagnosticLog: String = ""
)

/**
 * Experimental baseline YU-RIS player. The selected game directory is read-only;
 * extracted archives live in cacheDir and save files live in GameStorage.dataDirectory.
 */
class YurisPlayerActivity : ComponentActivity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val uiState = mutableStateOf(YurisPlayerUiState())
    private val diagnostics = YurisRuntimeDiagnosticLog()
    private lateinit var worker: ExecutorService
    private var runtime: YurisProjectVm? = null
    private var saveStore: YurisSaveStore? = null
    private var gameTitle: String = "YU-RIS"
    private var assetResources: Map<String, YurisMountedResource> = emptyMap()
    private var bgmPlayer: MediaPlayer? = null
    private val effectPlayers = mutableListOf<MediaPlayer>()
    private val audioSources = mutableListOf<AndroidYurisAudioDataSource>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val gameId = intent.getStringExtra(EXTRA_GAME_ID)
        val game = gameId?.let { id ->
            LibraryRepository(applicationContext).load().firstOrNull { it.id == id }
        }
        if (game == null || game.engineId != "yu-ris") {
            finish()
            return
        }
        gameTitle = game.title
        val gameDirectory: File
        val dataDirectory: File
        try {
            gameDirectory = GameStorage.resolveGameDirectory(applicationContext, game)
            dataDirectory = GameStorage.dataDirectory(applicationContext, game)
        } catch (failure: Exception) {
            uiState.value = YurisPlayerUiState(error = failure.message ?: "Папка игры недоступна.")
            finish()
            return
        }
        saveStore = YurisSaveStore(dataDirectory)

        worker = Executors.newSingleThreadExecutor()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFF2B766),
                background = Color(0xFF101216),
                surface = Color(0xFF1A1E25)
            )) {
                YurisPlayerScreen(
                    title = gameTitle,
                    state = uiState.value,
                    onContinue = ::continueExecution,
                    onSave = { saveGame("quick") },
                    onLoad = { loadGame("quick") },
                    onMenuChoice = ::selectMenuOption,
                    onToggleHistory = { open ->
                        uiState.value = uiState.value.copy(showHistory = open)
                    },
                    onExit = ::finish,
                    onCopyDiagnostics = ::copyDiagnostics
                )
            }
        }

        worker.execute {
            runCatching { prepareRuntime(gameDirectory, game.id) }
                .onSuccess { (vm, resources) ->
                    runtime = vm
                    assetResources = resources
                    mainHandler.post {
                        uiState.value = uiState.value.copy(status = "Экспериментальный YU-RIS runtime", waitingForInput = false)
                        continueExecution()
                    }
                }
                .onFailure { failure ->
                    diagnostics.recordFailure(failure)
                    mainHandler.post {
                        uiState.value = YurisPlayerUiState(
                            status = "Не удалось запустить игру",
                            error = failure.message ?: failure.javaClass.simpleName,
                            diagnosticLog = diagnostics.render()
                        )
                    }
                }
        }
    }

    private fun prepareRuntime(gameDirectory: File, gameId: String): Pair<YurisProjectVm, Map<String, YurisMountedResource>> {
        val mounted = YurisVirtualFileSystem(maxArchives = MAX_ARCHIVES)
            .mount(gameDirectory, cacheDir, gameId)
        diagnostics.setArchiveLog(mounted.archiveLog)
        // Mounting returns an in-memory path index. Archive-backed records keep only
        // offsets and packed sizes; content is decoded only when a consumer reads it.
        val resourcesByRelativePath = LinkedHashMap<String, YurisMountedResource>()
        mounted.resources.take(MAX_RESOURCE_FILES).forEach { resource ->
            resourcesByRelativePath.putIfAbsent(
                resource.relativePath.lowercase(Locale.ROOT),
                resource
            )
        }
        val resources = resourcesByRelativePath.values.toList()
        fun readWithMagic(magic: String, limit: Long): List<Pair<YurisMountedResource, ByteArray>> =
            resources.asSequence()
                .filter { resource ->
                    resource.sizeBytes in 4..limit &&
                        runCatching {
                            resource.readPrefix(4).contentEquals(magic.toByteArray(Charsets.US_ASCII))
                        }.getOrDefault(false)
                }
                .mapNotNull { resource ->
                    runCatching { resource.readBytes(limit) }
                        .getOrNull()
                        ?.let { resource to it }
                }
                .toList()

        val yscfg = readWithMagic("YSCF", MAX_METADATA_BYTES).firstOrNull()
        if (yscfg == null) {
            diagnostics.recordMetadata("yscfg.ybn", "YSCF signature not found.")
        } else {
            runCatching { YurisYscfgParser().parse(yscfg.second) }
                .onSuccess { config ->
                    diagnostics.recordMetadata(
                        yscfg.first.fileName,
                        "YSCF v${config.version}, ${config.screenWidth}x${config.screenHeight}, caption='${config.caption}'"
                    )
                }
                .onFailure { failure ->
                    diagnostics.recordMetadata(
                        yscfg.first.fileName,
                        "WARN: extracted but could not parse YSCF: ${failure.message ?: failure.javaClass.simpleName}"
                    )
                }
        }

        val commandMetadata = readWithMagic("YSCM", MAX_METADATA_BYTES).firstOrNull()
            ?: throw IOException("Не найден YSCM со списком команд сценария.")
        val commandTable = YurisYscmParser().parse(commandMetadata.second)
        diagnostics.recordMetadata(
            commandMetadata.first.fileName,
            "YSCM v${commandTable.version}, ${commandTable.commands.size} command(s); opcode IDs mapped by YSCM table index."
        )

        val variableBytes = readWithMagic("YSVR", MAX_METADATA_BYTES).firstOrNull()?.second
        val variableTable = variableBytes?.let { YurisYsvrParser().parse(it) }
        val sharedVariableTable = variableTable?.let { table ->
            // Global and engine-defined system slots are shared across YSTB modules.
            // Folder/static scopes are intentionally not merged without folder-context resolution.
            YurisYsvrTable(
                version = table.version,
                variables = table.variables.filter { definition ->
                    definition.scope == GLOBAL_SCOPE ||
                        definition.scope == SYSTEM_SCOPE ||
                        definition.scopeExtension == SYSTEM_SCOPE_EXTENSION
                }
            )
        }

        val yscdBytes = readWithMagic("YSCD", MAX_METADATA_BYTES).firstOrNull()?.second
        val yscdTable = yscdBytes?.let { YurisYscdParser().parse(it) }
        val systemVariableIds = yscdTable?.systemVariables?.associate { it.name to it.index }.orEmpty()

        val ystdBytes = readWithMagic("YSTD", MAX_METADATA_BYTES).firstOrNull()?.second
        val globalCounts = ystdBytes?.let { YurisYstdParser().parse(it) }
        val labelBytes = readWithMagic("YSLB", MAX_METADATA_BYTES).firstOrNull()?.second
        val labelTable = labelBytes?.let { YurisYslbParser().parse(it) }
        val ystlBytes = readWithMagic("YSTL", MAX_METADATA_BYTES).firstOrNull()?.second
        val ystlTable = ystlBytes?.let { YurisYstlParser().parse(it) }

        val scriptResources = resources.asSequence()
            .filter { resource ->
                resource.sizeBytes in 32..MAX_SCRIPT_BYTES &&
                    runCatching {
                        resource.readPrefix(4).contentEquals("YSTB".toByteArray(Charsets.US_ASCII))
                    }.getOrDefault(false)
            }
            .take(MAX_PROJECT_SCRIPTS)
            .toList()
        if (scriptResources.isEmpty()) throw IOException("Не найден ни один YSTB-файл сценария.")

        fun numericScriptId(resource: YurisMountedResource): Int? =
            Regex("(\\d+)$").find(resource.fileName.substringBeforeLast('.'))?.value?.toIntOrNull()

        fun normalizedPath(value: String): String =
            value.replace('\\', '/').substringAfterLast('/').substringBeforeLast('.').lowercase()

        // Keep only the YSTL-to-file index at startup. Script bytes are read lazily on transition.
        val scriptSources = LinkedHashMap<Int, Pair<YurisMountedResource, String>>()
        scriptResources.forEachIndexed { ordinal, resource ->
            val suffixId = numericScriptId(resource)
            val ystlEntry = suffixId?.let { ystlTable?.script(it) }
                ?: ystlTable?.scripts?.firstOrNull {
                    normalizedPath(it.sourcePath) == resource.fileName.substringBeforeLast('.').lowercase(Locale.ROOT)
                }
                ?: ystlTable?.scripts?.getOrNull(ordinal)
            val scriptId = ystlEntry?.index ?: suffixId ?: ordinal
            if (scriptSources.containsKey(scriptId)) {
                throw IOException("Повторяется индекс YSTL для сценария " + scriptId + ".")
            }
            scriptSources[scriptId] = resource to (ystlEntry?.sourcePath ?: resource.fileName)
        }

        val labels = labelTable?.labels.orEmpty()
        val variables = YurisVariableStore(
            table = sharedVariableTable,
            activeScriptId = null,
            systemVariableIds = systemVariableIds,
            systemVariableDefinitions = yscdTable?.systemVariables.orEmpty()
        )
        val systemStart = labels.firstOrNull { it.name.equals("SYSTEM_START", true) }
        val entryBySource = ystlTable?.scripts?.firstOrNull {
            it.sourcePath.contains("system_start", ignoreCase = true)
        }?.index
        val entryByFile = scriptSources.entries.firstOrNull { (_, source) ->
            source.second.contains("system_start", ignoreCase = true)
        }?.key
        val entryScriptId = systemStart?.scriptId
            ?: entryBySource
            ?: entryByFile
            ?: scriptSources.keys.minOrNull()
            ?: throw IOException("Не удалось определить стартовый YSTB.")

        val bytecodeParser = YurisYstbBytecodeParser()
        fun loadScript(scriptId: Int): YurisProjectScript? {
            val (resource, sourcePath) = scriptSources[scriptId] ?: return null
            val program = bytecodeParser.parse(resource.readBytes(MAX_SCRIPT_BYTES), commandTable)
            diagnostics.recordScriptLoaded(
                fileName = resource.fileName,
                version = program.version,
                instructionCount = program.instructions.size,
                xorKey = program.encryptionKey
            )
            return YurisProjectScript(
                scriptId = scriptId,
                sourcePath = sourcePath,
                program = program,
                compiledFileName = resource.fileName
            )
        }

        val entryScript = loadScript(entryScriptId)
            ?: throw IOException("Не удалось прочитать стартовый YSTB с индексом $entryScriptId.")
        diagnostics.recordMetadata(
            "YSTL/YSTB",
            "Indexed ${scriptSources.size} compiled script(s); parsed entry script id=$entryScriptId."
        )
        val vm = YurisProjectVm(
            scripts = mapOf(entryScriptId to entryScript),
            variables = variables,
            labels = labels,
            entryScriptId = entryScriptId,
            globalCounts = globalCounts,
            scriptLoader = ::loadScript,
            onUnknownCommand = { scriptId, instruction ->
                val fileName = scriptSources[scriptId]?.first?.fileName ?: "YSTB[$scriptId]"
                diagnostics.recordUnknownCommand(fileName, instruction.opcode, instruction.lineNumber)
            }
        )
        if (systemStart != null) vm.startAtLabel(systemStart.name)
        return vm to resourcesByRelativePath
    }

    private fun continueExecution() {
        val current = runtime ?: return
        if (uiState.value.finished || uiState.value.error != null) return
        uiState.value = uiState.value.copy(waitingForInput = false, status = "Выполнение сценария…")
        worker.execute {
            val event = try {
                current.runUntilEvent(MAX_STEPS_PER_TICK)
            } catch (failure: Exception) {
                diagnostics.recordFailure(failure)
                diagnostics.markLastExecuted(
                    current.lastExecutedScriptCompiledFileName ?: current.lastExecutedScriptSourcePath
                )
                YurisRuntimeEvent.RuntimeError(failure.message ?: "Неизвестная ошибка VM")
            }
            diagnostics.markLastExecuted(
                current.lastExecutedScriptCompiledFileName ?: current.lastExecutedScriptSourcePath
            )
            mainHandler.post {
                uiState.value = uiState.value.copy(diagnosticLog = diagnostics.render())
                handleEvent(event)
            }
        }
    }

    private fun handleEvent(event: YurisRuntimeEvent) {
        when (event) {
            is YurisRuntimeEvent.ShowText -> {
                val historyEntry = event.speaker?.takeIf { it.isNotBlank() }
                    ?.let { "$it\n${event.text}" } ?: event.text
                uiState.value = uiState.value.copy(
                    message = event.text,
                    speaker = event.speaker,
                    history = (uiState.value.history + historyEntry).takeLast(MAX_HISTORY_ENTRIES),
                    waitingForInput = true,
                    status = "Нажмите «Далее»"
                )
            }
            is YurisRuntimeEvent.WaitForClick -> {
                uiState.value = uiState.value.copy(waitingForInput = true, status = "Ожидание нажатия")
            }
            is YurisRuntimeEvent.Delay -> {
                uiState.value = uiState.value.copy(status = "Пауза…")
                mainHandler.postDelayed({ continueExecution() }, event.milliseconds.coerceIn(1L, MAX_RUNTIME_DELAY))
            }
            is YurisRuntimeEvent.ShowImage -> {
                worker.execute {
                    runCatching { loadImage(event.fileName) }
                        .onSuccess { bitmap ->
                            mainHandler.post {
                                uiState.value = uiState.value.copy(
                                    layers = uiState.value.layers + (
                                        event.layer to YurisRenderedLayer(
                                            bitmap = bitmap,
                                            x = event.x,
                                            y = event.y,
                                            z = event.z,
                                            width = event.width,
                                            height = event.height,
                                            opacity = event.opacity,
                                            transitionAlpha = event.transitionAlpha,
                                            transitionMode = event.transitionMode,
                                            blendMode = event.blendMode
                                        )
                                    ),
                                    status = "Загрузка изображения"
                                )
                                continueExecution()
                            }
                        }
                        .onFailure { failure ->
                            diagnostics.recordFailure(failure)
                            diagnostics.markLastExecuted(
                                runtime?.lastExecutedScriptCompiledFileName ?: runtime?.lastExecutedScriptSourcePath
                            )
                            mainHandler.post {
                                uiState.value = uiState.value.copy(
                                    status = "Не удалось загрузить изображение",
                                    error = failure.message,
                                    diagnosticLog = diagnostics.render()
                                )
                            }
                        }
                }
            }
            is YurisRuntimeEvent.TransformLayer -> {
                val old = uiState.value.layers[event.layer]
                if (old != null) {
                    val updated = old.copy(
                        x = event.x ?: old.x,
                        y = event.y ?: old.y,
                        width = event.width ?: old.width,
                        height = event.height ?: old.height,
                        rotationDegrees = event.rotationDegrees ?: old.rotationDegrees,
                        opacity = event.opacity ?: old.opacity,
                        saturation = event.saturation ?: old.saturation,
                        brightness = event.brightness ?: old.brightness
                    )
                    uiState.value = uiState.value.copy(layers = uiState.value.layers + (event.layer to updated))
                }
                continueExecution()
            }
            is YurisRuntimeEvent.ClearLayer -> {
                uiState.value = uiState.value.copy(layers = uiState.value.layers - event.layer)
                continueExecution()
            }
            is YurisRuntimeEvent.ShowChoices -> {
                uiState.value = uiState.value.copy(
                    choices = event.options,
                    waitingForInput = true,
                    status = "Выберите вариант"
                )
            }
            is YurisRuntimeEvent.ScreenFlash -> {
                uiState.value = uiState.value.copy(flashColor = event.argb, status = "Эффект перехода")
                mainHandler.postDelayed({
                    if (uiState.value.flashColor == event.argb) {
                        uiState.value = uiState.value.copy(flashColor = null)
                    }
                    continueExecution()
                }, event.durationMillis.coerceIn(1L, MAX_RUNTIME_DELAY))
            }
            is YurisRuntimeEvent.PlayAudio -> {
                playAudio(event.fileName, event.isBgm)
                continueExecution()
            }
            YurisRuntimeEvent.StopAudio -> {
                stopAudio()
                continueExecution()
            }
            is YurisRuntimeEvent.SaveRequested -> saveGame(event.slot, resumeAfterSave = true)
            is YurisRuntimeEvent.LoadRequested -> loadGame(event.slot)
            is YurisRuntimeEvent.RuntimeError -> {
                diagnostics.recordRuntimeMessage(event.message)
                uiState.value = uiState.value.copy(
                    status = "Выполнение остановлено",
                    error = event.message,
                    waitingForInput = false,
                    diagnosticLog = diagnostics.render()
                )
            }
            is YurisRuntimeEvent.Unsupported -> {
                uiState.value = uiState.value.copy(
                    status = "Команда пропущена: " + event.commandName,
                    message = uiState.value.message,
                    waitingForInput = true
                )
            }
            YurisRuntimeEvent.Finished -> {
                uiState.value = uiState.value.copy(status = "Сценарий завершён", finished = true, waitingForInput = false)
                stopAudio()
            }
        }
    }

    private fun selectMenuOption(option: YurisMenuOption) {
        val current = runtime ?: return
        worker.execute {
            val selected = runCatching { current.selectMenuCode(option.code) }.getOrDefault(false)
            mainHandler.post {
                if (!selected) {
                    uiState.value = uiState.value.copy(
                        status = "Для меню не найдено системное описание @_MENUCODE в YSCD/YSVR.",
                        waitingForInput = true
                    )
                } else {
                    uiState.value = uiState.value.copy(
                        choices = emptyList(),
                        waitingForInput = false,
                        status = "Переход по выбранному пункту…"
                    )
                    continueExecution()
                }
            }
        }
    }

    private fun loadImage(name: String): Bitmap {
        val resource = findAsset(name)
        val bytes = readAsset(resource, MAX_IMAGE_BYTES)
        return try {
            val asset = YurisAssetDecoder(
                ycgDecoder = YurisYcgDecoder(maxDecodedPixels = MAX_IMAGE_PIXELS, maxDecodedBytes = MAX_IMAGE_PIXELS * 4L),
                maxStandardImagePixels = MAX_IMAGE_PIXELS
            ).decode(resource.fileName, bytes) as? YurisDecodedAsset.Image
                ?: throw IOException("Ресурс не является изображением: " + name)
            AndroidYurisImageDecoder().decode(asset)
        } catch (failure: Exception) {
            if (resource.fileName.substringAfterLast('.', "").equals("ycg", ignoreCase = true)) {
                diagnostics.recordYcgDecodeFailure(resource.fileName, bytes, failure)
            }
            throw failure
        }
    }

    private fun playAudio(name: String, isBgm: Boolean) {
        worker.execute {
            runCatching {
                val resource = findAsset(name)
                val bytes = readAsset(resource, MAX_AUDIO_BYTES)
                YurisAssetDecoder().decode(resource.fileName, bytes) as? YurisDecodedAsset.Audio
                    ?: throw IOException("Ресурс не является OGG/OGA: " + name)
            }.onSuccess { asset ->
                mainHandler.post {
                    runCatching {
                        val source = AndroidYurisAudioDataSource(asset)
                        val player = MediaPlayer()
                        player.isLooping = isBgm
                        player.setDataSource(source)
                        player.setOnPreparedListener { media ->
                            runCatching { media.start() }
                        }
                        player.setOnCompletionListener { media ->
                            if (!isBgm) {
                                media.release()
                                effectPlayers.remove(media)
                            }
                        }
                        player.setOnErrorListener { media, _, _ ->
                            media.release()
                            effectPlayers.remove(media)
                            true
                        }
                        if (isBgm) {
                            bgmPlayer?.release()
                            bgmPlayer = player
                        } else effectPlayers += player
                        audioSources += source
                        player.prepareAsync()
                    }.onFailure { failure ->
                        uiState.value = uiState.value.copy(status = "Аудио недоступно: " + (failure.message ?: "ошибка"))
                    }
                }
            }.onFailure { failure ->
                mainHandler.post {
                    uiState.value = uiState.value.copy(status = "Аудио пропущено: " + (failure.message ?: "ошибка"))
                }
            }
        }
    }

    private fun stopAudio() {
        runCatching { bgmPlayer?.stop() }
        bgmPlayer?.release()
        bgmPlayer = null
        effectPlayers.toList().forEach { player -> runCatching { player.stop() }; player.release() }
        effectPlayers.clear()
        audioSources.clear()
    }

    private fun saveGame(slot: String, resumeAfterSave: Boolean = false) {
        val current = runtime ?: return
        val store = saveStore ?: return
        worker.execute {
            runCatching { store.save(slot, current.snapshot()) }
                .onSuccess {
                    mainHandler.post {
                        uiState.value = uiState.value.copy(status = "Сохранение «" + slot + "» записано.")
                        if (resumeAfterSave) continueExecution()
                    }
                }
                .onFailure { failure ->
                    mainHandler.post { uiState.value = uiState.value.copy(status = "Ошибка сохранения: " + (failure.message ?: "ошибка")) }
                }
        }
    }

    private fun loadGame(slot: String) {
        val current = runtime ?: return
        val store = saveStore ?: return
        worker.execute {
            runCatching {
                val snapshot = store.load(slot) ?: throw IOException("Слот сохранения пуст.")
                current.restore(snapshot)
            }.onSuccess {
                mainHandler.post {
                    uiState.value = uiState.value.copy(status = "Сохранение загружено.", finished = false)
                    continueExecution()
                }
            }.onFailure { failure ->
                mainHandler.post { uiState.value = uiState.value.copy(status = "Ошибка загрузки: " + (failure.message ?: "ошибка")) }
            }
        }
    }

    private fun copyDiagnostics() {
        val logText = diagnostics.render().ifBlank {
            uiState.value.diagnosticLog.ifBlank { "Диагностический отчёт пока пуст." }
        }
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("YU-RIS diagnostics", logText))
        Toast.makeText(this, "Диагностический лог скопирован", Toast.LENGTH_SHORT).show()
    }

    private fun findAsset(rawName: String): YurisMountedResource {
        val name = rawName.replace('\\', '/').trimStart('/')
        val segments = name.split('/').filter { it.isNotEmpty() && it != "." }
        if (name.isBlank() || segments.isEmpty() || segments.any { it == ".." }) {
            throw IOException("Недопустимый путь ресурса YU-RIS.")
        }
        val key = segments.joinToString("/").lowercase(Locale.ROOT)
        return assetResources[key] ?: throw IOException("Файл ресурса не найден: " + rawName)
    }

    private fun readAsset(resource: YurisMountedResource, limit: Long): ByteArray {
        if (resource.sizeBytes < 4L || resource.sizeBytes > limit) {
            throw IOException("Размер ресурса выходит за пределы бюджета.")
        }
        return resource.readBytes(limit)
    }

    override fun onPause() {
        bgmPlayer?.let { runCatching { it.pause() } }
        effectPlayers.forEach { runCatching { it.pause() } }
        super.onPause()
    }

    override fun onDestroy() {
        stopAudio()
        if (::worker.isInitialized) worker.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_GAME_ID = "io.github.helterfall.ramen.extra.GAME_ID"
        private const val GLOBAL_SCOPE = 1
        private const val SYSTEM_SCOPE = 0
        private const val SYSTEM_SCOPE_EXTENSION = 0
        private const val MAX_PROJECT_SCRIPTS = 4_096
        private const val MAX_HISTORY_ENTRIES = 500
        private const val MAX_ARCHIVES = 24
        private const val MAX_RESOURCE_DEPTH = 10
        private const val MAX_RESOURCE_FILES = 30_000
        private const val MAX_METADATA_BYTES = 32L * 1024L * 1024L
        private const val MAX_SCRIPT_BYTES = 64L * 1024L * 1024L
        private const val MAX_IMAGE_BYTES = 48L * 1024L * 1024L
        private const val MAX_AUDIO_BYTES = 64L * 1024L * 1024L
        private const val MAX_IMAGE_PIXELS = 16L * 1024L * 1024L
        private const val MAX_STEPS_PER_TICK = 20_000
        private const val MAX_RUNTIME_DELAY = 60_000L
    }
}

@Composable
private fun YurisPlayerScreen(
    title: String,
    state: YurisPlayerUiState,
    onContinue: () -> Unit,
    onSave: () -> Unit,
    onLoad: () -> Unit,
    onMenuChoice: (YurisMenuOption) -> Unit,
    onToggleHistory: (Boolean) -> Unit,
    onExit: () -> Unit,
    onCopyDiagnostics: () -> Unit
) {
    BackHandler(onBack = {
        if (state.showHistory) onToggleHistory(false) else onExit()
    })
    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF101216)) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().background(Color(0xFF1A1E25)).padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, color = Color(0xFFF4F1EA), fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(state.status, color = Color(0xFFA8ADB7), fontSize = 11.sp)
                }
                TextButton(onClick = { onToggleHistory(true) }) { Text("История") }
                OutlinedButton(onClick = onSave) { Text("Сохранить") }
                OutlinedButton(onClick = onLoad) { Text("Загрузить") }
                OutlinedButton(onClick = onExit) { Text("Выход") }
            }
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                state.layers.values.sortedBy { it.z }.forEach { layer ->
                    val imageModifier = Modifier
                        .offset(x = layer.x.dp, y = layer.y.dp)
                        .zIndex(layer.z.toFloat())
                        .graphicsLayer {
                            alpha = (layer.opacity.coerceIn(0, 256) *
                                layer.transitionAlpha.coerceIn(0, 256)) / (256f * 256f)
                            rotationZ = layer.rotationDegrees.toFloat()
                        }
                        .then(
                            if (layer.width != null && layer.height != null) {
                                Modifier.size(layer.width.dp, layer.height.dp)
                            } else Modifier.fillMaxSize()
                        )
                    Image(
                        bitmap = layer.bitmap.asImageBitmap(),
                        contentDescription = null,
                        modifier = imageModifier,
                        contentScale = ContentScale.Fit
                    )
                }
                state.flashColor?.let { color ->
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color(color)),
                        contentAlignment = Alignment.Center
                    ) {}
                }
                if (state.choices.isNotEmpty()) {
                    Column(
                        modifier = Modifier.align(Alignment.Center)
                            .fillMaxWidth(0.82f)
                            .background(Color(0xF21A1E25), RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.choices.forEach { option ->
                            if (option.separator) {
                                Spacer(
                                    modifier = Modifier.fillMaxWidth()
                                        .height(1.dp)
                                        .background(Color(0xFF606775))
                                )
                            } else {
                                Button(
                                    onClick = { onMenuChoice(option) },
                                    enabled = option.enabled,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        (if (option.checked) "✓ " else "") + option.label,
                                        color = Color(0xFFF4F1EA)
                                    )
                                }
                            }
                        }
                    }
                }
                if (state.error != null) {
                    Column(
                        modifier = Modifier.align(Alignment.Center)
                            .fillMaxWidth(0.96f)
                            .heightIn(max = 560.dp)
                            .background(Color(0xF21A1E25), RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(state.status, color = Color(0xFFF2B766), fontWeight = FontWeight.Bold)
                        Text(
                            "Возникла ошибка. Скопируйте диагностический лог, чтобы посмотреть подробности.",
                            color = Color(0xFFF4F1EA),
                            fontSize = 14.sp
                        )
                        Button(onClick = onCopyDiagnostics, modifier = Modifier.fillMaxWidth()) {
                            Text("Скопировать диагностический лог")
                        }
                    }
                } else if (state.message.isNotEmpty()) {
                    Column(
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color(0xE6101216))
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.speaker?.let { Text(it, color = Color(0xFFF2B766), fontWeight = FontWeight.Bold) }
                        Text(state.message, color = Color(0xFFF4F1EA), fontSize = 18.sp)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().background(Color(0xFF1A1E25)).padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (state.finished) "Конец сценария" else state.status,
                    color = Color(0xFFA8ADB7),
                    modifier = Modifier.weight(1f),
                    fontSize = 12.sp
                )
                Button(
                    onClick = onContinue,
                    enabled = state.waitingForInput && state.choices.isEmpty() && !state.finished && state.error == null
                ) {
                    Text("Далее")
                }
            }
        }
    }
    if (state.showHistory) {
        AlertDialog(
            onDismissRequest = { onToggleHistory(false) },
            title = { Text("История диалогов") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (state.history.isEmpty()) {
                        Text("В этой сессии ещё нет реплик.")
                    } else {
                        state.history.forEach { entry ->
                            Text(entry, color = Color(0xFFE8EAF0))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onToggleHistory(false) }) { Text("Закрыть") }
            }
        )
    }
}
