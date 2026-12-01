package io.github.helterfall.ramen.nscripter

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

class NscripterPlayerActivity : ComponentActivity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val startupExecutor = Executors.newSingleThreadExecutor()
    private var vm: NscripterVirtualMachine? = null
    private var resources: NscripterResourceRepository? = null
    private var audioPlayer: NscripterAudioPlayer? = null
    private var scene by mutableStateOf(NscripterSceneState())
    private var screenWidth by mutableStateOf(640)
    private var screenHeight by mutableStateOf(480)
    private var loading by mutableStateOf(true)
    private var ended by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var timedWait by mutableStateOf<Int?>(null)
    private var timedWaitToken by mutableStateOf(0)
    private var transitionDuration by mutableStateOf(0)
    private var menuVisible by mutableStateOf(false)
    private var traceRecorder: NscripterSceneTraceIO? = null
    private var activeGameId: String? = null
    private var traceRecording by mutableStateOf(false)
    private var tracePanelVisible by mutableStateOf(false)
    private var scriptInstructionCount = 0
    private var scriptLabelCount = 0

    private val traceExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/x-ndjson")
    ) { uri ->
        if (uri != null) exportTrace(uri)
    }

    private fun exportTrace(destination: Uri) {
        try {
            val recorder = traceRecorder ?: throw IOException("NScripter trace recorder is unavailable.")
            val output = contentResolver.openOutputStream(destination)
                ?: throw IOException("Android did not provide an output stream for the trace.")
            output.use { recorder.writeTraceTo(it) }
            android.widget.Toast.makeText(
                this,
                "Трасса NScripter сохранена как ramen_scene_trace.jsonl.",
                android.widget.Toast.LENGTH_LONG
            ).show()
        } catch (failure: Exception) {
            traceRecorder?.recordException("trace_export_failure", failure)
            android.widget.Toast.makeText(
                this,
                "Не удалось экспортировать трассу: " + (failure.message ?: "ошибка файла."),
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            // Consume Back while a game is active so the platform/engine
            // default Japanese system menu can never steal this input.
            BackHandler(enabled = !loading && !ended) {
                requestSystemMenu(fromRightClick = false)
            }
            androidx.compose.material3.MaterialTheme {
                NscripterPlayerScreen(
                    scene = scene,
                    resources = resources,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    timedWaitMillis = timedWait,
                    timerToken = timedWaitToken,
                    transitionDurationMillis = transitionDuration,
                    canOpenSystemMenu = vm?.canHandleRightClick() == true,
                    onRequestSystemMenu = { requestSystemMenu(fromRightClick = true) },
                    isLoading = loading,
                    isEnded = ended,
                    errorMessage = error,
                    onTap = {
                        traceRecorder?.recordTrace(
                            "android_input",
                            mapOf("type" to "tap", "scene" to scene.toTraceSnapshot())
                        )
                        if (vm?.acceptTap() == true) {
                            timedWait = null
                            timedWaitToken++
                            advance()
                        }
                    },
                    onButton = {
                        traceRecorder?.recordTrace("android_input", mapOf("type" to "button", "number" to it))
                        vm?.acceptButton(it)
                        advance()
                    },
                    onTextButton = {
                        traceRecorder?.recordTrace("android_input", mapOf("type" to "text_button", "number" to it))
                        vm?.acceptButton(it)
                        advance()
                    },
                    onWheel = {
                        traceRecorder?.recordTrace("android_input", mapOf("type" to "wheel", "direction" to it))
                        vm?.acceptButton(it)
                        advance()
                    },
                    onChoice = {
                        traceRecorder?.recordTrace("android_input", mapOf("type" to "choice", "index" to it))
                        vm?.acceptChoice(it)
                        advance()
                    },
                    onMenu = { action ->
                        traceRecorder?.recordTrace(
                            "android_input",
                            mapOf("type" to "rmenu_selection", "action" to action)
                        )
                        val handled = vm?.performMenuAction(action) == true
                        if (action.equals("rmenu", ignoreCase = true) && handled) {
                            menuVisible = true
                        } else if (handled) {
                            menuVisible = false
                            advance()
                        }
                        // Keep an unavailable action's menu open so another
                        // item can be selected instead of falling through.
                    },
                    menuVisible = menuVisible,
                    onToggleMenu = { menuVisible = !menuVisible },
                    onTimedWaitComplete = {
                        traceRecorder?.recordTrace(
                            "android_input",
                            mapOf("type" to "timed_wait_complete", "scene" to scene.toTraceSnapshot())
                        )
                        vm?.completeTimedWait()
                        timedWait = null
                        timedWaitToken++
                        transitionDuration = 0
                        advance()
                    },
                    traceRecording = traceRecording,
                    tracePanelVisible = tracePanelVisible,
                    onTracePanelToggle = {
                        tracePanelVisible = !tracePanelVisible
                    },
                    onTraceRecordingChanged = { recording ->
                        val recorder = traceRecorder
                        if (recording) {
                            val started = recorder?.startTraceRecording(
                                mapOf(
                                    "engine" to "NScripter",
                                    "gameId" to activeGameId,
                                    "sdk" to android.os.Build.VERSION.SDK_INT,
                                    "screenWidth" to screenWidth,
                                    "screenHeight" to screenHeight,
                                    "instructionCount" to scriptInstructionCount,
                                    "labelCount" to scriptLabelCount
                                )
                            ) == true
                            if (started) traceRecording = true
                        } else {
                            recorder?.stopTraceRecording(mapOf("source" to "player_controls"))
                            traceRecording = recorder?.isTraceRecording == true
                        }
                    },
                    onExportTrace = {
                        traceRecorder?.recordTrace(
                            "trace_export_requested",
                            mapOf("scene" to scene.toTraceSnapshot())
                        )
                        traceExportLauncher.launch("ramen_scene_trace.jsonl")
                    }
                )
            }
        }

        val gameId = intent.getStringExtra(EXTRA_GAME_ID)
        if (gameId.isNullOrBlank()) {
            fail("Не передан идентификатор игры.")
            return
        }
        if (gameId.any { it.isISOControl() || it == '/' || it == '\\' }) {
            fail("Некорректный идентификатор игры.")
            return
        }
        activeGameId = gameId
        traceRecorder = NscripterSceneTraceIO(
            File(filesDir, "diagnostics/nscripter/$gameId")
        )
        traceRecorder?.recordTrace(
            "session_created",
            mapOf(
                "gameId" to gameId,
                "sdk" to android.os.Build.VERSION.SDK_INT,
                "manufacturer" to android.os.Build.MANUFACTURER,
                "model" to android.os.Build.MODEL
            )
        )
        startupExecutor.execute {
            try {
                val directory = resolveGameDirectory(gameId)
                val decoder = NscripterScriptDecoder()
                val sources = decoder.loadScripts(directory).ifEmpty {
                    loadScriptsFromArchives(directory, decoder)
                }
                if (sources.isEmpty()) throw IOException("Не найден сценарий .utf/.txt/nscript.dat в папке или arc.nsa.")
                val program = NscripterScriptProgram.parse(sources.joinToString("\n") { it.text })
                val resourceRepository = NscripterResourceRepository(
                    directory,
                    File(cacheDir, "nscripter-$gameId")
                )
                val saveStore = FileNscripterSaveStore(File(filesDir, "saves/nscripter/$gameId"))
                val virtualMachine = NscripterVirtualMachine(program, saveStore, traceRecorder)
                val audio = NscripterAudioPlayer(this, resourceRepository)
                mainHandler.post {
                    if (isFinishing || isDestroyed) {
                        resourceRepository.close()
                        audio.close()
                    } else {
                        resources = resourceRepository
                        screenWidth = program.screenWidth
                        screenHeight = program.screenHeight
                        scriptInstructionCount = program.instructions.size
                        scriptLabelCount = program.labels.size
                        vm = virtualMachine
                        audioPlayer = audio
                        loading = false
                        menuVisible = false
                        traceRecorder?.recordTrace(
                            "script_loaded",
                            mapOf(
                                "instructionCount" to program.instructions.size,
                                "labelCount" to program.labels.size,
                                "screenWidth" to program.screenWidth,
                                "screenHeight" to program.screenHeight,
                                "sourceFiles" to sources.map {
                                    mapOf("path" to it.relativePath, "encoding" to it.encoding, "mode" to it.mode)
                                }
                            )
                        )
                        advance()
                    }
                }
            } catch (exception: Exception) {
                fail(exception.message ?: "Не удалось запустить NScripter.")
            }
        }
    }

    private fun loadScriptsFromArchives(
        directory: File,
        decoder: NscripterScriptDecoder
    ): List<NscripterScriptSource> {
        val archives = directory.listFiles().orEmpty()
            .filter { it.isFile && it.extension.equals("nsa", true) }
            .sortedWith(compareBy<File> { if (it.name.equals("arc.nsa", true)) 0 else 1 }.thenBy { it.name })
        val reader = NscripterArchiveReader()
        for (archive in archives) {
            val index = reader.readIndex(archive)
            val candidates = index.entries.filter { entry ->
                entry.name.substringAfterLast('/').lowercase().let { name ->
                    name == "0.utf" || name == "00.utf" || name == "0.txt" ||
                        name == "00.txt" || name == "nscript.dat" ||
                        Regex("^(?:[1-9]|[1-9][0-9])\\.utf$").matches(name) ||
                        Regex("^(?:[1-9]|[1-9][0-9])\\.txt$").matches(name)
                }
            }.sortedWith(compareBy<NscripterArchiveEntry> {
                when (it.name.substringAfterLast('/').lowercase()) {
                    "0.utf" -> 0
                    "00.utf" -> 1
                    "0.txt" -> 2
                    "00.txt" -> 3
                    "nscript.dat" -> 4
                    else -> 5 + (it.name.substringAfterLast('/').substringBefore('.').toIntOrNull() ?: 99)
                }
            })
            if (candidates.isEmpty()) continue
            val entryFiles = candidates.map { entry ->
                val bytes = reader.readEntry(archive, entry)
                val decoded = decoder.decodeScriptBytes(entry.name, bytes)
                NscripterScriptSource(
                    relativePath = archive.name + "/" + entry.name,
                    text = decoded.text,
                    encoding = decoded.encoding,
                    mode = decoded.mode
                )
            }
            return entryFiles
        }
        return emptyList()
    }

    private fun advance() {
        if (loading || ended) return
        val engine = vm ?: return
        timedWait = null
        try {
            val yield = engine.resume()
            traceRecorder?.recordTrace(
                "vm_yield",
                linkedMapOf(
                    "yieldType" to yield.javaClass.simpleName,
                    "timedWaitMillis" to (yield as? NscripterVmYield.TimedWait)?.milliseconds,
                    "effectDurationMillis" to (yield as? NscripterVmYield.Frame)?.effectDurationMillis,
                    "effectType" to (yield as? NscripterVmYield.Frame)?.effectType,
                    "scene" to yield.sceneForTrace().toTraceSnapshot(),
                    "execution" to engine.traceExecutionSnapshot()
                )
            )
            when (yield) {
                is NscripterVmYield.Frame -> {
                    transitionDuration = yield.effectDurationMillis
                    scene = yield.scene
                    applyAudioActions(engine)
                    if (yield.effectDurationMillis > 0) {
                        timedWait = yield.effectDurationMillis
                        timedWaitToken++
                    } else {
                        mainHandler.postDelayed({ advance() }, 24L)
                    }
                }
                is NscripterVmYield.Dialogue -> {
                    transitionDuration = 0
                    scene = yield.scene
                    applyAudioActions(engine)
                }
                is NscripterVmYield.TimedWait -> {
                    transitionDuration = 0
                    scene = yield.scene
                    timedWait = yield.milliseconds
                    timedWaitToken++
                    applyAudioActions(engine)
                }
                is NscripterVmYield.ButtonWait -> {
                    transitionDuration = 0
                    scene = yield.scene
                    applyAudioActions(engine)
                }
                is NscripterVmYield.ChoiceWait -> {
                    transitionDuration = 0
                    scene = yield.scene
                    applyAudioActions(engine)
                }
                is NscripterVmYield.Finished -> {
                    transitionDuration = 0
                    scene = yield.scene
                    ended = true
                    applyAudioActions(engine)
                }
            }
            title = scene.caption
        } catch (exception: Exception) {
            traceRecorder?.recordException(
                "vm_execution_failure",
                exception,
                mapOf("scene" to scene.toTraceSnapshot())
            )
            error = exception.message ?: "Ошибка выполнения сценария."
            loading = false
        }
    }

    /**
     * Back, right-click and a two-finger tap are NScripter's system-menu
     * gesture. rmenu is a visible menu definition; rgosub is a script
     * callback for right-click; textgosub remains the text click-wait hook.
     * Do not conflate those three routes.
     */
    private fun requestSystemMenu(fromRightClick: Boolean) {
        traceRecorder?.recordTrace(
            "android_input",
            mapOf(
                "type" to if (fromRightClick) "right_click_or_two_finger" else "back",
                "menuVisible" to menuVisible,
                "scene" to scene.toTraceSnapshot(),
                "execution" to engine.traceExecutionSnapshot()
            )
        )
        if (menuVisible) {
            menuVisible = false
            return
        }
        val engine = vm ?: return
        // Android BACK is mapped to NScripter's right-click input. During a
        // button wait ONScripter reports -1, regardless of rmode/roff.
        if (engine.acceptRightClickButtonInput()) {
            timedWait = null
            timedWaitToken++
            advance()
            return
        }
        // Mouse/right-click and two-finger gestures obey rmode/roff. Android
        // BACK remains an explicit navigation gesture and is never delegated
        // to the platform's default Japanese system menu.
        if (fromRightClick && !engine.isRightClickEnabled()) return

        when {
            // rgosub is the script's explicit right-click handler and takes
            // precedence over the native rmenu list.
            engine.invokeRightClickGosub() -> continueAfterMenuCallback()
            scene.menu.isNotEmpty() -> menuVisible = true
            // Some games implement their pause menu in textgosub only.
            engine.invokeTextGosub() -> continueAfterMenuCallback()
            else -> {
                // No default ONScripter menu on Android: erase the text window
                // as the native engine does when no custom menu is available.
                engine.performMenuAction("windowerase")
                continueAfterMenuCallback()
            }
        }
    }

    private fun NscripterVmYield.sceneForTrace(): NscripterSceneState = when (this) {
        is NscripterVmYield.Frame -> scene
        is NscripterVmYield.Dialogue -> scene
        is NscripterVmYield.TimedWait -> scene
        is NscripterVmYield.ButtonWait -> scene
        is NscripterVmYield.ChoiceWait -> scene
        is NscripterVmYield.Finished -> scene
    }

    private fun applyAudioActions(engine: NscripterVirtualMachine) {
        val actions = engine.takeAudioActions()
        if (actions.isEmpty()) return
        traceRecorder?.recordTrace(
            "audio_actions",
            mapOf(
                "actions" to actions.map {
                    mapOf(
                        "channel" to it.channel,
                        "fileName" to it.fileName,
                        "loop" to it.loop,
                        "stop" to it.stop,
                        "volumePercent" to it.volumePercent
                    )
                }
            )
        )
        audioPlayer?.apply(actions)
    }

    private fun continueAfterMenuCallback() {
        timedWait = null
        timedWaitToken++
        transitionDuration = 0
        menuVisible = false
        advance()
    }

    private fun resolveGameDirectory(gameId: String): File {
        if (gameId.any { it.isISOControl() || it == '/' || it == '\\' }) {
            throw IOException("Некорректный идентификатор игры.")
        }
        val root = File(filesDir, "games").canonicalFile
        val candidate = File(root, gameId).canonicalFile
        if (!candidate.toPath().startsWith(root.toPath()) || !candidate.isDirectory) {
            throw IOException("Папка игры отсутствует в библиотеке.")
        }
        return candidate
    }

    private fun fail(message: String) {
        traceRecorder?.recordTrace("startup_failure", mapOf("message" to message))
        mainHandler.post {
            loading = false
            error = message
        }
    }

    override fun onPause() {
        traceRecorder?.recordTrace(
            "android_lifecycle_pause",
            mapOf("scene" to scene.toTraceSnapshot())
        )
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        traceRecorder?.recordTrace(
            "android_lifecycle_resume",
            mapOf("scene" to scene.toTraceSnapshot())
        )
    }

    override fun onDestroy() {
        startupExecutor.shutdownNow()
        mainHandler.removeCallbacksAndMessages(null)
        traceRecorder?.let { recorder ->
            recorder.recordTrace("android_lifecycle_destroy", mapOf("scene" to scene.toTraceSnapshot()))
            if (recorder.isTraceRecording) {
                recorder.stopTraceRecording(mapOf("source" to "activity_destroy"))
            }
            recorder.shutdownAfterPendingWrites()
        }
        audioPlayer?.close()
        resources?.close()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_GAME_ID = "io.github.helterfall.ramen.extra.NSCRIPTER_GAME_ID"
    }
}
