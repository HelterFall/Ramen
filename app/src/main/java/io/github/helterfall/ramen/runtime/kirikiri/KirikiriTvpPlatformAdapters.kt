package io.github.helterfall.ramen.runtime.kirikiri

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Paint
import android.graphics.Rect
import android.view.Surface
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android platform bridge for the core TVP services used by KAG-style projects.
 *
 * These adapters preserve the responsibilities of the TVP Window/Layer/Storages/
 * WaveSoundBuffer services while using Android Surface/Canvas, the Kotlin XP3 VFS,
 * and the native KiriKiri audio host. They are platform adapters, not copies of
 * KiriKiriZ's Win32 WindowImpl/LayerImpl/WaveImpl classes.
 */
class KirikiriTvpStorages(
    private val source: KirikiriXp3ContentSource
) {
    @Throws(IOException::class)
    fun readText(storageName: String): String = source.readEntryText(storageName)

    @Throws(IOException::class)
    fun readBytes(storageName: String): ByteArray = source.readEntryBytes(storageName)
}

/** A Surface-backed TVP Window analogue with ordered, composited layers. */
class KirikiriTvpWindow(
    private val runtime: KirikiriNativeRuntime,
    private val surface: Surface,
    width: Int,
    height: Int
) : Closeable {
    private val lock = Any()
    private val layers = linkedMapOf<Int, KirikiriTvpLayer>()
    private var frame = createBitmap(width, height)
    private var frameCanvas = Canvas(frame)
    private var closed = false

    val width: Int get() = synchronized(lock) { frame.width }
    val height: Int get() = synchronized(lock) { frame.height }

    fun createLayer(): KirikiriTvpLayer = synchronized(lock) {
        checkOpen()
        val layer = KirikiriTvpLayer(this, createBitmap(frame.width, frame.height))
        layers[layer.id] = layer
        layer
    }

    fun resize(width: Int, height: Int) = synchronized(lock) {
        checkOpen()
        val newFrame = createBitmap(width, height)
        frame.recycle()
        frame = newFrame
        frameCanvas = Canvas(frame)
        layers.values.forEach { it.resize(width, height) }
    }

    fun present() = synchronized(lock) {
        checkOpen()
        frameCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        layers.values
            .filter { it.visible }
            .sortedBy { it.zOrder }
            .forEach { layer ->
                frameCanvas.drawBitmap(layer.bitmapForComposite(), layer.x.toFloat(), layer.y.toFloat(), layer.compositePaint)
            }
        runtime.present(surface, frame.toNativeImage())
    }

    internal fun invalidate() {
        // Drawing is batched; callers choose when to submit the full frame with present().
    }

    internal fun removeLayer(layer: KirikiriTvpLayer) = synchronized(lock) {
        layers.remove(layer.id)
    }

    override fun close() = synchronized(lock) {
        if (!closed) {
            closed = true
            layers.values.forEach { it.release() }
            layers.clear()
            frame.recycle()
        }
    }

    private fun checkOpen() {
        check(!closed) { "TVP Window is closed." }
    }

    companion object {
        private fun createBitmap(width: Int, height: Int): Bitmap {
            require(width in 1..8192 && height in 1..8192)
            require(width.toLong() * height.toLong() <= 16L * 1024L * 1024L)
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        }
    }
}

