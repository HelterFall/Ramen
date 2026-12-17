package io.github.helterfall.ramen.parser.yuris

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

data class YurisYscfg(
    val version: Long,
    val compile: Long,
    val screenWidth: Long,
    val screenHeight: Long,
    val enable: Long,
    val imageTypeSlots: List<Int>,
    val soundTypeSlots: List<Int>,
    val threadCount: Long,
    val debugMode: Long,
    val soundEnabled: Long,
    val windowResize: Long,
    val windowFrame: Long,
    val filePriorityDev: Long,
    val filePriorityDebug: Long,
    val filePriorityRelease: Long,
    val caption: String,
    val trailingBytes: ByteArray
)

/** Parser for the fixed YSCF project configuration record (yscfg.ybn). */
class YurisYscfgParser(
    private val maxDimension: Long = DEFAULT_MAX_DIMENSION,
    private val maxCaptionBytes: Int = DEFAULT_MAX_CAPTION_BYTES,
    private val charset: Charset = CP932
) {
    init {
        require(maxDimension > 0)
        require(maxCaptionBytes >= 0)
    }

    @Throws(IOException::class)
    fun parse(bytes: ByteArray): YurisYscfg {
        if (bytes.size < FIXED_HEADER_BYTES) {
            throw IOException("The YSCF file is shorter than its fixed configuration header.")
        }

        val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(4)
        input.get(magic)
        if (!magic.contentEquals(MAGIC)) {
            throw IOException("The YSCF signature is missing.")
        }

        val version = input.int.toLong() and UINT32_MASK
        val initialPadding = input.int.toLong() and UINT32_MASK
        val compile = input.int.toLong() and UINT32_MASK
        val screenWidth = input.int.toLong() and UINT32_MASK
        val screenHeight = input.int.toLong() and UINT32_MASK
        val enable = input.int.toLong() and UINT32_MASK
        val imageSlots = List(8) { input.get().toInt() and 0xFF }
        val soundSlots = List(4) { input.get().toInt() and 0xFF }
        val threadCount = input.int.toLong() and UINT32_MASK
        val debugMode = input.int.toLong() and UINT32_MASK
        val soundEnabled = input.int.toLong() and UINT32_MASK
        val windowResize = input.int.toLong() and UINT32_MASK
        val windowFrame = input.int.toLong() and UINT32_MASK
        val priorityDev = input.int.toLong() and UINT32_MASK
        val priorityDebug = input.int.toLong() and UINT32_MASK
        val priorityRelease = input.int.toLong() and UINT32_MASK
        val finalPadding = input.int.toLong() and UINT32_MASK
        val captionLength = input.short.toInt() and 0xFFFF

        if (initialPadding != 0L || finalPadding != 0L) {
            throw IOException("The YSCF reserved padding fields must be zero.")
        }
        if (screenWidth == 0L || screenHeight == 0L ||
            screenWidth > maxDimension || screenHeight > maxDimension
        ) {
            throw IOException("The YSCF screen dimensions are outside the supported range.")
        }
        if (captionLength > maxCaptionBytes || captionLength > input.remaining()) {
            throw IOException("The YSCF caption length exceeds the file or configured limit.")
        }

        val captionBytes = ByteArray(captionLength)
        input.get(captionBytes)
        val trailing = ByteArray(input.remaining()).also(input::get)

        return YurisYscfg(
            version = version,
            compile = compile,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            enable = enable,
            imageTypeSlots = imageSlots,
            soundTypeSlots = soundSlots,
            threadCount = threadCount,
            debugMode = debugMode,
            soundEnabled = soundEnabled,
            windowResize = windowResize,
            windowFrame = windowFrame,
            filePriorityDev = priorityDev,
            filePriorityDebug = priorityDebug,
            filePriorityRelease = priorityRelease,
            caption = charset.decode(ByteBuffer.wrap(captionBytes)).toString(),
            trailingBytes = trailing
        )
    }

    companion object {
        private const val FIXED_HEADER_BYTES = 78
        private const val DEFAULT_MAX_DIMENSION = 32_768L
        private const val DEFAULT_MAX_CAPTION_BYTES = 16 * 1024
        private const val UINT32_MASK = 0xFFFF_FFFFL
        private val MAGIC = byteArrayOf('Y'.code.toByte(), 'S'.code.toByte(), 'C'.code.toByte(), 'F'.code.toByte())
        private val CP932 = Charset.forName("windows-31j")
    }
}
