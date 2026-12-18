package io.github.helterfall.ramen.runtime.kirikiri

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.Surface
import io.github.helterfall.ramen.library.GameRecord
import io.github.helterfall.ramen.library.GameStorage
import java.io.File
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Minimal Android host for the upstream KiriKiriZ TJS2 VM and TLG5/6 decoder.
 *
 * The current native build intentionally does not include the full TVP/KAG platform layer.
 * It can execute plain TJS2 scripts, load script text through an XP3 provider, decode TLG
 * images, present decoded pixels to an Android Surface, and play a short PCM test tone.
 */
class KirikiriNativeRuntime : Closeable {
    private var handle: Long = nativeCreate()
    @Volatile
    private var attachedSurface: Surface? = null
    private val tjsWindows = ConcurrentHashMap<Long, KirikiriTvpWindow>()
    private val tjsLayers = ConcurrentHashMap<Long, KirikiriTvpLayer>()
    private val tjsLayerWindows = ConcurrentHashMap<Long, Long>()
    private val nextTjsPlatformHandle = AtomicLong(1L)
    @Volatile private var activeTjsWindowId: Long = 0L
    @Volatile private var nativeTjsWindowWidth: Int = 0
    @Volatile private var nativeTjsWindowHeight: Int = 0

    val version: String
        get() = nativeVersion()

    init {
        check(handle != 0L) { "Could not initialize the KiriKiri native runtime." }
    }

    fun execute(source: String, sourceName: String = "ramen://script") {
        ensureOpen()
        nativeExecute(handle, source, sourceName)
    }

    /**
     * Executes a script extracted by [KirikiriXp3ContentSource].
     * JNI calls the provider's readEntryText(String) method; XP3 parsing remains in Kotlin.
     */
    fun executeXp3Entry(
        provider: KirikiriXp3ContentSource,
        entryName: String,
        sourceName: String = entryName
    ) {
        ensureOpen()
        nativeExecuteXp3Entry(handle, provider, entryName, sourceName)
    }

    /**
     * Mounts a Kotlin XP3/SAF provider as a native TVP storage archive.
     * Scripts.execStorage can then use paths such as:
     * xp3://runtime/game.xp3>scenario/startup.tjs
     */
    fun mountXp3Provider(
        provider: KirikiriXp3ContentSource,
        archiveStorageName: String = "xp3://runtime/game.xp3"
    ) {
        ensureOpen()
        require(archiveStorageName.startsWith("xp3://", ignoreCase = true)) {
            "The XP3 storage name must use the xp3:// media."
        }
        nativeMountXp3Provider(handle, provider, archiveStorageName)
    }

    /** Removes the mounted archive after flushing TVP's archive-object cache. */
    fun unmountXp3Provider() {
        if (handle != 0L) nativeUnmountXp3Provider(handle)
    }

    /**
     * Mounts an existing game folder as a read-only TVP storage media.
     *
     * Resolve external library records with GameStorage.resolveGameDirectory(context, record)
     * before calling this method. The native VFS exposes files below game://active/.
     */
    fun mountGameDirectory(gameDirectory: File) {
        ensureOpen()
        val root = gameDirectory.canonicalFile
        require(root.isDirectory && root.canRead()) {
            "The game directory must be an existing readable folder."
        }
        nativeMountGameDirectory(handle, root.absolutePath)
    }

    fun unmountGameDirectory() {
        if (handle != 0L) nativeUnmountGameDirectory(handle)
    }

    /** Resolves a library record with the app's path and read-only checks, then mounts it. */
    fun mountGame(context: Context, game: GameRecord) {
        mountGameDirectory(GameStorage.resolveGameDirectory(context, game))
    }

    /** Reads any decompressed XP3 entry through the Kotlin parser and JNI callback. */
    fun readXp3Entry(provider: KirikiriXp3ContentSource, entryName: String): ByteArray {
        ensureOpen()
        return nativeReadXp3Entry(provider, entryName)
    }

