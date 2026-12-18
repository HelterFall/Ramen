package io.github.helterfall.ramen.importer

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NscripterGameDetectorTest {
    @Test
    fun detectsPlainTextEntryScript() {
        assertNscripterMarker("0.txt")
    }

    @Test
    fun detectsNscriptDat() {
        assertNscripterMarker("nscript.dat")
    }

    @Test
    fun doesNotTreatResourceArchivesAsRootEntryScripts() {
        assertNotNscripterMarker("arc.nsa")
        assertNotNscripterMarker("arc.sar")
        assertNotNscripterMarker("arc2.nsa")
    }

    @Test
    fun detectsNarcissuLayoutWithNscriptDatAndArcNsa() {
        val root = Files.createTempDirectory("narcissu-detection").toFile()
        try {
            File(root, "nscript.dat").writeBytes(byteArrayOf(1, 2, 3))
            File(root, "arc.nsa").writeBytes(byteArrayOf(1, 2, 3))

            val result = VisualNovelDetector().detect(root)

            assertEquals("nscripter", result.engineId)
            assertEquals("PARSER_AVAILABLE", result.compatibilityStatus)
            assertEquals(true, result.evidence.contains("arc.nsa"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun detectsPlainTextEntryWithSarAndNumberedNsaArchives() {
        val root = Files.createTempDirectory("nscripter-sar-layout").toFile()
        try {
            File(root, "0.txt").writeText("*start\\nend\\n")
            File(root, "arc.sar").writeBytes(byteArrayOf(1, 2, 3))
            File(root, "arc2.nsa").writeBytes(byteArrayOf(1, 2, 3))

            val result = VisualNovelDetector().detect(root)

            assertEquals("nscripter", result.engineId)
            assertEquals("PARSER_AVAILABLE", result.compatibilityStatus)
            assertEquals(true, result.evidence.contains("arc.sar"))
            assertEquals(true, result.evidence.contains("arc2.nsa"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun recognizesExeKeyedNscriptAlongsideResourceArchivesAsUnsupported() {
        val root = Files.createTempDirectory("nscripter-exe-keyed-detection").toFile()
        try {
            File(root, "nscript.___").writeBytes(byteArrayOf(1, 2, 3))
            File(root, "arc.nsa").writeBytes(byteArrayOf(1, 2, 3))
            File(root, "arc.sar").writeBytes(byteArrayOf(1, 2, 3))

            val result = VisualNovelDetector().detect(root)

            assertEquals("nscripter", result.engineId)
            assertEquals("DETECTED_UNSUPPORTED", result.compatibilityStatus)
            assertEquals(true, result.evidence.contains("arc.nsa"))
            assertEquals(true, result.evidence.contains("arc.sar"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun detectsNarcissuRusLayoutWithZeroUtfAndArcNsa() {
        val root = Files.createTempDirectory("narcissu-rus-detection").toFile()
        try {
            File(root, "0.utf").writeText("*start\nend\n", Charsets.UTF_8)
            File(root, "arc.nsa").writeBytes(byteArrayOf(1, 2, 3))

            val result = VisualNovelDetector().detect(root)

            assertEquals("nscripter", result.engineId)
            assertEquals("PARSER_AVAILABLE", result.compatibilityStatus)
            assertTrue(result.evidence.contains("0.utf"))
            assertTrue(result.evidence.contains("arc.nsa"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun doesNotTreatNumberedSegmentsAsRootEntryScripts() {
        assertNotNscripterMarker("17.txt")
        assertNotNscripterMarker("01.txt")
    }

    @Test
    fun doesNotTreatOtherUtfFilesAsRootEntryScripts() {
        assertNotNscripterMarker("00.utf")
        assertNotNscripterMarker("27.utf")
    }

    @Test
    fun detectsNscrSecAndNt2Scripts() {
        assertNscripterMarker("nscr_sec.dat")
        assertNscripterMarker("onscript.nt2")
    }

    private fun assertNotNscripterMarker(marker: String) {
        val root = Files.createTempDirectory("non-entry-detection").toFile()
        try {
            File(root, marker).writeBytes(byteArrayOf(1, 2, 3))
            val result = VisualNovelDetector().detect(root)
            assertEquals("unknown", result.engineId)
            assertEquals("UNKNOWN", result.compatibilityStatus)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun assertNscripterMarker(marker: String) {
        val root = Files.createTempDirectory("nscripter-detection").toFile()
        try {
            File(root, marker).writeBytes(byteArrayOf(1, 2, 3))
            val result = VisualNovelDetector().detect(root)
            assertEquals("nscripter", result.engineId)
            assertEquals("PARSER_AVAILABLE", result.compatibilityStatus)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun identifiesProtectedScriptFormatsAsDetectedButUnsupported() {
        val root = Files.createTempDirectory("nscripter-protected-detection").toFile()
        try {
            File(root, "nscript.___").writeBytes(byteArrayOf(1, 2, 3))
            val result = VisualNovelDetector().detect(root)
            assertEquals("nscripter", result.engineId)
            assertEquals("DETECTED_UNSUPPORTED", result.compatibilityStatus)
        } finally {
            root.deleteRecursively()
        }
    }

}
