package io.github.helterfall.ramen.nscripter

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NscripterSceneTraceIOTest {
    private class MemorySaveStore : NscripterSaveStore {
        private val slots = HashMap<Int, NscripterSavedGame>()
        override fun exists(slot: Int): Boolean = slots.containsKey(slot)
        override fun save(slot: Int, savedGame: NscripterSavedGame) {
            slots[slot] = savedGame
        }
        override fun load(slot: Int): NscripterSavedGame? = slots[slot]
    }

    @Test
    fun traceIsOptInJsonLinesAndCanBeExported() {
        val directory = Files.createTempDirectory("ramen-nscripter-trace").toFile()
        val recorder = NscripterSceneTraceIO(directory)
        try {
            recorder.recordTrace("ignored", mapOf("value" to 1))
            assertFalse(java.io.File(directory, NscripterSceneTraceIO.TRACE_FILE_NAME).exists())

            assertTrue(recorder.startTraceRecording(mapOf("engine" to "NScripter", "gameId" to "test")))
            recorder.recordTrace(
                "scene_frame",
                mapOf(
                    "pc" to 12,
                    "text" to "Line one\n\"Line two\"",
                    "scene" to NscripterSceneState(
                        background = "bg.jpg",
                        dialogue = "Hello",
                        sprites = listOf(NscripterSpriteState(1, "chara.png", 24, 48))
                    ).toTraceSnapshot()
                )
            )
            assertTrue(recorder.stopTraceRecording())
            recorder.flush()

            val output = ByteArrayOutputStream()
            recorder.writeTraceTo(output)
            val jsonl = output.toString(Charsets.UTF_8.name())
            val lines = jsonl.lineSequence().filter { it.isNotBlank() }.toList()
            assertEquals(3, lines.size)
            assertTrue(jsonl.contains("\"event\":\"trace_recording_started\""))
            assertTrue(jsonl.contains("\"event\":\"scene_frame\""))
            assertTrue(jsonl.contains("\"event\":\"trace_recording_stopped\""))
            assertTrue(jsonl.contains("Line one\\n\\\"Line two\\\""))
            assertTrue(jsonl.contains("\"sprites\":[{\"number\":1"))
            assertTrue(lines.all { it.startsWith("{") && it.endsWith("}") })
        } finally {
            recorder.shutdownAfterPendingWrites()
            directory.deleteRecursively()
        }
    }

    @Test
    fun virtualMachineWritesInstructionAndInputEvents() {
        val directory = Files.createTempDirectory("ramen-nscripter-vm-trace").toFile()
        val recorder = NscripterSceneTraceIO(directory)
        try {
            val program = NscripterScriptProgram.parse(
                """
                *start
                bg black
                end
                """.trimIndent()
            )
            assertTrue(recorder.startTraceRecording(mapOf("engine" to "NScripter")))
            val vm = NscripterVirtualMachine(program, MemorySaveStore(), recorder)
            assertTrue(vm.resume() is NscripterVmYield.Finished)
            assertFalse(vm.acceptTap())
            recorder.stopTraceRecording()
            recorder.flush()

            val output = ByteArrayOutputStream()
            recorder.writeTraceTo(output)
            val jsonl = output.toString(Charsets.UTF_8.name())
            assertTrue(jsonl.contains("\"event\":\"vm_instruction\""))
            assertTrue(jsonl.contains("\"command\":\"bg\""))
            assertTrue(jsonl.contains("\"event\":\"vm_input\""))
            assertTrue(jsonl.contains("\"input\":\"tap\""))
            assertTrue(jsonl.contains("\"backgroundColor\":\"#000000\""))
        } finally {
            recorder.shutdownAfterPendingWrites()
            directory.deleteRecursively()
        }
    }
}
