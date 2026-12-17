package io.github.helterfall.ramen.nscripter

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale

data class NscripterDecodedScript(
    val text: String,
    val encoding: String,
    val mode: String
)

data class NscripterScriptSource(
    val relativePath: String,
    val text: String,
    val encoding: String,
    val mode: String
)

/**
 * Decodes root entry scripts using ONScripter's entry-file priority.
 *
 * Text files can use an explicitly selected engine encoding or strict UTF-8,
 * Shift-JIS and GBK detection. Classic nscript.dat, nscr_sec.dat and NT2
 * encrypted scripts use their documented byte transforms. EXE-keyed nscript.___
 * and NT3 remain explicitly unsupported.
 */
class NscripterScriptDecoder(
    preferredEncoding: String? = null
) {
    private val shiftJis: Charset = Charset.forName("Shift_JIS")
    private val gbk: Charset = Charset.forName("GBK")
    private val configuredCharset: Charset? = preferredEncoding
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let(::resolveCharset)

    private fun resolveCharset(name: String): Charset {
        val normalized = name.lowercase(Locale.ROOT).replace('_', '-')
        val canonical = when (normalized) {
            "utf8", "utf-8" -> "UTF-8"
            "sjis", "shiftjis", "shift-jis", "shift_jis" -> "Shift_JIS"
            "gbk", "gb2312", "gb-2312" -> "GBK"
            "gb18030" -> "GB18030"
            else -> name
        }
        return try {
            Charset.forName(canonical)
        } catch (failure: Exception) {
            throw IllegalArgumentException("Unsupported NScripter script encoding: $name", failure)
        }
    }

    fun decodeNscriptDat(file: File): NscripterDecodedScript {
        if (!file.isFile) throw IOException("Script file does not exist: ${file.path}")
        return decodeNscriptDat(file.readBytes())
    }

    fun decodeNscriptDat(bytes: ByteArray): NscripterDecodedScript {
        if (bytes.isEmpty()) throw IOException("nscript.dat is empty.")

        val decoded = ByteArray(bytes.size) { index ->
            (bytes[index].toInt() xor XOR_KEY).toByte()
        }

        var contentLength = decoded.size
        while (contentLength > 0 && decoded[contentLength - 1] == 0.toByte()) {
            contentLength--
        }
        if (contentLength == 0) {
            throw IOException("nscript.dat contains no script after XOR 0x84 decoding.")
        }

        val content = decoded.copyOf(contentLength)
        rejectEmbeddedNul(content, "nscript.dat")
        val (text, encoding) = decodeStrict(content, preferUtf8 = false)
        return NscripterDecodedScript(
            text = text,
            encoding = encoding,
            mode = "xor-0x84"
        )
    }

    fun decodeNscrSec(bytes: ByteArray): NscripterDecodedScript {
        if (bytes.isEmpty()) throw IOException("nscr_sec.dat is empty.")
        val decoded = ByteArray(bytes.size) { index ->
            ((bytes[index].toInt() and 0xFF) xor NSCR_SEC_MAGIC[index % NSCR_SEC_MAGIC.size]).toByte()
        }
        val content = stripUtf8Bom(decoded)
        rejectEmbeddedNul(content, "nscr_sec.dat")
        val (text, encoding) = decodeStrict(content, preferUtf8 = true)
        return NscripterDecodedScript(text, encoding, "nscr-sec-magic")
    }

    fun decodeOnscriptNt2(bytes: ByteArray): NscripterDecodedScript {
        if (bytes.isEmpty()) throw IOException("onscript.nt2 is empty.")
        val decoded = ByteArray(bytes.size) { index ->
            ((((bytes[index].toInt() and 0xFF) xor NT2_XOR_KEY) - 1) and 0xFF).toByte()
        }
        val content = stripUtf8Bom(decoded)
        rejectEmbeddedNul(content, "onscript.nt2")
        val (text, encoding) = decodeStrict(content, preferUtf8 = true)
        return NscripterDecodedScript(text, encoding, "onscript-nt2")
    }

    fun decodeTextFile(file: File): NscripterDecodedScript {
        if (!file.isFile) throw IOException("Script file does not exist: ${file.path}")
        val bytes = file.readBytes()
        return decodeTextBytes(file.name, bytes)
    }

    /** UTF-8 is mandatory for .utf files; Shift-JIS fallback would hide corrupt UTF-8. */
    fun decodeUtf8Script(file: File): NscripterDecodedScript {
        if (!file.isFile) throw IOException("Script file does not exist: ${file.path}")
        return decodeUtf8Script(file.name, file.readBytes())
    }

    fun decodeUtf8Script(sourceName: String, bytes: ByteArray): NscripterDecodedScript {
        val content = stripUtf8Bom(bytes)
        if (content.isEmpty()) {
            return NscripterDecodedScript("", StandardCharsets.UTF_8.name(), "utf8-script")
        }
        rejectEmbeddedNul(content, sourceName)
        val text = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(content))
                .toString()
        } catch (error: CharacterCodingException) {
            throw IOException("ONScripter .utf script is not valid UTF-8: $sourceName", error)
        }
        return NscripterDecodedScript(
            text = text,
            encoding = StandardCharsets.UTF_8.name(),
            mode = "utf8-script"
        )
    }

    /**
     * Decodes a script buffer using the source file name to select its format.
     * This is also used for script entries read from NSA archives.
     */
    fun decodeScriptBytes(fileName: String, bytes: ByteArray): NscripterDecodedScript {
        val leafName = fileName.substringAfterLast('/').substringAfterLast('\\')
        return when {
            leafName.equals("nscript.dat", ignoreCase = true) -> decodeNscriptDat(bytes)
            leafName.equals("nscr_sec.dat", ignoreCase = true) -> decodeNscrSec(bytes)
            leafName.equals("nscript.___", ignoreCase = true) ->
                throw UnsupportedNscripterScriptFormatException(leafName, "the executable key table is unavailable")
            leafName.equals("onscript.nt2", ignoreCase = true) -> decodeOnscriptNt2(bytes)
            leafName.equals("onscript.nt3", ignoreCase = true) ->
                throw UnsupportedNscripterScriptFormatException(leafName, "NT3 rolling-key decoding is not implemented")
            leafName.endsWith(".utf", ignoreCase = true) -> decodeUtf8Script(leafName, bytes)
            else -> decodeTextBytes(leafName, bytes)
        }
    }

    /**
     * Prefers the ONScripter 0.utf UTF-8 entry, then the standard 0.txt/00.txt
     * entries. Numbered segments are appended in numeric order using the entry's extension.
     * If neither plain entry exists, nscript.dat is used.
     */
    fun findScriptFiles(gameDirectory: File): List<File> {
        if (!gameDirectory.isDirectory) {
            throw IOException("The NScripter game directory is unavailable: ${gameDirectory.path}")
        }

        // Some ONScripter distributions ship the UTF-8 script as 0.utf.
        // It uses the same numbered-segment loading path as 0.txt/00.txt.
        val entryCandidates = listOf("0.utf", "0.txt", "00.txt")
        val entryScript = entryCandidates
            .asSequence()
            .map { File(gameDirectory, it) }
            .firstOrNull { it.isFile }

        if (entryScript != null) {
            val extension = entryScript.extension
            return buildList {
                add(entryScript)
                for (number in 1..99) {
                    val unpadded = File(gameDirectory, "$number.$extension")
                    val padded = File(
                        gameDirectory,
                        number.toString().padStart(2, '0') + ".$extension"
                    )
                    val segment = when {
                        unpadded.isFile -> unpadded
                        padded.isFile -> padded
                        else -> null
                    }
                    if (segment != null) add(segment)
                }
            }
        }

        // Match ONScripter's root entry precedence: nscr_sec.dat, nscript.___,
        // nscript.dat, onscript.nt2, then onscript.nt3.
        val nscrSec = File(gameDirectory, "nscr_sec.dat")
        if (nscrSec.isFile) return listOf(nscrSec)

        val exeKeyed = File(gameDirectory, "nscript.___")
        if (exeKeyed.isFile) {
            throw UnsupportedNscripterScriptFormatException(
                exeKeyed.name,
                "the executable key table is unavailable"
            )
        }

        val encrypted = File(gameDirectory, "nscript.dat")
        if (encrypted.isFile) return listOf(encrypted)

        val nt2 = File(gameDirectory, "onscript.nt2")
        if (nt2.isFile) return listOf(nt2)

        val nt3 = File(gameDirectory, "onscript.nt3")
        if (nt3.isFile) {
            throw UnsupportedNscripterScriptFormatException(
                nt3.name,
                "NT3 rolling-key decoding is not implemented"
            )
        }

        return emptyList()
    }

    fun loadScripts(gameDirectory: File): List<NscripterScriptSource> {
        return findScriptFiles(gameDirectory).map { file ->
            val decoded = decodeScriptBytes(file.name, file.readBytes())
            NscripterScriptSource(
                relativePath = file.relativeTo(gameDirectory).invariantSeparatorsPath,
                text = decoded.text,
                encoding = decoded.encoding,
                mode = decoded.mode
            )
        }
    }

    private fun decodeTextBytes(sourceName: String, bytes: ByteArray): NscripterDecodedScript {
        if (bytes.isEmpty()) {
            return NscripterDecodedScript(
                "", (configuredCharset ?: StandardCharsets.UTF_8).name(), "plain-text"
            )
        }
        val content = stripUtf8Bom(bytes)
        rejectEmbeddedNul(content, sourceName)
        val (text, encoding) = decodeStrict(content, preferUtf8 = true)
        return NscripterDecodedScript(
            text = text,
            encoding = encoding,
            mode = "plain-text"
        )
    }

    private fun normalizeLineEndings(text: String): String =
        text.replace("\r\n", "\n").replace('\r', '\n')

    private fun stripUtf8Bom(bytes: ByteArray): ByteArray {
        val hasUtf8Bom = bytes.size >= UTF8_BOM.size &&
            UTF8_BOM.indices.all { bytes[it] == UTF8_BOM[it] }
        return if (hasUtf8Bom) bytes.copyOfRange(UTF8_BOM.size, bytes.size) else bytes
    }

    private fun decodeStrict(
        bytes: ByteArray,
        preferUtf8: Boolean
    ): Pair<String, String> {
        val defaultCharset = if (preferUtf8) StandardCharsets.UTF_8 else shiftJis
        val charsets = listOfNotNull(configuredCharset, defaultCharset, shiftJis, StandardCharsets.UTF_8, gbk)
            .distinctBy { it.name().uppercase(Locale.ROOT) }

        var lastError: CharacterCodingException? = null
        for (charset in charsets) {
            try {
                val text = charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString()
                return normalizeLineEndings(text) to charset.name()
            } catch (error: CharacterCodingException) {
                lastError = error
            }
        }

        throw IOException(
            "Script bytes are not valid text in any supported encoding: ${charsets.joinToString { it.name() }}.",
            lastError
        )
    }

    private fun rejectEmbeddedNul(bytes: ByteArray, sourceName: String) {
        if (bytes.any { it == 0.toByte() }) {
            throw IOException("Unexpected embedded NUL byte in script: $sourceName")
        }
    }

    companion object {
        private const val XOR_KEY = 0x84
        private const val NT2_XOR_KEY = 0x85
        private val NSCR_SEC_MAGIC = intArrayOf(0x79, 0x57, 0x0D, 0x80, 0x04)
        private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    }
}

class UnsupportedNscripterScriptFormatException(
    val fileName: String,
    reason: String
) : IOException("Unsupported NScripter script format '$fileName': $reason.")
