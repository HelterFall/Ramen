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

    @Test
    fun mountsThirteenV474ArchivesAndPrioritizesUpdatePatchOverBaseArchives() {
        val game = Files.createTempDirectory("ramen-yuris-v474-vfs-game").toFile()
        val cache = Files.createTempDirectory("ramen-yuris-v474-vfs-cache").toFile()
        val pac = File(game, "pac").also { it.mkdirs() }
        val nameKey = 0xA7
        val basePayload = "from-bn".toByteArray(Charsets.US_ASCII)
        val patchPayload = "from-update1".toByteArray(Charsets.US_ASCII)
        val compressedPatch = ByteArrayOutputStream().also { output ->
            DeflaterOutputStream(output).use { it.write(patchPayload) }
        }.toByteArray()

        try {
            val baseNames = listOf(
                "bn", "cg", "cgsys", "font", "bg", "se",
                "voice", "data", "system", "script", "title", "ui"
            )
            baseNames.forEach { archiveName ->
                val archiveEntries = if (archiveName == "bn") {
                    listOf(Entry("shared.bin", 0, 0, basePayload, basePayload))
                } else {
                    val payload = "$archiveName-resource".toByteArray(Charsets.US_ASCII)
                    listOf(Entry("$archiveName-only.bin", 0, 0, payload, payload))
                }
                File(pac, "$archiveName.ypf").writeBytes(
                    createArchive474(nameKey, archiveEntries)
                )
            }
            File(pac, "update1.ypf").writeBytes(
                createArchive474(
                    nameKey,
                    listOf(
                        Entry("shared.bin", 0, 1, patchPayload, compressedPatch),
                        Entry("update-only.bin", 0, 0, patchPayload, patchPayload)
                    )
                )
            )

            val mounted = YurisVirtualFileSystem().mount(game, cache, "v474-patch")
            assertEquals(14, mounted.roots.size) // loose directory plus all 13 archives
            assertEquals(13, mounted.archiveLog.count { it.startsWith("OK:") })
            assertTrue(mounted.archiveLog.indexOfFirst { it.contains("update1.ypf") } <
                mounted.archiveLog.indexOfFirst { it.contains("bn.ypf") })

            val patchRoot = mounted.roots[1]
            assertEquals("from-update1", File(patchRoot, "shared.bin").readText(Charsets.US_ASCII))
            assertTrue(File(patchRoot, "update-only.bin").readBytes().contentEquals(patchPayload))

            val baseRoot = mounted.roots.first { root ->
                File(root, "shared.bin").isFile &&
                    File(root, "shared.bin").readText(Charsets.US_ASCII) == "from-bn"
            }
            assertEquals("from-bn", File(baseRoot, "shared.bin").readText(Charsets.US_ASCII))
            assertTrue(mounted.archiveLog.any {
                it.contains("update1.ypf") && it.contains("YPF v474") && it.contains("name XOR 0xa7")
            })
        } finally {
            game.deleteRecursively()
            cache.deleteRecursively()
        }
    }

    @Test
    fun mountsYpfOverlayEmbeddedInPeExecutableAndMergesItWithPacArchives() {
        val game = Files.createTempDirectory("ramen-yuris-exe-overlay-game").toFile()
        val cache = Files.createTempDirectory("ramen-yuris-exe-overlay-cache").toFile()
        val pac = File(game, "pac").also { it.mkdirs() }
        val nameKey = 0xA7
        val config = createYscf490()
        val script = createEmptyV490Ystb()
        val pacPayload = "from-pac".toByteArray(Charsets.US_ASCII)
        val exePayload = "from-exe-overlay".toByteArray(Charsets.US_ASCII)

        try {
            File(pac, "cgsys2.ypf").writeBytes(
                createArchive490(
                    nameXorKey = nameKey,
                    entries = listOf(
                        Entry("shared.bin", 0, 0, pacPayload, pacPayload),
                        Entry("pac-only.bin", 0, 0, pacPayload, pacPayload)
                    )
                )
            )
            File(pac, "op.ypf").writeBytes(byteArrayOf(0, 0, 1, 0xBA.toByte(), 1, 2, 3))

            val overlayArchive = createArchive490(
                nameXorKey = nameKey,
                entries = listOf(
                    Entry("ysbin/yscfg.ybn", 0, 0, config, config),
                    Entry("ysbin/yst00001.ybn", 0, 0, script, script),
                    Entry("shared.bin", 0, 0, exePayload, exePayload),
                    Entry("exe-only.bin", 0, 0, exePayload, exePayload)
                )
            )
            val ypfOffset = 391_114
            val overlayStart = 390_656 // PE section raw end, aligned to 0x200
            val yserOffset = overlayStart + 2
            File(game, "game.exe").writeBytes(
                createPeExecutableWithYserOverlay(
                    overlayStart = overlayStart,
                    yserOffset = yserOffset,
                    ypfOffset = ypfOffset,
                    archive = overlayArchive
                )
            )

            val mounted = YurisVirtualFileSystem().mount(game, cache, "embedded-v490")

            assertEquals(3, mounted.roots.size)
            val pacRoot = mounted.roots[1]
            val exeOverlayRoot = mounted.roots[2]
            assertTrue(File(pacRoot, "pac-only.bin").readBytes().contentEquals(pacPayload))
            assertTrue(File(exeOverlayRoot, "ysbin/yscfg.ybn").readBytes().contentEquals(config))
            assertTrue(File(exeOverlayRoot, "ysbin/yst00001.ybn").readBytes().contentEquals(script))
            assertTrue(File(exeOverlayRoot, "exe-only.bin").readBytes().contentEquals(exePayload))

            assertEquals("from-pac", File(pacRoot, "shared.bin").readText(Charsets.US_ASCII))
            assertEquals("from-exe-overlay", File(exeOverlayRoot, "shared.bin").readText(Charsets.US_ASCII))
            assertTrue(mounted.archiveLog.any {
                it.contains("game.exe") && it.contains("embedded YPF overlay") && it.contains("391114")
            })
            assertTrue(mounted.archiveLog.any {
                it.contains("pac/op.ypf") && it.contains("MPEG-1 program stream")
            })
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

    private fun createArchive474(nameXorKey: Int, entries: List<Entry>): ByteArray {
        val encodedNames = entries.map { it.name.toByteArray(CP932) }
        // v474 has one 18-byte tail ending in the 4-byte CRC; no trailing bytes.
        val directoryBytes = entries.indices.sumOf { index ->
            5 + encodedNames[index].size + 18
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
            writeUInt32(474)
            writeUInt32(entries.size.toLong())
            writeUInt32(dataStart.toLong())
            repeat(16) { write(0) }

            entries.forEachIndexed { index, entry ->
                writeUInt32(0)
                // v474 swaps the observed seven length pairs before complementing the byte.
                write(encryptNameLength(encodedNames[index].size, SWAP_474))
                encodedNames[index].forEach { value ->
                    write((value.toInt() and 0xFF) xor nameXorKey)
                }
                write(entry.fileType)
                write(entry.compression)
                writeUInt32(entry.uncompressed.size.toLong())
                writeUInt32(entry.stored.size.toLong())
                writeUInt32(offsets[index])
                writeUInt32(0) // four-byte CRC completes the 18-byte tail
            }
            entries.forEach { write(it.stored) }
        }.toByteArray()
    }

    private fun createPeExecutableWithYserOverlay(
        overlayStart: Int,
        yserOffset: Int,
        ypfOffset: Int,
        archive: ByteArray
    ): ByteArray {
        require(yserOffset >= overlayStart && yserOffset - overlayStart < 0x10)
        require(ypfOffset - yserOffset == 456)
        val peOffset = 0x80
        val optionalHeaderSize = 0xE0
        val sizeOfHeaders = 0x200
        val sectionHeader = peOffset + 24 + optionalHeaderSize
        require(overlayStart >= sizeOfHeaders)

        val executable = ByteArray(ypfOffset + archive.size)
        executable[0] = 'M'.code.toByte()
        executable[1] = 'Z'.code.toByte()
        writeUInt32(executable, 0x3C, peOffset.toLong())

        byteArrayOf('P'.code.toByte(), 'E'.code.toByte(), 0, 0).copyInto(executable, peOffset)
        writeUInt16(executable, peOffset + 4, 0x014C)
        writeUInt16(executable, peOffset + 6, 1)
        writeUInt16(executable, peOffset + 20, optionalHeaderSize)

        val optionalHeader = peOffset + 24
        writeUInt16(executable, optionalHeader, 0x010B)
        writeUInt32(executable, optionalHeader + 60, sizeOfHeaders.toLong())

        ".text".toByteArray(Charsets.US_ASCII).copyInto(executable, sectionHeader)
        writeUInt32(executable, sectionHeader + 16, (overlayStart - sizeOfHeaders).toLong())
        writeUInt32(executable, sectionHeader + 20, sizeOfHeaders.toLong())

        "YSER".toByteArray(Charsets.US_ASCII).copyInto(executable, yserOffset)
        writeUInt32(executable, yserOffset + 4, (ypfOffset - yserOffset).toLong())
        archive.copyInto(executable, ypfOffset)
        return executable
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

    private fun encryptNameLength(length: Int): Int = encryptNameLength(length, SWAP_DEFAULT)

    private fun encryptNameLength(length: Int, swapTable: IntArray): Int {
        var mapped = length
        for (index in swapTable.indices step 2) {
            if (length == swapTable[index]) {
                mapped = swapTable[index + 1]
                break
            }
            if (length == swapTable[index + 1]) {
                mapped = swapTable[index]
                break
            }
        }
        return mapped xor 0xFF
    }

    private fun writeUInt16(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeUInt32(target: ByteArray, offset: Int, value: Long) {
        repeat(4) { index ->
            target[offset + index] = ((value ushr (index * 8)) and 0xFFL).toByte()
        }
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
        private val SWAP_474 = intArrayOf(
            0x03, 0x48, 0x06, 0x35, 0x09, 0x0B, 0x0C, 0x10,
            0x0D, 0x13, 0x11, 0x19, 0x15, 0x1B,
            0x1C, 0x1E, 0x20, 0x23, 0x2B, 0x2D
        )
        private val SWAP_DEFAULT = intArrayOf(
            0x03, 0x48, 0x06, 0x35, 0x0C, 0x10, 0x11, 0x19,
            0x1C, 0x1E, 0x09, 0x0B, 0x0D, 0x13, 0x15, 0x1B,
            0x20, 0x23, 0x26, 0x29, 0x2C, 0x2F, 0x2E, 0x32
        )
    }
}
