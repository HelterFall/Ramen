package io.github.helterfall.ramen.runtime.hsp3

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import io.github.helterfall.ramen.runtime.MutableArgbBitmapDecoder
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import kotlin.math.min

interface Hsp3Graphics : Closeable {
    fun screen(id: Int, width: Int, height: Int)
    fun buffer(id: Int, width: Int, height: Int)
    fun gsel(id: Int)
    fun cls(mode: Int = 0) = Unit
    fun title(value: String) = Unit
    fun width(width: Int, height: Int) = screen(0, width, height)
    fun palette(arguments: List<Hsp3RuntimeValue?>) = Unit
    fun grect(centerX: Int, centerY: Int, angleRadians: Double, width: Int, height: Int) = Unit
    fun picload(name: String)
    fun picload(name: String, mode: Int) = picload(name)
    fun gcopy(sourceId: Int, sourceX: Int, sourceY: Int, width: Int, height: Int, destX: Int, destY: Int)
    fun gzoom(destWidth: Int, destHeight: Int, sourceId: Int, sourceX: Int, sourceY: Int,
              sourceWidth: Int, sourceHeight: Int, quality: Int) {
        val position = currentPosition()
        gcopy(sourceId, sourceX, sourceY, sourceWidth, sourceHeight, position.first, position.second)
    }
    fun grotate(sourceId: Int, sourceX: Int, sourceY: Int, angleRadians: Double,
                destWidth: Int, destHeight: Int) {
        val size = surfaceSize(sourceId)
        val position = currentPosition()
        gcopy(sourceId, sourceX, sourceY, size.first, size.second,
            position.first - destWidth / 2, position.second - destHeight / 2)
    }
    fun celload(name: String, id: Int): Int { picload(name); return id }
    fun celload(name: String, id: Int, mode: Int): Int = celload(name, id)
    fun celdiv(id: Int, cellWidth: Int, cellHeight: Int, baseX: Int = 0, baseY: Int = 0) = Unit
    fun celput(id: Int, cellIndex: Int, zoomX: Double, zoomY: Double, angleRadians: Double) {
        val size = surfaceSize(id)
        val position = currentPosition()
        gcopy(id, 0, 0, size.first, size.second, position.first, position.second)
    }
    fun boxf(x1: Int, y1: Int, x2: Int, y2: Int)
    fun boxf() = boxf(0, 0, Hsp3CanvasRenderer.DEFAULT_WIDTH, Hsp3CanvasRenderer.DEFAULT_HEIGHT)
    fun mes(value: String)
    fun mes(value: String, flags: Int) = mes(value)
    fun pos(x: Int, y: Int)
    fun color(red: Int, green: Int, blue: Int)
    fun hsvcolor(hue: Int, saturation: Int, value: Int) = Unit
    fun line(x1: Int, y1: Int, x2: Int, y2: Int) = Unit
    fun circle(x1: Int, y1: Int, x2: Int, y2: Int, filled: Boolean = false) = Unit
    fun gradf(x1: Int, y1: Int, x2: Int, y2: Int, mode: Int, color1: Int, color2: Int) = Unit
    fun bmpsave(name: String) = Unit
    fun font(name: String, size: Int, style: Int)
    fun gmode(mode: Int, alpha: Int = 0)
    fun gmode(mode: Int, copyWidth: Int, copyHeight: Int, alpha: Int) = gmode(mode, alpha)
    fun redraw(enabled: Boolean)

    /** UI hosts may present a native dialog; the returned value follows HSP stat. */
    fun dialog(message: String, type: Int = 0, title: String = ""): Int = 0

    /** The Canvas-only host has no editable native widget layer; UI hosts can override this. */
    fun mesbox(value: String, x: Int, y: Int, flags: Int = 1, maxLength: Int = -1) = Unit

    /** Control-object hooks are no-ops until a host provides native HSP controls. */
    fun clrobj(start: Int = 0, end: Int = -1) = Unit
    fun objmode(mode: Int, tabMove: Int = 0) = Unit
    fun syscolor(index: Int) = Unit

    fun currentPosition(): Pair<Int, Int> = 0 to 0
    fun info(index: Int): Int = 0
    fun surfaceSize(id: Int): Pair<Int, Int> =
        Hsp3CanvasRenderer.DEFAULT_WIDTH to Hsp3CanvasRenderer.DEFAULT_HEIGHT
    fun currentSurfaceSize(): Pair<Int, Int> = surfaceSize(0)
    fun copySize(): Pair<Int, Int> = 32 to 32
}

