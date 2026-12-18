package io.github.helterfall.ramen.inspection

import io.github.helterfall.ramen.importer.VisualNovelDetector
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisYpfArchiveParserTest {
    @Test
    fun parsesModernArchiveWith64BitOffsetsAndExtractsZlibAndPlainEntries() {
        val script = "yst00001.ybn".toByteArray(CP932)
        val scriptPayload = "YSTB fixture payload".toByteArray(Charsets.US_ASCII)
        val compressed = ByteArrayOutputStream().also { output ->
            DeflaterOutputStream(output).use { it.write(scriptPayload) }
        }.toByteArray()
        val imageName = "bg/背景.ycg".toByteArray(CP932)
        val imagePayload = byteArrayOf(1, 2, 3, 4, 5, 6)

        val archiveBytes = createArchive(
            version = 500,
            entries = listOf(
                FixtureEntry(script, 0, 1, scriptPayload, compressed),
                FixtureEntry(imageName, 8, 0, imagePayload, imagePayload)
            )
        )
        val root = Files.createTempDirectory("ramen-yuris-ypf").toFile()
        val archiveFile = File(root, "game.ypf")

        try {
            archiveFile.writeBytes(archiveBytes)
            FileRandomAccessSource(archiveFile).use { source ->
                val parser = YurisYpfArchiveParser()
                val archive = parser.parse(source)

                assertEquals(500L, archive.version)
                assertEquals(2, archive.entries.size)
                assertEquals("yst00001.ybn", archive.entries[0].name)
                assertTrue(archive.entries[0].dataOffsetBytes >= archive.dataRegionOffsetBytes)
                assertEquals("bg/背景.ycg", archive.entries[1].name)
                assertEquals(8, archive.entries[1].fileType)
                assertEquals(0xC9, archive.nameXorKey)

                val extraction = File(root, "extracted")
                val summary = parser.extractAll(source, archive, extraction)
                assertEquals(2, summary.fileCount)
                assertTrue(File(extraction, "yst00001.ybn").readBytes().contentEquals(scriptPayload))
                assertTrue(File(extraction, "bg/背景.ycg").readBytes().contentEquals(imagePayload))
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun parsesV474ArchiveWith597EntriesAndExtractsCustomXorZlibContent() {
        val root = Files.createTempDirectory("ramen-yuris-v474").toFile()
        val pac = File(root, "pac").also { it.mkdirs() }
        val archiveFile = File(pac, "bn.ypf")
        val payload = "YU-RIS v474 compressed fixture".toByteArray(Charsets.US_ASCII)
        val compressed = ByteArrayOutputStream().also { output ->
            DeflaterOutputStream(output).use { it.write(payload) }
        }.toByteArray()
        val entries = (1..597).map { index ->
            val fileName = if (index <= 28) {
                "asset_${index.toString().padStart(3, '0')}.bin"
            } else {
                "asset_${index.toString().padStart(4, '0')}.bin"
            }
            val plain = if (index == 1) payload else byteArrayOf(index.toByte())
            val stored = if (index == 1) compressed else plain
            FixtureEntry(
                encodedName = fileName.toByteArray(CP932),
                fileType = 0,
                compression = if (index == 1) 1 else 0,
                uncompressed = plain,
                stored = stored
            )
        }
        try {
            val bytes = createArchive(version = 474, entries = entries, nameXorKey = 0xA7)
            assertTrue(bytes.copyOfRange(4, 8).contentEquals(byteArrayOf(0xDA.toByte(), 0x01, 0, 0)))
            assertTrue(bytes.copyOfRange(8, 12).contentEquals(byteArrayOf(0x55, 0x02, 0, 0)))
            // With the v474 18-byte tail including CRC (no extra trailer), the fixture directory ends at 0x564D.
            assertTrue(bytes.copyOfRange(12, 16).contentEquals(byteArrayOf(0x4D, 0x56, 0, 0)))
            archiveFile.writeBytes(bytes)

            FileRandomAccessSource(archiveFile).use { source ->
                val parser = YurisYpfArchiveParser()
                val archive = parser.parse(source)
                assertEquals(474L, archive.version)
                assertEquals(597, archive.entries.size)
                assertEquals(0xA7, archive.nameXorKey)
                assertEquals("asset_001.bin", archive.entries.first().name)
                assertEquals(0, archive.entries.first().fileType)
                assertEquals(1, archive.entries.first().compression)

                val expanded = ByteArrayOutputStream()
                parser.copyEntry(source, archive.entries.first(), expanded)
                assertTrue(expanded.toByteArray().contentEquals(payload))
            }

            val detection = VisualNovelDetector().detect(root)
            assertEquals("yu-ris", detection.engineId)
            assertEquals("PARSER_AVAILABLE", detection.compatibilityStatus)
            assertTrue(detection.evidence.contains("474"))
        } finally {
            root.deleteRecursively()
        }
    }


    @Test
    fun parsesObservedBnYpfV474RecordsWithUint32OffsetAndFollowingCrc() {
        val bytes = createObservedV474Archive()
        assertTrue(bytes.copyOfRange(0, 16).contentEquals(
            byteArrayOf(
                0x59, 0x50, 0x46, 0x00, 0xDA.toByte(), 0x01, 0x00, 0x00,
                0x55, 0x02, 0x00, 0x00, 0xA1.toByte(), 0x5F, 0x00, 0x00
            )
        ))
        assertEquals(0xED, bytes[0x24].toInt() and 0xFF)
        val firstOffsetAndCrcOffset = 0x20 + 5 + 18 + 10
        assertEquals(0x41, firstOffsetAndCrcOffset)
        assertArrayEquals(
            byteArrayOf(
                0xF8.toByte(), 0x6F, 0x0A, 0x00,
                0x72, 0x28, 0xB9.toByte(), 0xDD.toByte()
            ),
            bytes.copyOfRange(firstOffsetAndCrcOffset, firstOffsetAndCrcOffset + 8)
        )
        assertArrayEquals(
            byteArrayOf(0x78, 0x01),
            bytes.copyOfRange(0x0A6FF8, 0x0A6FFA)
        )
        assertTrue(
            bytes.copyOfRange(0x25, 0x25 + 18).contentEquals(
                byteArrayOf(
                    0x86.toByte(), 0x8C.toByte(), 0x9D.toByte(), 0x96.toByte(),
                    0x91.toByte(), 0xA3.toByte(), 0x86.toByte(), 0x8C.toByte(),
                    0x8B.toByte(), 0xCF.toByte(), 0xCF.toByte(), 0xCF.toByte(),
                    0xC7.toByte(), 0xC8.toByte(), 0xD1.toByte(), 0x86.toByte(),
                    0x9D.toByte(), 0x91.toByte()
                )
            )
        )

        val file = Files.createTempFile("ramen-yuris-v474-observed", ".ypf").toFile()
        try {
            file.writeBytes(bytes)
            FileRandomAccessSource(file).use { source ->
                val archive = YurisYpfArchiveParser().parse(source)

                assertEquals(474L, archive.version)
                assertEquals(597, archive.entries.size)
                assertEquals(0x5FA1L, archive.dataRegionOffsetBytes)

                val first = archive.entries[0]
                val storedSignature = ByteArray(2)
                source.readFullyAt(first.dataOffsetBytes, storedSignature)
                assertArrayEquals(byteArrayOf(0x78, 0x01), storedSignature)
                assertEquals(0x00BFCB22L, first.nameHash)
                assertEquals("ysbin\\yst00087.ybn", first.name)
                assertEquals(0, first.fileType)
                assertEquals(1, first.compression)
                assertEquals(3291L, first.uncompressedSizeBytes)
                assertEquals(1039L, first.storedSizeBytes)
                assertEquals(0x0A6FF8L, first.dataOffsetBytes)
                assertEquals(0xDDB92872L, first.dataHash)

                // 4-byte hash + 1-byte length + 18-byte name + 18-byte tail.
                // The second entry therefore begins at 0x49, immediately after CRC.
                assertEquals(0x49, 0x20 + 4 + 1 + 18 + 18)
                assertEquals(0x01356B14L, archive.entries[1].nameHash)
                assertEquals("ysbin\\yst00334.ybn", archive.entries[1].name)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun v474KeepsRaw2bAnd2dNameLengthsUnswapped() {
        val names = listOf(
            "ysbin\\ysc.ybn",
            "cg\\ev\\ev_nem_t02_03.png",
            "c".repeat(32),
            "bgm\\rakuen_full_offvocal.ogg",
            "cg\\stand\\02_kan\\st_kan02_1011ct.png",
            "cgsys\\extra\\cgmode\\bgv\\梨香：キス・吐息.png",
            "m".repeat(45),
            "e".repeat(3),
            "f".repeat(6),
            "g".repeat(9),
            "h".repeat(11),
            "i".repeat(12),
            "j".repeat(17),
            "k".repeat(21)
        )
        val expectedLengths = listOf(13, 23, 32, 28, 35, 43, 45, 3, 6, 9, 11, 12, 17, 21)
        val expectedEncodedLengthBytes = listOf(
            0xEC, // 13 <-> 19
            0xE8, // 23 unchanged
            0xDC, // 32 -> 35
            0xE1, // 28 -> 30
            0xDF, // 35 -> 32
            0xD4, // The supplied CP932 path is 43 bytes and remains 0x2B.
            0xD2, // The 45-byte name remains 0x2D.
            0xB7, // 3 <-> 0x48
            0xCA, // 6 <-> 0x35
            0xF4, // 9 <-> 11
            0xF6, // 11 <-> 9
            0xEF, // 12 <-> 16
            0xE6, // 17 <-> 25
            0xE4  // 21 <-> 27
        )
        assertEquals(expectedLengths, names.map { it.toByteArray(CP932).size })

        val bytes = createArchive(
            version = 474,
            entries = names.map { name ->
                val payload = byteArrayOf(1)
                FixtureEntry(name.toByteArray(CP932), 0, 0, payload, payload)
            }
        )
        val file = Files.createTempFile("ramen-yuris-v474-name-swaps", ".ypf").toFile()
        try {
            file.writeBytes(bytes)
            FileRandomAccessSource(file).use { source ->
                val archive = YurisYpfArchiveParser().parse(source)
                assertEquals(names, archive.entries.map { it.name })

                var recordOffset = 0x20
                names.indices.forEach { index ->
                    assertEquals(
                        "encoded length for ${expectedLengths[index]}-byte name",
                        expectedEncodedLengthBytes[index],
                        bytes[recordOffset + 4].toInt() and 0xFF
                    )
                    recordOffset += 5 + expectedLengths[index] + 18
                }
            }
        } finally {
            file.delete()
        }
    }
    @Test
    fun v474SwapsNameLength0x26With0x29ForCgsysButtonResource() {
        val name = "cgsys\\extra\\cgmode\\btn_bgv_bar_off.png"
        val encodedName = name.toByteArray(CP932)
        assertEquals(0x26, encodedName.size)

        val payload = byteArrayOf(1, 2, 3)
        val bytes = createArchive(
            version = 474,
            entries = listOf(FixtureEntry(encodedName, 0, 0, payload, payload))
        )
        assertEquals(0xD6, bytes[0x24].toInt() and 0xFF)

        val file = Files.createTempFile("ramen-yuris-v474-cgsys-swap", ".ypf").toFile()
        try {
            file.writeBytes(bytes)
            FileRandomAccessSource(file).use { source ->
                val archive = YurisYpfArchiveParser().parse(source)
                assertEquals(name, archive.entries.single().name)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun v474SwapsRawNameLength0x2cWith0x2fForCgsysStartPageResource() {
        val visibleName = "cgsys\\extra\\cgmode\\bwe\\ＳＴＡＲＴ_ＰＡＧＥ.png"
        val visibleBytes = visibleName.toByteArray(CP932)
        // The visible CP932 spelling is 46 bytes. A trailing filename byte reproduces
        // the observed 47-byte (0x2f) table value and tests the requested swap directly.
        assertEquals(46, visibleBytes.size)

        val swappedName = (visibleName + " ").toByteArray(CP932)
        assertEquals(0x2F, swappedName.size)
        val payload = byteArrayOf(1, 2, 3)
        val bytes = createArchive(
            version = 474,
            entries = listOf(FixtureEntry(swappedName, 0, 0, payload, payload))
        )
        assertEquals(0xD3, bytes[0x24].toInt() and 0xFF)
        assertEquals(0x2C, (bytes[0x24].toInt() and 0xFF) xor 0xFF)

        val file = Files.createTempFile("ramen-yuris-v474-cgsys-start-page", ".ypf").toFile()
        try {
            file.writeBytes(bytes)
            FileRandomAccessSource(file).use { source ->
                val archive = YurisYpfArchiveParser().parse(source)
                assertEquals(visibleName + " ", archive.entries.single().name)
            }
        } finally {
            file.delete()
        }

        val exactNameArchive = createArchive(
            version = 474,
            entries = listOf(FixtureEntry(visibleBytes, 0, 0, payload, payload))
        )
        val exactNameFile = Files.createTempFile("ramen-yuris-v474-cgsys-exact-name", ".ypf").toFile()
        try {
            exactNameFile.writeBytes(exactNameArchive)
            FileRandomAccessSource(exactNameFile).use { source ->
                assertEquals(visibleName, YurisYpfArchiveParser().parse(source).entries.single().name)
            }
        } finally {
            exactNameFile.delete()
        }
    }

    @Test
    fun v474SwapsBothRemainingFilenameLengthPairsSymmetrically() {
        val expectedLengths = listOf(0x32, 0x2E, 0x74, 0x1C)
        val names = expectedLengths.map { length ->
            val suffix = ".bin"
            ("n".repeat(length - suffix.length) + suffix).toByteArray(CP932).also {
                assertEquals(length, it.size)
            }
        }
        val payload = byteArrayOf(1, 2, 3)
        val bytes = createArchive(
            version = 474,
            entries = names.map { name -> FixtureEntry(name, 0, 0, payload, payload) }
        )

        var directoryCursor = 0x20
        val expectedEncodedLengths = listOf(0xD1, 0xCD, 0xE3, 0xE1)
        names.forEachIndexed { index, name ->
            assertEquals(expectedEncodedLengths[index], bytes[directoryCursor + 4].toInt() and 0xFF)
            directoryCursor += 5 + name.size + 18
        }

        val file = Files.createTempFile("ramen-yuris-v474-final-length-swaps", ".ypf").toFile()
        try {
            file.writeBytes(bytes)
            FileRandomAccessSource(file).use { source ->
                val archive = YurisYpfArchiveParser().parse(source)
                assertEquals(
                    names.map { CP932.decode(java.nio.ByteBuffer.wrap(it)).toString() },
                    archive.entries.map { it.name }
                )
                assertEquals(expectedLengths, archive.entries.map { it.name.toByteArray(CP932).size })
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun versions473Through476UseVersionSpecificNameLengthsAndNoCrcTrailer() {
        val shortName = "ysbin\\yst0087.ybn".toByteArray(CP932)
        val regularName = "ysbin\\yst00087.ybn".toByteArray(CP932)
        assertEquals(17, shortName.size)
        assertEquals(18, regularName.size)
        for (version in 473..476) {
            val payload = byteArrayOf(1, 2, 3)
            val bytes = createArchive(
                version = version,
                entries = listOf(
                    FixtureEntry(shortName, 0, 0, payload, payload),
                    FixtureEntry(regularName, 0, 0, payload, payload)
                )
            )
            val file = Files.createTempFile("ramen-yuris-v$version-raw-length", ".ypf").toFile()
            try {
                file.writeBytes(bytes)
                FileRandomAccessSource(file).use { source ->
                    val archive = YurisYpfArchiveParser().parse(source)
                    assertEquals(version.toLong(), archive.version)
                    assertEquals(
                        listOf("ysbin\\yst0087.ybn", "ysbin\\yst00087.ybn"),
                        archive.entries.map { it.name }
                    )
                }
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun parsesLegacy32BitOffsetArchiveWhereHeaderSizeExcludesFixedHeader() {
        val name = "data.bin".toByteArray(CP932)
        val payload = byteArrayOf(9, 8, 7)
        val bytes = createArchive(
            version = 200,
            entries = listOf(FixtureEntry(name, 2, 0, payload, payload))
        )
        val file = Files.createTempFile("ramen-yuris-legacy", ".ypf").toFile()
        try {
            file.writeBytes(bytes)
            FileRandomAccessSource(file).use { source ->
                val archive = YurisYpfArchiveParser().parse(source)
                assertEquals(200L, archive.version)
                assertEquals(1, archive.entries.size)
                assertEquals(32L, archive.dataRegionOffsetBytes - archive.headerSizeBytes)
                assertEquals(3L, archive.entries.single().storedSizeBytes)
                assertEquals(0xFF, archive.nameXorKey)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun appliesThePublicVersion290NameXorKey() {
        val payload = byteArrayOf(1, 2)
        val bytes = createArchive(
            version = 290,
            entries = listOf(FixtureEntry("script.ybn".toByteArray(CP932), 0, 0, payload, payload))
        )
        val file = Files.createTempFile("ramen-yuris-v290", ".ypf").toFile()
        try {
            file.writeBytes(bytes)
            FileRandomAccessSource(file).use { source ->
                val archive = YurisYpfArchiveParser().parse(source)
                assertEquals(0xBF, archive.nameXorKey)
                assertEquals("script.ybn", archive.entries.single().name)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun detectorRecognizesStructurallyValidYpfArchive() {
        val payload = byteArrayOf(7, 6, 5)
        val bytes = createArchive(
            version = 500,
            entries = listOf(FixtureEntry("script.ybn".toByteArray(CP932), 0, 0, payload, payload))
        )
        val root = Files.createTempDirectory("ramen-yuris-detect").toFile()
        try {
            File(root, "data.ypf").writeBytes(bytes)

            val detection = VisualNovelDetector().detect(root)

            assertEquals("yu-ris", detection.engineId)
            assertEquals("PARSER_AVAILABLE", detection.compatibilityStatus)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun extractsAndRoutesPngBmpAndOggEntriesWithoutChangingPayloadBytes() {
        val png = ByteArray(24).also { bytes ->
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(bytes)
            "IHDR".toByteArray(Charsets.US_ASCII).copyInto(bytes, 12)
            bytes[19] = 1
            bytes[23] = 1
        }
        val bmp = ByteArray(58).also { bytes ->
            bytes[0] = 'B'.code.toByte()
            bytes[1] = 'M'.code.toByte()
            writeInt(bytes, 2, bytes.size)
            writeInt(bytes, 10, 54)
            writeInt(bytes, 14, 40)
            writeInt(bytes, 18, 1)
            writeInt(bytes, 22, 1)
            bytes[26] = 1
            bytes[28] = 24
        }
        val ogg = "OggS".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 1, 2)
        val bytes = createArchive(
            version = 500,
            entries = listOf(
                FixtureEntry("bg.png".toByteArray(CP932), 2, 0, png, png),
                FixtureEntry("sprite.bmp".toByteArray(CP932), 1, 0, bmp, bmp),
                FixtureEntry("bgm.ogg".toByteArray(CP932), 6, 0, ogg, ogg)
            )
        )
        val root = Files.createTempDirectory("ramen-yuris-standard-assets").toFile()
        val archiveFile = File(root, "assets.ypf")
        try {
            archiveFile.writeBytes(bytes)
            FileRandomAccessSource(archiveFile).use { source ->
                val parser = YurisYpfArchiveParser()
                val archive = parser.parse(source)
                parser.extractAll(source, archive, File(root, "out"))
            }

            val decoder = YurisAssetDecoder()
            val pngAsset = decoder.decode("bg.png", File(root, "out/bg.png").readBytes())
                as YurisDecodedAsset.Image
            val bmpAsset = decoder.decode("sprite.bmp", File(root, "out/sprite.bmp").readBytes())
                as YurisDecodedAsset.Image
            val oggAsset = decoder.decode("bgm.ogg", File(root, "out/bgm.ogg").readBytes())
                as YurisDecodedAsset.Audio

            assertEquals(ImageEncoding.PNG, pngAsset.encoding)
            assertEquals(ImageEncoding.BMP, bmpAsset.encoding)
            assertTrue(oggAsset.encodedBytes.contentEquals(ogg))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsDirectoryAndDataOffsetsOutsideTheFile() {
        val payload = byteArrayOf(1, 2, 3)
        val valid = createArchive(
            version = 500,
            entries = listOf(FixtureEntry("a.bin".toByteArray(CP932), 0, 0, payload, payload))
        )
        val invalid = valid.copyOf()
        val nameLength = decryptLength(valid[0x24].toInt() and 0xFF, 500)
        val offsetPosition = 0x20 + 5 + nameLength + 10
        repeat(8) { index -> invalid[offsetPosition + index] = 0xFF.toByte() }
        val file = Files.createTempFile("ramen-yuris-invalid", ".ypf").toFile()
        try {
            file.writeBytes(invalid)
            FileRandomAccessSource(file).use { source ->
                assertTrue(runCatching { YurisYpfArchiveParser().parse(source) }.exceptionOrNull() is java.io.IOException)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun refusesPathTraversalDuringExtraction() {
        val payload = byteArrayOf(1)
        val bytes = createArchive(
            version = 500,
            entries = listOf(FixtureEntry("../outside.bin".toByteArray(CP932), 0, 0, payload, payload))
        )
        val root = Files.createTempDirectory("ramen-yuris-traversal").toFile()
        val archiveFile = File(root, "data.ypf")
        try {
            archiveFile.writeBytes(bytes)
            FileRandomAccessSource(archiveFile).use { source ->
                val parser = YurisYpfArchiveParser()
                val archive = parser.parse(source)
                assertTrue(runCatching {
                    parser.extractAll(source, archive, File(root, "out"))
                }.exceptionOrNull() is java.io.IOException)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private data class FixtureEntry(
        val encodedName: ByteArray,
        val fileType: Int,
        val compression: Int,
        val uncompressed: ByteArray,
        val stored: ByteArray
    )


    private fun createObservedV474Archive(): ByteArray {
        val names = buildList {
            add("ysbin\\yst00087.ybn".toByteArray(CP932))
            add("ysbin\\yst00334.ybn".toByteArray(CP932))
            repeat(28) { index ->
                add(("ysbin\\f" + index.toString().padStart(6, '0') + ".ybn").toByteArray(CP932))
            }
            repeat(567) { index ->
                add(("ysbin\\f" + index.toString().padStart(7, '0') + ".ybn").toByteArray(CP932))
            }
        }
        check(names.size == 597)
        check(names.sumOf { it.size } == 10_718)
        val directoryBytes = names.sumOf { 5 + it.size + 18 }
        check(directoryBytes == 0x5F81)
        val dataRegionOffset = 0x20 + directoryBytes
        check(dataRegionOffset == 0x5FA1)

        val firstDataOffset = 0x0A6FF8L
        val firstStoredSize = 1_039L
        val fileEnd = firstDataOffset + firstStoredSize
        val output = ByteArrayOutputStream()
        output.write("YPF\u0000".toByteArray(Charsets.US_ASCII))
        writeUInt32(output, 474)
        writeUInt32(output, names.size.toLong())
        writeUInt32(output, dataRegionOffset.toLong())
        repeat(16) { output.write(0) }

        names.forEachIndexed { index, name ->
            val nameHash = when (index) {
                0 -> 0x00BFCB22L
                1 -> 0x01356B14L
                else -> index.toLong()
            }
            writeUInt32(output, nameHash)
            output.write(encryptLength(name.size, 474))
            name.forEach { value -> output.write((value.toInt() and 0xFF) xor 0xFF) }
            output.write(0) // file type
            output.write(if (index == 0) 1 else 0) // compression
            writeUInt32(output, if (index == 0) 3_291L else 0L)
            writeUInt32(output, if (index == 0) firstStoredSize else 0L)
            writeUInt32(output, if (index == 0) firstDataOffset else fileEnd)
            writeUInt32(output, if (index == 0) 0xDDB92872L else 0L) // 4-byte content CRC
        }
        check(output.size() == dataRegionOffset)
        while (output.size().toLong() < firstDataOffset) output.write(0)
        // The observed bn.ypf entry starts with a zlib stream at 0x000A6FF8.
        output.write(byteArrayOf(0x78, 0x01))
        output.write(ByteArray(firstStoredSize.toInt() - 2))
        return output.toByteArray()
    }

    private fun createArchive(
        version: Int,
        entries: List<FixtureEntry>,
        nameXorKey: Int? = null
    ): ByteArray {
        val offsetWidth = if (version >= 477) 8 else 4
        val extraBytes = if (version == 0xDE) 8 else 0
        val xorKey = nameXorKey ?: when (version) {
            290 -> 0xBF
            500 -> 0xC9
            else -> 0xFF
        }
        val directoryBytes = entries.sumOf { entry ->
            5 + entry.encodedName.size + 18 + (offsetWidth - 4) + extraBytes
        }
        val dataStart = 32 + directoryBytes
        var nextDataOffset = dataStart.toLong()
        val offsets = entries.map { entry ->
            val offset = nextDataOffset
            nextDataOffset += entry.stored.size.toLong()
            offset
        }

        val output = ByteArrayOutputStream()
        output.write("YPF".toByteArray(Charsets.US_ASCII))
        output.write(0)
        writeUInt32(output, version.toLong())
        writeUInt32(output, entries.size.toLong())
        writeUInt32(output, if (version < 300) directoryBytes.toLong() else dataStart.toLong())
        repeat(16) { output.write(0) }

        entries.forEachIndexed { index, entry ->
            writeUInt32(output, 0L)
            output.write(encryptLength(entry.encodedName.size, version))
            entry.encodedName.forEach { value -> output.write(value.toInt() xor xorKey) }
            output.write(entry.fileType)
            output.write(entry.compression)
            writeUInt32(output, entry.uncompressed.size.toLong())
            writeUInt32(output, entry.stored.size.toLong())
            writeOffset(output, offsets[index], offsetWidth)
            writeUInt32(output, 0L)
            repeat(extraBytes) { output.write(0) }
        }
        entries.forEach { output.write(it.stored) }
        return output.toByteArray()
    }

    private fun writeInt(target: ByteArray, offset: Int, value: Int) {
        repeat(4) { index -> target[offset + index] = ((value ushr (index * 8)) and 0xFF).toByte() }
    }

    private fun writeOffset(output: ByteArrayOutputStream, offset: Long, width: Int) {
        repeat(width) { index ->
            output.write(((offset ushr (index * 8)) and 0xFFL).toInt())
        }
    }

    private fun writeUInt32(output: ByteArrayOutputStream, value: Long) {
        repeat(4) { index ->
            output.write(((value ushr (index * 8)) and 0xFFL).toInt())
        }
    }

    private fun encryptLength(length: Int, version: Int): Int =
        swap(length, swapTableForVersion(version)) xor 0xFF

    private fun decryptLength(encrypted: Int, version: Int): Int =
        swap(encrypted xor 0xFF, swapTableForVersion(version))

    private fun swapTableForVersion(version: Int): IntArray = when {
        version == 500 -> SWAP_500
        version == 474 -> SWAP_474
        version in 473 until 477 -> intArrayOf()
        version < 0x100 -> SWAP_04
        version in 0x12C until 0x196 -> SWAP_10
        else -> SWAP_DEFAULT
    }

    private fun swap(value: Int, table: IntArray): Int {
        for (index in table.indices step 2) {
            if (value == table[index]) return table[index + 1]
            if (value == table[index + 1]) return table[index]
        }
        return value
    }

    companion object {
        private val CP932 = Charset.forName("windows-31j")
        private val SWAP_474 = intArrayOf(
            0x03, 0x48, 0x06, 0x35, 0x09, 0x0B, 0x0C, 0x10,
            0x0D, 0x13, 0x11, 0x19, 0x15, 0x1B,
            0x1C, 0x1E, 0x20, 0x23, 0x26, 0x29, 0x2C, 0x2F, 0x32, 0x2E, 0x74, 0x1C
        )
        private val SWAP_04 = intArrayOf(
            0x0C, 0x10, 0x11, 0x19, 0x1C, 0x1E, 0x09, 0x0B,
            0x0D, 0x13, 0x15, 0x1B, 0x20, 0x23, 0x26, 0x29,
            0x2C, 0x2F, 0x2E, 0x32
        )
        private val SWAP_10 = intArrayOf(
            0x09, 0x0B, 0x0D, 0x13, 0x15, 0x1B, 0x20, 0x23,
            0x26, 0x29, 0x2C, 0x2F, 0x2E, 0x32
        )
        private val SWAP_DEFAULT = intArrayOf(
            0x03, 0x48, 0x06, 0x35, 0x0C, 0x10, 0x11, 0x19,
            0x1C, 0x1E, 0x09, 0x0B, 0x0D, 0x13, 0x15, 0x1B,
            0x20, 0x23, 0x26, 0x29, 0x2C, 0x2F, 0x2E, 0x32
        )
        private val SWAP_500 = intArrayOf(
            0x03, 0x0A, 0x11, 0x18, 0x14, 0x2E, 0x06, 0x35,
            0x09, 0x0B, 0x0C, 0x10, 0x0D, 0x13, 0x15, 0x1B,
            0x1C, 0x1E, 0x20, 0x23, 0x26, 0x29, 0x2C, 0x2F
        )
    }
}
