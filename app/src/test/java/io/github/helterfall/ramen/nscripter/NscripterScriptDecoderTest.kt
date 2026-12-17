package io.github.helterfall.ramen.nscripter

import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NscripterScriptDecoderTest {
    private val decoder = NscripterScriptDecoder()

    @Test
    fun decodesNscriptDatWithStandardXorKey() {
        val plain = "*start\nbg \"room.jpg\",1\nn \"hello\"\n"
            .toByteArray(Charset.forName("Shift_JIS"))
        val encrypted = ByteArray(plain.size) { index ->
            (plain[index].toInt() xor 0x84).toByte()
        }

        val decoded = decoder.decodeNscriptDat(encrypted)

        assertEquals(plain.toString(Charset.forName("Shift_JIS")), decoded.text)
        assertEquals("xor-0x84", decoded.mode)
    }

    @Test
    fun prefersZeroTxtAndAppendsNumberedTextSegments() {
        val root = Files.createTempDirectory("nscripter-script-order").toFile()
        try {
            File(root, "0.txt").writeText("*zero\n")
            File(root, "00.txt").writeText("*double-zero-should-not-win\n")
            File(root, "1.txt").writeText("bg \"one.bmp\",1\n")
            File(root, "99.txt").writeText("end\n")

            val scripts = decoder.loadScripts(root)

            assertEquals(listOf("0.txt", "1.txt", "99.txt"), scripts.map { it.relativePath })
            assertTrue(scripts.first().text.contains("*zero"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun usesDoubleZeroWhenZeroTxtIsAbsent() {
        val root = Files.createTempDirectory("nscripter-double-zero").toFile()
        try {
            File(root, "00.txt").writeText("*start\n")
            File(root, "2.txt").writeText("n \"segment\"\n")

            assertEquals(
                listOf("00.txt", "2.txt"),
                decoder.findScriptFiles(root).map { it.name }
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun readsUtf8EntryTextUsingEngineEncodingOption() {
        val root = Files.createTempDirectory("onscripter-utf8-script").toFile()
        try {
            File(root, "0.txt").writeText(
                ";mode800\n*define\n*start\nn \"Привет, мир!\"\n",
                Charsets.UTF_8
            )
            File(root, "1.txt").writeText("end\n", Charsets.UTF_8)

            val scripts = NscripterScriptDecoder(preferredEncoding = "utf8").loadScripts(root)

            assertEquals(listOf("0.txt", "1.txt"), scripts.map { it.relativePath })
            assertEquals("UTF-8", scripts.first().encoding)
            assertEquals("plain-text", scripts.first().mode)
            assertTrue(scripts.first().text.contains("Привет, мир!"))
            assertTrue(scripts.first().text.contains(";mode800"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun loadsZeroUtfEntryScriptAndNumberedUtfSegments() {
        val root = Files.createTempDirectory("onscripter-utf-entry").toFile()
        try {
            File(root, "0.utf").writeText("*start\n", Charsets.UTF_8)
            File(root, "1.utf").writeText("end\n", Charsets.UTF_8)

            val scripts = decoder.loadScripts(root)

            assertEquals(listOf("0.utf", "1.utf"), scripts.map { it.relativePath })
            assertEquals("*start\n", scripts.first().text)
            assertEquals("UTF-8", scripts.first().encoding)
            assertEquals("utf8-script", scripts.first().mode)
            assertEquals("end\n", scripts.last().text)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun decodesNscrSecMagicByteTransform() {
        val plain = "*start\nend\n".toByteArray(Charsets.UTF_8)
        val magic = intArrayOf(0x79, 0x57, 0x0D, 0x80, 0x04)
        val encoded = ByteArray(plain.size) { index ->
            (plain[index].toInt() xor magic[index % magic.size]).toByte()
        }
        val decoded = decoder.decodeScriptBytes("nscr_sec.dat", encoded)
        assertEquals(plain.toString(Charsets.UTF_8), decoded.text)
        assertEquals("nscr-sec-magic", decoded.mode)
    }

    @Test
    fun decodesOnscriptNt2Transform() {
        val plain = "*start\nend\n".toByteArray(Charsets.UTF_8)
        val encoded = ByteArray(plain.size) { index ->
            (((plain[index].toInt() and 0xFF) + 1) xor 0x85).toByte()
        }
        val decoded = decoder.decodeScriptBytes("onscript.nt2", encoded)
        assertEquals(plain.toString(Charsets.UTF_8), decoded.text)
        assertEquals("onscript-nt2", decoded.mode)
    }

    @Test
    fun fallsBackToNscriptDatWhenNoPlainEntryScriptExists() {
        val root = Files.createTempDirectory("nscripter-dat-entry").toFile()
        try {
            val plain = "*start\nend\n".toByteArray(Charset.forName("Shift_JIS"))
            val encoded = ByteArray(plain.size) { index ->
                (plain[index].toInt() xor 0x84).toByte()
            }
            File(root, "nscript.dat").writeBytes(encoded)

            val scripts = decoder.loadScripts(root)

            assertEquals(listOf("nscript.dat"), scripts.map { it.relativePath })
            assertEquals("*start\nend\n", scripts.single().text)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun reportsEmbeddedNulInsteadOfSilentlyParsingCorruptScript() {
        val plain = byteArrayOf('b'.code.toByte(), 0, 'g'.code.toByte())
        val encrypted = ByteArray(plain.size) { index ->
            (plain[index].toInt() xor 0x84).toByte()
        }

        try {
            decoder.decodeNscriptDat(encrypted)
            throw AssertionError("Expected an IOException for an embedded NUL.")
        } catch (expected: java.io.IOException) {
            assertTrue(expected.message?.contains("NUL") == true)
        }
    }

    @Test
    fun usesTwoDigitFallbackWhenUnpaddedSegmentIsMissing() {
        val root = Files.createTempDirectory("nscripter-padded-segment").toFile()
        try {
            File(root, "0.txt").writeText("*start\n")
            File(root, "01.txt").writeText("bg \"first.bmp\",1\n")
            File(root, "02.txt").writeText("end\n")

            assertEquals(
                listOf("0.txt", "01.txt", "02.txt"),
                decoder.findScriptFiles(root).map { it.name }
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsExeKeyedScriptInsteadOfFallingThroughToNscriptDat() {
        val root = Files.createTempDirectory("nscripter-protected-priority").toFile()
        try {
            // nscr_sec.dat is a supported byte-transform format. The executable-keyed
            // nscript.___ entry is the format that must be rejected explicitly.
            File(root, "nscript.___").writeBytes(byteArrayOf(1, 2, 3))
            File(root, "nscript.dat").writeBytes(byteArrayOf(1, 2, 3))

            try {
                decoder.findScriptFiles(root)
                throw AssertionError("Expected an explicit unsupported-format error.")
            } catch (expected: UnsupportedNscripterScriptFormatException) {
                assertEquals("nscript.___", expected.fileName)
            }
        } finally {
            root.deleteRecursively()
        }
    }

}
