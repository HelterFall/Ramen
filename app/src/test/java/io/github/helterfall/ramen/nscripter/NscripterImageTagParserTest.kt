package io.github.helterfall.ramen.nscripter

import org.junit.Assert.assertEquals
import org.junit.Test

class NscripterImageTagParserTest {
    @Test fun parsesHorizontalAnimatedCells() {
        val parsed = NscripterImageTagParser.parse(":a/4,120,2;hero.png")
        assertEquals("hero.png", parsed.fileName)
        assertEquals(4, parsed.cellCount)
        assertEquals(listOf(120, 120, 120, 120), parsed.frameDurationsMillis)
        assertEquals(2, parsed.loopMode)
    }

    @Test fun parsesStaticCellSheet() {
        val parsed = NscripterImageTagParser.parse(":c/3;cursor.png")
        assertEquals(3, parsed.cellCount)
        assertEquals(3, parsed.loopMode)
    }

    @Test fun parsesAnimationSuffixAfterFilename() {
        val parsed = NscripterImageTagParser.parse(":a/hero.png/2,75,1;")
        assertEquals("hero.png", parsed.fileName)
        assertEquals(2, parsed.cellCount)
        assertEquals(listOf(75, 75), parsed.frameDurationsMillis)
        assertEquals(1, parsed.loopMode)
    }

    @Test fun parsesWindowsPathForAnimatedSpriteButtons() {
        val parsed = NscripterImageTagParser.parse(
            ":a/2,0,3;system\\chapters\\chap01.bmp"
        )
        assertEquals("system/chapters/chap01.bmp", parsed.fileName)
        assertEquals(2, parsed.cellCount)
        assertEquals(listOf(0, 0), parsed.frameDurationsMillis)
        assertEquals(3, parsed.loopMode)
    }

    @Test fun rejectsInvalidCellCountAndLoopMode() {
        listOf(":a/0,100,0;hero.png", ":a/257,100,0;hero.png", ":a/2,100,4;hero.png")
            .forEach { input ->
                try {
                    NscripterImageTagParser.parse(input)
                    throw AssertionError("Expected invalid animation suffix to fail: $input")
                } catch (_: java.io.IOException) {
                    // Expected.
                }
            }
    }
}