    /** Decodes a standard upstream KiriKiriZ TLG5/6 image to tightly packed BGRA8888 pixels. */
    fun decodeTlg(encoded: ByteArray): DecodedTlgImage {
        ensureOpen()
        val decoded = nativeDecodeTlg(encoded)
        require(decoded.size >= HEADER_BYTES) { "Native TLG decoder returned a truncated result." }
        val header = ByteBuffer.wrap(decoded, 0, HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        val width = header.int
        val height = header.int
        require(width > 0 && height > 0) { "Native TLG decoder returned invalid dimensions." }
        val expectedBytes = width.toLong() * height.toLong() * 4L
        require(expectedBytes == decoded.size.toLong() - HEADER_BYTES) {
            "Native TLG pixel buffer does not match its dimensions."
        }
        return DecodedTlgImage(width, height, decoded.copyOfRange(HEADER_BYTES, decoded.size))
    }

    /** Attaches the player Surface for native TJS Window/Layer adapter callbacks. */
    fun attachSurface(surface: Surface) {
        ensureOpen()
        require(surface.isValid) { "The Android rendering Surface is not valid." }
        attachedSurface = surface
    }

    /** Called synchronously from the native TJS Layer.drawText adapter. */
    fun renderTextFromTjs(text: String) {
        val target = attachedSurface ?: return
        if (handle == 0L || !target.isValid) return
        drawText(target, text, textSizePx = 28f, maxWidthPx = 1280)
    }

    fun detachSurface() {
        attachedSurface = null
    }

    /**
     * Called from the native TJS Window/Layer compatibility classes. The returned
     * integer is an opaque handle owned by this runtime instance.
     */
    fun dispatchTjsPlatformCommand(
        operation: String,
        windowId: Long,
        layerId: Long,
        a: Int,
        b: Int,
        c: Int,
        d: Int,
        e: Int,
        text: String?,
        bytes: ByteArray?
    ): Long {
        return when (operation) {
            "configure-native-window" -> {
                val width = a
                val height = b
                if (width !in 1..8192 || height !in 1..8192 ||
                    width.toLong() * height.toLong() > 16L * 1024L * 1024L) return 0L
                nativeTjsWindowWidth = width
                nativeTjsWindowHeight = height
                1L
            }
            "destroy-native-window" -> {
                nativeTjsWindowWidth = 0
                nativeTjsWindowHeight = 0
                1L
            }
            "create-window" -> {
                val surface = attachedSurface
                if (surface == null || !surface.isValid) return 0L
                val width = a.coerceIn(1, 8192)
                val height = b.coerceIn(1, 8192)
                if (width.toLong() * height.toLong() > 16L * 1024L * 1024L) return 0L
                val id = nextTjsPlatformHandle.getAndIncrement()
                tjsWindows[id] = KirikiriTvpWindow(this, surface, width, height)
                activeTjsWindowId = id
                id
            }
            "destroy-window" -> {
                tjsWindows.remove(windowId)?.close()
                val expired = tjsLayerWindows.filterValues { it == windowId }.keys
                expired.forEach { layerIdToRemove ->
                    tjsLayerWindows.remove(layerIdToRemove)
                    tjsLayers.remove(layerIdToRemove)
                }
                if (activeTjsWindowId == windowId) activeTjsWindowId = tjsWindows.keys.firstOrNull() ?: 0L
                1L
            }
            "present-frame" -> {
                val surface = attachedSurface ?: return 0L
                val pixels = bytes ?: return 0L
                val width = a
                val height = b
                if (!surface.isValid || width !in 1..8192 || height !in 1..8192 ||
                    width.toLong() * height.toLong() > 16L * 1024L * 1024L ||
                    pixels.size.toLong() != width.toLong() * height.toLong() * 4L) return 0L
                nativePresentPixels(surface, width, height, pixels)
                1L
            }
            "create-layer" -> {
                val window = tjsWindows[windowId] ?: return 0L
                val layer = window.createLayer()
                val id = nextTjsPlatformHandle.getAndIncrement()
                tjsLayers[id] = layer
                tjsLayerWindows[id] = windowId
                id
            }
            "present-window" -> {
                val window = tjsWindows[windowId] ?: return 0L
                window.present()
                1L
            }
            "resize-window" -> {
                val window = tjsWindows[windowId] ?: return 0L
                window.resize(a, b)
                1L
            }
            "window-width" -> tjsWindows[windowId]?.width?.toLong() ?: 0L
            "window-height" -> tjsWindows[windowId]?.height?.toLong() ?: 0L
            "destroy-layer" -> {
                tjsLayers.remove(layerId)?.close()
                tjsLayerWindows.remove(layerId)
                1L
            }
            "clear-layer" -> {
                val layer = tjsLayers[layerId] ?: return 0L
                layer.clear(if (a == 0) Color.TRANSPARENT else opaqueTjsColor(a))
                1L
            }
            "draw-text" -> {
                val layer = tjsLayers[layerId] ?: return 0L
                layer.drawText(
                    text = text.orEmpty(),
                    x = a.toFloat(),
                    baselineY = b.toFloat(),
                    textSizePx = d.toFloat().coerceIn(1f, 512f),
                    colorArgb = opaqueTjsColor(c)
                )
                1L
            }
            "fill-rect" -> {
                val layer = tjsLayers[layerId] ?: return 0L
                layer.fillRect(a, b, c, d, opaqueTjsColor(e))
                1L
            }
            "load-image" -> {
                val layer = tjsLayers[layerId] ?: return 0L
                val encoded = bytes ?: return 0L
                val image = decodeTjsImage(encoded) ?: return 0L
                try {
                    layer.drawBitmap(image, a, b, c, d)
                } finally {
                    image.recycle()
                }
                1L
            }
            "set-position" -> {
                val layer = tjsLayers[layerId] ?: return 0L
                layer.setPosition(a, b)
                1L
            }
            "set-visible" -> {
                val layer = tjsLayers[layerId] ?: return 0L
                layer.setVisible(a != 0)
                1L
            }
            "set-opacity" -> {
                val layer = tjsLayers[layerId] ?: return 0L
                layer.setOpacity(a)
                1L
            }
            "set-z-order" -> {
                val layer = tjsLayers[layerId] ?: return 0L
                layer.updateZOrder(a)
                1L
            }
            "resize-layer" -> {
                val layer = tjsLayers[layerId] ?: return 0L
                val width = a.coerceIn(1, 8192)
                val height = b.coerceIn(1, 8192)
                if (width.toLong() * height.toLong() > 16L * 1024L * 1024L) return 0L
                layer.resize(width, height)
                1L
            }
            "layer-width" -> tjsLayers[layerId]?.bitmap?.width?.toLong() ?: 0L
            "layer-height" -> tjsLayers[layerId]?.bitmap?.height?.toLong() ?: 0L
            else -> 0L
        }
    }

    fun dispatchTouchFromView(
        action: Int,
        x: Float,
        y: Float,
        pointerId: Int,
        viewWidth: Int,
        viewHeight: Int
    ) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val window = tjsWindows[activeTjsWindowId]
        val targetWidth = window?.width ?: nativeTjsWindowWidth
        val targetHeight = window?.height ?: nativeTjsWindowHeight
        if (targetWidth <= 0 || targetHeight <= 0) return
        val scaledX = x * targetWidth.toFloat() / viewWidth.toFloat()
        val scaledY = y * targetHeight.toFloat() / viewHeight.toFloat()
        val current = handle
        if (current != 0L) nativeDispatchTouch(current, action, scaledX, scaledY, pointerId)
    }