/** A bitmap-backed TVP Layer analogue with Android system font and TLG drawing. */
class KirikiriTvpLayer internal constructor(
    private val window: KirikiriTvpWindow,
    internal var bitmap: Bitmap
) : Closeable {
    internal val id: Int = nextId.getAndIncrement()
    internal var x: Int = 0
    internal var y: Int = 0
    var zOrder: Int = 0
    var visible: Boolean = true
        private set
    private var canvas = Canvas(bitmap)
    private var closed = false
    internal var opacity: Int = 255
        private set
    internal val compositePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun setPosition(x: Int, y: Int) {
        ensureOpen()
        require(kotlin.math.abs(x) <= 32768 && kotlin.math.abs(y) <= 32768)
        this.x = x
        this.y = y
        window.invalidate()
    }

    fun setVisible(visible: Boolean) {
        ensureOpen()
        this.visible = visible
        window.invalidate()
    }

    fun setOpacity(value: Int) {
        ensureOpen()
        opacity = value.coerceIn(0, 255)
        compositePaint.alpha = opacity
        window.invalidate()
    }

    fun setZOrder(value: Int) {
        ensureOpen()
        zOrder = value
        window.invalidate()
    }

    fun fillRect(x: Int, y: Int, width: Int, height: Int, colorArgb: Int) {
        ensureOpen()
        if (width <= 0 || height <= 0) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colorArgb }
        canvas.drawRect(x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + height).toFloat(), paint)
        window.invalidate()
    }

    fun drawBitmap(image: Bitmap, x: Int = 0, y: Int = 0, width: Int = 0, height: Int = 0) {
        ensureOpen()
        val dst = if (width > 0 && height > 0) {
            Rect(x, y, x + width, y + height)
        } else {
            Rect(x, y, x + image.width, y + image.height)
        }
        canvas.drawBitmap(image, null, dst, null)
        window.invalidate()
    }

    fun clear(colorArgb: Int = Color.TRANSPARENT) {
        ensureOpen()
        canvas.drawColor(colorArgb, if (colorArgb == Color.TRANSPARENT) PorterDuff.Mode.CLEAR else PorterDuff.Mode.SRC)
        window.invalidate()
    }

    fun drawText(
        text: String,
        x: Float,
        baselineY: Float,
        textSizePx: Float = 32f,
        colorArgb: Int = Color.WHITE,
        fontFamily: String? = null,
        bold: Boolean = false
    ) {
        ensureOpen()
        KirikiriAndroidFontRenderer.renderToCanvas(
            canvas = canvas,
            text = text,
            x = x,
            y = baselineY,
            textSizePx = textSizePx,
            colorArgb = colorArgb,
            fontFamily = fontFamily,
            bold = bold
        )
        window.invalidate()
    }

    fun drawTlg(runtime: KirikiriNativeRuntime, encodedTlg: ByteArray, dst: Rect? = null) {
        ensureOpen()
        val decoded = runtime.decodeTlg(encodedTlg)
        val pixels = IntArray(decoded.width * decoded.height)
        for (i in pixels.indices) {
            val p = i * 4
            val b = decoded.pixelsBgra[p].toInt() and 0xFF
            val g = decoded.pixelsBgra[p + 1].toInt() and 0xFF
            val r = decoded.pixelsBgra[p + 2].toInt() and 0xFF
            val a = decoded.pixelsBgra[p + 3].toInt() and 0xFF
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        val image = Bitmap.createBitmap(
            pixels,
            decoded.width,
            decoded.height,
            Bitmap.Config.ARGB_8888
        )
        try {
            canvas.drawBitmap(image, null, dst ?: Rect(0, 0, bitmap.width, bitmap.height), null)
        } finally {
            image.recycle()
        }
        window.invalidate()
    }

    internal fun bitmapForComposite(): Bitmap {
        ensureOpen()
        return bitmap
    }

    internal fun resize(width: Int, height: Int) {
        ensureOpen()
        val resized = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val resizedCanvas = Canvas(resized)
        resizedCanvas.drawBitmap(bitmap, null, Rect(0, 0, width, height), null)
        bitmap.recycle()
        bitmap = resized
        canvas = resizedCanvas
    }

    internal fun release() {
        if (!closed) {
            closed = true
            bitmap.recycle()
        }
    }

    override fun close() {
        if (!closed) {
            window.removeLayer(this)
            release()
        }
    }

    private fun ensureOpen() {
        check(!closed) { "TVP Layer is closed." }
    }

    companion object {
        private val nextId = AtomicInteger(1)
    }
}

/**
 * Ogg-focused WaveSoundBuffer facade. The audio decoder and output are native (stb_vorbis
 * + AAudio); archive lookup is kept in the XP3 provider so SAF grants remain in Kotlin.
 */
class KirikiriTvpWaveSoundBuffer(
    private val runtime: KirikiriNativeRuntime,
    private val storages: KirikiriTvpStorages
) : Closeable {
    private var encodedOgg: ByteArray? = null

    @Throws(IOException::class)
    fun open(storageName: String) {
        val bytes = storages.readBytes(storageName)
        if (bytes.size < 4 ||
            bytes[0] != 'O'.code.toByte() ||
            bytes[1] != 'g'.code.toByte() ||
            bytes[2] != 'g'.code.toByte() ||
            bytes[3] != 'S'.code.toByte()
        ) {
            throw IOException("Only Ogg Vorbis WaveSoundBuffer sources are currently supported.")
        }
        encodedOgg = bytes
    }

    fun play() {
        val bytes = encodedOgg ?: throw IllegalStateException("Open an Ogg source before playback.")
        runtime.playOggVorbis(bytes)
    }

    fun stop() = runtime.stopAudio()

    override fun close() {
        stop()
        encodedOgg = null
    }
}

private fun Bitmap.toNativeImage(): DecodedTlgImage {
    val argb = IntArray(width * height)
    getPixels(argb, 0, width, 0, 0, width, height)
    val bgra = ByteArray(argb.size * 4)
    for (i in argb.indices) {
        val pixel = argb[i]
        val offset = i * 4
        bgra[offset] = (pixel and 0xFF).toByte()
        bgra[offset + 1] = ((pixel ushr 8) and 0xFF).toByte()
        bgra[offset + 2] = ((pixel ushr 16) and 0xFF).toByte()
        bgra[offset + 3] = ((pixel ushr 24) and 0xFF).toByte()
    }
    return DecodedTlgImage(width, height, bgra)
}
