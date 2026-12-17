package io.github.helterfall.ramen.runtime.resources

import android.media.MediaDataSource
import io.github.helterfall.ramen.inspection.YurisDecodedAsset
import java.io.IOException

/**
 * Read-only MediaDataSource adapter for validated YU-RIS OGG/OGA payloads.
 * It does not decode or alter the Ogg bitstream.
 */
class AndroidYurisAudioDataSource(asset: YurisDecodedAsset.Audio) : MediaDataSource() {
    private val bytes = asset.encodedBytes.copyOf()

    init {
        if (asset.mimeType != "audio/ogg" || bytes.size < 4 ||
            bytes[0] != 'O'.code.toByte() ||
            bytes[1] != 'g'.code.toByte() ||
            bytes[2] != 'g'.code.toByte() ||
            bytes[3] != 'S'.code.toByte()
        ) {
            throw IOException("The YU-RIS audio resource is not a validated Ogg stream.")
        }
    }

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0L || offset < 0 || size < 0 || offset > buffer.size - size) {
            throw IOException("Invalid Ogg media read range.")
        }
        if (position >= bytes.size.toLong()) return -1
        val count = minOf(size.toLong(), bytes.size.toLong() - position).toInt()
        if (count == 0) return 0
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
        return count
    }

    override fun getSize(): Long = bytes.size.toLong()

    override fun close() {
        // The immutable in-memory payload has no external resource to close.
    }
}