    private fun decodeTjsImage(encoded: ByteArray): Bitmap? {
        if (encoded.size < 4) return null
        val isTlg = encoded[0] == 'T'.code.toByte() &&
            encoded[1] == 'L'.code.toByte() && encoded[2] == 'G'.code.toByte()
        if (isTlg) {
            val decoded = decodeTlg(encoded)
            val pixels = IntArray(decoded.width * decoded.height)
            for (i in pixels.indices) {
                val p = i * 4
                val blue = decoded.pixelsBgra[p].toInt() and 0xFF
                val green = decoded.pixelsBgra[p + 1].toInt() and 0xFF
                val red = decoded.pixelsBgra[p + 2].toInt() and 0xFF
                val alpha = decoded.pixelsBgra[p + 3].toInt() and 0xFF
                pixels[i] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
            }
            return Bitmap.createBitmap(pixels, decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth > 8192 || bounds.outHeight > 8192 ||
            bounds.outWidth.toLong() * bounds.outHeight.toLong() > 16L * 1024L * 1024L) return null
        return BitmapFactory.decodeByteArray(encoded, 0, encoded.size)
    }

    private fun opaqueTjsColor(value: Int): Int =
        if ((value ushr 24) == 0) (value and 0x00FFFFFF) or (0xFF shl 24) else value

    /** Presents decoded TLG pixels on an Android Surface using NDK ANativeWindow. */
    fun present(surface: Surface, image: DecodedTlgImage) {
        ensureOpen()
        nativePresentPixels(surface, image.width, image.height, image.pixelsBgra)
    }

    /** Decodes an Ogg Vorbis stream with the upstream stb_vorbis decoder and plays it via AAudio. */
    fun playOggVorbis(encoded: ByteArray) {
        ensureOpen()
        nativePlayOggVorbis(handle, encoded)
    }

    /** Renders text with Android's system Typeface/Canvas stack and presents it on the target Surface. */
    fun drawText(
        surface: Surface,
        text: String,
        textSizePx: Float = 32f,
        colorArgb: Int = android.graphics.Color.WHITE,
        maxWidthPx: Int = 1280,
        fontFamily: String? = null
    ) {
        ensureOpen()
        val image = KirikiriAndroidFontRenderer.render(
            text = text,
            textSizePx = textSizePx,
            colorArgb = colorArgb,
            maxWidthPx = maxWidthPx,
            fontFamily = fontFamily
        )
        nativePresentPixels(surface, image.width, image.height, image.pixelsBgra)
    }

    /** Starts a bounded native PCM tone via Android's AAudio output API. */
    fun playTone(frequencyHz: Float = 440f, durationMillis: Long = 350L, volume: Float = 0.15f) {
        ensureOpen()
        nativeStartTone(handle, frequencyHz, durationMillis, volume)
    }

    fun stopAudio() {
        if (handle != 0L) nativeStopTone(handle)
    }

    override fun close() {
        val current = handle
        if (current != 0L) {
            handle = 0L
            attachedSurface = null
            tjsWindows.values.forEach { runCatching { it.close() } }
            tjsWindows.clear()
            tjsLayers.clear()
            tjsLayerWindows.clear()
            activeTjsWindowId = 0L
            nativeDestroy(current)
        }
    }

    private fun ensureOpen() {
        check(handle != 0L) { "KiriKiri native runtime is closed." }
    }

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeVersion(): String
    private external fun nativeExecute(handle: Long, source: String, sourceName: String)
    private external fun nativeExecuteXp3Entry(
        handle: Long,
        entryProvider: KirikiriXp3ContentSource,
        entryName: String,
        sourceName: String
    )
    private external fun nativeMountXp3Provider(
        handle: Long,
        entryProvider: KirikiriXp3ContentSource,
        archiveStorageName: String
    )
    private external fun nativeUnmountXp3Provider(handle: Long)
    private external fun nativeMountGameDirectory(handle: Long, absolutePath: String)
    private external fun nativeUnmountGameDirectory(handle: Long)
    private external fun nativeReadXp3Entry(
        entryProvider: KirikiriXp3ContentSource,
        entryName: String
    ): ByteArray
    private external fun nativePlayOggVorbis(handle: Long, encoded: ByteArray)
    private external fun nativeDecodeTlg(encoded: ByteArray): ByteArray
    private external fun nativePresentPixels(
        surface: Surface,
        width: Int,
        height: Int,
        pixelsBgra: ByteArray
    )
    private external fun nativeStartTone(
        handle: Long,
        frequencyHz: Float,
        durationMillis: Long,
        volume: Float
    )
    private external fun nativeStopTone(handle: Long)
    private external fun nativeDispatchTouch(
        handle: Long, action: Int, x: Float, y: Float, pointerId: Int
    )

    companion object {
        private const val HEADER_BYTES = 8

        init {
            System.loadLibrary("ramen_kirikiri")
        }
    }
}

data class DecodedTlgImage(
    val width: Int,
    val height: Int,
    /** Tightly packed BGRA8888 bytes returned by KiriKiriZ's original TLG decoder. */
    val pixelsBgra: ByteArray
)
