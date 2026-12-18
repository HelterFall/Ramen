package io.github.helterfall.ramen.runtime.kirikiri

import android.content.Context
import android.net.Uri
import io.github.helterfall.ramen.inspection.FileRandomAccessSource
import io.github.helterfall.ramen.inspection.ReadOnlyRandomAccessSource
import io.github.helterfall.ramen.inspection.Xp3ArchiveIndex
import io.github.helterfall.ramen.inspection.Xp3ArchiveReader
import io.github.helterfall.ramen.inspection.Xp3Entry
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * XP3 content adapter shared by SAF imports and the native KiriKiri host.
 *
 * The native side never opens content:// URIs or archive files itself. It calls
 * [readEntryText] through JNI; this class resolves the entry using the Kotlin XP3 index
 * and delegates segment decompression to [Xp3ArchiveReader]. Unmarked scripts use
 * KiriKiri's CP932 default; BOM-marked UTF-8/UTF-16 is decoded explicitly.
 */
class KirikiriXp3ContentSource private constructor(
    private val source: ReadOnlyRandomAccessSource,
    private val temporaryArchive: File?,
    private val scriptCharset: Charset
) : Closeable {
    private val reader = Xp3ArchiveReader(source)
    val index: Xp3ArchiveIndex = reader.parse()

    private val entriesByName: Map<String, Xp3Entry> =
        index.entries.associateBy { normalizeEntryName(it.name) }

    /**
     * Reads an XP3 entry as bytes, for image/audio/other resource adapters.
     * The in-memory bridge is capped to avoid allocating attacker-controlled archive sizes.
     */
    @Throws(IOException::class)
    fun readEntryBytes(entryName: String): ByteArray {
        val entry = findEntry(entryName)
        if (entry.unpackedSize < 0 || entry.unpackedSize > MAX_NATIVE_ENTRY_BYTES) {
            throw IOException("XP3 entry is larger than the native resource bridge limit: $entryName")
        }

        val output = ByteArrayOutputStream(entry.unpackedSize.toInt())
        reader.extract(entry, output)
        return output.toByteArray()
    }

    /** JNI entry point for script loading. Supports UTF-8 and BOM-marked UTF-16. */
    @Throws(IOException::class)
    fun readEntryText(entryName: String): String {
        val bytes = readEntryBytes(entryName)
        return decodeScriptText(bytes, scriptCharset)
    }

    /** Stable entry-name snapshot used by the native TVP archive index. */
    fun listEntryNames(): Array<String> =
        index.entries.map { it.name }.toTypedArray()

    private fun findEntry(entryName: String): Xp3Entry {
        val normalized = normalizeEntryName(entryName)
        return entriesByName[normalized]
            ?: index.entries.firstOrNull { it.name.equals(entryName, ignoreCase = true) }
            ?: throw IOException("XP3 entry was not found: $entryName")
    }

    override fun close() {
        try {
            source.close()
        } finally {
            temporaryArchive?.delete()
        }
    }

    companion object {
        private const val MAX_NATIVE_ENTRY_BYTES = 64L * 1024L * 1024L
        private const val MAX_SCRIPT_BYTES = 8L * 1024L * 1024L
        private const val COPY_BUFFER_BYTES = 64 * 1024
        private const val DEFAULT_MAX_ARCHIVE_BYTES = 4L * 1024L * 1024L * 1024L

        /** Opens an XP3 archive already stored in the app's private files/cache area. */
        @JvmStatic
        @JvmOverloads
        @Throws(IOException::class)
        fun openFile(
            archiveFile: File,
            scriptCharset: Charset = Charset.forName("windows-31j")
        ): KirikiriXp3ContentSource {
            if (!archiveFile.isFile || !archiveFile.canRead()) {
                throw IOException("XP3 archive is not a readable file: $archiveFile")
            }
            return openSource(FileRandomAccessSource(archiveFile), null, scriptCharset)
        }

        /**
         * Opens a single XP3 document selected through the Storage Access Framework.
         *
         * Some document providers expose non-seekable streams. Spooling to app cache gives
         * the shared positional XP3 parser a stable random-access source without bypassing SAF.
         */
        @JvmStatic
        @JvmOverloads
        @Throws(IOException::class)
        fun openSaf(
            context: Context,
            documentUri: Uri,
            scriptCharset: Charset = Charset.forName("windows-31j"),
            maxArchiveBytes: Long = DEFAULT_MAX_ARCHIVE_BYTES
        ): KirikiriXp3ContentSource {
            require(maxArchiveBytes > 0L) { "maxArchiveBytes must be positive." }
            val cacheDirectory = File(context.cacheDir, "kirikiri-xp3")
            if (!cacheDirectory.mkdirs() && !cacheDirectory.isDirectory) {
                throw IOException("Could not create the XP3 cache directory.")
            }
            val temporary = File.createTempFile("archive-", ".xp3", cacheDirectory)
            try {
                val input = context.contentResolver.openInputStream(documentUri)
                    ?: throw IOException("Android could not open the selected XP3 document.")
                input.use { sourceStream ->
                    temporary.outputStream().buffered(COPY_BUFFER_BYTES).use { output ->
                        val buffer = ByteArray(COPY_BUFFER_BYTES)
                        var copied = 0L
                        while (true) {
                            val count = sourceStream.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            copied += count.toLong()
                            if (copied > maxArchiveBytes) {
                                throw IOException("XP3 document exceeds the configured SAF copy limit.")
                            }
                            output.write(buffer, 0, count)
                        }
                    }
                }
                return openSource(FileRandomAccessSource(temporary), temporary, scriptCharset)
            } catch (error: Exception) {
                temporary.delete()
                if (error is IOException) throw error
                throw IOException("Could not read the selected XP3 document.", error)
            }
        }

        private fun openSource(
            source: ReadOnlyRandomAccessSource,
            temporaryArchive: File?,
            scriptCharset: Charset
        ): KirikiriXp3ContentSource {
            try {
                return KirikiriXp3ContentSource(source, temporaryArchive, scriptCharset)
            } catch (error: Exception) {
                runCatching { source.close() }
                temporaryArchive?.delete()
                if (error is IOException) throw error
                throw IOException("Could not parse the XP3 archive.", error)
            }
        }

        private fun normalizeEntryName(name: String): String =
            name.replace('\\', '/').trimStart('/').lowercase(Locale.ROOT)

        private fun decodeScriptText(bytes: ByteArray, fallbackCharset: Charset): String {
            if (bytes.size.toLong() > MAX_SCRIPT_BYTES) {
                throw IOException("XP3 script exceeds the configured text limit.")
            }
            return when {
                bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                    decodeStrict(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
                bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                    decodeStrict(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
                bytes.size >= 3 &&
                    bytes[0] == 0xEF.toByte() &&
                    bytes[1] == 0xBB.toByte() &&
                    bytes[2] == 0xBF.toByte() ->
                    decodeStrict(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
                else -> decodeStrict(bytes, 0, bytes.size, fallbackCharset)
            }
        }

        private fun decodeStrict(
            bytes: ByteArray,
            offset: Int,
            length: Int,
            charset: Charset
        ): String = try {
            charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, offset, length).order(ByteOrder.LITTLE_ENDIAN))
                .toString()
        } catch (error: Exception) {
            throw IOException("XP3 script text is not valid ${charset.name()} data.", error)
        }
    }
}
