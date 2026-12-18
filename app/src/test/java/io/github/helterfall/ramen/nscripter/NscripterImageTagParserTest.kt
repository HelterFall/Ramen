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

    @Test fun parsesSemicolonDelimitedTransparencyTagsAsStaticImages() {
        val copy = NscripterImageTagParser.parse(":c;sys\\\\load.bmp")
        assertEquals("sys/load.bmp", copy.fileName)
        assertEquals("c", copy.transparency)
        assertEquals(1, copy.cellCount)
        assertEquals(3, copy.loopMode)

        val alpha = NscripterImageTagParser.parse(":a;system\\\\config.bmp")
        assertEquals("system/config.bmp", alpha.fileName)
        assertEquals("a", alpha.transparency)

        val leftKey = NscripterImageTagParser.parse(":l;left.bmp")
        assertEquals("left.bmp", leftKey.fileName)
        assertEquals("l", leftKey.transparency)
    }

    @Test fun parsesNscripterStringSpriteWithOneOrTwoColors() {
        val simple = NscripterImageTagParser.parse(":s/14,14,1;#FFFFFF^text")
        assertEquals("s", simple.transparency)
        assertEquals("", simple.fileName)
        assertEquals(14, simple.stringSprite?.fontWidth)
        assertEquals(14, simple.stringSprite?.fontHeight)
        assertEquals(1, simple.stringSprite?.shadow)
        assertEquals("#FFFFFF", simple.stringSprite?.color)
        assertEquals("text", simple.stringSprite?.text)

        val saveTime = NscripterImageTagParser.parse(
            ":s/14,14,1;#EEFCFD#99CCFB^--.--  --:--"
        )
        assertEquals("#EEFCFD", saveTime.stringSprite?.color)
        assertEquals("#99CCFB", saveTime.stringSprite?.shadowColor)
        assertEquals("--.--  --:--", saveTime.stringSprite?.text)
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
