package io.github.helterfall.ramen.runtime.hsp3

import android.graphics.BitmapFactory
import java.io.IOException
import java.io.InputStream

/** Read-only storage adapter for diagnostic execution. */
internal class Hsp3DiagnosticReadOnlyStorage(
    private val delegate: Hsp3FileStorage
) : Hsp3FileStorage {
    override fun read(name: String): ByteArray? = delegate.read(name)
    override fun size(name: String): Long? = delegate.size(name)
    override fun write(name: String, offset: Int, bytes: ByteArray) = Unit
    override fun delete(name: String): Boolean = false
    override fun mkdir(name: String): Boolean = false
    override fun chdir(name: String): Boolean = delegate.chdir(name)
    override fun dirlist(name: String, pattern: String, mode: Int): String = delegate.dirlist(name, pattern, mode)
    override fun copy(source: String, destination: String): Boolean = false
    override fun directoryInfo(index: Int): String = delegate.directoryInfo(index)
}

/**
 * Renderer contract for SCAN. It mirrors argument/surface guards but allocates
 * no Bitmap/Canvas, keeping diagnostic runs cheap and isolated from game UI.
 */
internal class Hsp3DiagnosticGraphics(
    private val openAsset: (String) -> InputStream?
) : Hsp3Graphics {
    private data class Surface(val width: Int, val height: Int)
    private data class CellGrid(val width: Int, val height: Int, val baseX: Int, val baseY: Int)

    private val surfaces = linkedMapOf<Int, Surface>()
    private val placeholderSurfaces = linkedMapOf<Int, Surface>()
    private val cellGrids = linkedMapOf<Int, CellGrid>()
    private var activeId = 0
    private var cursorX = 0
    private var cursorY = 0
    private var currentColor = 0xFFFFFFFF.toInt()
    private var copyWidth = 32
    private var copyHeight = 32
    private var closed = false

    override fun screen(id: Int, width: Int, height: Int) = createSurface("screen", id, width, height)
    override fun buffer(id: Int, width: Int, height: Int) = createSurface("buffer", id, width, height)

    private fun createSurface(kind: String, id: Int, width: Int, height: Int) {
        checkOpen()
        require(id >= 0) { "HSP $kind window ID must be non-negative (was $id)." }
        val axisValid = width in 1..MAX_SURFACE_DIMENSION && height in 1..MAX_SURFACE_DIMENSION
        val pixels = width.toLong() * height.toLong()
        if (!axisValid || pixels !in 1L..MAX_SURFACE_PIXELS) {
            // Keep a fallback for downstream diagnostics, but not in the valid-surface map.
            surfaces.remove(id)
            cellGrids.remove(id)
            placeholderSurfaces[id] =
                Surface(Hsp3CanvasRenderer.DEFAULT_WIDTH, Hsp3CanvasRenderer.DEFAULT_HEIGHT)
            activeId = id
            throw IllegalArgumentException(
                "HSP $kind($id) requested " + width + "x" + height +
                    "; renderer limit is 1.." + MAX_SURFACE_DIMENSION +
                    " per axis and " + MAX_SURFACE_PIXELS + " pixels total."
            )
        }
        placeholderSurfaces.remove(id)
        surfaces[id] = Surface(width, height)
        cellGrids.remove(id)
        activeId = id
    }

    override fun gsel(id: Int) {
        checkOpen()
        if (!surfaces.containsKey(id) && !placeholderSurfaces.containsKey(id)) {
            throw IOException("HSP gsel selected window $id before it was created.")
        }
        activeId = id
    }

    override fun picload(name: String) {
        checkOpen()
        readImageDimensions(name, "picload")
    }

    override fun celload(name: String, id: Int, mode: Int): Int {
        checkOpen()
        val dimensions = readImageDimensions(name, "celload")
        val target = if (id >= 0) id else generateSequence(1) { it + 1 }
            .first { !surfaces.containsKey(it) && !placeholderSurfaces.containsKey(it) }
        placeholderSurfaces.remove(target)
        surfaces[target] = Surface(dimensions.first, dimensions.second)
        cellGrids.remove(target)
        return target
    }

    /**
     * Bounds-only image probe. BitmapFactory handles Android-supported formats;
     * the BMP header fallback mirrors MutableArgbBitmapDecoder without
     * allocating the pixel plane used by the game renderer.
     */
    private fun readImageDimensions(name: String, operation: String): Pair<Int, Int> {
        val stream = openAsset(name)
            ?: throw IOException("HSP $operation resource '$name' was not found.")
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        stream.use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth > 0 && options.outHeight > 0) {
            return options.outWidth to options.outHeight
        }

        val headerStream = openAsset(name)
            ?: throw IOException("HSP $operation resource '$name' was not found.")
        val header = ByteArray(26)
        var offset = 0
        headerStream.use { input ->
            while (offset < header.size) {
                val count = input.read(header, offset, header.size - offset)
                if (count < 0) break
                offset += count
            }
        }
        if (offset < header.size || header[0] != 'B'.code.toByte() || header[1] != 'M'.code.toByte()) {
            throw IOException("HSP $operation resource '$name' has no decodable image dimensions.")
        }
        fun u16(at: Int): Int = (header[at].toInt() and 0xFF) or
            ((header[at + 1].toInt() and 0xFF) shl 8)
        fun u32(at: Int): Int = u16(at) or (u16(at + 2) shl 16)
        val dibSize = u32(14)
        if (dibSize !in setOf(12, 40, 52, 56, 108, 124)) {
            throw IOException("HSP $operation BMP '$name' uses an unsupported DIB header.")
        }
        val width: Int
        val height: Int
        if (dibSize == 12) {
            width = u16(18)
            height = u16(20)
        } else {
            width = u32(18)
            val signedHeight = u32(22)
            if (signedHeight == Int.MIN_VALUE) {
                throw IOException("HSP $operation BMP '$name' has an invalid height.")
            }
            height = kotlin.math.abs(signedHeight)
        }
        if (width <= 0 || height <= 0 ||
            width > 8192 || height > 8192 || width.toLong() * height.toLong() > 16L * 1024L * 1024L
        ) {
            throw IOException("HSP $operation BMP '$name' has invalid or oversized dimensions.")
        }
        return width to height
    }

    override fun celdiv(id: Int, cellWidth: Int, cellHeight: Int, baseX: Int, baseY: Int) {
        checkOpen()
        val surface = surfaces[id] ?: throw IOException("HSP celdiv source surface $id does not exist.")
        require(cellWidth > 0 && cellHeight > 0) {
            "HSP celdiv cell dimensions must be positive (was " + cellWidth + "x" + cellHeight + ")."
        }
        if (baseX !in 0..cellWidth || baseY !in 0..cellHeight) {
            throw IOException("HSP celdiv base point ($baseX,$baseY) is outside the cell.")
        }
        cellGrids[id] = CellGrid(cellWidth, cellHeight, baseX, baseY)
        // Keep the variable live for parity with the real renderer's source lookup.
        if (surface.width <= 0 || surface.height <= 0) throw IOException("HSP celdiv source is empty.")
    }

    override fun celput(id: Int, cellIndex: Int, zoomX: Double, zoomY: Double, angleRadians: Double) {
        checkOpen()
        val surface = surfaces[id] ?: throw IOException("HSP celput source surface $id does not exist.")
        require(cellIndex >= 0) { "HSP celput cell index cannot be negative (was $cellIndex)." }
        val grid = cellGrids[id] ?: CellGrid(surface.width, surface.height, 0, 0)
        val columns = (surface.width + grid.width - 1) / grid.width
        val rows = (surface.height + grid.height - 1) / grid.height
        require(cellIndex < columns * rows) {
            "HSP celput cell $cellIndex is outside the " + columns + "x" + rows + " cell grid."
        }
        require(zoomX >= 0.0 && zoomY >= 0.0 && zoomX.isFinite() && zoomY.isFinite()) {
            "HSP celput zoom must be finite and non-negative."
        }
        cursorX += (grid.width * zoomX).toInt().coerceAtLeast(0)
    }

    override fun gcopy(sourceId: Int, sourceX: Int, sourceY: Int, width: Int, height: Int, destX: Int, destY: Int) {
        checkOpen()
        require(width >= 0 && height >= 0) { "HSP gcopy dimensions must be non-negative." }
        if (!surfaces.containsKey(sourceId)) throw IOException("HSP gcopy source window $sourceId does not exist.")
        activeSurface()
    }

    override fun gzoom(
        destWidth: Int, destHeight: Int, sourceId: Int, sourceX: Int, sourceY: Int,
        sourceWidth: Int, sourceHeight: Int, quality: Int
    ) {
        checkOpen()
        require(destWidth >= 0 && destHeight >= 0 && sourceWidth >= 0 && sourceHeight >= 0) {
            "HSP gzoom dimensions must be non-negative."
        }
        if (!surfaces.containsKey(sourceId)) throw IOException("HSP gzoom source window $sourceId does not exist.")
        activeSurface()
    }

    override fun grotate(sourceId: Int, sourceX: Int, sourceY: Int, angleRadians: Double, destWidth: Int, destHeight: Int) {
        checkOpen()
        require(destWidth >= 0 && destHeight >= 0) { "HSP grotate destination dimensions must be non-negative." }
        if (!surfaces.containsKey(sourceId)) throw IOException("HSP grotate source window $sourceId does not exist.")
        activeSurface()
    }

    override fun width(width: Int, height: Int) = createSurface("width", 0, width, height)
    override fun boxf(x1: Int, y1: Int, x2: Int, y2: Int) { activeSurface() }
    override fun mes(value: String) { activeSurface() }
    override fun mes(value: String, flags: Int) { activeSurface() }
    override fun pos(x: Int, y: Int) { cursorX = x; cursorY = y }
    override fun color(red: Int, green: Int, blue: Int) {
        currentColor = (0xFF shl 24) or (red.coerceIn(0,255) shl 16) or
            (green.coerceIn(0,255) shl 8) or blue.coerceIn(0,255)
    }
    override fun font(name: String, size: Int, style: Int) {
        require(size > 0) { "HSP font size must be positive (was $size)." }
    }
    override fun gmode(mode: Int, alpha: Int) = gmode(mode, 32, 32, alpha)
    override fun gmode(mode: Int, copyWidth: Int, copyHeight: Int, alpha: Int) {
        require(mode in 0..7) { "HSP gmode must be between 0 and 7 (was $mode)." }
        require(copyWidth >= 0 && copyHeight >= 0) { "HSP gmode copy dimensions must be non-negative." }
        this.copyWidth = copyWidth
        this.copyHeight = copyHeight
    }
    override fun redraw(enabled: Boolean) = Unit
    override fun cls(mode: Int) { activeSurface() }
    override fun title(value: String) = Unit
    override fun palette(arguments: List<Hsp3RuntimeValue?>) = Unit
    override fun grect(centerX: Int, centerY: Int, angleRadians: Double, width: Int, height: Int) { activeSurface() }
    override fun hsvcolor(hue: Int, saturation: Int, value: Int) = Unit
    override fun line(x1: Int, y1: Int, x2: Int, y2: Int) { activeSurface() }
    override fun circle(x1: Int, y1: Int, x2: Int, y2: Int, filled: Boolean) { activeSurface() }
    override fun gradf(x1: Int, y1: Int, x2: Int, y2: Int, mode: Int, color1: Int, color2: Int) { activeSurface() }
    override fun bmpsave(name: String) = Unit

    override fun currentPosition(): Pair<Int, Int> = cursorX to cursorY
    override fun currentSurfaceSize(): Pair<Int, Int> {
        val surface = placeholderSurfaces[activeId] ?: surfaces[activeId]
            ?: return Hsp3CanvasRenderer.DEFAULT_WIDTH to Hsp3CanvasRenderer.DEFAULT_HEIGHT
        return surface.width to surface.height
    }
    override fun surfaceSize(id: Int): Pair<Int, Int> {
        val surface = placeholderSurfaces[id] ?: surfaces[id]
            ?: return Hsp3CanvasRenderer.DEFAULT_WIDTH to Hsp3CanvasRenderer.DEFAULT_HEIGHT
        return surface.width to surface.height
    }
    override fun copySize(): Pair<Int, Int> = copyWidth to copyHeight
    override fun info(index: Int): Int = when (index) {
        3 -> activeId
        6 -> currentSurfaceSize().first - 1
        7 -> currentSurfaceSize().second - 1
        10, 12, 26 -> currentSurfaceSize().first
        11, 13, 27 -> currentSurfaceSize().second
        16 -> (currentColor ushr 16) and 0xFF
        17 -> (currentColor ushr 8) and 0xFF
        18 -> currentColor and 0xFF
        22 -> cursorX
        23 -> cursorY
        else -> 0
    }

    private fun activeSurface(): Surface =
        placeholderSurfaces[activeId] ?: surfaces[activeId]
        ?: throw IOException("HSP operation used window $activeId before screen/buffer created it.")

    private fun checkOpen() {
        check(!closed) { "HSP diagnostic graphics validator is closed." }
    }

    override fun close() {
        closed = true
        surfaces.clear()
        placeholderSurfaces.clear()
        cellGrids.clear()
    }

    companion object {
        private const val MAX_SURFACE_DIMENSION = 8192
        private const val MAX_SURFACE_PIXELS = 16L * 1024L * 1024L
    }
}
