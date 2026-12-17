package io.github.helterfall.ramen.runtime.yuris

import io.github.helterfall.ramen.parser.yuris.YurisYscfgParser
import io.github.helterfall.ramen.parser.yuris.YurisYstbHeaderParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisVirtualFileSystemTest {
    @Test
    fun skipsEmptyAndNonYpfFilesButMountsAndExtractsVersion490Archive() {
        val game = Files.createTempDirectory("ramen-yuris-v490-game").toFile()
        val cache = Files.createTempDirectory("ramen-yuris-v490-cache").toFile()
        val customNameKey = 0xA7
        val script = createEmptyV490Ystb()
        val config = createYscf490()
        val compressedScript = ByteArrayOutputStream().also { output ->
            DeflaterOutputStream(output).use { it.write(script) }
        }.toByteArray()

        try {
            File(game, "empty.ypf").writeBytes(byteArrayOf())
            File(game, "helper.ypf").writeBytes("not an archive".toByteArray(Charsets.US_ASCII))
            File(game, "main-data.ypf").writeBytes(
                createArchive490(
                    nameXorKey = customNameKey,
                    entries = listOf(
                        Entry("scenario/main.ystb", 0, 1, script, compressedScript),
                        Entry("yscfg.ybn", 0, 0, config, config)
                    )
                )
            )

            val mounted = YurisVirtualFileSystem().mount(game, cache, "v490-test")

            assertEquals(2, mounted.roots.size)
            assertTrue(mounted.archiveLog.any { it.contains("empty.ypf") && it.contains("WARN") })
            assertTrue(mounted.archiveLog.any { it.contains("helper.ypf") && it.contains("WARN") })
            assertTrue(mounted.archiveLog.any {
                it.contains("main-data.ypf") && it.contains("YPF v490") && it.contains("0xa7")
            })

            val extracted = mounted.roots.last()
            val extractedScript = File(extracted, "scenario/main.ystb").readBytes()
            val extractedConfig = File(extracted, "yscfg.ybn").readBytes()
            assertTrue(extractedScript.contentEquals(script))
            assertTrue(extractedConfig.contentEquals(config))
            assertEquals(490L, YurisYstbHeaderParser().parse(extractedScript).version)

            val parsedConfig = YurisYscfgParser().parse(extractedConfig)
            assertEquals(490L, parsedConfig.version)
            assertEquals(1280L, parsedConfig.screenWidth)
            assertEquals(720L, parsedConfig.screenHeight)
        } finally {
            game.deleteRecursively()
            cache.deleteRecursively()
        }
    }

    private data class Entry(
        val name: String,
        val fileType: Int,
        val compression: Int,
        val uncompressed: ByteArray,
        val stored: ByteArray
    )

    private fun createArchive490(nameXorKey: Int, entries: List<Entry>): ByteArray {
        val encodedNames = entries.map { it.name.toByteArray(CP932) }
        val directoryBytes = entries.indices.sumOf { index ->
            5 + encodedNames[index].size + ENTRY_TAIL_BYTES
        }
        val dataStart = FIXED_HEADER_BYTES + directoryBytes
        var nextOffset = dataStart.toLong()
        val offsets = entries.map { entry ->
            val current = nextOffset
            nextOffset += entry.stored.size.toLong()
            current
        }

        return ByteArrayOutputStream().apply {
            write("YPF\u0000".toByteArray(Charsets.US_ASCII))
            writeUInt32(490)
            writeUInt32(entries.size.toLong())
            writeUInt32(dataStart.toLong())
            repeat(16) { write(0) }

            entries.forEachIndexed { index, entry ->
                writeUInt32(0)
                write(encryptNameLength(encodedNames[index].size))
                encodedNames[index].forEach { value ->
                    write((value.toInt() and 0xFF) xor nameXorKey)
                }
                write(entry.fileType)
                write(entry.compression)
                writeUInt32(entry.uncompressed.size.toLong())
                writeUInt32(entry.stored.size.toLong())
                writeUInt64(offsets[index])
                writeUInt32(0)
            }
            entries.forEach { write(it.stored) }
        }.toByteArray()
    }

    private fun createEmptyV490Ystb(): ByteArray = ByteArrayOutputStream().apply {
        write("YSTB".toByteArray(Charsets.US_ASCII))
        writeUInt32(490)
        repeat(6) { writeUInt32(0) }
    }.toByteArray()

    private fun createYscf490(): ByteArray {
        val bytes = ByteArray(78)
        val output = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        output.put("YSCF".toByteArray(Charsets.US_ASCII))
        output.putInt(490)
        output.putInt(0)
        output.putInt(1)
        output.putInt(1280)
        output.putInt(720)
        output.putInt(1)
        repeat(12) { output.put(0) }
        repeat(9) { output.putInt(0) }
        output.putShort(0)
        return bytes
    }

    private fun encryptNameLength(length: Int): Int {
        var mapped = length
        for (index in SWAP_DEFAULT.indices step 2) {
            if (length == SWAP_DEFAULT[index]) {
                mapped = SWAP_DEFAULT[index + 1]
                break
            }
            if (length == SWAP_DEFAULT[index + 1]) {
                mapped = SWAP_DEFAULT[index]
                break
            }
        }
        return mapped xor 0xFF
    }

    private fun ByteArrayOutputStream.writeUInt32(value: Long) {
        repeat(4) { index -> write(((value ushr (index * 8)) and 0xFFL).toInt()) }
    }

    private fun ByteArrayOutputStream.writeUInt64(value: Long) {
        repeat(8) { index -> write(((value ushr (index * 8)) and 0xFFL).toInt()) }
    }

    companion object {
        private const val FIXED_HEADER_BYTES = 32
        private const val ENTRY_TAIL_BYTES = 22
        private val CP932: Charset = Charset.forName("windows-31j")
        private val SWAP_DEFAULT = intArrayOf(
            0x03, 0x48, 0x06, 0x35, 0x0C, 0x10, 0x11, 0x19,
            0x1C, 0x1E, 0x09, 0x0B, 0x0D, 0x13, 0x15, 0x1B,
            0x20, 0x23, 0x26, 0x29, 0x2C, 0x2F, 0x2E, 0x32
        )
    }
}
