package io.github.helterfall.ramen.parser.yuris

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

data class YurisYstlScript(
    val index: Int,
    val sourcePath: String,
    val modificationTimeFileTime: Long,
    val variableCount: Int,
    val labelCount: Long,
    val textCount: Long?
) {
    val hasCompiledScript: Boolean get() = variableCount >= 0
}

data class YurisYstlTable(val version: Long, val scripts: List<YurisYstlScript>) {
    fun script(index: Int): YurisYstlScript? = scripts.firstOrNull { it.index == index }
}

/** Bounded parser for YSTL. Source paths are metadata and are never used for file I/O. */
class YurisYstlParser(
    private val maxScripts: Int = 65_536,
    private val maxPathBytes: Int = 4_096,
    private val charset: Charset = CP932
) {
    init { require(maxScripts > 0); require(maxPathBytes > 0) }

    @Throws(IOException::class)
    fun parse(bytes: ByteArray): YurisYstlTable {
        val reader = Reader(bytes)
        if (!reader.readBytes(4).contentEquals(MAGIC)) throw IOException("The YSTL signature is missing.")
        val version = reader.readUInt32()
        val count = reader.readUInt32()
        if (count > maxScripts.toLong()) throw IOException("The YSTL script count exceeds the configured limit.")
        val scripts = ArrayList<YurisYstlScript>(count.toInt())
        val indexes = HashSet<Int>()
        repeat(count.toInt()) {
            val indexValue = reader.readUInt32()
            if (indexValue > Int.MAX_VALUE.toLong()) throw IOException("A YSTL script index is too large.")
            val index = indexValue.toInt()
            if (!indexes.add(index)) throw IOException("The YSTL contains a duplicate script index.")
            val pathSize = reader.readUInt32()
            if (pathSize == 0L || pathSize > maxPathBytes.toLong()) {
                throw IOException("A YSTL source path has an invalid length.")
            }
            val sourcePath = charset.decode(ByteBuffer.wrap(reader.readBytes(pathSize.toInt()))).toString()
            if (sourcePath.isBlank() || sourcePath.any { it == '\u0000' || it.isISOControl() }) {
                throw IOException("A YSTL source path contains invalid characters.")
            }
            val time = reader.readInt64()
            val variableCount = reader.readInt32()
            val labelCount = reader.readUInt32()
            val textCount = if (version >= VERSION_WITH_TEXT_COUNT) reader.readUInt32() else null
            scripts += YurisYstlScript(index, sourcePath, time, variableCount, labelCount, textCount)
        }
        if (reader.remaining() != 0) throw IOException("The YSTL contains unexpected trailing bytes.")
        return YurisYstlTable(version, scripts)
    }

    private class Reader(private val bytes: ByteArray) {
        private var cursor = 0
        fun remaining() = bytes.size - cursor
        fun readBytes(count: Int): ByteArray {
            ensure(count)
            return bytes.copyOfRange(cursor, cursor + count).also { cursor += count }
        }
        fun readUInt32(): Long {
            ensure(4)
            val value = (bytes[cursor].toLong() and 0xFFL) or
                ((bytes[cursor + 1].toLong() and 0xFFL) shl 8) or
                ((bytes[cursor + 2].toLong() and 0xFFL) shl 16) or
                ((bytes[cursor + 3].toLong() and 0xFFL) shl 24)
            cursor += 4
            return value
        }
        fun readInt32() = readUInt32().toInt()
        fun readInt64(): Long {
            ensure(8)
            return ByteBuffer.wrap(bytes, cursor, 8).order(ByteOrder.LITTLE_ENDIAN).long.also { cursor += 8 }
        }
        private fun ensure(count: Int) {
            if (count < 0 || count > remaining()) throw IOException("The YSTL file is truncated.")
        }
    }

    companion object {
        private const val VERSION_WITH_TEXT_COUNT = 477L
        private val MAGIC = "YSTL".toByteArray(Charsets.US_ASCII)
        private val CP932 = Charset.forName("windows-31j")
    }
}
