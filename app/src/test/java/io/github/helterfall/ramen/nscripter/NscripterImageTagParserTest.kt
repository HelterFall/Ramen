package io.github.helterfall.ramen.nscripter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NscripterImageTagParserTest {
    @Test
    fun parsesPlainFilenameAndLeavesDirectorySeparatorsAlone() {
        val parsed = NscripterImageTagParser.parse("backgrounds/room.png")
        assertEquals("backgrounds/room.png", parsed.fileName)
        assertEquals("a", parsed.transparency)
        assertNull(parsed.maskFile)
        assertNull(parsed.colorKey)
    }

    @Test
    fun parsesTopLeftTopRightAndCopyTagsAsEngineModes() {
        assertEquals("l", NscripterImageTagParser.parse(":lroom.bmp").transparency)
        assertEquals("r", NscripterImageTagParser.parse(":rroom.bmp").transparency)
        assertEquals("c", NscripterImageTagParser.parse(":croom.bmp").transparency)
        assertEquals("a", NscripterImageTagParser.parse(":aroom.bmp").transparency)
    }

    @Test
    fun parsesExternalMaskBeforeSemicolonAndImageAfterIt() {
        val parsed = NscripterImageTagParser.parse(":mmasks/room-mask.bmp;rooms/room.bmp")
        assertEquals("rooms/room.bmp", parsed.fileName)
        assertEquals("m", parsed.transparency)
        assertEquals("masks/room-mask.bmp", parsed.maskFile)
    }

    @Test
    fun parsesDirectColourKey() {
        val parsed = NscripterImageTagParser.parse(":#12aBefsprites/hero.png")
        assertEquals("sprites/hero.png", parsed.fileName)
        assertEquals("direct", parsed.transparency)
        assertEquals("#12aBef", parsed.colorKey)
    }

    @Test
    fun reportsAnimatedCellsInsteadOfTreatingSuffixAsFilename() {
        try {
            NscripterImageTagParser.parse(":croom.bmp/3,200;2")
            throw AssertionError("Expected animated-image feature to be reported.")
        } catch (expected: java.io.IOException) {
            assertEquals(true, expected.message?.contains("Animated") == true)
        }
    }

    @Test
    fun reportsStringSpritesInsteadOfMisreadingTextAsAnImage() {
        try {
            NscripterImageTagParser.parse(":s/24,24,Hello#ffffff")
            throw AssertionError("Expected unsupported string-sprite format.")
        } catch (expected: java.io.IOException) {
            assertEquals(true, expected.message?.contains("string-sprite") == true)
        }
    }
}
