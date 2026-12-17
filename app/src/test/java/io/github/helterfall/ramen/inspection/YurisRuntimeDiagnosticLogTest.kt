package io.github.helterfall.ramen.runtime.yuris

import org.junit.Assert.assertTrue
import java.io.IOException
import org.junit.Test

class YurisRuntimeDiagnosticLogTest {

    @Test
    fun recordsExactlyTheFirst32YcgHeaderBytesWhenDecodeFails() {
        val log = YurisRuntimeDiagnosticLog()
        val sourceBytes = ByteArray(40) { it.toByte() }

        log.recordYcgDecodeFailure("broken.ycg", sourceBytes, IOException("invalid dimensions"))

        val expectedHeader = (0 until 32).joinToString(" ") { value ->
            value.toString(16).padStart(2, '0')
        }
        val rendered = log.render()
        assertTrue(rendered.contains("broken.ycg: WARN: YCG decode failed (invalid dimensions)"))
        assertTrue(rendered.contains("header first 32/32 byte(s) (hex): " + expectedHeader))
        assertTrue(!rendered.contains("20 21 22 23 24 25 26 27"))
    }

    @Test
    fun rendersArchiveWarningsLoadedScriptsLastScriptAndFullFailureTrace() {
        val log = YurisRuntimeDiagnosticLog()
        log.setArchiveLog(
            listOf(
                "WARN: helper.ypf skipped (not a YPF container; magic mismatch).",
                "OK: data.ypf — YPF v490, 26 entries; extracted 26 file(s), 1234 bytes; name XOR 0xa7."
            )
        )
        log.recordMetadata("yscfg.ybn", "YSCF v490, 1280x720")
        log.recordScriptLoaded("main.ystb", 490, 12, 0x12AB34CD)
        log.markLastExecuted("main.ystb")

        val failure = runCatching { error("fixture failure") }.exceptionOrNull()!!
        log.recordFailure(failure)
        val rendered = log.render()

        assertTrue(rendered.contains("helper.ypf"))
        assertTrue(rendered.contains("data.ypf"))
        assertTrue(rendered.contains("yscfg.ybn"))
        assertTrue(rendered.contains("main.ystb"))
        assertTrue(rendered.contains("fixture failure"))
        assertTrue(rendered.contains("YurisRuntimeDiagnosticLogTest"))
    }
}
