package io.github.helterfall.ramen.importer

import io.github.helterfall.ramen.runtime.hsp3.Hsp3BytecodeDecoder
import io.github.helterfall.ramen.runtime.hsp3.Hsp3Instruction
import io.github.helterfall.ramen.runtime.hsp3.Hsp3RuntimeAdapter
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Hsp3VisualNovelDetectorTest {
    @Test
    fun decoderExceptionDoesNotProduceParserAvailableStatus() {
        withGame { root ->
            File(root, "game.exe").writeBytes(minimalPeWithOverlay(byteArrayOf()))
            File(root, Hsp3RuntimeAdapter.START_SCRIPT_NAME).writeBytes(createMinimalAxFixture())

            val result = VisualNovelDetector { _, _ ->
                throw IOException("synthetic decoder failure")
            }.detect(root)

            assertEquals(Hsp3RuntimeAdapter.ENGINE_ID, result.engineId)
            assertEquals("DETECTED_UNSUPPORTED", result.compatibilityStatus)
            assertTrue(result.evidence.contains("preparation/decoding failed"))
            assertTrue(result.evidence.contains("synthetic decoder failure"))
        }
    }

    @Test
    fun fatalUnsupportedInstructionDoesNotProduceParserAvailableStatus() {
        withGame { root ->
            File(root, "game.exe").writeBytes(minimalPeWithOverlay(byteArrayOf()))
            File(root, Hsp3RuntimeAdapter.START_SCRIPT_NAME).writeBytes(createMinimalAxFixture())

            val result = VisualNovelDetector { _, _ ->
                listOf(
                    Hsp3Instruction.Unsupported(
                        commandType = Hsp3BytecodeDecoder.TYPE_USERDEF,
                        commandId = 7,
                        codeOffset = 0x24,
                        detail = "synthetic fatal decoder error",
                        fatal = true
                    )
                )
            }.detect(root)

            assertEquals(Hsp3RuntimeAdapter.ENGINE_ID, result.engineId)
            assertEquals("DETECTED_UNSUPPORTED", result.compatibilityStatus)
            assertTrue(result.evidence.contains("fatal command error"))
            assertTrue(result.evidence.contains("synthetic fatal decoder error"))
        }
    }

    @Test
    fun emptyDecoderOutputDoesNotProduceParserAvailableStatus() {
        withGame { root ->
            File(root, "game.exe").writeBytes(minimalPeWithOverlay(byteArrayOf()))
            File(root, Hsp3RuntimeAdapter.START_SCRIPT_NAME).writeBytes(createMinimalAxFixture())

            val result = VisualNovelDetector { _, _ -> emptyList() }.detect(root)

            assertEquals(Hsp3RuntimeAdapter.ENGINE_ID, result.engineId)
            assertEquals("DETECTED_UNSUPPORTED", result.compatibilityStatus)
            assertTrue(result.evidence.contains("decoder returned an empty program"))
        }
    }

    @Test
    fun reportsDpmxStageFailureInsteadOfReturningGenericUnknown() {
        withGame { root ->
            File(root, "broken.exe").writeBytes(
                minimalPeWithOverlay("DPMX".toByteArray(Charsets.US_ASCII))
            )

            val result = VisualNovelDetector().detect(root)

            assertEquals(Hsp3RuntimeAdapter.ENGINE_ID, result.engineId)
            assertEquals("DETECTED_UNSUPPORTED", result.compatibilityStatus)
            assertTrue(result.evidence.contains("DPMX overlay signature"))
            assertTrue(result.evidence.contains("PE32/DPMX parsing failed"))
        }
    }

    @Test
    fun detectsDeeplyNestedDpmxExecutableWithinPlayerScanDepth() {
        withGame { root ->
            val nested = File(root, "one/two/three/four/five")
            assertTrue(nested.mkdirs())
            File(nested, "Demonophobia.exe").writeBytes(
                minimalPeWithOverlay("DPMX".toByteArray(Charsets.US_ASCII))
            )

            val result = VisualNovelDetector().detect(root)

            assertEquals(Hsp3RuntimeAdapter.ENGINE_ID, result.engineId)
            assertEquals("DETECTED_UNSUPPORTED", result.compatibilityStatus)
            assertTrue(result.evidence.contains("DPMX overlay signature"))
        }
    }

    private fun withGame(block: (File) -> Unit) {
        val root = Files.createTempDirectory("ramen-hsp3-detector").toFile()
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun createMinimalAxFixture(): ByteArray {
        val bytes = ByteArray(0x64)
        "HSP3".toByteArray(Charsets.US_ASCII).copyInto(bytes)
        putUInt32(bytes, 4, 0x301)
        putUInt32(bytes, 8, 16)
        putUInt32(bytes, 12, bytes.size)
        putUInt32(bytes, 16, 0x60)
        putUInt32(bytes, 20, 4)
        putUInt16(bytes, 0x60, 0x200F)
        putUInt16(bytes, 0x62, 0x10)
        return bytes
    }

    private fun minimalPeWithOverlay(marker: ByteArray): ByteArray {
        val result = ByteArray(0x400 + marker.size)
        result[0] = 'M'.code.toByte()
        result[1] = 'Z'.code.toByte()
        putUInt32(result, 0x3C, 0x80)
        result[0x80] = 'P'.code.toByte()
        result[0x81] = 'E'.code.toByte()
        putUInt16(result, 0x86, 1)
        putUInt16(result, 0x94, 0xE0)
        putUInt16(result, 0x98, 0x10B)
        val section = 0x178
        putUInt32(result, section + 8, 0x200)
        putUInt32(result, section + 12, 0x1000)
        putUInt32(result, section + 16, 0x200)
        putUInt32(result, section + 20, 0x200)
        marker.copyInto(result, 0x400)
        return result
    }

    private fun putUInt16(target: ByteArray, offset: Int, value: Int) {
        target[offset] = value.toByte()
        target[offset + 1] = (value ushr 8).toByte()
    }

    private fun putUInt32(target: ByteArray, offset: Int, value: Int) {
        repeat(4) { index ->
            target[offset + index] = (value ushr (index * 8)).toByte()
        }
    }
}
