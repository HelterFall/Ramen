package io.github.helterfall.ramen.runtime.hsp3

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Hsp3CanvasBmpTest {
    @Test
    fun bufferAutomaticallySelectsItsOwnBmscrAndKeepsPerSurfaceGraphicsState() {
        val renderer = Hsp3CanvasRenderer({ null }, logicalWidth = 2, logicalHeight = 2)
        try {
            renderer.screen(0, 2, 2)
            renderer.pos(1, 1)
            renderer.color(0, 255, 0)

            // OpenHSP buffer() switches the active Bmscr immediately.
            renderer.buffer(1, 2, 2)
            assertEquals(0 to 0, renderer.currentPosition())
            renderer.color(255, 0, 0)
            renderer.boxf(0, 0, 0, 0)
            assertEquals(0 to 0, renderer.currentPosition())

            renderer.gsel(0)
            assertEquals(1 to 1, renderer.currentPosition())
            renderer.boxf(1, 1, 1, 1)

            // New ARGB_8888 surfaces begin transparent; the game window composites
            // that untouched area over black when it is presented.
            assertEquals(Color.TRANSPARENT, pixel(renderer, 0, 0, 0))
            assertEquals(Color.GREEN, pixel(renderer, 0, 1, 1))
            assertEquals(Color.RED, pixel(renderer, 1, 0, 0))
            assertEquals(Color.TRANSPARENT, pixel(renderer, 1, 1, 1))
        } finally {
            renderer.close()
        }
    }

    @Test
    fun screenAndBufferIdsShareIndependentBitmapCanvasContexts() {
        val renderer = Hsp3CanvasRenderer({ null }, logicalWidth = 4, logicalHeight = 4)
        try {
            renderer.screen(2, 8, 8)
            renderer.color(255, 0, 0)
            renderer.boxf(0, 0, 1, 1)
            renderer.buffer(3, 8, 8)
            renderer.color(0, 255, 0)
            renderer.boxf(0, 0, 7, 7)
            val sourcePixel = pixel(renderer, 3, 1, 1)
            println("multi-window source pixel=0x" + sourcePixel.toUInt().toString(16))
            assertEquals(Color.GREEN, sourcePixel)
            renderer.gsel(2)
            renderer.gcopy(3, 0, 0, 8, 8, 0, 0)
            val copiedPixel = pixel(renderer, 2, 1, 1)
            println("multi-window gcopy destination pixel=0x" + copiedPixel.toUInt().toString(16))
            assertEquals(sourcePixel, copiedPixel)
            renderer.celdiv(3, 4, 4)
            renderer.pos(4, 4)
            renderer.celput(3, 1, 1.0, 1.0, 0.0)
            assertEquals(Color.GREEN, pixel(renderer, 2, 5, 5))
            assertEquals(Color.GREEN, pixel(renderer, 3, 7, 7))
            assertEquals(Color.TRANSPARENT, pixel(renderer, 0, 0, 0))
        } finally { renderer.close() }
    }
    @Test
    fun runtimeFailureIncludesCommandIdSourceOffsetAndHostLocation() {
        val renderer = Hsp3CanvasRenderer({ null }, logicalWidth = 8, logicalHeight = 8)
        try {
            fun expression(value: Int) = Hsp3Expression(
                Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
            )
            val failing = Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_EXTCMD,
                Hsp3CommandIds.GZOOM,
                listOf(-1, 8, 0, 0, 0, 8, 8, 0).map(::expression)
            ).also { it.sourceCodeOffset = 0x42 }

            val snapshot = Hsp3VirtualMachine(renderer).runSlice(
                listOf(failing, Hsp3Instruction.End)
            )

            assertEquals(Hsp3VmStatus.FAILED, snapshot.status)
            assertTrue(snapshot.errorMessage.orEmpty().contains("PC=0"))
            assertTrue(snapshot.errorMessage.orEmpty().contains("CS+0x42"))
            assertTrue(snapshot.errorMessage.orEmpty().contains("native(type=9, id=0x1f"))
            assertTrue(snapshot.errorMessage.orEmpty().contains("Hsp3CanvasRenderer.gzoom"))
        } finally {
            renderer.close()
        }
    }

    private fun pixel(renderer: Hsp3CanvasRenderer, id: Int, x: Int, y: Int): Int {
        val bitmap = renderer.copySurfaceBitmap(id)
        return try {
            bitmap.getPixel(x, y)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun drawPresentsScreenZeroInsteadOfTheCurrentlySelectedOffscreenBuffer() {
        val renderer = Hsp3CanvasRenderer({ null }, logicalWidth = 8, logicalHeight = 8)
        val target = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            renderer.screen(0, 8, 8)
            renderer.color(0, 255, 0)
            renderer.boxf(0, 0, 7, 7)
            assertEquals(Color.GREEN, pixel(renderer, 0, 4, 4))

            renderer.buffer(1, 8, 8)
            renderer.gsel(1)
            renderer.color(255, 0, 0)
            renderer.boxf(0, 0, 7, 7)

            val targetCanvas = Canvas(target)
            assertEquals(8, targetCanvas.width)
            assertEquals(8, targetCanvas.height)
            val clipBounds = Rect()
            assertTrue(targetCanvas.getClipBounds(clipBounds))
            assertEquals(8, clipBounds.width())
            assertEquals(8, clipBounds.height())

            renderer.draw(targetCanvas)
            assertEquals(Color.GREEN, target.getPixel(4, 4))

            // redraw state belongs to the selected Bmscr; locking an offscreen
            // buffer must not hide or clear the visible screen window.
            renderer.redraw(false)
            target.eraseColor(Color.BLACK)
            renderer.draw(Canvas(target))
            assertEquals(Color.GREEN, target.getPixel(4, 4))

            renderer.gsel(0)
            renderer.redraw(false)
            // Drawing while updates are disabled must keep the last presented frame.
            renderer.color(255, 0, 0)
            renderer.boxf(0, 0, 0, 0)
            target.eraseColor(Color.BLACK)
            renderer.draw(Canvas(target))
            assertEquals(Color.GREEN, target.getPixel(4, 4))

            // Re-enabling redraw publishes the changes made to the backing surface.
            renderer.redraw(true)
            target.eraseColor(Color.BLACK)
            renderer.draw(Canvas(target))
            assertEquals(Color.RED, target.getPixel(0, 0))
            assertEquals(Color.GREEN, target.getPixel(4, 4))
        } finally {
            target.recycle()
            renderer.close()
        }
    }

    @Test
    fun screenZeroPresentationIsInvalidatedByVisibleDrawingAndAssetCommands() {
        val splash = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888)
        val splashBytes = try {
            splash.eraseColor(Color.BLUE)
            java.io.ByteArrayOutputStream().use { output ->
                splash.compress(Bitmap.CompressFormat.PNG, 100, output)
                output.toByteArray()
            }
        } finally {
            splash.recycle()
        }
        val renderer = Hsp3CanvasRenderer(
            openAsset = { name ->
                if (name == "splash.png") ByteArrayInputStream(splashBytes) else null
            },
            logicalWidth = 16,
            logicalHeight = 12
        )
        val target = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888)
        try {
            renderer.screen(0, 16, 12)
            renderer.color(0, 0, 255)
            renderer.boxf(0, 0, 15, 11)

            // Hidden screen/buffer creation changes gsel but never retargets
            // the Compose presentation surface away from screen 0.
            renderer.screen(1, 1, 1)
            renderer.buffer(2, 1, 1)
            renderer.gsel(2)
            val screenZeroRevision = renderer.presentationRevision()
            renderer.color(255, 0, 0)
            renderer.boxf(0, 0, 0, 0)
            assertEquals(screenZeroRevision, renderer.presentationRevision())
            renderer.draw(Canvas(target))
            assertEquals(Color.BLUE, target.getPixel(8, 6))

            renderer.gsel(0)
            renderer.color(0, 255, 0)
            val beforeBox = renderer.presentationRevision()
            renderer.boxf(0, 0, 3, 3)
            assertTrue(renderer.presentationRevision() > beforeBox)
            renderer.draw(Canvas(target))
            assertEquals(Color.GREEN, target.getPixel(1, 1))

            renderer.pos(5, 5)
            val beforeMes = renderer.presentationRevision()
            renderer.mes("A")
            assertTrue(renderer.presentationRevision() > beforeMes)

            renderer.buffer(3, 2, 2)
            renderer.gsel(3)
            renderer.color(255, 0, 0)
            renderer.boxf(0, 0, 1, 1)
            renderer.gsel(0)
            val beforeCopy = renderer.presentationRevision()
            renderer.gcopy(3, 0, 0, 2, 2, 6, 6)
            assertTrue(renderer.presentationRevision() > beforeCopy)
            renderer.draw(Canvas(target))
            assertEquals(Color.RED, target.getPixel(6, 6))

            val beforePicload = renderer.presentationRevision()
            renderer.picload("splash.png", 0)
            assertTrue(renderer.presentationRevision() > beforePicload)
            renderer.draw(Canvas(target))
            assertEquals(Color.BLUE, target.getPixel(0, 0))

            // redraw 0 suspends visible publication; drawing commands still
            // update the backing bitmap and redraw 1 publishes that new frame.
            renderer.redraw(false)
            val frozenRevision = renderer.presentationRevision()
            renderer.color(255, 0, 0)
            renderer.boxf(1, 1, 1, 1)
            assertEquals(frozenRevision, renderer.presentationRevision())
            target.eraseColor(Color.BLACK)
            renderer.draw(Canvas(target))
            assertEquals(Color.BLUE, target.getPixel(3, 3))

            renderer.redraw(true)
            assertTrue(renderer.presentationRevision() > frozenRevision)
            target.eraseColor(Color.BLACK)
            renderer.draw(Canvas(target))
            assertEquals(Color.RED, target.getPixel(1, 1))
            assertEquals(Color.BLUE, target.getPixel(3, 3))
        } finally {
            target.recycle()
            renderer.close()
        }
    }

    @Test
    fun mesAdvancesCursorBetweenCallsAndHonorsNoCrAcrossMultilineText() {
        val renderer = Hsp3CanvasRenderer({ null }, logicalWidth = 160, logicalHeight = 100)
        try {
            renderer.font("sans-serif", 18, 0)
            renderer.pos(7, 9)
            renderer.mes("first")
            val afterFirst = renderer.currentPosition()
            assertEquals(7, afterFirst.first)
            assertTrue(afterFirst.second > 9)

            renderer.mes("second")
            val afterSecond = renderer.currentPosition()
            assertEquals(7, afterSecond.first)
            assertTrue(afterSecond.second > afterFirst.second)

            renderer.pos(11, 13)
            renderer.mes("a\r\nlonger", 1) // OpenHSP HSPMES_NOCR
            val noCrPosition = renderer.currentPosition()
            assertEquals(13, noCrPosition.second)
            assertTrue(noCrPosition.first > 11)
        } finally {
            renderer.close()
        }
    }

    @Test
    fun picloadLoadsEightBitPalettedBmpWithBgrxPaletteEntries() {
        val red = 0xFFFF0000.toInt()
        val green = 0xFF00FF00.toInt()
        val blue = 0xFF0000FF.toInt()
        val yellow = 0xFFFFFF00.toInt()
        val bmp = createBmp(
            bitsPerPixel = 8,
            topRows = listOf(listOf(red, green), listOf(blue, yellow)),
            palette = listOf(red, green, blue, yellow),
            topDown = false
        )
        val renderer = Hsp3CanvasRenderer(
            openAsset = { name -> if (name == "continue.bmp") ByteArrayInputStream(bmp) else null },
            logicalWidth = 2,
            logicalHeight = 2
        )
        try {
            renderer.picload("continue.bmp")
            val snapshot = renderer.copySurfaceBitmap(0)
            try {
                assertTrue(snapshot.isMutable)
                assertEquals(Bitmap.Config.ARGB_8888, snapshot.config)
                assertEquals(red, snapshot.getPixel(0, 0))
                assertEquals(green, snapshot.getPixel(1, 0))
                assertEquals(blue, snapshot.getPixel(0, 1))
                assertEquals(yellow, snapshot.getPixel(1, 1))
            } finally {
                snapshot.recycle()
            }
        } finally {
            renderer.close()
        }
    }

    @Test
    fun picloadLoadsTopDownTwentyFourBitBmp() {
        val cyan = 0xFF00FFFF.toInt()
        val magenta = 0xFFFF00FF.toInt()
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        val bmp = createBmp(
            bitsPerPixel = 24,
            topRows = listOf(listOf(cyan, magenta), listOf(black, white)),
            palette = emptyList(),
            topDown = true
        )
        val renderer = Hsp3CanvasRenderer(
            openAsset = { name -> if (name == "next.bmp") ByteArrayInputStream(bmp) else null },
            logicalWidth = 2,
            logicalHeight = 2
        )
        try {
            renderer.picload("next.bmp")
            val snapshot = renderer.copySurfaceBitmap(0)
            try {
                assertTrue(snapshot.isMutable)
                assertEquals(Bitmap.Config.ARGB_8888, snapshot.config)
                assertEquals(cyan, snapshot.getPixel(0, 0))
                assertEquals(magenta, snapshot.getPixel(1, 0))
                assertEquals(black, snapshot.getPixel(0, 1))
                assertEquals(white, snapshot.getPixel(1, 1))
            } finally {
                snapshot.recycle()
            }
        } finally {
            renderer.close()
        }
    }

    private fun createBmp(
        bitsPerPixel: Int,
        topRows: List<List<Int>>,
        palette: List<Int>,
        topDown: Boolean
    ): ByteArray {
        val width = topRows.first().size
        val height = topRows.size
        val bytesPerPixel = bitsPerPixel / 8
        val rowStride = ((width * bitsPerPixel + 31) / 32) * 4
        val paletteOffset = 14 + 40
        val pixelOffset = paletteOffset + palette.size * 4
        val bytes = ByteArray(pixelOffset + rowStride * height)
        bytes[0] = 'B'.code.toByte()
        bytes[1] = 'M'.code.toByte()
        putU32(bytes, 2, bytes.size)
        putU32(bytes, 10, pixelOffset)
        putU32(bytes, 14, 40)
        putU32(bytes, 18, width)
        putU32(bytes, 22, if (topDown) -height else height)
        putU16(bytes, 26, 1)
        putU16(bytes, 28, bitsPerPixel)
        putU32(bytes, 34, rowStride * height)
        if (palette.isNotEmpty()) putU32(bytes, 46, palette.size)
        palette.forEachIndexed { index, color ->
            val position = paletteOffset + index * 4
            bytes[position] = color.toByte()
            bytes[position + 1] = (color ushr 8).toByte()
            bytes[position + 2] = (color ushr 16).toByte()
            bytes[position + 3] = 0xA7.toByte()
        }
        topRows.forEachIndexed { y, row ->
            val fileY = if (topDown) y else height - 1 - y
            val rowStart = pixelOffset + fileY * rowStride
            row.forEachIndexed { x, color ->
                if (bitsPerPixel == 8) {
                    val index = palette.indexOf(color)
                    require(index >= 0)
                    bytes[rowStart + x] = index.toByte()
                } else {
                    val position = rowStart + x * bytesPerPixel
                    bytes[position] = color.toByte()
                    bytes[position + 1] = (color ushr 8).toByte()
                    bytes[position + 2] = (color ushr 16).toByte()
                }
            }
        }
        return bytes
    }

    private fun putU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = value.toByte()
        bytes[offset + 1] = (value ushr 8).toByte()
    }

    private fun putU32(bytes: ByteArray, offset: Int, value: Int) {
        repeat(4) { index -> bytes[offset + index] = (value ushr (index * 8)).toByte() }
    }
}
