package io.github.helterfall.ramen.runtime.kirikiri

import android.content.Context
import android.view.Surface
import io.github.helterfall.ramen.library.GameRecord
import io.github.helterfall.ramen.library.GameStorage
import java.io.File
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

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
