package io.github.helterfall.ramen.runtime.systemnnn

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SystemNnnDiagnosticLogTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun exportContainsRuntimeSnapshotDecoderLogAndCrashTrace() {
        val root = temporaryFolder.newFolder("diagnostics")
        val decoderLog = File(root, "ramen_debug.log").apply {
            writeText("SETEFFECT layer=3 effect=66 parameters=1,2,3\n")
        }
        val diagnostics = SystemNnnDiagnosticLog(root, decoderLog)
        assertTrue(diagnostics.startTraceRecording())
        diagnostics.record("effect", "layer=3 id=66 parameters=1,2,3")
        diagnostics.updateRuntimeSnapshot("module=main film=2 commandOffset=0x1234")
        diagnostics.recordException("decode_failure", IllegalStateException("test failure"), "offset=0x1234")
        diagnostics.recordTrace(
            "scene_frame",
            linkedMapOf(
                "step" to 7,
                "dialogue" to "woman says \"hello\"",
                "layers" to listOf(mapOf("layer" to 10, "packType" to 7, "alpha" to 0.4))
            )
        )

        assertTrue(diagnostics.stopTraceRecording())
        val archive = diagnostics.createArchive(File(root, "export.zip"))
        assertTrue(archive.isFile)

        ZipFile(archive).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertTrue(names.contains("system-nnn-diagnostics.log"))
            assertTrue(names.contains("ramen_scene_trace.jsonl"))
            assertTrue(names.contains("system-nnn-runtime-snapshot.txt"))
            assertTrue(names.contains("system-nnn-crashes.txt"))
            assertTrue(names.contains("ramen_debug.log"))
            assertTrue(names.contains("README.txt"))

            val log = zip.getInputStream(zip.getEntry("system-nnn-diagnostics.log"))
                .bufferedReader().readText()
            assertTrue(log.contains("layer=3 id=66"))
            val trace = zip.getInputStream(zip.getEntry("ramen_scene_trace.jsonl"))
                .bufferedReader().readText()
            assertTrue(trace.contains("\"event\":\"scene_frame\""))
            assertTrue(trace.contains("\"step\":7"))
            assertTrue(trace.contains("woman says \\\"hello\\\""))
            val snapshot = zip.getInputStream(zip.getEntry("system-nnn-runtime-snapshot.txt"))
                .bufferedReader().readText()
            assertTrue(snapshot.contains("commandOffset=0x1234"))
            val crash = zip.getInputStream(zip.getEntry("system-nnn-crashes.txt"))
                .bufferedReader().readText()
            assertTrue(crash.contains("test failure"))
            val decoder = zip.getInputStream(zip.getEntry("ramen_debug.log"))
                .bufferedReader().readText()
            assertTrue(decoder.contains("SETEFFECT"))
        }
    }

    @Test
    fun diagnosticsSanitizeMultilineValuesAndDoNotRequireDecoderLog() {
        val root = temporaryFolder.newFolder("minimal")
        val diagnostics = SystemNnnDiagnosticLog(root)
        diagnostics.startTraceRecording()
        diagnostics.record("warning", "first line\nsecond line")
        diagnostics.stopTraceRecording()
        val archive = diagnostics.createArchive(File(root, "minimal.zip"))

        ZipFile(archive).use { zip ->
            val log = zip.getInputStream(zip.getEntry("system-nnn-diagnostics.log"))
                .bufferedReader().readText()
            assertTrue(log.contains("first line second line"))
            assertFalse(zip.entries().asSequence().any { it.name == "ramen_debug.log" })
            assertTrue(zip.entries().asSequence().any { it.name == "ramen_scene_trace.jsonl" })
        }
    }
    @Test
    fun traceRecordingStartsAndStopsOnlyOnExplicitRequest() {
        val root = temporaryFolder.newFolder("controlled-trace")
        val diagnostics = SystemNnnDiagnosticLog(root)

        diagnostics.recordTrace("before_recording", emptyMap())
        diagnostics.record("before", "not part of a trace")
        diagnostics.flush()
        assertFalse(File(root, SystemNnnDiagnosticLog.TRACE_FILE_NAME).exists())

        assertTrue(diagnostics.startTraceRecording())
        assertTrue(diagnostics.isTraceRecording)
        assertFalse(diagnostics.startTraceRecording())
        diagnostics.recordTrace("captured_scene_frame", mapOf("step" to 42))
        diagnostics.record("captured_event", "inside capture")
        assertTrue(diagnostics.stopTraceRecording())
        assertFalse(diagnostics.isTraceRecording)
        assertFalse(diagnostics.stopTraceRecording())
        diagnostics.recordTrace("after_recording", emptyMap())
        diagnostics.flush()

        val trace = File(root, SystemNnnDiagnosticLog.TRACE_FILE_NAME).readText()
        assertTrue(trace.contains("\\"trace_recording_started\\""))
        assertTrue(trace.contains("\\"captured_scene_frame\\""))
        assertTrue(trace.contains("\\"step\\":42"))
        assertTrue(trace.contains("\\"captured_event\\""))
        assertTrue(trace.contains("\\"trace_recording_stopped\\""))
        assertFalse(trace.contains("before_recording"))
        assertFalse(trace.contains("after_recording"))
        assertFalse(trace.contains("not part of a trace"))
    }

}