/** Android Canvas renderer for the first HSP3 2D drawing subset. */
class Hsp3CanvasRenderer(
    private val openAsset: (String) -> InputStream?,
    private val logicalWidth: Int = DEFAULT_WIDTH,
    private val logicalHeight: Int = DEFAULT_HEIGHT,
    private val saveAsset: (String, ByteArray) -> Unit = { _, _ -> }
) : Hsp3Graphics {
    private data class HspWindow(
        val bitmap: Bitmap,
        val canvas: Canvas,
        var shouldPresent: Boolean = true,
        var suspendedFrame: Bitmap? = null,
        var colorKeyBlackBitmap: Bitmap? = null,
        var colorKeyBlackBitmapValid: Boolean = false,
        var colorKeyCurrentBitmap: Bitmap? = null,
        var colorKeyCurrentBitmapValid: Boolean = false,
        var colorKeyCurrentColor: Int? = null,
        var colorKeyPixelScratch: IntArray? = null,
        var arithmeticSourcePixels: IntArray? = null,
        var arithmeticSourcePixelsValid: Boolean = false,
        var arithmeticDestinationPixels: IntArray? = null,
        var fillScanline: IntArray? = null,
        var cursorX: Int = 0,
        var cursorY: Int = 0,
        var currentColor: Int = Color.WHITE,
        var blendMode: Int = 0,
        var blendAlpha: Int = 0,
        var gmodeCopyWidth: Int = 32,
        var gmodeCopyHeight: Int = 32,
        var lastMessageWidth: Int = 0,
        var lastMessageHeight: Int = 0,
        val textPaint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = DEFAULT_FONT_SIZE.toFloat()
        }
    ) {
        init {
            check(bitmap.isMutable) { "HSP Canvas surfaces must use mutable bitmaps." }
            check(bitmap.config == Bitmap.Config.ARGB_8888) {
                "HSP Canvas surfaces must use ARGB_8888 bitmaps."
            }
        }
    }
    private data class CellGrid(val width: Int, val height: Int, val baseX: Int, val baseY: Int)

    private val surfaces = linkedMapOf<Int, HspWindow>()
    private val cellGrids = linkedMapOf<Int, CellGrid>()
    private val preloadedCellIds = linkedMapOf<String, Int>()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        color = Color.WHITE
    }
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private var activeId = 0
    private var currentTitle = ""
    private var closed = false
    private var presentationRevision = 0L
    internal var colorKeyCacheBuildCount: Int = 0
        private set
    internal var currentColorKeyCacheBuildCount: Int = 0
        private set
    internal var colorKeyBitmapAllocationCount: Int = 0
        private set
    internal var colorKeyPixelScratchAllocationCount: Int = 0
        private set
    internal var arithmeticSourceSnapshotBuildCount: Int = 0
        private set
    internal var arithmeticScratchAllocationCount: Int = 0
        private set

    @Synchronized
    internal fun presentationRevision(): Long = presentationRevision

    // These fields belong to the active OpenHSP Bmscr. Switching gsel changes
    // the whole graphics context, not just the backing bitmap.
    private val textPaint: Paint
        get() = activeSurface().textPaint
    private var cursorX: Int
        get() = activeSurface().cursorX
        set(value) { activeSurface().cursorX = value }
    private var cursorY: Int
        get() = activeSurface().cursorY
        set(value) { activeSurface().cursorY = value }
    private var currentColor: Int
        get() = activeSurface().currentColor
        set(value) { activeSurface().currentColor = value }
    private var blendMode: Int
        get() = activeSurface().blendMode
        set(value) { activeSurface().blendMode = value }
    private var blendAlpha: Int
        get() = activeSurface().blendAlpha
        set(value) { activeSurface().blendAlpha = value }
    private var gmodeCopyWidth: Int
        get() = activeSurface().gmodeCopyWidth
        set(value) { activeSurface().gmodeCopyWidth = value }
    private var gmodeCopyHeight: Int
        get() = activeSurface().gmodeCopyHeight
        set(value) { activeSurface().gmodeCopyHeight = value }

    init {
        validateDimensions(logicalWidth, logicalHeight)
        createSurface(PRESENTATION_SURFACE_ID, logicalWidth, logicalHeight)
    }

    @Synchronized
    override fun screen(id: Int, width: Int, height: Int) {
        checkOpen()
        require(id >= 0) { "HSP screen ID cannot be negative." }
        createSurface(id, width, height)
        activeId = id
    }

    @Synchronized
    override fun buffer(id: Int, width: Int, height: Int) {
        checkOpen()
        require(id >= 0) { "HSP buffer ID cannot be negative." }
        createSurface(id, width, height)
        // OpenHSP's TYPE_EXTCMD buffer case makes the new Bmscr current.
        activeId = id
    }

    @Synchronized
    override fun cls(mode: Int) {
        checkOpen()
        val surface = activeSurface()
        surface.canvas.drawColor(Color.BLACK, PorterDuff.Mode.SRC)
        markSurfaceChanged(surface)
        cursorX = 0
        cursorY = 0
    }

    @Synchronized
    override fun title(value: String) {
        checkOpen()
        currentTitle = value
    }

    @Synchronized
    override fun width(width: Int, height: Int) {
        checkOpen()
        screen(0, width, height)
    }

    @Synchronized
    override fun palette(arguments: List<Hsp3RuntimeValue?>) {
        // ARGB_8888 targets are true-colour. Accept legacy palette commands safely.
        checkOpen()
    }

    @Synchronized
    override fun grect(
        centerX: Int,
        centerY: Int,
        angleRadians: Double,
        width: Int,
        height: Int
    ) {
        checkOpen()
        if (width <= 0 || height <= 0) return
        val canvas = activeSurface().canvas
        shapePaint.color = currentColor
        val saved = canvas.save()
        try {
            if (angleRadians != 0.0) {
                canvas.rotate(
                    Math.toDegrees(angleRadians).toFloat(),
                    centerX.toFloat(),
                    centerY.toFloat()
                )
            }
            canvas.drawRect(
                RectF(
                    centerX - width / 2f,
                    centerY - height / 2f,
                    centerX + width / 2f,
                    centerY + height / 2f
                ),
                shapePaint
            )
        } finally {
            canvas.restoreToCount(saved)
        }
        markSurfaceChanged(activeSurface())
    }

    @Synchronized
    override fun gsel(id: Int) {
        checkOpen()
        if (!surfaces.containsKey(id)) throw IOException("HSP window/buffer $id has not been created.")
        activeId = id
    }

    override fun picload(name: String) = picload(name, 0)

    override fun picload(name: String, mode: Int) {
        validateAssetName(name, "picload")
        val targetId = synchronized(this) {
            checkOpen()
            activeId
        }
        val stream = openAsset(name) ?: throw IOException("HSP asset '" + name + "' was not found.")
        val bitmap = stream.use { MutableArgbBitmapDecoder.decodeByteArray(readBoundedAsset(it)) }
            ?: throw IOException("HSP asset '" + name + "' could not be decoded as a bitmap.")

        var resized: Bitmap? = null
        try {
            if (mode == 2) {
                resized = MutableArgbBitmapDecoder.create(bitmap.width, bitmap.height)
                Canvas(resized!!).apply {
                    drawColor(Color.BLACK)
                    drawBitmap(bitmap, 0f, 0f, null)
                }
            } else if (mode !in 0..1) {
                throw IOException("Unsupported HSP picload mode " + mode + ".")
            }

            synchronized(this) {
                checkOpen()
                if (activeId != targetId) {
                    throw IOException("The selected HSP surface changed while picload was reading its asset.")
                }
                when (mode) {
                    0 -> {
                        val old = surfaces[targetId]
                        val replacement = old?.copy(
                            bitmap = bitmap,
                            canvas = Canvas(bitmap),
                            colorKeyBlackBitmap = null,
                            colorKeyBlackBitmapValid = false,
                            colorKeyCurrentBitmap = null,
                            colorKeyCurrentBitmapValid = false,
                            colorKeyCurrentColor = null,
                            colorKeyPixelScratch = null,
                            arithmeticSourcePixelsValid = false
                        ) ?: HspWindow(bitmap, Canvas(bitmap))
                        surfaces[targetId] = replacement
                        old?.let { previous ->
                            // HspWindow.copy() transferred the suspended frame reference
                            // to the replacement; release the old bitmap/cache only.
                            previous.suspendedFrame = null
                            recycleSurface(previous)
                        }
                        cellGrids.remove(targetId)
                        replacement.cursorX = 0
                        replacement.cursorY = 0
                        markSurfaceChanged(replacement)
                    }
                    1 -> {
                        val destination = activeSurface()
                        destination.canvas.drawBitmap(bitmap, cursorX.toFloat(), cursorY.toFloat(), null)
                        markSurfaceChanged(destination)
                    }
                    2 -> {
                        val replacement = resized!!
                        val old = surfaces[targetId]
                        val replacementSurface = old?.copy(
                            bitmap = replacement,
                            canvas = Canvas(replacement),
                            colorKeyBlackBitmap = null,
                            colorKeyBlackBitmapValid = false,
                            colorKeyCurrentBitmap = null,
                            colorKeyCurrentBitmapValid = false,
                            colorKeyCurrentColor = null,
                            colorKeyPixelScratch = null,
                            arithmeticSourcePixelsValid = false
                        ) ?: HspWindow(replacement, Canvas(replacement))
                        surfaces[targetId] = replacementSurface
                        old?.let { previous ->
                            // Preserve the frozen presentation snapshot across HspWindow replacement.
                            previous.suspendedFrame = null
                            recycleSurface(previous)
                        }
                        cellGrids.remove(targetId)
                        replacementSurface.cursorX = 0
                        replacementSurface.cursorY = 0
                        markSurfaceChanged(replacementSurface)
                    }
                }
            }
        } catch (error: Exception) {
            if (!bitmap.isRecycled) bitmap.recycle()
            resized?.let { if (!it.isRecycled) it.recycle() }
            throw error
        } finally {
            if (mode != 0 && !bitmap.isRecycled) bitmap.recycle()
            if (mode != 2) resized?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    override fun celload(name: String, id: Int): Int = celload(name, id, 0)

    override fun celload(name: String, id: Int, mode: Int): Int {
        validateAssetName(name, "celload")
        // OpenHSP celload flags are advisory for true-colour Android bitmaps.
        val cacheKey = name.lowercase(Locale.ROOT)
        synchronized(this) {
            checkOpen()
            if (id == -2) preloadedCellIds[cacheKey]?.let { cached ->
                if (surfaces.containsKey(cached)) return cached
            }
        }

        val stream = openAsset(name) ?: throw IOException("HSP celload asset was not found: " + name)
        val bitmap = stream.use { MutableArgbBitmapDecoder.decodeByteArray(readBoundedAsset(it)) }
            ?: throw IOException("HSP celload asset could not be decoded: " + name)
        try {
            return synchronized(this) {
                checkOpen()
                if (id == -2) preloadedCellIds[cacheKey]?.let { cached ->
                    if (surfaces.containsKey(cached)) {
                        bitmap.recycle()
                        return@synchronized cached
                    }
                }
                val targetId = if (id >= 0) id else generateSequence(1) { it + 1 }
                    .first { !surfaces.containsKey(it) }
                val old = surfaces.put(targetId, HspWindow(bitmap, Canvas(bitmap)))
                old?.let(::recycleSurface)
                cellGrids.remove(targetId)
                preloadedCellIds.entries.removeAll { it.value == targetId }
                if (id == -2) preloadedCellIds[cacheKey] = targetId
                targetId
            }
        } catch (error: Exception) {
            if (!bitmap.isRecycled) bitmap.recycle()
            throw error
        }
    }

    @Synchronized
    override fun celdiv(id: Int, cellWidth: Int, cellHeight: Int, baseX: Int, baseY: Int) {
        checkOpen()
        if (!surfaces.containsKey(id)) throw IOException("HSP celdiv source surface " + id + " does not exist.")
        require(cellWidth > 0 && cellHeight > 0) { "HSP celdiv cell dimensions must be positive." }
        if (baseX !in 0..cellWidth || baseY !in 0..cellHeight) {
            throw IOException("HSP celdiv base point must be inside the cell.")
        }
        cellGrids[id] = CellGrid(cellWidth, cellHeight, baseX, baseY)
    }

    @Synchronized
    override fun celput(
        id: Int,
        cellIndex: Int,
        zoomX: Double,
        zoomY: Double,
        angleRadians: Double
    ) {
        checkOpen()
        if (cellIndex < 0) throw IOException("HSP celput cell index cannot be negative.")
        val source = surfaces[id] ?: throw IOException("HSP celput source surface " + id + " does not exist.")
        val grid = cellGrids[id] ?: CellGrid(source.bitmap.width, source.bitmap.height, 0, 0)
        val columns = (source.bitmap.width + grid.width - 1) / grid.width
        val rows = (source.bitmap.height + grid.height - 1) / grid.height
        if (cellIndex >= columns * rows) throw IOException("HSP celput cell index is outside the divided image.")
        val sourceX = (cellIndex % columns) * grid.width
        val sourceY = (cellIndex / columns) * grid.height
        val sourceWidth = minOf(grid.width, source.bitmap.width - sourceX)
        val sourceHeight = minOf(grid.height, source.bitmap.height - sourceY)
        val destWidth = sourceWidth * zoomX
        val destHeight = sourceHeight * zoomY
        if (destWidth <= 0.0 || destHeight <= 0.0) return
        val destinationLeft = cursorX - (grid.baseX * zoomX).toFloat()
        val destinationTop = cursorY - (grid.baseY * zoomY).toFloat()
        val destination = RectF(
            destinationLeft, destinationTop,
            destinationLeft + destWidth.toFloat(), destinationTop + destHeight.toFloat()
        )
        drawRegion(
            source,
            Rect(sourceX, sourceY, sourceX + sourceWidth, sourceY + sourceHeight),
            destination,
            filter = true,
            rotationDegrees = Math.toDegrees(angleRadians).toFloat(),
            rotationPivotX = cursorX.toFloat(),
            rotationPivotY = cursorY.toFloat()
        )
        cursorX += destWidth.toInt()
    }

    @Synchronized
    override fun gcopy(
        sourceId: Int,
        sourceX: Int,
        sourceY: Int,
        width: Int,
        height: Int,
        destX: Int,
        destY: Int
    ) {
        checkOpen()
        require(width >= 0 && height >= 0) { "gcopy dimensions must not be negative." }
        val source = surfaces[sourceId]
            ?: throw IOException("HSP source buffer $sourceId has not been created.")
        val destination = activeSurface()
        if (width == 0 || height == 0) return

        val sourceRect = Rect(sourceX, sourceY, sourceX + width, sourceY + height)
        if (blendMode == 0 || blendMode == 1) {
            // Opaque gcopy is a byte-for-byte bitmap transfer in OpenHSP. Use
            // getPixels/setPixels instead of Canvas scaling so pixels are stable
            // across independently selected HspWindow targets and API levels.
            copyOpaquePixels(
                source.bitmap, activeSurface().bitmap,
                sourceX, sourceY, width, height, destX, destY
            )
            markSurfaceChanged(activeSurface())
        } else {
            drawRegion(
                source,
                sourceRect,
                RectF(destX.toFloat(), destY.toFloat(), (destX + width).toFloat(), (destY + height).toFloat())
            )
        }
    }

    private fun copyOpaquePixels(
        source: Bitmap,
        destination: Bitmap,
        sourceX: Int,
        sourceY: Int,
        width: Int,
        height: Int,
        destinationX: Int,
        destinationY: Int
    ) {
        val offsetX = maxOf(0L, -sourceX.toLong(), -destinationX.toLong())
        val offsetY = maxOf(0L, -sourceY.toLong(), -destinationY.toLong())
        val copyWidth = minOf(
            width.toLong() - offsetX,
            source.width.toLong() - sourceX.toLong() - offsetX,
            destination.width.toLong() - destinationX.toLong() - offsetX
        )
        val copyHeight = minOf(
            height.toLong() - offsetY,
            source.height.toLong() - sourceY.toLong() - offsetY,
            destination.height.toLong() - destinationY.toLong() - offsetY
        )
        if (copyWidth <= 0L || copyHeight <= 0L) return
        val sx = (sourceX.toLong() + offsetX).toInt()
        val sy = (sourceY.toLong() + offsetY).toInt()
        val dx = (destinationX.toLong() + offsetX).toInt()
        val dy = (destinationY.toLong() + offsetY).toInt()
        val w = copyWidth.toInt()
        val h = copyHeight.toInt()
        val pixels = IntArray(w * h)
        // The temporary snapshot also makes overlapping copies within one HSP
        // window behave like memmove rather than feeding modified pixels back.
        source.getPixels(pixels, 0, w, sx, sy, w, h)
        destination.setPixels(pixels, 0, w, dx, dy, w, h)
    }

    @Synchronized
    override fun gzoom(
        destWidth: Int,
        destHeight: Int,
        sourceId: Int,
        sourceX: Int,
        sourceY: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        quality: Int
    ) {
        checkOpen()
        require(destWidth >= 0 && destHeight >= 0 && sourceWidth >= 0 && sourceHeight >= 0)
        val source = surfaces[sourceId] ?: throw IOException("HSP gzoom source surface " + sourceId + " does not exist.")
        if (destWidth == 0 || destHeight == 0 || sourceWidth == 0 || sourceHeight == 0) return
        val position = currentPosition()
        drawRegion(
            source,
            Rect(sourceX, sourceY, sourceX + sourceWidth, sourceY + sourceHeight),
            RectF(position.first.toFloat(), position.second.toFloat(),
                (position.first + destWidth).toFloat(), (position.second + destHeight).toFloat()),
            filter = quality != 0,
            applyGmode = blendMode != PIXEL_ALPHA_BLEND
        )
    }

    @Synchronized
    override fun grotate(
        sourceId: Int,
        sourceX: Int,
        sourceY: Int,
        angleRadians: Double,
        destWidth: Int,
        destHeight: Int
    ) {
        checkOpen()
        require(destWidth >= 0 && destHeight >= 0)
        val source = surfaces[sourceId] ?: throw IOException("HSP grotate source surface " + sourceId + " does not exist.")
        val sourceWidth = gmodeCopyWidth
        val sourceHeight = gmodeCopyHeight
        if (destWidth == 0 || destHeight == 0 || sourceWidth == 0 || sourceHeight == 0) return
        val position = currentPosition()
        val left = position.first - destWidth / 2f
        val top = position.second - destHeight / 2f
        drawRegion(
            source,
            Rect(sourceX, sourceY, sourceX + sourceWidth, sourceY + sourceHeight),
            RectF(left, top, left + destWidth, top + destHeight),
            rotationDegrees = Math.toDegrees(angleRadians).toFloat()
        )
    }

    @Synchronized
    override fun boxf(x1: Int, y1: Int, x2: Int, y2: Int) {
        checkOpen()
        val bitmap = activeSurface().bitmap
        val left = minOf(x1, x2).coerceAtLeast(0)
        val top = minOf(y1, y2).coerceAtLeast(0)
        val right = (maxOf(x1, x2).toLong() + 1L)
            .coerceAtMost(bitmap.width.toLong()).toInt()
        val bottom = (maxOf(y1, y2).toLong() + 1L)
            .coerceAtMost(bitmap.height.toLong()).toInt()
        if (right <= left || bottom <= top) return

        // HSP boxf uses inclusive integer coordinates. Write exact pixels rather
        // than a filtered Canvas primitive so one-pixel edges are never softened.
        val surface = activeSurface()
        val scanlineWidth = right - left
        val scanline = surface.fillScanline
            ?.takeIf { it.size >= scanlineWidth }
            ?: IntArray(scanlineWidth).also { surface.fillScanline = it }
        scanline.fill(currentColor, 0, scanlineWidth)
        for (row in top until bottom) {
            bitmap.setPixels(scanline, 0, scanlineWidth, left, row, scanlineWidth, 1)
        }
        markSurfaceChanged(surface)
    }

    @Synchronized
    override fun hsvcolor(hue: Int, saturation: Int, value: Int) {
        checkOpen()
        val h = ((hue * 1.5f) % 360f + 360f) % 360f
        currentColor = Color.HSVToColor(floatArrayOf(h, saturation.coerceIn(0,255) / 255f, value.coerceIn(0,255) / 255f))
    }

    @Synchronized
    override fun line(x1: Int, y1: Int, x2: Int, y2: Int) {
        checkOpen()
        shapePaint.color = currentColor
        shapePaint.style = Paint.Style.STROKE
        shapePaint.strokeWidth = 1f
        activeSurface().canvas.drawLine(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), shapePaint)
        shapePaint.style = Paint.Style.FILL
        markSurfaceChanged(activeSurface())
    }

    @Synchronized
    override fun circle(x1: Int, y1: Int, x2: Int, y2: Int, filled: Boolean) {
        checkOpen()
        shapePaint.color = currentColor
        shapePaint.style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
        shapePaint.strokeWidth = 1f
        activeSurface().canvas.drawOval(RectF(minOf(x1,x2).toFloat(), minOf(y1,y2).toFloat(), maxOf(x1,x2).toFloat(), maxOf(y1,y2).toFloat()), shapePaint)
        shapePaint.style = Paint.Style.FILL
        markSurfaceChanged(activeSurface())
    }

    @Synchronized
    override fun gradf(x1: Int, y1: Int, x2: Int, y2: Int, mode: Int, color1: Int, color2: Int) {
        checkOpen()
        val first = Color.rgb(color1 and 255, (color1 ushr 8) and 255, (color1 ushr 16) and 255)
        val second = Color.rgb(color2 and 255, (color2 ushr 8) and 255, (color2 ushr 16) and 255)
        shapePaint.style = Paint.Style.FILL
        shapePaint.shader = if (mode == 0) LinearGradient(x1.toFloat(), y1.toFloat(), maxOf(x1 + 1f, x2.toFloat()), y1.toFloat(), first, second, Shader.TileMode.CLAMP)
            else LinearGradient(x1.toFloat(), y1.toFloat(), x1.toFloat(), maxOf(y1 + 1f, y2.toFloat()), first, second, Shader.TileMode.CLAMP)
        activeSurface().canvas.drawRect(RectF(minOf(x1,x2).toFloat(), minOf(y1,y2).toFloat(), maxOf(x1,x2).toFloat(), maxOf(y1,y2).toFloat()), shapePaint)
        shapePaint.shader = null
        markSurfaceChanged(activeSurface())
    }

    @Synchronized
    override fun bmpsave(name: String) {
        checkOpen()
        validateAssetName(name, "bmpsave")
        val bitmap = activeSurface().bitmap
        val stride = ((bitmap.width * 3 + 3) / 4) * 4
        val dataBytes = stride.toLong() * bitmap.height
        if (dataBytes > MAX_ASSET_BYTES - 54L) throw IOException("HSP bmpsave output exceeds the configured size limit.")
        val output = ByteArray(54 + dataBytes.toInt())
        fun putInt(at: Int, value: Int) { for (i in 0..3) output[at+i] = (value ushr (8*i)).toByte() }
        fun putShort(at: Int, value: Int) { output[at] = value.toByte(); output[at+1] = (value ushr 8).toByte() }
        output[0] = 66; output[1] = 77
        putInt(2, output.size); putInt(10, 54); putInt(14, 40); putInt(18, bitmap.width); putInt(22, bitmap.height)
        putShort(26, 1); putShort(28, 24); putInt(34, dataBytes.toInt())
        val row = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, bitmap.height - 1 - y, bitmap.width, 1)
            var offset = 54 + y * stride
            for (pixel in row) { output[offset++] = pixel.toByte(); output[offset++] = (pixel ushr 8).toByte(); output[offset++] = (pixel ushr 16).toByte() }
        }
        saveAsset(name, output)
    }

    @Synchronized
    override fun mes(value: String) = mes(value, 0)

    @Synchronized
    override fun mes(value: String, flags: Int) {
        checkOpen()
        val canvas = activeSurface().canvas
        // OpenHSP treats CRLF, LF and CR as line delimiters in its string scanner.
        val lines = value.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val startX = cursorX
        val startY = cursorY
        val metrics = textPaint.fontMetrics
        val lineHeight = maxOf(
            textPaint.fontSpacing,
            metrics.descent - metrics.ascent
        ).coerceAtLeast(textPaint.textSize).toInt().coerceAtLeast(1).toFloat()
        val foreground = currentColor
        val baseStyle = textPaint.style
        val baseStroke = textPaint.strokeWidth
        var widestLine = 0f

        lines.forEach { line ->
            // Canvas drawText takes a baseline; HSP PrintLine's cy is the top edge.
            val baseline = cursorY - metrics.ascent
            if (flags and MES_SHADOW != 0) {
                textPaint.style = Paint.Style.FILL
                textPaint.color = Color.BLACK
                canvas.drawText(line, cursorX + 1f, baseline + 1f, textPaint)
            }
            if (flags and MES_OUTLINE != 0) {
                textPaint.style = Paint.Style.STROKE
                textPaint.strokeWidth = 1.5f
                textPaint.color = Color.BLACK
                canvas.drawText(line, cursorX.toFloat(), baseline, textPaint)
            }
            textPaint.style = Paint.Style.FILL
            textPaint.color = foreground
            canvas.drawText(line, cursorX.toFloat(), baseline, textPaint)

            widestLine = maxOf(widestLine, textPaint.measureText(line))
            cursorX = startX
            cursorY += lineHeight.toInt()
        }

        // Bmscr::Print() always advances by the rendered line height. HSPMES_NOCR
        // then restores the original Y and leaves X after the widest printed line.
        if (flags and MES_NO_LINE_BREAK != 0) {
            cursorX = startX + widestLine.toInt()
            cursorY = startY
        } else {
            cursorX = startX
        }
        textPaint.style = baseStyle
        textPaint.strokeWidth = baseStroke
        textPaint.color = foreground
        activeSurface().lastMessageWidth = widestLine.toInt()
        activeSurface().lastMessageHeight = (lineHeight * lines.size).toInt()
        markSurfaceChanged(activeSurface())
    }

    @Synchronized
    override fun pos(x: Int, y: Int) {
        cursorX = x
        cursorY = y
    }

    @Synchronized
    override fun currentPosition(): Pair<Int, Int> = cursorX to cursorY

    @Synchronized
    override fun info(index: Int): Int {
        val surface = activeSurface()
        val width = surface.bitmap.width
        val height = surface.bitmap.height
        return when (index) {
            2 -> 0 // The Android player hosts one visible OS window (HSP ID 0).
            3 -> activeId
            4, 5, 8, 9, 20, 21, 24 -> 0
            6 -> width - 1
            7 -> height - 1
            10, 12, 26 -> width
            11, 13, 27 -> height
            14 -> surface.lastMessageWidth
            15 -> surface.lastMessageHeight
            16 -> Color.red(currentColor)
            17 -> Color.green(currentColor)
            18 -> Color.blue(currentColor)
            19 -> 0 // 32-bit true-colour surface.
            22 -> cursorX
            23 -> cursorY
            25 -> generateSequence(0) { it + 1 }.first { !surfaces.containsKey(it) }
            else -> 0
        }
    }

    @Synchronized
    override fun surfaceSize(id: Int): Pair<Int, Int> {
        val bitmap = surfaces[id]?.bitmap
            ?: throw IOException("HSP surface " + id + " does not exist.")
        return bitmap.width to bitmap.height
    }

    /** Independent mutable snapshot used by renderer-level bitmap tests. */
    @Synchronized
    internal fun copySurfaceBitmap(id: Int): Bitmap {
        val bitmap = surfaces[id]?.bitmap
            ?: throw IOException("HSP surface " + id + " does not exist.")
        return bitmap.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IOException("Could not copy HSP surface " + id + ".")
    }

    /** Snapshot of the cached RGB-black key mask for deterministic cache tests. */
    @Synchronized
    internal fun copyColorKeyBlackBitmap(sourceId: Int): Bitmap {
        checkOpen()
        val source = surfaces[sourceId]
            ?: throw IOException("HSP source surface " + sourceId + " does not exist.")
        return cachedBlackKeyBitmap(source).copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IOException("Could not copy HSP color-key cache for surface " + sourceId + ".")
    }

    @Synchronized
    internal fun copyColorKeyCurrentBitmap(sourceId: Int, keyColor: Int): Bitmap {
        checkOpen()
        val source = surfaces[sourceId]
            ?: throw IOException("HSP source surface " + sourceId + " does not exist.")
        return cachedCurrentKeyBitmap(source, keyColor and 0x00FFFFFF)
            .copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IOException("Could not copy HSP current-color key cache for surface " + sourceId + ".")
    }

    @Synchronized
    override fun boxf() {
        val bitmap = activeSurface().bitmap
        boxf(0, 0, bitmap.width - 1, bitmap.height - 1)
    }

    @Synchronized
    override fun color(red: Int, green: Int, blue: Int) {
        currentColor = Color.rgb(red.coerceIn(0, 255), green.coerceIn(0, 255), blue.coerceIn(0, 255))
    }

    @Synchronized
    override fun font(name: String, size: Int, style: Int) {
        require(size > 0) { "HSP font size must be positive." }
        val typefaceStyle = when (style and FONT_STYLE_MASK) {
            FONT_STYLE_BOLD -> Typeface.BOLD
            FONT_STYLE_ITALIC -> Typeface.ITALIC
            FONT_STYLE_BOLD_ITALIC -> Typeface.BOLD_ITALIC
            else -> Typeface.NORMAL
        }
        textPaint.typeface = Typeface.create(name.takeIf { it.isNotBlank() }, typefaceStyle)
        textPaint.textSize = size.toFloat()
    }

    @Synchronized
    override fun gmode(mode: Int, alpha: Int) = gmode(mode, 32, 32, alpha)

    @Synchronized
    override fun gmode(mode: Int, copyWidth: Int, copyHeight: Int, alpha: Int) {
        require(mode in SUPPORTED_GMODE) { "HSP gmode must be between 0 and 7." }
        require(copyWidth >= 0 && copyHeight >= 0) { "HSP gmode copy dimensions cannot be negative." }
        blendMode = mode
        blendAlpha = alpha.coerceIn(0, 256)
        gmodeCopyWidth = copyWidth
        gmodeCopyHeight = copyHeight
    }

    @Synchronized
    override fun copySize(): Pair<Int, Int> = gmodeCopyWidth to gmodeCopyHeight

    @Synchronized
    override fun currentSurfaceSize(): Pair<Int, Int> {
        val bitmap = activeSurface().bitmap
        return bitmap.width to bitmap.height
    }

    @Synchronized
    override fun redraw(enabled: Boolean) {
        // OpenHSP's Bmscr::Send() stops updating the window while fl_udraw == 0.
        // Keep the last presented screen image so Compose invalidations cannot
        // replace a deliberately frozen HSP frame with a cleared Canvas.
        val surface = activeSurface()
        val wasEnabled = surface.shouldPresent
        if (!enabled && activeId == 0 && wasEnabled) {
            surface.suspendedFrame?.let { if (!it.isRecycled) it.recycle() }
            surface.suspendedFrame = surface.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IOException("Could not snapshot the last presented HSP frame.")
        } else if (enabled) {
            surface.suspendedFrame?.let { if (!it.isRecycled) it.recycle() }
            surface.suspendedFrame = null
        }
        surface.shouldPresent = enabled
        if (enabled && !wasEnabled && activeId == 0) presentationRevision++
    }

    /** Presents the visible HSP window (screen ID 0), never an offscreen buffer. */
    @Synchronized
    fun draw(target: Canvas) {
        if (closed) return
        // gsel()/buffer()/screen() change the active drawing Bmscr, never
        // the Android output target. Compose always presents HSP screen 0.
        val screen = surfaces[PRESENTATION_SURFACE_ID] ?: return
        val bitmap = if (screen.shouldPresent) screen.bitmap
            else screen.suspendedFrame ?: screen.bitmap
        // Canvas.width/height can describe the backing surface rather than the
        // current clipped drawing area. Use the clip bounds so Compose/AndroidView
        // presentation remains correct when the game canvas is inset or clipped.
        val clipBounds = Rect()
        val hasClipBounds = target.getClipBounds(clipBounds)
        val bounds = if (hasClipBounds && !clipBounds.isEmpty) {
            clipBounds
        } else {
            Rect(0, 0, target.width, target.height)
        }
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        if (width <= 0f || height <= 0f) return

        val scale = min(width / bitmap.width.toFloat(), height / bitmap.height.toFloat())
        val drawWidth = bitmap.width * scale
        val drawHeight = bitmap.height * scale
        val left = bounds.left + (width - drawWidth) / 2f
        val top = bounds.top + (height - drawHeight) / 2f
        val saveCount = target.save()
        try {
            target.drawColor(Color.BLACK)
            bitmapPaint.color = Color.WHITE
            bitmapPaint.alpha = 255
            if (drawWidth == bitmap.width.toFloat() && drawHeight == bitmap.height.toFloat()) {
                // Avoid a redundant RectF resample when the logical HSP surface
                // already matches the target Canvas pixel dimensions.
                target.drawBitmap(bitmap, left, top, null)
            } else {
                target.drawBitmap(
                    bitmap,
                    null,
                    RectF(left, top, left + drawWidth, top + drawHeight),
                    bitmapPaint
                )
            }
        } finally {
            target.restoreToCount(saveCount)
        }
    }

    private fun drawRegion(
        source: HspWindow,
        sourceRect: Rect,
        destinationRect: RectF,
        filter: Boolean = true,
        rotationDegrees: Float = 0f,
        rotationPivotX: Float? = null,
        rotationPivotY: Float? = null,
        applyGmode: Boolean = true
    ) {
        if (sourceRect.width() <= 0 || sourceRect.height() <= 0 ||
            destinationRect.width() <= 0f || destinationRect.height() <= 0f
        ) return
        val destination = activeSurface()
        val effectiveMode = if (applyGmode) blendMode else 0
        if (effectiveMode == ADDITIVE_BLEND || effectiveMode == SUBTRACTIVE_BLEND) {
            drawArithmeticBlend(
                source, sourceRect, destinationRect, filter,
                rotationDegrees, rotationPivotX, rotationPivotY, effectiveMode
            )
            markSurfaceChanged(destination)
            return
        }
        if (effectiveMode == COLOR_KEY_BLACK || effectiveMode == COLOR_KEY_CURRENT) {
            // Mode 2 uses a cached alpha mask per source surface; mode 4 retains
            // dynamic current-color keying and gfrate blending.
            drawColorKeyBlend(
                source, sourceRect, destinationRect, filter,
                rotationDegrees, rotationPivotX, rotationPivotY, effectiveMode
            )
            markSurfaceChanged(destination)
            return
        }
        if (effectiveMode == PIXEL_ALPHA_BLEND &&
            sourceRect.width() > 0 && sourceRect.height() > 0 &&
            sourceRect.right + sourceRect.width() <= source.bitmap.width &&
            sourceRect.bottom <= source.bitmap.height &&
            rotationDegrees == 0f &&
            drawPixelAlphaBlend(source, sourceRect, destinationRect)
        ) {
            markSurfaceChanged(destination)
            return
        }

        bitmapPaint.color = Color.WHITE
        bitmapPaint.isFilterBitmap = filter
        bitmapPaint.alpha = if (effectiveMode == ALPHA_BLEND) {
            ((blendAlpha * 255) / 256).coerceIn(0, 255)
        } else {
            255
        }
        bitmapPaint.xfermode = null
        val canvas = destination.canvas
        val saveCount = canvas.save()
        try {
            if (rotationDegrees != 0f) {
                canvas.rotate(
                    rotationDegrees,
                    rotationPivotX ?: destinationRect.centerX(),
                    rotationPivotY ?: destinationRect.centerY()
                )
            }
            canvas.drawBitmap(source.bitmap, sourceRect, destinationRect, bitmapPaint)
        } finally {
            canvas.restoreToCount(saveCount)
            bitmapPaint.alpha = 255
            bitmapPaint.xfermode = null
            bitmapPaint.isFilterBitmap = true
        }
        markSurfaceChanged(destination)
    }

    /** HSP modes 2/4 use cached alpha masks; mode 4 applies gfrate in Canvas. */
    /**
     * OpenHSP gmode 7 stores the per-channel blend mask immediately to the right
     * of the source image. Each mask RGB component independently blends one
     * destination channel with the corresponding source channel.
     */
    private fun drawPixelAlphaBlend(
        source: HspWindow,
        sourceRect: Rect,
        destinationRect: RectF
    ): Boolean {
        val destination = activeSurface()
        val sourceBitmap = source.bitmap
        val targetBitmap = destination.bitmap
        val left = kotlin.math.floor(destinationRect.left).toInt().coerceAtLeast(0)
        val top = kotlin.math.floor(destinationRect.top).toInt().coerceAtLeast(0)
        val right = kotlin.math.ceil(destinationRect.right).toInt().coerceAtMost(targetBitmap.width)
        val bottom = kotlin.math.ceil(destinationRect.bottom).toInt().coerceAtMost(targetBitmap.height)
        if (right <= left || bottom <= top) return true

        val width = right - left
        val height = bottom - top
        val destinationPixels = IntArray(width * height)
        val sourceWidthPixels = sourceRect.width()
        val sourceHeightPixels = sourceRect.height()
        val sourcePixelCount = sourceWidthPixels * sourceHeightPixels
        val sourcePixels = IntArray(sourcePixelCount)
        val maskPixels = IntArray(sourcePixelCount)
        targetBitmap.getPixels(destinationPixels, 0, width, left, top, width, height)
        sourceBitmap.getPixels(
            sourcePixels, 0, sourceWidthPixels, sourceRect.left, sourceRect.top,
            sourceWidthPixels, sourceHeightPixels
        )
        sourceBitmap.getPixels(
            maskPixels, 0, sourceWidthPixels, sourceRect.right, sourceRect.top,
            sourceWidthPixels, sourceHeightPixels
        )
        val sourceWidth = sourceRect.width().toDouble()
        val sourceHeight = sourceRect.height().toDouble()
        val targetWidth = destinationRect.width().toDouble()
        val targetHeight = destinationRect.height().toDouble()
        if (targetWidth <= 0.0 || targetHeight <= 0.0) return true
        for (row in 0 until height) {
            for (column in 0 until width) {
                val u = ((left + column + 0.5 - destinationRect.left) / targetWidth)
                    .coerceIn(0.0, 0.999999)
                val v = ((top + row + 0.5 - destinationRect.top) / targetHeight)
                    .coerceIn(0.0, 0.999999)
                val sx = (u * sourceWidth).toInt().coerceIn(0, sourceRect.width() - 1)
                val sy = (v * sourceHeight).toInt().coerceIn(0, sourceRect.height() - 1)
                val sample = sy * sourceRect.width() + sx
                val sourcePixel = sourcePixels[sample]
                val maskPixel = maskPixels[sample]
                val destinationPixel = destinationPixels[row * width + column]
                fun blend(shift: Int): Int {
                    val alpha = (maskPixel ushr shift) and 0xFF
                    val foreground = (sourcePixel ushr shift) and 0xFF
                    val background = (destinationPixel ushr shift) and 0xFF
                    return (foreground * alpha + background * (255 - alpha) + 127) / 255
                }
                destinationPixels[row * width + column] =
                    (destinationPixel and -0x1000000) or
                    (blend(16) shl 16) or (blend(8) shl 8) or blend(0)
            }
        }
        targetBitmap.setPixels(destinationPixels, 0, width, left, top, width, height)
        return true
    }

    private fun drawColorKeyBlend(
        source: HspWindow,
        sourceRect: Rect,
        destinationRect: RectF,
        filter: Boolean,
        rotationDegrees: Float,
        rotationPivotX: Float?,
        rotationPivotY: Float?,
        mode: Int
    ) {
        val rate = blendAlpha.coerceIn(0, 256)
        if (mode == COLOR_KEY_CURRENT && rate == 0) return
        val keyedBitmap = if (mode == COLOR_KEY_BLACK) {
            cachedBlackKeyBitmap(source)
        } else {
            cachedCurrentKeyBitmap(source, currentColor and 0x00FFFFFF)
        }

        bitmapPaint.color = Color.WHITE
        bitmapPaint.alpha = if (mode == COLOR_KEY_BLACK) 255
            else ((rate * 255) / 256).coerceIn(0, 255)
        bitmapPaint.isFilterBitmap = filter
        bitmapPaint.xfermode = null
        val canvas = activeSurface().canvas
        val saveCount = canvas.save()
        try {
            if (rotationDegrees != 0f) {
                canvas.rotate(
                    rotationDegrees,
                    rotationPivotX ?: destinationRect.centerX(),
                    rotationPivotY ?: destinationRect.centerY()
                )
            }
            canvas.drawBitmap(keyedBitmap, sourceRect, destinationRect, bitmapPaint)
        } finally {
            canvas.restoreToCount(saveCount)
            bitmapPaint.alpha = 255
            bitmapPaint.xfermode = null
            bitmapPaint.isFilterBitmap = true
        }
    }

    /** HSP modes 5/6 are channel arithmetic, not Porter-Duff blend approximations. */
    private fun drawArithmeticBlend(
        source: HspWindow,
        sourceRect: Rect,
        destinationRect: RectF,
        filter: Boolean,
        rotationDegrees: Float,
        rotationPivotX: Float?,
        rotationPivotY: Float?,
        mode: Int
    ) {
        val rate = blendAlpha.coerceIn(0, 256)
        if (rate == 0) return

        val destinationSurface = activeSurface()
        val destination = destinationSurface.bitmap
        val sourceBitmap = source.bitmap
        val pivotX = rotationPivotX ?: destinationRect.centerX()
        val pivotY = rotationPivotY ?: destinationRect.centerY()
        val radians = Math.toRadians(rotationDegrees.toDouble())
        val cosine = kotlin.math.cos(radians)
        val sine = kotlin.math.sin(radians)
        val corners = listOf(
            destinationRect.left.toDouble() to destinationRect.top.toDouble(),
            destinationRect.right.toDouble() to destinationRect.top.toDouble(),
            destinationRect.right.toDouble() to destinationRect.bottom.toDouble(),
            destinationRect.left.toDouble() to destinationRect.bottom.toDouble()
        )
        val rotated = if (rotationDegrees == 0f) corners else corners.map { (x, y) ->
            val dx = x - pivotX.toDouble()
            val dy = y - pivotY.toDouble()
            (pivotX + dx * cosine - dy * sine) to (pivotY + dx * sine + dy * cosine)
        }
        val left = kotlin.math.floor(rotated.minOf { it.first }).toInt().coerceAtLeast(0)
        val top = kotlin.math.floor(rotated.minOf { it.second }).toInt().coerceAtLeast(0)
        val right = kotlin.math.ceil(rotated.maxOf { it.first }).toInt().coerceAtMost(destination.width)
        val bottom = kotlin.math.ceil(rotated.maxOf { it.second }).toInt().coerceAtMost(destination.height)
        if (right <= left || bottom <= top) return

        val regionWidth = right - left
        val regionHeight = bottom - top
        val destinationPixels = arithmeticDestinationPixels(
            destinationSurface, regionWidth * regionHeight
        )
        destination.getPixels(
            destinationPixels, 0, regionWidth, left, top, regionWidth, regionHeight
        )
        val sourcePixels = arithmeticSourcePixels(source)

        val sourceWidth = sourceRect.width().toDouble()
        val sourceHeight = sourceRect.height().toDouble()
        val targetWidth = destinationRect.width().toDouble()
        val targetHeight = destinationRect.height().toDouble()
        if (sourceWidth <= 0.0 || sourceHeight <= 0.0 ||
            targetWidth <= 0.0 || targetHeight <= 0.0
        ) return

        for (row in 0 until regionHeight) {
            for (column in 0 until regionWidth) {
                val destinationX = left + column + 0.5
                val destinationY = top + row + 0.5
                val dx = destinationX - pivotX.toDouble()
                val dy = destinationY - pivotY.toDouble()
                val unrotatedX = if (rotationDegrees == 0f) destinationX
                    else pivotX + dx * cosine + dy * sine
                val unrotatedY = if (rotationDegrees == 0f) destinationY
                    else pivotY - dx * sine + dy * cosine
                val u = (unrotatedX - destinationRect.left) / targetWidth
                val v = (unrotatedY - destinationRect.top) / targetHeight
                if (u < 0.0 || u >= 1.0 || v < 0.0 || v >= 1.0) continue

                val sourceX = sourceRect.left + u * sourceWidth
                val sourceY = sourceRect.top + v * sourceHeight
                if (sourceX < 0.0 || sourceY < 0.0 ||
                    sourceX >= sourceBitmap.width || sourceY >= sourceBitmap.height
                ) continue

                val sourcePixel = sampleBlendSourcePixel(
                    sourcePixels, sourceBitmap.width, sourceBitmap.height,
                    sourceX, sourceY, filter
                )
                val sourceAlpha = (sourcePixel ushr 24) and 0xFF
                val effectiveRate = (rate * sourceAlpha + 127) / 255
                if (effectiveRate == 0) continue

                val pixelIndex = row * regionWidth + column
                val destinationPixel = destinationPixels[pixelIndex]
                val red = blendArithmeticChannel(
                    (destinationPixel ushr 16) and 0xFF,
                    (sourcePixel ushr 16) and 0xFF, effectiveRate, mode
                )
                val green = blendArithmeticChannel(
                    (destinationPixel ushr 8) and 0xFF,
                    (sourcePixel ushr 8) and 0xFF, effectiveRate, mode
                )
                val blue = blendArithmeticChannel(
                    destinationPixel and 0xFF,
                    sourcePixel and 0xFF, effectiveRate, mode
                )
                destinationPixels[pixelIndex] = (destinationPixel and -0x1000000) or
                    (red shl 16) or (green shl 8) or blue
            }
        }
        destination.setPixels(
            destinationPixels, 0, regionWidth, left, top, regionWidth, regionHeight
        )
    }

    private fun blendArithmeticChannel(
        destinationValue: Int,
        sourceValue: Int,
        effectiveRate: Int,
        mode: Int
    ): Int {
        val contribution = (sourceValue * effectiveRate) ushr 8
        return if (mode == ADDITIVE_BLEND) {
            (destinationValue + contribution).coerceAtMost(255)
        } else {
            (destinationValue - contribution).coerceAtLeast(0)
        }
    }

    private fun arithmeticSourcePixels(source: HspWindow): IntArray {
        val bitmap = source.bitmap
        val required = bitmap.width * bitmap.height
        var pixels = source.arithmeticSourcePixels
        if (pixels == null || pixels.size < required) {
            pixels = IntArray(required)
            source.arithmeticSourcePixels = pixels
            source.arithmeticSourcePixelsValid = false
        }
        if (!source.arithmeticSourcePixelsValid) {
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            source.arithmeticSourcePixelsValid = true
            arithmeticSourceSnapshotBuildCount++
        }
        return pixels
    }

    private fun arithmeticDestinationPixels(destination: HspWindow, required: Int): IntArray {
        var pixels = destination.arithmeticDestinationPixels
        if (pixels == null || pixels.size < required) {
            pixels = IntArray(required)
            destination.arithmeticDestinationPixels = pixels
            arithmeticScratchAllocationCount++
        }
        return pixels
    }

    private fun sampleBlendSourcePixel(
        pixels: IntArray,
        bitmapWidth: Int,
        bitmapHeight: Int,
        sourceX: Double,
        sourceY: Double,
        filter: Boolean
    ): Int {
        if (!filter) {
            return pixels[sourceY.toInt() * bitmapWidth + sourceX.toInt()]
        }

        val sampleX = sourceX - 0.5
        val sampleY = sourceY - 0.5
        val floorX = kotlin.math.floor(sampleX)
        val floorY = kotlin.math.floor(sampleY)
        val x0 = floorX.toInt().coerceIn(0, bitmapWidth - 1)
        val y0 = floorY.toInt().coerceIn(0, bitmapHeight - 1)
        val x1 = (floorX.toInt() + 1).coerceIn(0, bitmapWidth - 1)
        val y1 = (floorY.toInt() + 1).coerceIn(0, bitmapHeight - 1)
        val fractionX = (sampleX - floorX).coerceIn(0.0, 1.0)
        val fractionY = (sampleY - floorY).coerceIn(0.0, 1.0)
        val topLeft = pixels[y0 * bitmapWidth + x0]
        val topRight = pixels[y0 * bitmapWidth + x1]
        val bottomLeft = pixels[y1 * bitmapWidth + x0]
        val bottomRight = pixels[y1 * bitmapWidth + x1]

        fun channel(shift: Int): Int {
            val top = ((topLeft ushr shift) and 0xFF) * (1.0 - fractionX) +
                ((topRight ushr shift) and 0xFF) * fractionX
            val bottom = ((bottomLeft ushr shift) and 0xFF) * (1.0 - fractionX) +
                ((bottomRight ushr shift) and 0xFF) * fractionX
            return (top * (1.0 - fractionY) + bottom * fractionY + 0.5)
                .toInt().coerceIn(0, 255)
        }
        return (channel(24) shl 24) or
            (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun validateAssetName(name: String, command: String) {
        if (name.isBlank() || name.startsWith("/") || name.contains(':') || name.indexOf(0.toChar()) >= 0) {
            throw IOException("Invalid HSP " + command + " asset name.")
        }
    }

    private fun readBoundedAsset(input: InputStream): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            total += count.toLong()
            if (total > MAX_ASSET_BYTES) {
                throw IOException("HSP bitmap exceeds the configured asset-size limit.")
            }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun createSurface(id: Int, width: Int, height: Int) {
        validateDimensions(width, height)
        val bitmap = MutableArgbBitmapDecoder.create(width, height)
        val old = surfaces.put(id, HspWindow(bitmap, Canvas(bitmap)))
        old?.let(::recycleSurface)
        if (id == PRESENTATION_SURFACE_ID) presentationRevision++
    }

    private fun cachedBlackKeyBitmap(source: HspWindow): Bitmap {
        var cached = source.colorKeyBlackBitmap
        if (cached == null || cached.isRecycled ||
            cached.width != source.bitmap.width || cached.height != source.bitmap.height
        ) {
            cached = MutableArgbBitmapDecoder.create(source.bitmap.width, source.bitmap.height)
            source.colorKeyBlackBitmap = cached
            source.colorKeyBlackBitmapValid = false
            colorKeyBitmapAllocationCount++
        }
        if (!source.colorKeyBlackBitmapValid) {
            updateColorTransparent(source, cached, Color.BLACK)
            source.colorKeyBlackBitmapValid = true
            colorKeyCacheBuildCount++
        }
        return cached
    }

    private fun cachedCurrentKeyBitmap(source: HspWindow, keyColor: Int): Bitmap {
        var cached = source.colorKeyCurrentBitmap
        if (cached == null || cached.isRecycled ||
            cached.width != source.bitmap.width || cached.height != source.bitmap.height
        ) {
            cached = MutableArgbBitmapDecoder.create(source.bitmap.width, source.bitmap.height)
            source.colorKeyCurrentBitmap = cached
            source.colorKeyCurrentBitmapValid = false
            colorKeyBitmapAllocationCount++
        }
        if (!source.colorKeyCurrentBitmapValid || source.colorKeyCurrentColor != keyColor) {
            updateColorTransparent(source, cached, keyColor)
            source.colorKeyCurrentColor = keyColor
            source.colorKeyCurrentBitmapValid = true
            currentColorKeyCacheBuildCount++
        }
        return cached
    }

    /**
     * Rebuilds a keyed mask in-place. Animated source surfaces can be modified
     * every frame; invalidating must not recycle/reallocate a full-size Bitmap
     * and IntArray on every subsequent gcopy/gzoom.
     */
    private fun updateColorTransparent(source: HspWindow, target: Bitmap, keyColor: Int) {
        val bitmap = source.bitmap
        val pixelCount = bitmap.width * bitmap.height
        var pixels = source.colorKeyPixelScratch
        if (pixels == null || pixels.size < pixelCount) {
            pixels = IntArray(pixelCount)
            source.colorKeyPixelScratch = pixels
            colorKeyPixelScratchAllocationCount++
        }
        bitmap.getPixels(
            pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height
        )
        val key = keyColor and 0x00FFFFFF
        for (index in 0 until pixelCount) {
            if ((pixels[index] and 0x00FFFFFF) == key) pixels[index] = 0
        }
        target.setHasAlpha(true)
        target.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    }

    private fun markSurfaceChanged(surface: HspWindow) {
        // Preserve allocated masks and scratch storage; the next use refreshes
        // their contents in-place. This bounds both live bitmap count and GC churn.
        surface.colorKeyBlackBitmapValid = false
        surface.colorKeyCurrentBitmapValid = false
        surface.arithmeticSourcePixelsValid = false
        if (surfaces[PRESENTATION_SURFACE_ID] === surface && surface.shouldPresent) {
            presentationRevision++
        }
    }

    private fun recycleSurface(surface: HspWindow) {
        if (!surface.bitmap.isRecycled) surface.bitmap.recycle()
        surface.suspendedFrame?.let { if (!it.isRecycled) it.recycle() }
        surface.colorKeyBlackBitmap?.let { if (!it.isRecycled) it.recycle() }
        surface.colorKeyCurrentBitmap?.let { if (!it.isRecycled) it.recycle() }
        surface.suspendedFrame = null
        surface.colorKeyBlackBitmap = null
        surface.colorKeyBlackBitmapValid = false
        surface.colorKeyCurrentBitmap = null
        surface.colorKeyCurrentBitmapValid = false
        surface.colorKeyCurrentColor = null
        surface.colorKeyPixelScratch = null
        surface.arithmeticSourcePixelsValid = false
        surface.arithmeticSourcePixels = null
        surface.arithmeticDestinationPixels = null
        surface.fillScanline = null
    }

    private fun activeSurface(): HspWindow =
        surfaces[activeId] ?: throw IOException("The selected HSP surface is unavailable.")



    private fun validateDimensions(width: Int, height: Int) {
        require(width in 1..MAX_SURFACE_DIMENSION && height in 1..MAX_SURFACE_DIMENSION)
        require(width.toLong() * height.toLong() <= MAX_SURFACE_PIXELS) {
            "HSP surface exceeds the configured pixel limit."
        }
    }

    private fun checkOpen() {
        check(!closed) { "The HSP Canvas renderer is closed." }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        surfaces.values.forEach(::recycleSurface)
        surfaces.clear()
    }

    companion object {
        private const val PRESENTATION_SURFACE_ID = 0
        const val DEFAULT_WIDTH = 800
        const val DEFAULT_HEIGHT = 600
        private const val DEFAULT_FONT_SIZE = 16
        private const val MAX_SURFACE_DIMENSION = 8192
        private const val MAX_SURFACE_PIXELS = 16L * 1024L * 1024L
        private const val MAX_ASSET_BYTES = 32L * 1024L * 1024L
        private const val FONT_STYLE_MASK = 0x03
        private const val FONT_STYLE_BOLD = 0x01
        private const val FONT_STYLE_ITALIC = 0x02
        private const val FONT_STYLE_BOLD_ITALIC = FONT_STYLE_BOLD or FONT_STYLE_ITALIC
        private const val MES_NO_LINE_BREAK = 1
        private const val MES_SHADOW = 2
        private const val MES_OUTLINE = 4
        private const val COLOR_KEY_BLACK = 2
        private const val ALPHA_BLEND = 3
        private const val ADDITIVE_BLEND = 5
        private const val COLOR_KEY_ALPHA = 4
        private const val COLOR_KEY_CURRENT = 4
        private const val SUBTRACTIVE_BLEND = 6
        private const val PIXEL_ALPHA_BLEND = 7
        private val SUPPORTED_GMODE = 0..7
    }
}
