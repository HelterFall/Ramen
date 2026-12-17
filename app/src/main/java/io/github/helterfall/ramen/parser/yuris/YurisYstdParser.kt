package io.github.helterfall.ramen.parser.yuris

import java.io.IOException

data class YurisYstdCounts(
    val version: Long,
    val variableCount: Long,
    val textCount: Long
)

/** Parser for YSTD's fixed 16-byte project-wide variable and RETURNCODE totals. */
class YurisYstdParser(
    private val maxVariableCount: Long = 10_000_000L,
    private val maxTextCount: Long = 10_000_000L
) {
    init {
        require(maxVariableCount >= 0L && maxTextCount >= 0L)
    }

    @Throws(IOException::class)
    fun parse(bytes: ByteArray): YurisYstdCounts {
        if (bytes.size != HEADER_SIZE_BYTES) {
            throw IOException("The YSTD file must contain exactly its 16-byte fixed header.")
        }
        if (!bytes.copyOfRange(0, 4).contentEquals(MAGIC)) {
            throw IOException("The YSTD signature is missing.")
        }
        val version = uint32(bytes, 4)
        val variables = uint32(bytes, 8)
        val texts = uint32(bytes, 12)
        if (variables > maxVariableCount || texts > maxTextCount) {
            throw IOException("The YSTD project-wide counts exceed the configured limits.")
        }
        return YurisYstdCounts(version, variables, texts)
    }

    private fun uint32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

    companion object {
        private const val HEADER_SIZE_BYTES = 16
        private val MAGIC = "YSTD".toByteArray(Charsets.US_ASCII)
    }
}
