package io.github.helterfall.ramen.runtime.kirikiri

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.MotionEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import io.github.helterfall.ramen.library.GameRecord
import io.github.helterfall.ramen.library.GameStorage
import io.github.helterfall.ramen.library.LibraryRepository
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Locale
import kotlin.concurrent.thread

/**
 * First native KiriKiri player host.
 *
 * It resolves the existing library directory without copying, mounts the read-only game:
 * media, optionally mounts the first XP3 archive through the Kotlin parser/JNI bridge,
 * and executes a startup TJS script. Android Surface is used for the initial image/text
 * presentation; this is not yet the complete KAG3 draw-device and input implementation.
 */
class KirikiriPlayerActivity : ComponentActivity(), SurfaceHolder.Callback {
    private var runtime: KirikiriNativeRuntime? = null
    private var archiveProvider: KirikiriXp3ContentSource? = null
    private var surfaceView: SurfaceView? = null
    private var statusView: TextView? = null
    private var copyDiagnosticsButton: Button? = null
    private val diagnosticLog = StringBuilder()
    @Volatile private var startRequested = false
    @Volatile private var destroyed = false
    private var startupThread: Thread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        window.decorView.keepScreenOn = true

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        val renderSurface = SurfaceView(this).also { view ->
            view.holder.addCallback(this)
            view.setOnTouchListener { target, event ->
                val player = runtime
                if (player != null && !destroyed) {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_MOVE -> {
                            for (index in 0 until event.pointerCount) {
                                player.dispatchTouchFromView(
                                    MotionEvent.ACTION_MOVE,
                                    event.getX(index),
                                    event.getY(index),
                                    event.getPointerId(index),
                                    target.width,
                                    target.height
                                )
                            }
                        }
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN,
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP,
                        MotionEvent.ACTION_CANCEL -> {
                            if (event.pointerCount > 0) {
                                val index = event.actionIndex.coerceIn(0, event.pointerCount - 1)
                                player.dispatchTouchFromView(
                                    event.actionMasked,
                                    event.getX(index),
                                    event.getY(index),
                                    event.getPointerId(index),
                                    target.width,
                                    target.height
                                )
                            }
                        }
                    }
                }
                true
            }
            surfaceView = view
        }
        root.addView(
            renderSurface,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        val status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            setBackgroundColor(0x99000000.toInt())
            setPadding(16, 10, 16, 10)
            gravity = Gravity.START
            text = "Подготовка KiriKiri Android host…"
        }
        statusView = status
        root.addView(
            status,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )
        val copyDiagnostics = Button(this).apply {
            text = "Скопировать диагностический лог"
            visibility = android.view.View.GONE
            setOnClickListener { copyDiagnosticsLog() }
        }
        copyDiagnosticsButton = copyDiagnostics
        root.addView(
            copyDiagnostics,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = (24 * resources.displayMetrics.density).toInt()
            }
        )
        setContentView(root)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (startRequested || destroyed) return
        startRequested = true
        val surface = holder.surface
        startupThread = thread(name = "Ramen-KiriKiri-startup") {
            startGame(surface)
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) = Unit

    private fun startGame(surface: Surface) {
        var localRuntime: KirikiriNativeRuntime? = null
        var localProvider: KirikiriXp3ContentSource? = null
        try {
            val game = resolveGameRecord()
            val gameRoot = GameStorage.resolveGameDirectory(this, game)
            updateStatus("Игра: ${game.title}\nИсточник: ${gameRoot.name}")

            localRuntime = KirikiriNativeRuntime()
            runtime = localRuntime
            localRuntime.attachSurface(surface)
            localRuntime.mountGameDirectory(gameRoot)

            val archive = findCandidateXp3(gameRoot)
            val archiveStartup = if (archive != null) {
                updateStatus("Читаю XP3: ${archive.name}")
                val provider = KirikiriXp3ContentSource.openFile(archive)
                localProvider = provider
                archiveProvider = provider
                localRuntime.mountXp3Provider(provider)
                findStartupEntry(provider.listEntryNames())
            } else null

            when {
                archiveStartup != null -> {
                    val storage = "xp3://runtime/game.xp3>${archiveStartup}"
                    updateStatus("Запускаю TJS из XP3:\n$archiveStartup")
                    localRuntime.execute(
                        """Scripts.execStorage("${escapeTjsString(storage)}");""",
                        "ramen://kirikiri-xp3-bootstrap.tjs"
                    )
                }
                else -> {
                    val startup = findStandaloneStartup(gameRoot)
                    if (startup != null) {
                        val relative = startup.relativeTo(gameRoot).invariantSeparatorsPath
                        val storage = "game://active/$relative"
                        updateStatus("Запускаю TJS из каталога игры:\n$relative")
                        localRuntime.execute(
                            """Scripts.execStorage("${escapeTjsString(storage)}");""",
                            "ramen://kirikiri-directory-bootstrap.tjs"
                        )
                    } else {
                        updateStatus("Каталог подключён напрямую. Startup TJS не найден.")
                    }
                }
            }

            if (destroyed || !surface.isValid) return
            val image = findFirstTlg(gameRoot, localProvider)
            if (image != null) {
                val decoded = localRuntime.decodeTlg(image)
                localRuntime.present(surface, decoded)
                updateStatus("KiriKiri TJS запущен. На Surface показан первый TLG-ресурс.")
            } else {
                localRuntime.drawText(
                    surface = surface,
                    text = "KiriKiri Android host\n${game.title}\nTJS startup выполнен",
                    textSizePx = 30f,
                    colorArgb = Color.WHITE,
                    maxWidthPx = 1280
                )
                updateStatus("TJS startup выполнен; подходящий TLG-ресурс не найден.")
            }
        } catch (failure: Throwable) {
            showStartupFailure(failure)
        }
    }

    private fun resolveGameRecord(): GameRecord {
        val gameId = intent.getStringExtra(EXTRA_GAME_ID)
            ?: throw IllegalArgumentException("Не передан идентификатор игры.")
        return LibraryRepository(this).load().firstOrNull { it.id == gameId }
            ?: throw IllegalStateException("Игра больше не присутствует в библиотеке.")
    }

    private fun findCandidateXp3(root: File): File? =
        root.walkTopDown()
            .maxDepth(3)
            .filter { it.isFile && it.extension.equals("xp3", ignoreCase = true) }
            .sortedWith(
                compareBy<File> { if (it.name.equals("data.xp3", true)) 0 else 1 }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
            .firstOrNull()

    private fun findStartupEntry(entries: Array<String>): String? {
        val normalized = entries.map { it.replace('\\', '/') }
        val candidates = listOf(
            "startup.tjs",
            "data/startup.tjs",
            "system/startup.tjs",
            "default.tjs"
        )
        return candidates.firstNotNullOfOrNull { wanted ->
            normalized.firstOrNull { it.equals(wanted, ignoreCase = true) }
        } ?: normalized.firstOrNull {
            it.substringAfterLast('/').equals("startup.tjs", ignoreCase = true)
        }
    }

    private fun findStandaloneStartup(root: File): File? {
        val candidates = listOf(
            File(root, "startup.tjs"),
            File(root, "data/startup.tjs"),
            File(root, "system/startup.tjs"),
            File(root, "default.tjs")
        )
        return candidates.firstOrNull { it.isFile }
            ?: root.walkTopDown()
                .maxDepth(3)
                .firstOrNull { it.isFile && it.name.equals("startup.tjs", ignoreCase = true) }
    }

    private fun findFirstTlg(
        root: File,
        provider: KirikiriXp3ContentSource?
    ): ByteArray? {
        val standalone = root.walkTopDown()
            .maxDepth(4)
            .firstOrNull { it.isFile && it.extension.equals("tlg", ignoreCase = true) }
        if (standalone != null && standalone.length() in 11..(64L * 1024L * 1024L)) {
            return standalone.readBytes()
        }

        val archiveEntry = provider?.listEntryNames()
            ?.firstOrNull { it.substringAfterLast('.', "").equals("tlg", ignoreCase = true) }
        return archiveEntry?.let { provider?.readEntryBytes(it) }
    }

    private fun escapeTjsString(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")

    private fun updateStatus(message: String) {
        synchronized(diagnosticLog) {
            diagnosticLog.append(System.currentTimeMillis())
                .append("  ").append(message).append('\n')
            trimDiagnosticLogLocked()
        }
        if (destroyed) return
        runOnUiThread {
            statusView?.text = message
        }
    }

    private fun showStartupFailure(failure: Throwable) {
        val stackTrace = StringWriter().also { writer ->
            failure.printStackTrace(PrintWriter(writer))
        }.toString()
        synchronized(diagnosticLog) {
            diagnosticLog.append("STARTUP FAILURE\n")
                .append(stackTrace).append('\n')
            trimDiagnosticLogLocked()
        }
        if (destroyed) return
        runOnUiThread {
            statusView?.text = "Не удалось запустить KiriKiri."
            copyDiagnosticsButton?.visibility = android.view.View.VISIBLE
        }
    }

    private fun trimDiagnosticLogLocked() {
        if (diagnosticLog.length > MAX_DIAGNOSTIC_LOG_CHARS) {
            diagnosticLog.delete(0, diagnosticLog.length - MAX_DIAGNOSTIC_LOG_CHARS)
        }
    }

    private fun copyDiagnosticsLog() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val log = synchronized(diagnosticLog) { diagnosticLog.toString() }
        clipboard.setPrimaryClip(ClipData.newPlainText("KiriKiri diagnostics", log))
        Toast.makeText(this, "Диагностический лог скопирован.", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        destroyed = true
        startupThread?.interrupt()
        runtime?.close()
        runtime = null
        archiveProvider?.close()
        archiveProvider = null
        surfaceView?.holder?.removeCallback(this)
        super.onDestroy()
    }

    companion object {
        private const val MAX_DIAGNOSTIC_LOG_CHARS = 64 * 1024
        const val EXTRA_GAME_ID = "io.github.helterfall.ramen.kirikiri.GAME_ID"
    }
}
