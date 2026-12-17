package io.github.helterfall.ramen.runtime.yuris

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class YurisSaveStoreTest {
    @Test
    fun roundTripsBasicVmState() {
        val root = Files.createTempDirectory("yuris-save-test").toFile()
        try {
            val store = YurisSaveStore(root)
            val snapshot = YurisVmSnapshot(
                programCounter = 12,
                variables = mapOf("40:2:0" to "N42", "24:3:0" to "Shello"),
                callStack = listOf(4, 8),
                loopFrames = listOf(YurisScriptVm.YurisLoopSnapshot(2, 10, 3)),
                finished = false
            )
            store.save("quick", snapshot)
            assertEquals(snapshot, store.load("quick"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun roundTripsCrossScriptStack() {
        val root = Files.createTempDirectory("yuris-save-test").toFile()
        try {
            val frame = YurisProjectControlSnapshot(
                scriptId = 12,
                programCounter = 7,
                loopFrames = listOf(YurisScriptVm.YurisLoopSnapshot(2, 5, 3)),
                ifFrames = listOf(YurisScriptVm.YurisIfSnapshot(1, 6))
            )
            val snapshot = YurisVmSnapshot(
                programCounter = 4,
                variables = mapOf("40:1:0" to "N8"),
                callStack = emptyList(),
                loopFrames = emptyList(),
                finished = false,
                scriptId = 3,
                projectCallStack = listOf(frame)
            )
            val store = YurisSaveStore(root)
            store.save("project", snapshot)
            assertEquals(snapshot, store.load("project"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun missingSlotReturnsNullAndRejectsUnsafeSlotNames() {
        val root = Files.createTempDirectory("yuris-save-test").toFile()
        try {
            val store = YurisSaveStore(root)
            assertEquals(null, store.load("missing"))
            assertNotNull(runCatching { store.save("../escape", YurisVmSnapshot(0, emptyMap(), emptyList(), emptyList(), false)) }.exceptionOrNull())
        } finally {
            root.deleteRecursively()
        }
    }
}
