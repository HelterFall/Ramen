package io.github.helterfall.ramen.inspection

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Xp3ArchiveReaderTest {
    @Test
    fun parsesCompressedIndexAndExtendedHeaderAndExtractsMultiSegmentFile() {
        val rawPart = "KiriKiri ".toByteArray(StandardCharsets.UTF_8)
        val zlibPart = "XP3 support".toByteArray(StandardCharsets.UTF_8)
        val fixture = buildArchive(
            extendedHeader = true,
            compressedIndex = true,
            entries = listOf(
                EntryFixture(
                    name = "scenario/main.txt",
                    parts = listOf(Part(rawPart, compressed = false), Part(zlibPart, compressed = true)),
                    timestamp = 0x1020304050607080L,
                    adlr = 0x1234ABCDL
                )
            )
        )
        val source = ByteArraySource(fixture.bytes)

        val archive = Xp3ArchiveReader(source).parse()
        assertTrue(archive.header.hasExtendedIndexPointer)
        assertEquals(2, archive.header.pointerHeaderVersion)
        assertEquals(1, archive.indexBlockCount)
        assertEquals(1, archive.entries.size)

        val entry = archive.entries.single()
        assertEquals("scenario/main.txt", entry.name)
        assertEquals(rawPart.size.toLong() + zlibPart.size, entry.unpackedSize)
        assertEquals(2, entry.segments.size)
        assertEquals(0x1234ABCDL, entry.adlr)
        assertEquals(0x1020304050607080L, entry.timestampRaw)
        assertFalse(entry.isEncrypted)

        val output = ByteArrayOutputStream()
        Xp3ArchiveReader(source).extract(entry, output)
        assertArrayEquals(rawPart + zlibPart, output.toByteArray())
    }

    @Test
    fun parsesOriginalHeaderAndRawIndex() {
        val expected = "raw index works".toByteArray(StandardCharsets.UTF_8)
        val fixture = buildArchive(
            extendedHeader = false,
            compressedIndex = false,
            entries = listOf(EntryFixture("readme.txt", listOf(Part(expected, compressed = false))))
        )

        val archive = Xp3ArchiveReader(ByteArraySource(fixture.bytes)).parse()
        assertFalse(archive.header.hasExtendedIndexPointer)
        assertEquals(1, archive.header.pointerHeaderVersion)
        assertEquals("readme.txt", archive.entries.single().name)
    }

    @Test
    fun followsContinuedIndexBlocks() {
        val first = EntryFixture("one.txt", listOf(Part("one".toByteArray(), compressed = false)))
        val second = EntryFixture("two.txt", listOf(Part("two".toByteArray(), compressed = false)))
        val fixture = buildArchive(
            extendedHeader = false,
            compressedIndex = false,
            entries = listOf(first, second),
            splitIndex = true
        )

        val archive = Xp3ArchiveReader(ByteArraySource(fixture.bytes)).parse()
        assertEquals(2, archive.indexBlockCount)
        assertEquals(listOf("one.txt", "two.txt"), archive.entries.map { it.name })
    }

    @Test
    fun resolvesVersionThreeFilenameHashRecords() {
        val entry = EntryFixture(
            name = "00000000000000000000000000000000",
            parts = listOf(Part("v3".toByteArray(), compressed = false)),
            adlr = 0xA1B2C3D4L,
            hashedName = "scenario/renamed-by-hnfn.tjs"
        )
        val fixture = buildArchive(false, true, listOf(entry))

        val archive = Xp3ArchiveReader(ByteArraySource(fixture.bytes)).parse()
        assertTrue(archive.hasFilenameHashTable)
        assertEquals("scenario/renamed-by-hnfn.tjs", archive.entries.single().name)
    }

    @Test
    fun refusesEncryptedEntriesInsteadOfReturningCiphertextAsPlaintext() {
        val fixture = buildArchive(
            extendedHeader = false,
            compressedIndex = true,
            entries = listOf(
                EntryFixture("protected.dat", listOf(Part(byteArrayOf(1, 2, 3), false)), flags = 0x80000000L)
            )
        )
        val source = ByteArraySource(fixture.bytes)
        val entry = Xp3ArchiveReader(source).parse().entries.single()

        try {
            Xp3ArchiveReader(source).extract(entry, ByteArrayOutputStream())
            throw AssertionError("Expected encrypted entry extraction to fail.")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("encrypted"))
        }
    }

    @Test
    fun rejectsOutOfBoundsIndexPointer() {
        val bytes = buildArchive(
            extendedHeader = false,
            compressedIndex = false,
            entries = listOf(EntryFixture("x", listOf(Part(byteArrayOf(1), false))))
        ).bytes
        putLongLe(bytes, 11, Long.MAX_VALUE)

        try {
            Xp3ArchiveReader(ByteArraySource(bytes)).parse()
            throw AssertionError("Expected invalid pointer to be rejected.")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("pointer"))
        }
    }

    @Test
    fun rejectsSegmentRangesOutsideArchive() {
        val fixture = buildArchive(
            extendedHeader = false,
            compressedIndex = false,
            entries = listOf(EntryFixture("bad.txt", listOf(Part(byteArrayOf(1), false))))
        )
        val entry = Xp3ArchiveReader(ByteArraySource(fixture.bytes)).parse().entries.single()
        val invalid = entry.copy(
            segments = listOf(entry.segments.single().copy(offset = fixture.bytes.size.toLong() + 10))
        )

        try {
            Xp3ArchiveReader(ByteArraySource(fixture.bytes)).extract(invalid, ByteArrayOutputStream())
            throw AssertionError("Expected out-of-range segment to be rejected.")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("outside"))
        }
    }

    private data class Part(val bytes: ByteArray, val compressed: Boolean)
    private data class EntryFixture(
        val name: String,
        val parts: List<Part>,
        val flags: Long = 0,
        val timestamp: Long? = null,
        val adlr: Long = 0x10203040L,
        val hashedName: String? = null
    )
    private data class BuiltArchive(val bytes: ByteArray)

    private fun buildArchive(
        extendedHeader: Boolean,
        compressedIndex: Boolean,
        entries: List<EntryFixture>,
        splitIndex: Boolean = false
    ): BuiltArchive {
        val archive = ByteArrayOutputStream()
        archive.write(MAGIC)
        if (extendedHeader) {
            writeLongLe(archive, 0x17)
            writeIntLe(archive, 1)
            archive.write(0x80)
            writeLongLe(archive, 0)
            writeLongLe(archive, 0) // patched pointer immediately after the extension marker
        } else {
            writeLongLe(archive, 0) // patched original pointer
        }

        val encodedEntries = entries.map { entry ->
            val segments = entry.parts.map { part ->
                val packed = if (part.compressed) zlib(part.bytes) else part.bytes
                val offset = archive.size().toLong()
                archive.write(packed)
                BuiltSegment(offset, part.bytes.size.toLong(), packed.size.toLong(), part.compressed)
            }
            BuiltEntry(
                fixture = entry,
                segments = segments,
                unpackedSize = entry.parts.sumOf { it.bytes.size.toLong() },
                packedSize = segments.sumOf { it.packedSize }
            )
        }

        val indexChunks = encodedEntries.map { buildFileChunk(it) }.toMutableList()
        entries.forEachIndexed { index, entry ->
            val hashedName = entry.hashedName
            if (hashedName != null) indexChunks.add(index, buildHnfn(entry.adlr, hashedName))
        }

        val firstIndexBlock = if (splitIndex && indexChunks.size >= 2) {
            buildIndexBlock(indexChunks.take(1), compressedIndex, continueIndex = true)
        } else {
            buildIndexBlock(indexChunks, compressedIndex, continueIndex = false)
        }
        val firstIndexOffset = archive.size().toLong()
        archive.write(firstIndexBlock.bytes)
        if (firstIndexBlock.continues) {
            val secondBlock = buildIndexBlock(indexChunks.drop(1), compressedIndex, continueIndex = false)
            val secondOffset = archive.size().toLong() + 8L
            writeLongLe(archive, secondOffset)
            archive.write(secondBlock.bytes)
        }

        val bytes = archive.toByteArray()
        if (extendedHeader) {
            putLongLe(bytes, 32, firstIndexOffset)
        } else {
            putLongLe(bytes, 11, firstIndexOffset)
        }
        return BuiltArchive(bytes)
    }

    private data class BuiltSegment(
        val offset: Long,
        val unpackedSize: Long,
        val packedSize: Long,
        val compressed: Boolean
    )
    private data class BuiltEntry(
        val fixture: EntryFixture,
        val segments: List<BuiltSegment>,
        val unpackedSize: Long,
        val packedSize: Long
    )
    private data class BuiltIndexBlock(val bytes: ByteArray, val continues: Boolean)

    private fun buildFileChunk(entry: BuiltEntry): ByteArray {
        val fixture = entry.fixture
        val body = ByteArrayOutputStream()

        val info = ByteArrayOutputStream()
        writeIntLe(info, fixture.flags)
        writeLongLe(info, entry.unpackedSize)
        writeLongLe(info, entry.packedSize)
        val nameBytes = fixture.name.toByteArray(StandardCharsets.UTF_16LE)
        writeShortLe(info, nameBytes.size / 2)
        info.write(nameBytes)
        writeChunk(body, "info", info.toByteArray())

        val segments = ByteArrayOutputStream()
        entry.segments.forEach { segment ->
            writeIntLe(segments, if (segment.compressed) 1 else 0)
            writeLongLe(segments, segment.offset)
            writeLongLe(segments, segment.unpackedSize)
            writeLongLe(segments, segment.packedSize)
        }
        writeChunk(body, "segm", segments.toByteArray())

        val adlr = ByteArrayOutputStream()
        writeIntLe(adlr, fixture.adlr)
        writeChunk(body, "adlr", adlr.toByteArray())

        fixture.timestamp?.let { time ->
            val timeChunk = ByteArrayOutputStream()
            writeLongLe(timeChunk, time)
            writeChunk(body, "time", timeChunk.toByteArray())
        }

        val fileChunk = ByteArrayOutputStream()
        writeChunk(fileChunk, "File", body.toByteArray())
        return fileChunk.toByteArray()
    }

    private fun buildHnfn(hash: Long, name: String): ByteArray {
        val body = ByteArrayOutputStream()
        writeIntLe(body, hash)
        writeShortLe(body, name.length)
        body.write(name.toByteArray(StandardCharsets.UTF_16LE))
        val chunk = ByteArrayOutputStream()
        writeChunk(chunk, "hnfn", body.toByteArray())
        return chunk.toByteArray()
    }

    private fun buildIndexBlock(
        chunks: List<ByteArray>,
        compressed: Boolean,
        continueIndex: Boolean
    ): BuiltIndexBlock {
        val rawIndex = ByteArrayOutputStream().also { out -> chunks.forEach(out::write) }.toByteArray()
        val packedIndex = if (compressed) zlib(rawIndex) else rawIndex
        val out = ByteArrayOutputStream()
        out.write((if (compressed) 1 else 0) or (if (continueIndex) 0x80 else 0))
        if (compressed) {
            writeLongLe(out, packedIndex.size.toLong())
            writeLongLe(out, rawIndex.size.toLong())
        } else {
            writeLongLe(out, rawIndex.size.toLong())
        }
        out.write(packedIndex)
        return BuiltIndexBlock(out.toByteArray(), continueIndex)
    }

    private fun writeChunk(output: ByteArrayOutputStream, tag: String, payload: ByteArray) {
        output.write(tag.toByteArray(StandardCharsets.US_ASCII))
        writeLongLe(output, payload.size.toLong())
        output.write(payload)
    }

    private fun zlib(input: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        DeflaterOutputStream(output).use { it.write(input) }
        return output.toByteArray()
    }

    private fun writeIntLe(output: ByteArrayOutputStream, value: Long) {
        repeat(4) { output.write(((value ushr (8 * it)) and 0xFF).toInt()) }
    }

    private fun writeShortLe(output: ByteArrayOutputStream, value: Int) {
        output.write(value and 0xFF)
        output.write((value ushr 8) and 0xFF)
    }

    private fun writeLongLe(output: ByteArrayOutputStream, value: Long) {
        repeat(8) { output.write(((value ushr (8 * it)) and 0xFF).toInt()) }
    }

    private fun putLongLe(target: ByteArray, offset: Int, value: Long) {
        repeat(8) { target[offset + it] = (value ushr (8 * it)).toByte() }
    }

    private class ByteArraySource(private val bytes: ByteArray) : ReadOnlyRandomAccessSource {
        override val sizeBytes: Long get() = bytes.size.toLong()

        override fun readAt(position: Long, target: ByteArray, targetOffset: Int, length: Int): Int {
            require(position >= 0)
            require(targetOffset >= 0 && targetOffset <= target.size)
            require(length >= 0 && length <= target.size - targetOffset)
            if (length == 0) return 0
            if (position >= bytes.size) return -1
            val count = minOf(length, bytes.size - position.toInt())
            bytes.copyInto(target, targetOffset, position.toInt(), position.toInt() + count)
            return count
        }

        override fun close() = Unit
    }

    companion object {
        private val MAGIC = byteArrayOf(
            0x58, 0x50, 0x33, 0x0D, 0x0A, 0x20, 0x0A, 0x1A, 0x8B.toByte(), 0x67, 0x01
        )
    }
}
