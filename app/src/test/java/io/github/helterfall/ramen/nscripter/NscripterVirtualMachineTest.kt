package io.github.helterfall.ramen.nscripter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class NscripterVirtualMachineTest {
    private class MemorySaveStore : NscripterSaveStore {
        private val slots = HashMap<Int, NscripterSavedGame>()
        override fun exists(slot: Int): Boolean = slots.containsKey(slot)
        override fun save(slot: Int, savedGame: NscripterSavedGame) { slots[slot] = savedGame }
        override fun load(slot: Int): NscripterSavedGame? = slots[slot]
    }

    @Test
    fun parsesMode800DefineAndStartLabelsAndCyrillicDialogue() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *define
            caption "Narcissu"
            game
            *start
            #Сэцуми
            Привет, мир!
            end
            """.trimIndent()
        )
        assertEquals(800, program.screenWidth)
        assertEquals(600, program.screenHeight)
        assertTrue(program.defineInstruction != null)
        assertTrue(program.startInstruction > program.defineInstruction!!)
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertEquals("Привет, мир!", (first as NscripterVmYield.Dialogue).scene.dialogue)
        assertEquals("Сэцуми", first.scene.speaker)
    }

    @Test
    fun skipsDefineHeaderPluginsVersionAndEffectsBeforeFirstScene() {
        val source = """
            *define
            caption "NarcissuRus"
            spi "jpgplgin.dll|jpg"
            versionstr "NarcissuRus 1.0"
            effect 2,6,500
            effect 3,10,600
            effect 4,13,3000
            effect 5,10,800
            effect 6,6,500
            header_custom 1
            game
            *start
            bg "scene.jpg",1
            Первая настоящая сцена.
            end
        """.trimIndent()

        val program = NscripterScriptProgram.parse(source)
        assertTrue(program.instructions.none { it.command == "text" && it.sourceLine in 3..10 })
        val vm = NscripterVirtualMachine(program, MemorySaveStore())

        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertEquals("Первая настоящая сцена.", (first as NscripterVmYield.Dialogue).scene.dialogue)
        assertEquals("NarcissuRus", first.scene.caption)
        assertEquals("scene.jpg", first.scene.background)
    }

    @Test
    fun executesAliasesLimitsForIfAndGosubReturnUntilTheDialogue() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            numalias increment, 3
            game
            *start
            intlimit %score, 0, 10
            add %score, increment
            gosub *routine
            if %score >= 4 goto *passed
            end
            *routine
            for %i = 1 to 1
            add %score, 1
            next
            return
            *passed
            caption "Сценарий"
            done
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("done", (result as NscripterVmYield.Dialogue).scene.dialogue)
        assertEquals("Сценарий", result.scene.caption)
        vm.acceptTap()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun exposesButtonChoiceAndAudioYieldActions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btn 1, "Продолжить", 20, 30, 160, 44
            dwave 0, "voice.ogg"
            dwaveloop 1, "ambience.mp3"
            dwavestop 1
            stop
            btnwait %button
            csel "Да", *yes, "Нет", *no
            *yes
            selected
            end
            *no
            cancelled
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val buttons = vm.resume()
        assertTrue(buttons is NscripterVmYield.ButtonWait)
        assertEquals("Продолжить", vm.snapshot().buttons.single().label)
        val audio = vm.takeAudioActions()
        assertEquals(4, audio.size)
        assertEquals(0, audio[0].channel)
        assertEquals("voice.ogg", audio[0].fileName)
        assertTrue(audio[1].loop)
        assertTrue(audio[2].stop)
        assertTrue(audio[3].stop)
        vm.acceptButton(1)
        val choices = vm.resume()
        assertTrue(choices is NscripterVmYield.ChoiceWait)
        assertEquals(2, vm.snapshot().choices.size)
        vm.acceptChoice(0)
        val selected = vm.resume()
        assertTrue(selected is NscripterVmYield.Dialogue)
        assertEquals("selected", (selected as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun savesAndRestoresSerializedGameState() {
        val directory = Files.createTempDirectory("nscripter-saves").toFile()
        val store = FileNscripterSaveStore(directory)
        val state = NscripterSavedGame(
            programCounter = 3,
            integerVariables = hashMapOf("score" to 7),
            stringVariables = hashMapOf("name" to "test"),
            scene = NscripterSceneState(dialogue = "hello"),
            savedAtEpochMillis = 123456L
        )
        store.save(2, state)
        assertTrue(store.exists(2))
        assertEquals(state, store.load(2))
        assertFalse(store.exists(3))
        directory.deleteRecursively()
    }


    @Test
    fun keepsMultiWordEnglishDialogueSeparateFromUnknownCommands() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            custom_directive 42
            A quiet day in early spring.
            end
            """.trimIndent()
        )
        assertTrue(program.instructions.none { it.command == "text" && it.arguments.startsWith("custom_directive") })
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("A quiet day in early spring.", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun evaluatesLogicalAndOrComparisonsInIfConditions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            mov %a, 2
            mov %b, 0
            mov %102, 2
            if %102 == 2 mov %index_ok, 1
            if %a == 2 && %b == 0 mov %result, 1
            if %a != 0 || %b == 1 mov %or_result, 1
            if %result == 1 && %or_result == 1 && %index_ok == 1
            logical-condition-ok
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("logical-condition-ok", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun executesColonSeparatedMovAndGotoActionsInsideIf() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            if 3 mov %102,1:mov %sys_mode,7:goto *loaded
            should-not-run
            end
            *loaded
            chain-ok
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("chain-ok", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun parsesBtndefErasetextwindowJumpbAndTildeAsCommandsNotDialogue() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            btndef "tui2\title_on.bmp"
            clickstr "click"
            defaultspeed 20
            defmp3vol 100
            defsevol 100
            defvoicevol 100
            globalon
            kidokuskip
            killmenu
            menusetwindow 0,0,640,480
            mode_ext
            mode_wave_demo
            selectcolor 1,2
            textgosub *text
            usewheel
            cdfadeout 100
            game
            *start
            narcissu_custom_command 1
            erasetextwindow 1
            ~
            jumpb
            ready
            end
            """.trimIndent()
        )
        assertTrue(program.instructions.none {
            it.command == "text" && (it.sourceLine in 2..18 || it.sourceLine in 20..23)
        })
        assertTrue(program.instructions.any { it.command == "btndef" })
        assertTrue(program.instructions.any { it.command == "erasetextwindow" })
        assertTrue(program.instructions.any { it.command == "jumpb" })
        assertTrue(program.instructions.any { it.command == "tilde" })
        val vm = NscripterVirtualMachine(
            NscripterScriptProgram.parse(
                """
                *define
                btndef "tui2\title_on.bmp"
                game
                *start
                erasetextwindow 1
                ready
                end
                """.trimIndent()
            ),
            MemorySaveStore()
        )
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("""tui2\title_on.bmp""", vm.snapshot().buttonDefinition)
        assertTrue(vm.snapshot().eraseTextWindowDuringEffect)
    }

    @Test
    fun evaluatesIfConditionBeforeLspWithArithmeticAndSpacedParentheses() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            mov %save_num, 2
            mov ${'$'}save_str, "menu.bmp"
            if %save_num <= 10 lsp %save_num+130,${'$'}save_str,84,35 + ( (%save_num - 10) * 49)
            mov %save_num, 11
            if %save_num >= 11 lsp %save_num+130,${'$'}save_str,440,18 + ( (%save_num - 10) * 49)
            ready
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        val sprites = vm.snapshot().sprites.associateBy { it.number }
        assertEquals("menu.bmp", sprites[132]?.image)
        assertEquals(84, sprites[132]?.x)
        assertEquals(-357, sprites[132]?.y)
        assertEquals("menu.bmp", sprites[141]?.image)
        assertEquals(440, sprites[141]?.x)
        assertEquals(67, sprites[141]?.y)
    }

    @Test
    fun supportsMp3ClickVspTextclearAndRepaintCommands() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            mp3loop "music/title.mp3"
            mp3 "music/sting.mp3"
            lsp 7, "menu.bmp", 0, 0
            text-before-clear
            vsp 7, 0
            textclear
            repaint
            click
            vsp 7, 1
            after-click
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertEquals("text-before-clear", (first as NscripterVmYield.Dialogue).scene.dialogue)
        val audio = vm.takeAudioActions()
        assertEquals(2, audio.size)
        assertEquals("music/title.mp3", audio[0].fileName)
        assertEquals(50, audio[0].channel)
        assertTrue(audio[0].loop)
        assertEquals("music/sting.mp3", audio[1].fileName)
        assertEquals(50, audio[1].channel)
        assertFalse(audio[1].loop)

        vm.acceptTap()
        val cleared = vm.resume()
        assertTrue(cleared is NscripterVmYield.Frame)
        assertEquals("", (cleared as NscripterVmYield.Frame).scene.dialogue)
        assertFalse(vm.snapshot().sprites.single().visible)

        val clickWait = vm.resume()
        assertTrue(clickWait is NscripterVmYield.Dialogue)
        assertEquals("", (clickWait as NscripterVmYield.Dialogue).scene.dialogue)
        vm.acceptTap()
        val afterClick = vm.resume()
        assertTrue(afterClick is NscripterVmYield.Dialogue)
        assertEquals("after-click", (afterClick as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(vm.snapshot().sprites.single().visible)
    }
    @Test
    fun executesInlineBgmAndTextWindowVisibilityCommands() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            mov %sys_playing, 1
            if %sys_playing == 1 bgm "bgm\3_1.mp3"
            if %sys_playing == 1 texthide
            hidden-window
            if %sys_playing == 1 textshow
            shown-window
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())

        val hidden = vm.resume()
        assertTrue(hidden is NscripterVmYield.Dialogue)
        assertEquals("hidden-window", (hidden as NscripterVmYield.Dialogue).scene.dialogue)
        assertFalse(vm.snapshot().textWindowVisible)
        val bgm = vm.takeAudioActions().single()
        assertEquals("bgm\\3_1.mp3", bgm.fileName)
        assertEquals(50, bgm.channel)
        assertTrue(bgm.loop)

        vm.acceptTap()
        val shown = vm.resume()
        assertTrue(shown is NscripterVmYield.Dialogue)
        assertEquals("hidden-windowshown-window", (shown as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(vm.snapshot().textWindowVisible)
    }

    @Test
    fun stripsInlineSpeedPauseAndLineMarkersFromDialogue() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            A!sd!s0!w 0^B
            next-line
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertEquals("AB\nnext-line", (first as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun parserRecognizesEveryRequestedRuntimeCommand() {
        val source = """
            *define
            spi "jpgplgin.dll|jpg"
            versionstr "NarcissuRus 1.0"
            cdfadeout 500
            defmp3vol 65
            defsevol 70
            defvoicevol 80
            globalon
            kidokuskip
            killmenu 0
            mode_ext
            mode_wave_demo
            usewheel
            rgosub *no
            roff
            rmode 1
            rlookback
            linkcolor "#ffff00", "#00ffff"
            texec
            texec2
            bsp 2
            bclear
            textbtnstart 1
            textbtnoff
            gettextbtnstr ${'$'}text, 1
            erasetextbtn
            textspeed 0
            textexbtn 1
            getcursorpos %x, %y
            getcursorpos2 %x, %y
            locate 0, 0
            br
            automode_time 250
            game
            *start
            bg "bg.jpg", 1
            lsp 1, "sprite.png", 0, 0, :c
            lsph 2, "hidden.png", 2, 2, :a
            csp 1
            print
            windowback
            windoweffect 10, 200
            effect 2, 10, 500
            defaultspeed 50, 20, 0
            menusetwindow 20, 22, 1, 2, 0, 1, #222222
            textgosub *yes
            setwindow 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, "#ffffff", 0, 320, 639, 479
            setwindow3 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479
            setwindow4 16, 16, 500, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479, 0
            clickstr "。!?", 2
            selectcolor "#ffff00", "#ffffff"
            btn 1, "OK", 10, 10, 100, 40
            spbtn 2, 3
            exbtn 2, 3, "P2"
            btnwait2 %0
            exbtn_d "C2"
            btnwait %0
            textbtnwait %1
            csel "Yes", *yes, "No", *no
            rmenu "Save", save, "Load", load
            dwave 0, "a.wav"
            dwaveloop 1, "b.mp3"
            dwavestop 1
            stop
            numalias zero, 0
            intlimit %0, 0, 5
            add %0, 1
            if %0 > 0 goto *yes
            for %1 = 1 to 2
            next
            goto *yes
            gosub *yes
            return
            wait 10
            caption "title"
            game
            end
            nsa
            savefileexist %2, 0
            savenumber 8
            saveon
            savetime 0, %3, %4, %5, %6
            btndef "～"
            erasetextwindow 1
            mov 0, 99
            jumpb
            jumpf
            mp3loop "music.mp3"
            mp3 "once.mp3"
            bgm "bgm.mp3"
            textshow
            texthide
            vsp 2, 1
            textclear
            repaint
            click
            *yes
            end
            *no
            end
        """.trimIndent()
        val program = NscripterScriptProgram.parse(source)
        val recognized = program.instructions.map { it.command }.toSet()
        assertTrue(NscripterScriptProgram.supportedCommands.all { it in recognized })
        assertTrue(program.instructions.none { it.command == "text" })
    }

    @Test
    fun mapsAllSeventeenSetwindow4ArgumentsToThe800By600Canvas() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 24, 340, 624, 4, 26, 28, 1, 2, 18, 1, 1, #181818, 0, 315, 799, 599, 0
            positioned text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val initial = vm.resume()
        assertTrue(initial is NscripterVmYield.TimedWait)
        assertEquals(18, vm.snapshot().textWindow.speed)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(24, window.textX)
        assertEquals(340, window.textY)
        assertEquals(24, window.columns)
        assertEquals(624, window.textAreaWidthPixels)
        assertEquals(4, window.lines)
        assertEquals(26, window.fontSizeX)
        assertEquals(28, window.fontSizeY)
        assertEquals(1, window.pitchX)
        assertEquals(2, window.pitchY)
        assertEquals(18, window.speed)
        assertTrue(window.bold)
        assertTrue(window.shadow)
        assertFalse(window.isWindow)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun rendersAllSevenCselChoicesInsideTheExistingTextWindow() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            selectcolor #FFFF00, #D0D0D0
            game
            *start
            О разделе игры
            csel "О начальной концепции", *concept, "О разработке", *development, "О персонажах", *characters, "О музыке", *music, "О переводе", *translation, "Благодарности", *thanks, "Назад", *back
            *concept
            selected
            end
            *development
            end
            *characters
            end
            *music
            end
            *translation
            end
            *thanks
            end
            *back
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val intro = vm.resume()
        assertTrue(intro is NscripterVmYield.Dialogue)
        vm.acceptTap()
        val selection = vm.resume()
        assertTrue(selection is NscripterVmYield.ChoiceWait)
        val scene = vm.snapshot()
        assertEquals(7, scene.choices.size)
        assertEquals("О разделе игры", scene.dialogue.trim())
        assertEquals("#FFFF00", scene.selectMouseOverColor)
        assertEquals("#D0D0D0", scene.selectMouseOffColor)
        assertEquals("О начальной концепции", scene.choices.first().label)
        assertEquals("Назад", scene.choices.last().label)
    }

    @Test
    fun preservesAtSlashUnderscoreAndBackslashTextWaitSemantics() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            clickstr "!", 1
            game
            *start
            Первый блок@
            Благодарим вас_!/
            "Narcissu" — продолжение текста\
            Новая страница
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val paused = vm.resume()
        assertTrue(paused is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\n", (paused as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(paused.scene.clickIndicatorVisible)

        vm.acceptTap()
        val page = vm.resume()
        assertTrue(page is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\nБлагодарим вас!\"Narcissu\" — продолжение текста\n", (page as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(page.scene.clickIndicatorVisible)

        vm.acceptTap()
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("Новая страница", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun keepsAlphaZeroSetwindowBackdropTransparentAndUsesActualWindowBounds() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #00000000, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#00000000", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun supportsSeventeenArgumentSetwindow4PixelWidthAndClearLogFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 10, 20, 300, 4, 12, 16, 3, 4, 0, 1, 1, #000000, 5, 6, 305, 250, 1
            Text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(300, window.textAreaWidthPixels)
        assertEquals(25, window.columns)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(301, window.width)
        assertEquals(245, window.height)
    }

    @Test
    fun positionsClickIndicatorImmediatelyAfterLastCharacterUsingSetwindowPitch() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 10, 20, 10, 4, 12, 16, 3, 4, 0, 0, 1, #000000, 0, 0, 200, 200
            ABC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        val scene = (first as NscripterVmYield.Dialogue).scene
        assertTrue(scene.clickIndicatorVisible)
        assertEquals(55, scene.clickIndicatorX)
        assertEquals(20, scene.clickIndicatorY)
    }

    @Test
    fun typewriterUsesSetwindowAndDefaultspeedAndFirstTapFinishesCurrentLine() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 40, 0, 1, #000000, 0, 0, 300, 200
            A!s5B!sdC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(40, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        vm.completeTimedWait()
        val second = vm.resume()
        assertTrue(second is NscripterVmYield.TimedWait)
        assertEquals(5, (second as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", second.scene.dialogue)

        vm.completeTimedWait()
        val third = vm.resume()
        assertTrue(third is NscripterVmYield.TimedWait)
        assertEquals(20, (third as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("ABC", third.scene.dialogue)

        assertTrue(vm.acceptTap())
        assertEquals("ABC\n", vm.snapshot().dialogue)
        assertFalse(vm.snapshot().isTyping)
        assertTrue(vm.snapshot().clickIndicatorVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun inlineWaitTagIgnoresTapUntilSpecifiedPauseFinishes() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 0, 0, 1, #000000, 0, 0, 300, 200
            A!w 40B@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val pause = vm.resume()
        assertTrue(pause is NscripterVmYield.TimedWait)
        assertEquals(40, (pause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", pause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val afterPause = vm.resume()
        assertTrue(afterPause is NscripterVmYield.Dialogue)
        assertEquals("AB\n", (afterPause as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(afterPause.scene.clickIndicatorVisible)
    }

    @Test
    fun interruptibleDelayTagCanBeSkippedWhileWaitTagCannot() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            A!d40B@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val pause = vm.resume()
        assertTrue(pause is NscripterVmYield.TimedWait)
        assertEquals(40, (pause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", pause.scene.dialogue)
        assertTrue(vm.acceptTap())

        val afterSkip = vm.resume()
        assertTrue(afterSkip is NscripterVmYield.Dialogue)
        assertEquals("AB\\n", (afterSkip as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(afterSkip.scene.clickIndicatorVisible)
    }

    @Test
    fun textspeedSetsTheActiveCharacterDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            textspeed 30
            A@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(30, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", first.scene.dialogue)
        vm.completeTimedWait()
        val finished = vm.resume()
        assertTrue(finished is NscripterVmYield.Dialogue)
        assertEquals("A\\n", (finished as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun setwindowMinusOneUsesSelectedDefaultTextSpeed() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, -1, 0, 0, #999999, 0, 0, 799, 599
            AB@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(20, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", first.scene.dialogue)
    }

    @Test
    fun backgroundCommandRunsItsDefinedDisplayEffect() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 4, 13, 900
            game
            *start
            bg "scene.jpg", 4
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals("scene.jpg", (frame as NscripterVmYield.Frame).scene.background)
        assertEquals(13, frame.effectType)
        assertEquals(900, frame.effectDurationMillis)
    }

    @Test
    fun textGosubRunsAtScriptClickWaitsAndReturnsToCaller() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertEquals("Hello\n", (beforeMenu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        // A click inside textgosub handles its own wait instead of recursing.
        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun compatibilityDirectivesAreAcceptedAndAudioDefaultsAreForwarded() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            spi "jpgplgin.dll|jpg"
            versionstr "NarcissuRus 1.0"
            cdfadeout 500
            defmp3vol 65
            defsevol 70
            defvoicevol 80
            globalon
            kidokuskip
            killmenu 0
            mode_ext
            mode_wave_demo
            usewheel
            game
            *start
            ready
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().useWheel)
        val volumeActions = vm.takeAudioActions()
        assertEquals(listOf(65, 70, 80), volumeActions.map { it.volumePercent })
        assertEquals(listOf(50, -1, 0), volumeActions.map { it.channel })
    }

    @Test
    fun textButtonWaitAcceptsLinkedTextAndBlankTapAsZero() {
        fun runWithSelection(selection: Int): String {
            val program = NscripterScriptProgram.parse(
                """
                *define
                textgosub *native_menu
                game
                *start
                Open menu@
                textclear
                if %menu_result == 2 goto *selected
                if %menu_result == 0 goto *blank
                wrong-result
                end
                *selected
                selected-second-item
                end
                *blank
                blank-tap
                end
                *native_menu
                textclear
                <1Save> <2Load>
                textbtnwait %menu_result
                texec
                return
                """.trimIndent()
            )
            val vm = NscripterVirtualMachine(program, MemorySaveStore())
            assertTrue(vm.resume() is NscripterVmYield.Dialogue)
            assertTrue(vm.acceptTap()) // enters textgosub from the click-wait
            val wait = vm.resume()
            assertTrue(wait is NscripterVmYield.ButtonWait)
            assertTrue((wait as NscripterVmYield.ButtonWait).textButton)
            assertTrue(wait.scene.textButtonWaitActive)
            assertEquals("Save Load", wait.scene.dialogue)
            assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })
            assertEquals(listOf("Save", "Load"), wait.scene.textButtons.map {
                wait.scene.dialogue.substring(it.start, it.end)
            })

            if (selection == 0) assertTrue(vm.acceptTap()) else vm.acceptButton(selection)
            val result = vm.resume()
            assertTrue(result is NscripterVmYield.Dialogue)
            return (result as NscripterVmYield.Dialogue).scene.dialogue
        }

        assertEquals("selected-second-item", runWithSelection(2))
        assertEquals("blank-tap", runWithSelection(0))
    }

    @Test
    fun textButtonsWorkDuringBtnwaitAndTextbtnoffOnlyDisablesNextBtnwait() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            <1Save> <2Load>
            btnwait %button
            if %button == 2 goto *selected
            not-selected
            end
            *selected
            selected
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.buttonWaitActive)
        assertTrue(wait.scene.textButtonsEnabled)
        assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })

        vm.acceptButton(2)
        val selected = vm.resume()
        assertTrue(selected is NscripterVmYield.Dialogue)
        assertEquals("selected", (selected as NscripterVmYield.Dialogue).scene.dialogue)

        val disabledProgram = NscripterScriptProgram.parse(
            """
            *start
            textbtnoff
            <1Save>
            btnwait %button
            end
            """.trimIndent()
        )
        val disabledVm = NscripterVirtualMachine(disabledProgram, MemorySaveStore())
        val disabledWait = disabledVm.resume()
        assertTrue(disabledWait is NscripterVmYield.ButtonWait)
        assertFalse(disabledWait.scene.textButtonsEnabled)
        assertTrue(disabledVm.acceptTap())
        disabledVm.resume()
        assertTrue(disabledVm.snapshot().textButtonsEnabled)
    }

    @Test
    fun textbtnwaitSelectionKeepsImageButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "menu-buttons.png"
            btn 7, 20, 30, 100, 44, 0, 0
            <1Save>
            textbtnwait %pressed
            after-selection
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.textButtonWaitActive)
        assertEquals(1, wait.scene.buttons.size)
        vm.acceptButton(1)
        assertEquals(1, vm.snapshot().buttons.size)
        assertFalse(vm.snapshot().textButtonWaitActive)
    }

    @Test
    fun ordinaryWaitCanBeResumedWithoutLosingItsDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            wait 275
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(275, (first as NscripterVmYield.TimedWait).milliseconds)
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.TimedWait)
        assertEquals(275, (resumed as NscripterVmYield.TimedWait).milliseconds)
        vm.completeTimedWait()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun automodeRmenuActionUsesConfiguredAutomaticAdvanceDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            automode_time 250
            rmenu "Auto", automode
            game
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.performMenuAction("automode"))
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.TimedWait)
        assertEquals(250, (wait as NscripterVmYield.TimedWait).milliseconds)
        vm.completeTimedWait()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun windoweraseHidesTextWindowUntilNextTapThenRestoresIt() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.performMenuAction("windowerase"))
        val erased = vm.resume()
        assertTrue(erased is NscripterVmYield.Dialogue)
        assertFalse(erased.scene.textWindowVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun predeclaredImageButtonsDoNotBlockNormalDialogueTap() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            lsp 4, "menu-button.png", 40, 50
            bsp 4
            Hello@
            after-text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertEquals("Hello\\n", (first as NscripterVmYield.Dialogue).scene.dialogue)
        assertEquals(4, first.scene.buttons.single().buttonNumber)
        // Definitions exist before btnwait, but an ordinary text click must still advance.
        assertTrue(vm.acceptTap())
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("after-text", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun btndefChangeClearsPriorButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "first.png"
            btn 1, 10, 20, 30, 40, 0, 0
            btndef "second.png"
            btnwait %button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertEquals("second.png", wait.scene.buttonDefinition)
        assertTrue(wait.scene.buttons.isEmpty())
    }

    @Test
    fun getcursorposReturnsTheNextCharacterInsertionCoordinates() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 18, 20, 4, 12, 16, 0, 2, 0, 0, 0, transparent, 0, 0, 300, 200
            Hello@
            getcursorpos %x, %y
            if %x == 12 goto *check_y
            wrong-x
            end
            *check_y
            if %y == 36 goto *correct
            wrong-y
            end
            *correct
            cursor-correct
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("cursor-correct", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun rightClickDuringBtnwaitReturnsMinusOneAndKeepsButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            roff
            btndef "menu.png"
            btn 1, 10, 20, 30, 40, 0, 0
            btnwait %result
            if %result == -1 goto *right_click
            wrong-result
            end
            *right_click
            right-click-result
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.ButtonWait)
        assertTrue(vm.canHandleRightClick()) // roff disables menu gestures, not btnwait's -1 result
        assertTrue(vm.acceptRightClickButtonInput())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("right-click-result", (result as NscripterVmYield.Dialogue).scene.dialogue)
        assertEquals(1, vm.snapshot().buttons.size)
        assertFalse(vm.snapshot().buttonWaitActive)
    }

    @Test
    fun bclearRemovesButtonDefinitionsButKeepsTheBtndefImage() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "menu.png"
            btn 1, 10, 20, 30, 40, 0, 0
            bclear
            btn 2, 15, 25, 35, 45, 0, 45
            btnwait %selected
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertEquals("menu.png", wait.scene.buttonDefinition)
        assertEquals(listOf(2), wait.scene.buttons.map { it.buttonNumber })
    }

    @Test
    fun spriteButtonsBecomeVisibleOnlyWhenButtonWaitStarts() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            lsph 2, "hidden-button.png", 40, 60
            spbtn 2, 7
            btnwait %selected
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.sprites.single { it.number == 2 }.visible)
        assertEquals(7, wait.scene.buttons.single().buttonNumber)
        assertEquals(2, wait.scene.buttons.single().spriteNumber)
    }

    @Test
    fun btnwaitDeletesSelectedButtonsButBtnwait2KeepsThem() {
        fun run(command: String): NscripterSceneState {
            val program = NscripterScriptProgram.parse(
                """
                *start
                btndef "buttons.png"
                btn 1, 10, 20, 30, 40, 0, 0
                $command %result
                end
                """.trimIndent().replace("$command", command)
            )
            val vm = NscripterVirtualMachine(program, MemorySaveStore())
            val wait = vm.resume()
            assertTrue(wait is NscripterVmYield.ButtonWait)
            vm.acceptButton(1)
            vm.resume()
            return vm.snapshot()
        }

        assertTrue(run("btnwait").buttons.isEmpty())
        assertEquals(1, run("btnwait2").buttons.size)
    }

    @Test
    fun rmenuIsParsedSeparatelyFromTextGosubAndRgosubRunsOnSystemMenuGesture() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            rmenu "Save", save, "Load", load, "Close text", windowerase
            textgosub *text_callback
            rgosub *right_click_callback
            game
            *start
            Base text@
            after-callback
            end
            *text_callback
            textclear
            text-routine@
            return
            *right_click_callback
            textclear
            right-click-routine@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertTrue(vm.hasRightClickGosub())
        assertTrue(vm.hasRightClickMenu())
        assertEquals(listOf("save", "load", "windowerase"), vm.snapshot().menu.map { it.action })

        assertTrue(vm.invokeRightClickGosub())
        val rightClick = vm.resume()
        assertTrue(rightClick is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine\n", (rightClick as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(vm.acceptTap()) // finish the right-click callback's own click wait
        val returnedToCallerWait = vm.resume()
        assertTrue(returnedToCallerWait is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine", (returnedToCallerWait as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap()) // the original caller wait is restored
        val afterRightClick = vm.resume()
        assertTrue(afterRightClick is NscripterVmYield.Dialogue)
        assertEquals("after-callback", (afterRightClick as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun standardBtndefBtnCreatesImageHotspotAndBtnwaitReturnsButtonNumber() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            btndef "menu-buttons.png"
            game
            *start
            btn 7, 20, 30, 100, 44, 0, 88
            btnwait %pressed
            if %pressed == 7 goto *clicked
            wrong-button
            end
            *clicked
            correct-button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        val button = wait.scene.buttons.single()
        assertEquals(7, button.buttonNumber)
        assertEquals(20, button.x)
        assertEquals(30, button.y)
        assertEquals(100, button.width)
        assertEquals(44, button.height)
        assertEquals("menu-buttons.png", button.buttonImage)
        assertEquals(0, button.sourceX)
        assertEquals(88, button.sourceY)

        vm.acceptButton(7)
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("correct-button", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun printUsesConfiguredEffectTypeAndDuration() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 2, 10, 750
            game
            *start
            bg "scene.jpg", 1
            print 2
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals(10, (frame as NscripterVmYield.Frame).effectType)
        assertEquals(750, frame.effectDurationMillis)
        assertEquals("scene.jpg", frame.scene.background)
    }

    @Test
    fun textgosubInvokesNativeMenuRoutineAndReturnsToInterruptedScript() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            menusetwindow 18, 22, 1, 3, 0, 1, #222222
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertEquals(18, vm.snapshot().menuWindowStyle.fontSizeX)
        assertEquals("#222222", vm.snapshot().menuWindowStyle.color)

        assertTrue(vm.invokeTextGosub())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun hexColorSetwindowDoesNotCreateBackdropSurface() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 8, 16, 20, 4, 26, 26, 0, 2, 0, 1, 1, #999999, 0, 0, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertFalse(vm.snapshot().textWindow.isWindow)
    }

    @Test
    fun supportsFourteenArgumentImageBackdropSetwindow() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 24, 20, 4, 26, 26, 0, 2, 0, 1, 1, "window.png", 5, 6
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals("window.png", window.backgroundImage)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(640, window.width)
        assertEquals(480, window.height)
        assertTrue(window.isWindow)
    }

    @Test
    fun tapDuringTypewriterCompletesCharactersButPreservesFollowingInlineWait() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 50, 0, 0, transparent, 0, 0, 300, 200
            AB!w 35!s0C@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        assertTrue(vm.acceptTap())
        val mandatoryPause = vm.resume()
        assertTrue(mandatoryPause is NscripterVmYield.TimedWait)
        assertEquals(35, (mandatoryPause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", mandatoryPause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val finish = vm.resume()
        assertTrue(finish is NscripterVmYield.Dialogue)
        assertEquals("ABC\n", (finish as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(finish.scene.clickIndicatorVisible)
    }


    @Test
    fun supportsNarcissuSeventeenArgumentSetwindowBackdropVisibilityFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #999999, 0, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#999999", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }


}
}text, 1
            erasetextbtn
            textexbtn 1
            getcursorpos %x, %y
            getcursorpos2 %x, %y
            locate 0, 0
            br
            automode_time 250
            game
            *start
            bg "bg.jpg", 1
            lsp 1, "sprite.png", 0, 0, :c
            lsph 2, "hidden.png", 2, 2, :a
            csp 1
            print
            windowback
            windoweffect 10, 200
            effect 2, 10, 500
            defaultspeed 50, 20, 0
            menusetwindow 20, 22, 1, 2, 0, 1, #222222
            textgosub *yes
            setwindow 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, "#ffffff", 0, 320, 639, 479
            setwindow3 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479
            setwindow4 16, 16, 500, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479, 0
            clickstr "。!?", 2
            selectcolor "#ffff00", "#ffffff"
            btn 1, "OK", 10, 10, 100, 40
            spbtn 2, 3
            exbtn 2, 3, "P2"
            exbtn_d "C2"
            btnwait %0
            textbtnwait %1
            csel "Yes", *yes, "No", *no
            rmenu "Save", save, "Load", load
            dwave 0, "a.wav"
            dwaveloop 1, "b.mp3"
            dwavestop 1
            stop
            numalias zero, 0
            intlimit %0, 0, 5
            add %0, 1
            if %0 > 0 goto *yes
            for %1 = 1 to 2
            next
            goto *yes
            gosub *yes
            return
            wait 10
            caption "title"
            game
            end
            nsa
            savefileexist %2, 0
            savenumber 8
            saveon
            savetime 0, %3, %4, %5, %6
            btndef "～"
            erasetextwindow 1
            mov 0, 99
            jumpb
            jumpf
            mp3loop "music.mp3"
            mp3 "once.mp3"
            bgm "bgm.mp3"
            textshow
            texthide
            vsp 2, 1
            textclear
            repaint
            click
            *yes
            end
            *no
            end
        """.trimIndent()
        val program = NscripterScriptProgram.parse(source)
        val recognized = program.instructions.map { it.command }.toSet()
        assertTrue(NscripterScriptProgram.supportedCommands.all { it in recognized })
        assertTrue(program.instructions.none { it.command == "text" })
    }

    @Test
    fun mapsAllSeventeenSetwindow4ArgumentsToThe800By600Canvas() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 24, 340, 624, 4, 26, 28, 1, 2, 18, 1, 1, #181818, 0, 315, 799, 599, 0
            positioned text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val initial = vm.resume()
        assertTrue(initial is NscripterVmYield.TimedWait)
        assertEquals(18, vm.snapshot().textWindow.speed)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(24, window.textX)
        assertEquals(340, window.textY)
        assertEquals(24, window.columns)
        assertEquals(624, window.textAreaWidthPixels)
        assertEquals(4, window.lines)
        assertEquals(26, window.fontSizeX)
        assertEquals(28, window.fontSizeY)
        assertEquals(1, window.pitchX)
        assertEquals(2, window.pitchY)
        assertEquals(18, window.speed)
        assertTrue(window.bold)
        assertTrue(window.shadow)
        assertFalse(window.isWindow)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun rendersAllSevenCselChoicesInsideTheExistingTextWindow() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            selectcolor #FFFF00, #D0D0D0
            game
            *start
            О разделе игры
            csel "О начальной концепции", *concept, "О разработке", *development, "О персонажах", *characters, "О музыке", *music, "О переводе", *translation, "Благодарности", *thanks, "Назад", *back
            *concept
            selected
            end
            *development
            end
            *characters
            end
            *music
            end
            *translation
            end
            *thanks
            end
            *back
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val intro = vm.resume()
        assertTrue(intro is NscripterVmYield.Dialogue)
        vm.acceptTap()
        val selection = vm.resume()
        assertTrue(selection is NscripterVmYield.ChoiceWait)
        val scene = vm.snapshot()
        assertEquals(7, scene.choices.size)
        assertEquals("О разделе игры", scene.dialogue.trim())
        assertEquals("#FFFF00", scene.selectMouseOverColor)
        assertEquals("#D0D0D0", scene.selectMouseOffColor)
        assertEquals("О начальной концепции", scene.choices.first().label)
        assertEquals("Назад", scene.choices.last().label)
    }

    @Test
    fun preservesAtSlashUnderscoreAndBackslashTextWaitSemantics() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            clickstr "!", 1
            game
            *start
            Первый блок@
            Благодарим вас_!/
            "Narcissu" — продолжение текста\
            Новая страница
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val paused = vm.resume()
        assertTrue(paused is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\n", (paused as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(paused.scene.clickIndicatorVisible)

        vm.acceptTap()
        val page = vm.resume()
        assertTrue(page is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\nБлагодарим вас!\"Narcissu\" — продолжение текста\n", (page as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(page.scene.clickIndicatorVisible)

        vm.acceptTap()
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("Новая страница", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun keepsAlphaZeroSetwindowBackdropTransparentAndUsesActualWindowBounds() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #00000000, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#00000000", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun supportsSeventeenArgumentSetwindow4PixelWidthAndClearLogFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 10, 20, 300, 4, 12, 16, 3, 4, 0, 1, 1, #000000, 5, 6, 305, 250, 1
            Text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(300, window.textAreaWidthPixels)
        assertEquals(25, window.columns)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(301, window.width)
        assertEquals(245, window.height)
    }

    @Test
    fun positionsClickIndicatorImmediatelyAfterLastCharacterUsingSetwindowPitch() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 10, 20, 10, 4, 12, 16, 3, 4, 0, 0, 1, #000000, 0, 0, 200, 200
            ABC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        val scene = (first as NscripterVmYield.Dialogue).scene
        assertTrue(scene.clickIndicatorVisible)
        assertEquals(55, scene.clickIndicatorX)
        assertEquals(20, scene.clickIndicatorY)
    }

    @Test
    fun typewriterUsesSetwindowAndDefaultspeedAndFirstTapFinishesCurrentLine() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 40, 0, 1, #000000, 0, 0, 300, 200
            A!s5B!sdC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(40, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        vm.completeTimedWait()
        val second = vm.resume()
        assertTrue(second is NscripterVmYield.TimedWait)
        assertEquals(5, (second as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", second.scene.dialogue)

        vm.completeTimedWait()
        val third = vm.resume()
        assertTrue(third is NscripterVmYield.TimedWait)
        assertEquals(20, (third as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("ABC", third.scene.dialogue)

        assertTrue(vm.acceptTap())
        assertEquals("ABC\n", vm.snapshot().dialogue)
        assertFalse(vm.snapshot().isTyping)
        assertTrue(vm.snapshot().clickIndicatorVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun inlineWaitTagIgnoresTapUntilSpecifiedPauseFinishes() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 0, 0, 1, #000000, 0, 0, 300, 200
            A!w 40B@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val pause = vm.resume()
        assertTrue(pause is NscripterVmYield.TimedWait)
        assertEquals(40, (pause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", pause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val afterPause = vm.resume()
        assertTrue(afterPause is NscripterVmYield.Dialogue)
        assertEquals("AB\n", (afterPause as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(afterPause.scene.clickIndicatorVisible)
    }

    @Test
    fun setwindowMinusOneUsesSelectedDefaultTextSpeed() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, -1, 0, 0, #999999, 0, 0, 799, 599
            AB@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(20, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", first.scene.dialogue)
    }

    @Test
    fun backgroundCommandRunsItsDefinedDisplayEffect() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 4, 13, 900
            game
            *start
            bg "scene.jpg", 4
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals("scene.jpg", (frame as NscripterVmYield.Frame).scene.background)
        assertEquals(13, frame.effectType)
        assertEquals(900, frame.effectDurationMillis)
    }

    @Test
    fun textGosubRunsAtScriptClickWaitsAndReturnsToCaller() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertEquals("Hello\n", (beforeMenu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        // A click inside textgosub handles its own wait instead of recursing.
        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun compatibilityDirectivesAreAcceptedAndAudioDefaultsAreForwarded() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            spi "jpgplgin.dll|jpg"
            versionstr "NarcissuRus 1.0"
            cdfadeout 500
            defmp3vol 65
            defsevol 70
            defvoicevol 80
            globalon
            kidokuskip
            killmenu 0
            mode_ext
            mode_wave_demo
            usewheel
            game
            *start
            ready
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().useWheel)
        val volumeActions = vm.takeAudioActions()
        assertEquals(listOf(65, 70, 80), volumeActions.map { it.volumePercent })
        assertEquals(listOf(50, -1, 0), volumeActions.map { it.channel })
    }

    @Test
    fun textButtonWaitAcceptsLinkedTextAndBlankTapAsZero() {
        fun runWithSelection(selection: Int): String {
            val program = NscripterScriptProgram.parse(
                """
                *define
                textgosub *native_menu
                game
                *start
                Open menu@
                textclear
                if %menu_result == 2 goto *selected
                if %menu_result == 0 goto *blank
                wrong-result
                end
                *selected
                selected-second-item
                end
                *blank
                blank-tap
                end
                *native_menu
                textclear
                <1Save> <2Load>
                textbtnwait %menu_result
                texec
                return
                """.trimIndent()
            )
            val vm = NscripterVirtualMachine(program, MemorySaveStore())
            assertTrue(vm.resume() is NscripterVmYield.Dialogue)
            assertTrue(vm.acceptTap()) // enters textgosub from the click-wait
            val wait = vm.resume()
            assertTrue(wait is NscripterVmYield.ButtonWait)
            assertTrue((wait as NscripterVmYield.ButtonWait).textButton)
            assertTrue(wait.scene.textButtonWaitActive)
            assertEquals("Save Load", wait.scene.dialogue)
            assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })
            assertEquals(listOf("Save", "Load"), wait.scene.textButtons.map {
                wait.scene.dialogue.substring(it.start, it.end)
            })

            if (selection == 0) assertTrue(vm.acceptTap()) else vm.acceptButton(selection)
            val result = vm.resume()
            assertTrue(result is NscripterVmYield.Dialogue)
            return (result as NscripterVmYield.Dialogue).scene.dialogue
        }

        assertEquals("selected-second-item", runWithSelection(2))
        assertEquals("blank-tap", runWithSelection(0))
    }

    @Test
    fun textButtonsWorkDuringBtnwaitAndTextbtnoffOnlyDisablesNextBtnwait() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            <1Save> <2Load>
            btnwait %button
            if %button == 2 goto *selected
            not-selected
            end
            *selected
            selected
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.buttonWaitActive)
        assertTrue(wait.scene.textButtonsEnabled)
        assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })

        vm.acceptButton(2)
        val selected = vm.resume()
        assertTrue(selected is NscripterVmYield.Dialogue)
        assertEquals("selected", (selected as NscripterVmYield.Dialogue).scene.dialogue)

        val disabledProgram = NscripterScriptProgram.parse(
            """
            *start
            textbtnoff
            <1Save>
            btnwait %button
            end
            """.trimIndent()
        )
        val disabledVm = NscripterVirtualMachine(disabledProgram, MemorySaveStore())
        val disabledWait = disabledVm.resume()
        assertTrue(disabledWait is NscripterVmYield.ButtonWait)
        assertFalse(disabledWait.scene.textButtonsEnabled)
        assertTrue(disabledVm.acceptTap())
        disabledVm.resume()
        assertTrue(disabledVm.snapshot().textButtonsEnabled)
    }

    @Test
    fun automodeRmenuActionUsesConfiguredAutomaticAdvanceDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            automode_time 250
            rmenu "Auto", automode
            game
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.performMenuAction("automode"))
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.TimedWait)
        assertEquals(250, (wait as NscripterVmYield.TimedWait).milliseconds)
        vm.completeTimedWait()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun windoweraseHidesTextWindowUntilNextTapThenRestoresIt() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.performMenuAction("windowerase"))
        val erased = vm.resume()
        assertTrue(erased is NscripterVmYield.Dialogue)
        assertFalse(erased.scene.textWindowVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun predeclaredImageButtonsDoNotBlockNormalDialogueTap() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            lsp 4, "menu-button.png", 40, 50
            bsp 4
            Hello@
            after-text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertEquals("Hello\\n", (first as NscripterVmYield.Dialogue).scene.dialogue)
        assertEquals(4, first.scene.buttons.single().buttonNumber)
        // Definitions exist before btnwait, but an ordinary text click must still advance.
        assertTrue(vm.acceptTap())
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("after-text", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun btndefChangeClearsPriorButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "first.png"
            btn 1, 10, 20, 30, 40, 0, 0
            btndef "second.png"
            btnwait %button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertEquals("second.png", wait.scene.buttonDefinition)
        assertTrue(wait.scene.buttons.isEmpty())
    }

    @Test
    fun getcursorposReturnsTheNextCharacterInsertionCoordinates() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 18, 20, 4, 12, 16, 0, 2, 0, 0, 0, transparent, 0, 0, 300, 200
            Hello@
            getcursorpos %x, %y
            if %x == 12 goto *check_y
            wrong-x
            end
            *check_y
            if %y == 36 goto *correct
            wrong-y
            end
            *correct
            cursor-correct
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("cursor-correct", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun rmenuIsParsedSeparatelyFromTextGosubAndRgosubRunsOnSystemMenuGesture() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            rmenu "Save", save, "Load", load, "Close text", windowerase
            textgosub *text_callback
            rgosub *right_click_callback
            game
            *start
            Base text@
            after-callback
            end
            *text_callback
            textclear
            text-routine@
            return
            *right_click_callback
            textclear
            right-click-routine@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertTrue(vm.hasRightClickGosub())
        assertTrue(vm.hasRightClickMenu())
        assertEquals(listOf("save", "load", "windowerase"), vm.snapshot().menu.map { it.action })

        assertTrue(vm.invokeRightClickGosub())
        val rightClick = vm.resume()
        assertTrue(rightClick is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine\n", (rightClick as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(vm.acceptTap()) // finish the right-click callback's own click wait
        val returnedToCallerWait = vm.resume()
        assertTrue(returnedToCallerWait is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine", (returnedToCallerWait as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap()) // the original caller wait is restored
        val afterRightClick = vm.resume()
        assertTrue(afterRightClick is NscripterVmYield.Dialogue)
        assertEquals("after-callback", (afterRightClick as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun standardBtndefBtnCreatesImageHotspotAndBtnwaitReturnsButtonNumber() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            btndef "menu-buttons.png"
            game
            *start
            btn 7, 20, 30, 100, 44, 0, 88
            btnwait %pressed
            if %pressed == 7 goto *clicked
            wrong-button
            end
            *clicked
            correct-button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        val button = wait.scene.buttons.single()
        assertEquals(7, button.buttonNumber)
        assertEquals(20, button.x)
        assertEquals(30, button.y)
        assertEquals(100, button.width)
        assertEquals(44, button.height)
        assertEquals("menu-buttons.png", button.buttonImage)
        assertEquals(0, button.sourceX)
        assertEquals(88, button.sourceY)

        vm.acceptButton(7)
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("correct-button", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun printUsesConfiguredEffectTypeAndDuration() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 2, 10, 750
            game
            *start
            bg "scene.jpg", 1
            print 2
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals(10, (frame as NscripterVmYield.Frame).effectType)
        assertEquals(750, frame.effectDurationMillis)
        assertEquals("scene.jpg", frame.scene.background)
    }

    @Test
    fun textgosubInvokesNativeMenuRoutineAndReturnsToInterruptedScript() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            menusetwindow 18, 22, 1, 3, 0, 1, #222222
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertEquals(18, vm.snapshot().menuWindowStyle.fontSizeX)
        assertEquals("#222222", vm.snapshot().menuWindowStyle.color)

        assertTrue(vm.invokeTextGosub())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun hexColorSetwindowDoesNotCreateBackdropSurface() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 8, 16, 20, 4, 26, 26, 0, 2, 0, 1, 1, #999999, 0, 0, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertFalse(vm.snapshot().textWindow.isWindow)
    }

    @Test
    fun supportsFourteenArgumentImageBackdropSetwindow() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 24, 20, 4, 26, 26, 0, 2, 0, 1, 1, "window.png", 5, 6
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals("window.png", window.backgroundImage)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(640, window.width)
        assertEquals(480, window.height)
        assertTrue(window.isWindow)
    }

    @Test
    fun tapDuringTypewriterCompletesCharactersButPreservesFollowingInlineWait() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 50, 0, 0, transparent, 0, 0, 300, 200
            AB!w 35!s0C@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        assertTrue(vm.acceptTap())
        val mandatoryPause = vm.resume()
        assertTrue(mandatoryPause is NscripterVmYield.TimedWait)
        assertEquals(35, (mandatoryPause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", mandatoryPause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val finish = vm.resume()
        assertTrue(finish is NscripterVmYield.Dialogue)
        assertEquals("ABC\n", (finish as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(finish.scene.clickIndicatorVisible)
    }


    @Test
    fun supportsNarcissuSeventeenArgumentSetwindowBackdropVisibilityFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #999999, 0, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#999999", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }


}
}text, 1
            erasetextbtn
            textexbtn 1
            getcursorpos %x, %y
            getcursorpos2 %x, %y
            locate 0, 0
            br
            automode_time 250
            game
            *start
            bg "bg.jpg", 1
            lsp 1, "sprite.png", 0, 0, :c
            lsph 2, "hidden.png", 2, 2, :a
            csp 1
            print
            windowback
            windoweffect 10, 200
            effect 2, 10, 500
            defaultspeed 50, 20, 0
            menusetwindow 20, 22, 1, 2, 0, 1, #222222
            textgosub *yes
            setwindow 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, "#ffffff", 0, 320, 639, 479
            setwindow3 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479
            setwindow4 16, 16, 500, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479, 0
            clickstr "。!?", 2
            selectcolor "#ffff00", "#ffffff"
            btn 1, "OK", 10, 10, 100, 40
            spbtn 2, 3
            exbtn 2, 3, "P2"
            exbtn_d "C2"
            btnwait %0
            textbtnwait %1
            csel "Yes", *yes, "No", *no
            rmenu "Save", save, "Load", load
            dwave 0, "a.wav"
            dwaveloop 1, "b.mp3"
            dwavestop 1
            stop
            numalias zero, 0
            intlimit %0, 0, 5
            add %0, 1
            if %0 > 0 goto *yes
            for %1 = 1 to 2
            next
            goto *yes
            gosub *yes
            return
            wait 10
            caption "title"
            game
            end
            nsa
            savefileexist %2, 0
            savenumber 8
            saveon
            savetime 0, %3, %4, %5, %6
            btndef "～"
            erasetextwindow 1
            mov 0, 99
            jumpb
            jumpf
            mp3loop "music.mp3"
            mp3 "once.mp3"
            bgm "bgm.mp3"
            textshow
            texthide
            vsp 2, 1
            textclear
            repaint
            click
            *yes
            end
            *no
            end
        """.trimIndent()
        val program = NscripterScriptProgram.parse(source)
        val recognized = program.instructions.map { it.command }.toSet()
        assertTrue(NscripterScriptProgram.supportedCommands.all { it in recognized })
        assertTrue(program.instructions.none { it.command == "text" })
    }

    @Test
    fun mapsAllSeventeenSetwindow4ArgumentsToThe800By600Canvas() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 24, 340, 624, 4, 26, 28, 1, 2, 18, 1, 1, #181818, 0, 315, 799, 599, 0
            positioned text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val initial = vm.resume()
        assertTrue(initial is NscripterVmYield.TimedWait)
        assertEquals(18, vm.snapshot().textWindow.speed)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(24, window.textX)
        assertEquals(340, window.textY)
        assertEquals(24, window.columns)
        assertEquals(624, window.textAreaWidthPixels)
        assertEquals(4, window.lines)
        assertEquals(26, window.fontSizeX)
        assertEquals(28, window.fontSizeY)
        assertEquals(1, window.pitchX)
        assertEquals(2, window.pitchY)
        assertEquals(18, window.speed)
        assertTrue(window.bold)
        assertTrue(window.shadow)
        assertFalse(window.isWindow)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun rendersAllSevenCselChoicesInsideTheExistingTextWindow() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            selectcolor #FFFF00, #D0D0D0
            game
            *start
            О разделе игры
            csel "О начальной концепции", *concept, "О разработке", *development, "О персонажах", *characters, "О музыке", *music, "О переводе", *translation, "Благодарности", *thanks, "Назад", *back
            *concept
            selected
            end
            *development
            end
            *characters
            end
            *music
            end
            *translation
            end
            *thanks
            end
            *back
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val intro = vm.resume()
        assertTrue(intro is NscripterVmYield.Dialogue)
        vm.acceptTap()
        val selection = vm.resume()
        assertTrue(selection is NscripterVmYield.ChoiceWait)
        val scene = vm.snapshot()
        assertEquals(7, scene.choices.size)
        assertEquals("О разделе игры", scene.dialogue.trim())
        assertEquals("#FFFF00", scene.selectMouseOverColor)
        assertEquals("#D0D0D0", scene.selectMouseOffColor)
        assertEquals("О начальной концепции", scene.choices.first().label)
        assertEquals("Назад", scene.choices.last().label)
    }

    @Test
    fun preservesAtSlashUnderscoreAndBackslashTextWaitSemantics() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            clickstr "!", 1
            game
            *start
            Первый блок@
            Благодарим вас_!/
            "Narcissu" — продолжение текста\
            Новая страница
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val paused = vm.resume()
        assertTrue(paused is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\n", (paused as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(paused.scene.clickIndicatorVisible)

        vm.acceptTap()
        val page = vm.resume()
        assertTrue(page is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\nБлагодарим вас!\"Narcissu\" — продолжение текста\n", (page as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(page.scene.clickIndicatorVisible)

        vm.acceptTap()
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("Новая страница", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun keepsAlphaZeroSetwindowBackdropTransparentAndUsesActualWindowBounds() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #00000000, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#00000000", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun supportsSeventeenArgumentSetwindow4PixelWidthAndClearLogFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 10, 20, 300, 4, 12, 16, 3, 4, 0, 1, 1, #000000, 5, 6, 305, 250, 1
            Text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(300, window.textAreaWidthPixels)
        assertEquals(25, window.columns)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(301, window.width)
        assertEquals(245, window.height)
    }

    @Test
    fun positionsClickIndicatorImmediatelyAfterLastCharacterUsingSetwindowPitch() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 10, 20, 10, 4, 12, 16, 3, 4, 0, 0, 1, #000000, 0, 0, 200, 200
            ABC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        val scene = (first as NscripterVmYield.Dialogue).scene
        assertTrue(scene.clickIndicatorVisible)
        assertEquals(55, scene.clickIndicatorX)
        assertEquals(20, scene.clickIndicatorY)
    }

    @Test
    fun typewriterUsesSetwindowAndDefaultspeedAndFirstTapFinishesCurrentLine() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 40, 0, 1, #000000, 0, 0, 300, 200
            A!s5B!sdC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(40, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        vm.completeTimedWait()
        val second = vm.resume()
        assertTrue(second is NscripterVmYield.TimedWait)
        assertEquals(5, (second as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", second.scene.dialogue)

        vm.completeTimedWait()
        val third = vm.resume()
        assertTrue(third is NscripterVmYield.TimedWait)
        assertEquals(20, (third as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("ABC", third.scene.dialogue)

        assertTrue(vm.acceptTap())
        assertEquals("ABC\n", vm.snapshot().dialogue)
        assertFalse(vm.snapshot().isTyping)
        assertTrue(vm.snapshot().clickIndicatorVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun inlineWaitTagIgnoresTapUntilSpecifiedPauseFinishes() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 0, 0, 1, #000000, 0, 0, 300, 200
            A!w 40B@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val pause = vm.resume()
        assertTrue(pause is NscripterVmYield.TimedWait)
        assertEquals(40, (pause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", pause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val afterPause = vm.resume()
        assertTrue(afterPause is NscripterVmYield.Dialogue)
        assertEquals("AB\n", (afterPause as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(afterPause.scene.clickIndicatorVisible)
    }

    @Test
    fun setwindowMinusOneUsesSelectedDefaultTextSpeed() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, -1, 0, 0, #999999, 0, 0, 799, 599
            AB@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(20, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", first.scene.dialogue)
    }

    @Test
    fun backgroundCommandRunsItsDefinedDisplayEffect() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 4, 13, 900
            game
            *start
            bg "scene.jpg", 4
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals("scene.jpg", (frame as NscripterVmYield.Frame).scene.background)
        assertEquals(13, frame.effectType)
        assertEquals(900, frame.effectDurationMillis)
    }

    @Test
    fun textGosubRunsAtScriptClickWaitsAndReturnsToCaller() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertEquals("Hello\n", (beforeMenu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        // A click inside textgosub handles its own wait instead of recursing.
        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun compatibilityDirectivesAreAcceptedAndAudioDefaultsAreForwarded() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            spi "jpgplgin.dll|jpg"
            versionstr "NarcissuRus 1.0"
            cdfadeout 500
            defmp3vol 65
            defsevol 70
            defvoicevol 80
            globalon
            kidokuskip
            killmenu 0
            mode_ext
            mode_wave_demo
            usewheel
            game
            *start
            ready
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().useWheel)
        val volumeActions = vm.takeAudioActions()
        assertEquals(listOf(65, 70, 80), volumeActions.map { it.volumePercent })
        assertEquals(listOf(50, -1, 0), volumeActions.map { it.channel })
    }

    @Test
    fun textButtonWaitAcceptsLinkedTextAndBlankTapAsZero() {
        fun runWithSelection(selection: Int): String {
            val program = NscripterScriptProgram.parse(
                """
                *define
                textgosub *native_menu
                game
                *start
                Open menu@
                textclear
                if %menu_result == 2 goto *selected
                if %menu_result == 0 goto *blank
                wrong-result
                end
                *selected
                selected-second-item
                end
                *blank
                blank-tap
                end
                *native_menu
                textclear
                <1Save> <2Load>
                textbtnwait %menu_result
                texec
                return
                """.trimIndent()
            )
            val vm = NscripterVirtualMachine(program, MemorySaveStore())
            assertTrue(vm.resume() is NscripterVmYield.Dialogue)
            assertTrue(vm.acceptTap()) // enters textgosub from the click-wait
            val wait = vm.resume()
            assertTrue(wait is NscripterVmYield.ButtonWait)
            assertTrue((wait as NscripterVmYield.ButtonWait).textButton)
            assertTrue(wait.scene.textButtonWaitActive)
            assertEquals("Save Load", wait.scene.dialogue)
            assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })
            assertEquals(listOf("Save", "Load"), wait.scene.textButtons.map {
                wait.scene.dialogue.substring(it.start, it.end)
            })

            if (selection == 0) assertTrue(vm.acceptTap()) else vm.acceptButton(selection)
            val result = vm.resume()
            assertTrue(result is NscripterVmYield.Dialogue)
            return (result as NscripterVmYield.Dialogue).scene.dialogue
        }

        assertEquals("selected-second-item", runWithSelection(2))
        assertEquals("blank-tap", runWithSelection(0))
    }

    @Test
    fun textButtonsWorkDuringBtnwaitAndTextbtnoffOnlyDisablesNextBtnwait() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            <1Save> <2Load>
            btnwait %button
            if %button == 2 goto *selected
            not-selected
            end
            *selected
            selected
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.buttonWaitActive)
        assertTrue(wait.scene.textButtonsEnabled)
        assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })

        vm.acceptButton(2)
        val selected = vm.resume()
        assertTrue(selected is NscripterVmYield.Dialogue)
        assertEquals("selected", (selected as NscripterVmYield.Dialogue).scene.dialogue)

        val disabledProgram = NscripterScriptProgram.parse(
            """
            *start
            textbtnoff
            <1Save>
            btnwait %button
            end
            """.trimIndent()
        )
        val disabledVm = NscripterVirtualMachine(disabledProgram, MemorySaveStore())
        val disabledWait = disabledVm.resume()
        assertTrue(disabledWait is NscripterVmYield.ButtonWait)
        assertFalse(disabledWait.scene.textButtonsEnabled)
        assertTrue(disabledVm.acceptTap())
        disabledVm.resume()
        assertTrue(disabledVm.snapshot().textButtonsEnabled)
    }

    @Test
    fun textbtnwaitSelectionKeepsImageButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "menu-buttons.png"
            btn 7, 20, 30, 100, 44, 0, 0
            <1Save>
            textbtnwait %pressed
            after-selection
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.textButtonWaitActive)
        assertEquals(1, wait.scene.buttons.size)
        vm.acceptButton(1)
        assertEquals(1, vm.snapshot().buttons.size)
        assertFalse(vm.snapshot().textButtonWaitActive)
    }

    @Test
    fun ordinaryWaitCanBeResumedWithoutLosingItsDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            wait 275
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(275, (first as NscripterVmYield.TimedWait).milliseconds)
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.TimedWait)
        assertEquals(275, (resumed as NscripterVmYield.TimedWait).milliseconds)
        vm.completeTimedWait()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun automodeRmenuActionUsesConfiguredAutomaticAdvanceDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            automode_time 250
            rmenu "Auto", automode
            game
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.performMenuAction("automode"))
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.TimedWait)
        assertEquals(250, (wait as NscripterVmYield.TimedWait).milliseconds)
        vm.completeTimedWait()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun windoweraseHidesTextWindowUntilNextTapThenRestoresIt() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.performMenuAction("windowerase"))
        val erased = vm.resume()
        assertTrue(erased is NscripterVmYield.Dialogue)
        assertFalse(erased.scene.textWindowVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun predeclaredImageButtonsDoNotBlockNormalDialogueTap() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            lsp 4, "menu-button.png", 40, 50
            bsp 4
            Hello@
            after-text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertEquals("Hello\\n", (first as NscripterVmYield.Dialogue).scene.dialogue)
        assertEquals(4, first.scene.buttons.single().buttonNumber)
        // Definitions exist before btnwait, but an ordinary text click must still advance.
        assertTrue(vm.acceptTap())
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("after-text", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun btndefChangeClearsPriorButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "first.png"
            btn 1, 10, 20, 30, 40, 0, 0
            btndef "second.png"
            btnwait %button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertEquals("second.png", wait.scene.buttonDefinition)
        assertTrue(wait.scene.buttons.isEmpty())
    }

    @Test
    fun getcursorposReturnsTheNextCharacterInsertionCoordinates() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 18, 20, 4, 12, 16, 0, 2, 0, 0, 0, transparent, 0, 0, 300, 200
            Hello@
            getcursorpos %x, %y
            if %x == 12 goto *check_y
            wrong-x
            end
            *check_y
            if %y == 36 goto *correct
            wrong-y
            end
            *correct
            cursor-correct
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("cursor-correct", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun rmenuIsParsedSeparatelyFromTextGosubAndRgosubRunsOnSystemMenuGesture() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            rmenu "Save", save, "Load", load, "Close text", windowerase
            textgosub *text_callback
            rgosub *right_click_callback
            game
            *start
            Base text@
            after-callback
            end
            *text_callback
            textclear
            text-routine@
            return
            *right_click_callback
            textclear
            right-click-routine@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertTrue(vm.hasRightClickGosub())
        assertTrue(vm.hasRightClickMenu())
        assertEquals(listOf("save", "load", "windowerase"), vm.snapshot().menu.map { it.action })

        assertTrue(vm.invokeRightClickGosub())
        val rightClick = vm.resume()
        assertTrue(rightClick is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine\n", (rightClick as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(vm.acceptTap()) // finish the right-click callback's own click wait
        val returnedToCallerWait = vm.resume()
        assertTrue(returnedToCallerWait is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine", (returnedToCallerWait as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap()) // the original caller wait is restored
        val afterRightClick = vm.resume()
        assertTrue(afterRightClick is NscripterVmYield.Dialogue)
        assertEquals("after-callback", (afterRightClick as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun standardBtndefBtnCreatesImageHotspotAndBtnwaitReturnsButtonNumber() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            btndef "menu-buttons.png"
            game
            *start
            btn 7, 20, 30, 100, 44, 0, 88
            btnwait %pressed
            if %pressed == 7 goto *clicked
            wrong-button
            end
            *clicked
            correct-button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        val button = wait.scene.buttons.single()
        assertEquals(7, button.buttonNumber)
        assertEquals(20, button.x)
        assertEquals(30, button.y)
        assertEquals(100, button.width)
        assertEquals(44, button.height)
        assertEquals("menu-buttons.png", button.buttonImage)
        assertEquals(0, button.sourceX)
        assertEquals(88, button.sourceY)

        vm.acceptButton(7)
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("correct-button", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun printUsesConfiguredEffectTypeAndDuration() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 2, 10, 750
            game
            *start
            bg "scene.jpg", 1
            print 2
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals(10, (frame as NscripterVmYield.Frame).effectType)
        assertEquals(750, frame.effectDurationMillis)
        assertEquals("scene.jpg", frame.scene.background)
    }

    @Test
    fun textgosubInvokesNativeMenuRoutineAndReturnsToInterruptedScript() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            menusetwindow 18, 22, 1, 3, 0, 1, #222222
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertEquals(18, vm.snapshot().menuWindowStyle.fontSizeX)
        assertEquals("#222222", vm.snapshot().menuWindowStyle.color)

        assertTrue(vm.invokeTextGosub())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun hexColorSetwindowDoesNotCreateBackdropSurface() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 8, 16, 20, 4, 26, 26, 0, 2, 0, 1, 1, #999999, 0, 0, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertFalse(vm.snapshot().textWindow.isWindow)
    }

    @Test
    fun supportsFourteenArgumentImageBackdropSetwindow() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 24, 20, 4, 26, 26, 0, 2, 0, 1, 1, "window.png", 5, 6
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals("window.png", window.backgroundImage)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(640, window.width)
        assertEquals(480, window.height)
        assertTrue(window.isWindow)
    }

    @Test
    fun tapDuringTypewriterCompletesCharactersButPreservesFollowingInlineWait() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 50, 0, 0, transparent, 0, 0, 300, 200
            AB!w 35!s0C@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        assertTrue(vm.acceptTap())
        val mandatoryPause = vm.resume()
        assertTrue(mandatoryPause is NscripterVmYield.TimedWait)
        assertEquals(35, (mandatoryPause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", mandatoryPause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val finish = vm.resume()
        assertTrue(finish is NscripterVmYield.Dialogue)
        assertEquals("ABC\n", (finish as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(finish.scene.clickIndicatorVisible)
    }


    @Test
    fun supportsNarcissuSeventeenArgumentSetwindowBackdropVisibilityFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #999999, 0, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#999999", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }


}
}text, 1
            erasetextbtn
            textexbtn 1
            getcursorpos %x, %y
            getcursorpos2 %x, %y
            locate 0, 0
            br
            automode_time 250
            game
            *start
            bg "bg.jpg", 1
            lsp 1, "sprite.png", 0, 0, :c
            lsph 2, "hidden.png", 2, 2, :a
            csp 1
            print
            windowback
            windoweffect 10, 200
            effect 2, 10, 500
            defaultspeed 50, 20, 0
            menusetwindow 20, 22, 1, 2, 0, 1, #222222
            textgosub *yes
            setwindow 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, "#ffffff", 0, 320, 639, 479
            setwindow3 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479
            setwindow4 16, 16, 500, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479, 0
            clickstr "。!?", 2
            selectcolor "#ffff00", "#ffffff"
            btn 1, "OK", 10, 10, 100, 40
            spbtn 2, 3
            exbtn 2, 3, "P2"
            exbtn_d "C2"
            btnwait %0
            textbtnwait %1
            csel "Yes", *yes, "No", *no
            rmenu "Save", save, "Load", load
            dwave 0, "a.wav"
            dwaveloop 1, "b.mp3"
            dwavestop 1
            stop
            numalias zero, 0
            intlimit %0, 0, 5
            add %0, 1
            if %0 > 0 goto *yes
            for %1 = 1 to 2
            next
            goto *yes
            gosub *yes
            return
            wait 10
            caption "title"
            game
            end
            nsa
            savefileexist %2, 0
            savenumber 8
            saveon
            savetime 0, %3, %4, %5, %6
            btndef "～"
            erasetextwindow 1
            mov 0, 99
            jumpb
            jumpf
            mp3loop "music.mp3"
            mp3 "once.mp3"
            bgm "bgm.mp3"
            textshow
            texthide
            vsp 2, 1
            textclear
            repaint
            click
            *yes
            end
            *no
            end
        """.trimIndent()
        val program = NscripterScriptProgram.parse(source)
        val recognized = program.instructions.map { it.command }.toSet()
        assertTrue(NscripterScriptProgram.supportedCommands.all { it in recognized })
        assertTrue(program.instructions.none { it.command == "text" })
    }

    @Test
    fun mapsAllSeventeenSetwindow4ArgumentsToThe800By600Canvas() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 24, 340, 624, 4, 26, 28, 1, 2, 18, 1, 1, #181818, 0, 315, 799, 599, 0
            positioned text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val initial = vm.resume()
        assertTrue(initial is NscripterVmYield.TimedWait)
        assertEquals(18, vm.snapshot().textWindow.speed)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(24, window.textX)
        assertEquals(340, window.textY)
        assertEquals(24, window.columns)
        assertEquals(624, window.textAreaWidthPixels)
        assertEquals(4, window.lines)
        assertEquals(26, window.fontSizeX)
        assertEquals(28, window.fontSizeY)
        assertEquals(1, window.pitchX)
        assertEquals(2, window.pitchY)
        assertEquals(18, window.speed)
        assertTrue(window.bold)
        assertTrue(window.shadow)
        assertFalse(window.isWindow)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun rendersAllSevenCselChoicesInsideTheExistingTextWindow() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            selectcolor #FFFF00, #D0D0D0
            game
            *start
            О разделе игры
            csel "О начальной концепции", *concept, "О разработке", *development, "О персонажах", *characters, "О музыке", *music, "О переводе", *translation, "Благодарности", *thanks, "Назад", *back
            *concept
            selected
            end
            *development
            end
            *characters
            end
            *music
            end
            *translation
            end
            *thanks
            end
            *back
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val intro = vm.resume()
        assertTrue(intro is NscripterVmYield.Dialogue)
        vm.acceptTap()
        val selection = vm.resume()
        assertTrue(selection is NscripterVmYield.ChoiceWait)
        val scene = vm.snapshot()
        assertEquals(7, scene.choices.size)
        assertEquals("О разделе игры", scene.dialogue.trim())
        assertEquals("#FFFF00", scene.selectMouseOverColor)
        assertEquals("#D0D0D0", scene.selectMouseOffColor)
        assertEquals("О начальной концепции", scene.choices.first().label)
        assertEquals("Назад", scene.choices.last().label)
    }

    @Test
    fun preservesAtSlashUnderscoreAndBackslashTextWaitSemantics() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            clickstr "!", 1
            game
            *start
            Первый блок@
            Благодарим вас_!/
            "Narcissu" — продолжение текста\
            Новая страница
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val paused = vm.resume()
        assertTrue(paused is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\n", (paused as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(paused.scene.clickIndicatorVisible)

        vm.acceptTap()
        val page = vm.resume()
        assertTrue(page is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\nБлагодарим вас!\"Narcissu\" — продолжение текста\n", (page as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(page.scene.clickIndicatorVisible)

        vm.acceptTap()
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("Новая страница", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun keepsAlphaZeroSetwindowBackdropTransparentAndUsesActualWindowBounds() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #00000000, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#00000000", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun supportsSeventeenArgumentSetwindow4PixelWidthAndClearLogFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 10, 20, 300, 4, 12, 16, 3, 4, 0, 1, 1, #000000, 5, 6, 305, 250, 1
            Text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(300, window.textAreaWidthPixels)
        assertEquals(25, window.columns)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(301, window.width)
        assertEquals(245, window.height)
    }

    @Test
    fun positionsClickIndicatorImmediatelyAfterLastCharacterUsingSetwindowPitch() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 10, 20, 10, 4, 12, 16, 3, 4, 0, 0, 1, #000000, 0, 0, 200, 200
            ABC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        val scene = (first as NscripterVmYield.Dialogue).scene
        assertTrue(scene.clickIndicatorVisible)
        assertEquals(55, scene.clickIndicatorX)
        assertEquals(20, scene.clickIndicatorY)
    }

    @Test
    fun typewriterUsesSetwindowAndDefaultspeedAndFirstTapFinishesCurrentLine() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 40, 0, 1, #000000, 0, 0, 300, 200
            A!s5B!sdC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(40, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        vm.completeTimedWait()
        val second = vm.resume()
        assertTrue(second is NscripterVmYield.TimedWait)
        assertEquals(5, (second as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", second.scene.dialogue)

        vm.completeTimedWait()
        val third = vm.resume()
        assertTrue(third is NscripterVmYield.TimedWait)
        assertEquals(20, (third as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("ABC", third.scene.dialogue)

        assertTrue(vm.acceptTap())
        assertEquals("ABC\n", vm.snapshot().dialogue)
        assertFalse(vm.snapshot().isTyping)
        assertTrue(vm.snapshot().clickIndicatorVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun inlineWaitTagIgnoresTapUntilSpecifiedPauseFinishes() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 0, 0, 1, #000000, 0, 0, 300, 200
            A!w 40B@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val pause = vm.resume()
        assertTrue(pause is NscripterVmYield.TimedWait)
        assertEquals(40, (pause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", pause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val afterPause = vm.resume()
        assertTrue(afterPause is NscripterVmYield.Dialogue)
        assertEquals("AB\n", (afterPause as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(afterPause.scene.clickIndicatorVisible)
    }

    @Test
    fun setwindowMinusOneUsesSelectedDefaultTextSpeed() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, -1, 0, 0, #999999, 0, 0, 799, 599
            AB@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(20, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", first.scene.dialogue)
    }

    @Test
    fun backgroundCommandRunsItsDefinedDisplayEffect() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 4, 13, 900
            game
            *start
            bg "scene.jpg", 4
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals("scene.jpg", (frame as NscripterVmYield.Frame).scene.background)
        assertEquals(13, frame.effectType)
        assertEquals(900, frame.effectDurationMillis)
    }

    @Test
    fun textGosubRunsAtScriptClickWaitsAndReturnsToCaller() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertEquals("Hello\n", (beforeMenu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        // A click inside textgosub handles its own wait instead of recursing.
        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun compatibilityDirectivesAreAcceptedAndAudioDefaultsAreForwarded() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            spi "jpgplgin.dll|jpg"
            versionstr "NarcissuRus 1.0"
            cdfadeout 500
            defmp3vol 65
            defsevol 70
            defvoicevol 80
            globalon
            kidokuskip
            killmenu 0
            mode_ext
            mode_wave_demo
            usewheel
            game
            *start
            ready
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().useWheel)
        val volumeActions = vm.takeAudioActions()
        assertEquals(listOf(65, 70, 80), volumeActions.map { it.volumePercent })
        assertEquals(listOf(50, -1, 0), volumeActions.map { it.channel })
    }

    @Test
    fun textButtonWaitAcceptsLinkedTextAndBlankTapAsZero() {
        fun runWithSelection(selection: Int): String {
            val program = NscripterScriptProgram.parse(
                """
                *define
                textgosub *native_menu
                game
                *start
                Open menu@
                textclear
                if %menu_result == 2 goto *selected
                if %menu_result == 0 goto *blank
                wrong-result
                end
                *selected
                selected-second-item
                end
                *blank
                blank-tap
                end
                *native_menu
                textclear
                <1Save> <2Load>
                textbtnwait %menu_result
                texec
                return
                """.trimIndent()
            )
            val vm = NscripterVirtualMachine(program, MemorySaveStore())
            assertTrue(vm.resume() is NscripterVmYield.Dialogue)
            assertTrue(vm.acceptTap()) // enters textgosub from the click-wait
            val wait = vm.resume()
            assertTrue(wait is NscripterVmYield.ButtonWait)
            assertTrue((wait as NscripterVmYield.ButtonWait).textButton)
            assertTrue(wait.scene.textButtonWaitActive)
            assertEquals("Save Load", wait.scene.dialogue)
            assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })
            assertEquals(listOf("Save", "Load"), wait.scene.textButtons.map {
                wait.scene.dialogue.substring(it.start, it.end)
            })

            if (selection == 0) assertTrue(vm.acceptTap()) else vm.acceptButton(selection)
            val result = vm.resume()
            assertTrue(result is NscripterVmYield.Dialogue)
            return (result as NscripterVmYield.Dialogue).scene.dialogue
        }

        assertEquals("selected-second-item", runWithSelection(2))
        assertEquals("blank-tap", runWithSelection(0))
    }

    @Test
    fun textButtonsWorkDuringBtnwaitAndTextbtnoffOnlyDisablesNextBtnwait() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            <1Save> <2Load>
            btnwait %button
            if %button == 2 goto *selected
            not-selected
            end
            *selected
            selected
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.buttonWaitActive)
        assertTrue(wait.scene.textButtonsEnabled)
        assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })

        vm.acceptButton(2)
        val selected = vm.resume()
        assertTrue(selected is NscripterVmYield.Dialogue)
        assertEquals("selected", (selected as NscripterVmYield.Dialogue).scene.dialogue)

        val disabledProgram = NscripterScriptProgram.parse(
            """
            *start
            textbtnoff
            <1Save>
            btnwait %button
            end
            """.trimIndent()
        )
        val disabledVm = NscripterVirtualMachine(disabledProgram, MemorySaveStore())
        val disabledWait = disabledVm.resume()
        assertTrue(disabledWait is NscripterVmYield.ButtonWait)
        assertFalse(disabledWait.scene.textButtonsEnabled)
        assertTrue(disabledVm.acceptTap())
        disabledVm.resume()
        assertTrue(disabledVm.snapshot().textButtonsEnabled)
    }

    @Test
    fun automodeRmenuActionUsesConfiguredAutomaticAdvanceDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            automode_time 250
            rmenu "Auto", automode
            game
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.performMenuAction("automode"))
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.TimedWait)
        assertEquals(250, (wait as NscripterVmYield.TimedWait).milliseconds)
        vm.completeTimedWait()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun windoweraseHidesTextWindowUntilNextTapThenRestoresIt() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.performMenuAction("windowerase"))
        val erased = vm.resume()
        assertTrue(erased is NscripterVmYield.Dialogue)
        assertFalse(erased.scene.textWindowVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun predeclaredImageButtonsDoNotBlockNormalDialogueTap() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            lsp 4, "menu-button.png", 40, 50
            bsp 4
            Hello@
            after-text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertEquals("Hello\\n", (first as NscripterVmYield.Dialogue).scene.dialogue)
        assertEquals(4, first.scene.buttons.single().buttonNumber)
        // Definitions exist before btnwait, but an ordinary text click must still advance.
        assertTrue(vm.acceptTap())
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("after-text", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun btndefChangeClearsPriorButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "first.png"
            btn 1, 10, 20, 30, 40, 0, 0
            btndef "second.png"
            btnwait %button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertEquals("second.png", wait.scene.buttonDefinition)
        assertTrue(wait.scene.buttons.isEmpty())
    }

    @Test
    fun getcursorposReturnsTheNextCharacterInsertionCoordinates() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 18, 20, 4, 12, 16, 0, 2, 0, 0, 0, transparent, 0, 0, 300, 200
            Hello@
            getcursorpos %x, %y
            if %x == 12 goto *check_y
            wrong-x
            end
            *check_y
            if %y == 36 goto *correct
            wrong-y
            end
            *correct
            cursor-correct
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("cursor-correct", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun rmenuIsParsedSeparatelyFromTextGosubAndRgosubRunsOnSystemMenuGesture() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            rmenu "Save", save, "Load", load, "Close text", windowerase
            textgosub *text_callback
            rgosub *right_click_callback
            game
            *start
            Base text@
            after-callback
            end
            *text_callback
            textclear
            text-routine@
            return
            *right_click_callback
            textclear
            right-click-routine@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertTrue(vm.hasRightClickGosub())
        assertTrue(vm.hasRightClickMenu())
        assertEquals(listOf("save", "load", "windowerase"), vm.snapshot().menu.map { it.action })

        assertTrue(vm.invokeRightClickGosub())
        val rightClick = vm.resume()
        assertTrue(rightClick is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine\n", (rightClick as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(vm.acceptTap()) // finish the right-click callback's own click wait
        val returnedToCallerWait = vm.resume()
        assertTrue(returnedToCallerWait is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine", (returnedToCallerWait as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap()) // the original caller wait is restored
        val afterRightClick = vm.resume()
        assertTrue(afterRightClick is NscripterVmYield.Dialogue)
        assertEquals("after-callback", (afterRightClick as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun standardBtndefBtnCreatesImageHotspotAndBtnwaitReturnsButtonNumber() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            btndef "menu-buttons.png"
            game
            *start
            btn 7, 20, 30, 100, 44, 0, 88
            btnwait %pressed
            if %pressed == 7 goto *clicked
            wrong-button
            end
            *clicked
            correct-button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        val button = wait.scene.buttons.single()
        assertEquals(7, button.buttonNumber)
        assertEquals(20, button.x)
        assertEquals(30, button.y)
        assertEquals(100, button.width)
        assertEquals(44, button.height)
        assertEquals("menu-buttons.png", button.buttonImage)
        assertEquals(0, button.sourceX)
        assertEquals(88, button.sourceY)

        vm.acceptButton(7)
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("correct-button", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun printUsesConfiguredEffectTypeAndDuration() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 2, 10, 750
            game
            *start
            bg "scene.jpg", 1
            print 2
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals(10, (frame as NscripterVmYield.Frame).effectType)
        assertEquals(750, frame.effectDurationMillis)
        assertEquals("scene.jpg", frame.scene.background)
    }

    @Test
    fun textgosubInvokesNativeMenuRoutineAndReturnsToInterruptedScript() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            menusetwindow 18, 22, 1, 3, 0, 1, #222222
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertEquals(18, vm.snapshot().menuWindowStyle.fontSizeX)
        assertEquals("#222222", vm.snapshot().menuWindowStyle.color)

        assertTrue(vm.invokeTextGosub())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun hexColorSetwindowDoesNotCreateBackdropSurface() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 8, 16, 20, 4, 26, 26, 0, 2, 0, 1, 1, #999999, 0, 0, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertFalse(vm.snapshot().textWindow.isWindow)
    }

    @Test
    fun supportsFourteenArgumentImageBackdropSetwindow() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 24, 20, 4, 26, 26, 0, 2, 0, 1, 1, "window.png", 5, 6
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals("window.png", window.backgroundImage)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(640, window.width)
        assertEquals(480, window.height)
        assertTrue(window.isWindow)
    }

    @Test
    fun tapDuringTypewriterCompletesCharactersButPreservesFollowingInlineWait() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 50, 0, 0, transparent, 0, 0, 300, 200
            AB!w 35!s0C@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        assertTrue(vm.acceptTap())
        val mandatoryPause = vm.resume()
        assertTrue(mandatoryPause is NscripterVmYield.TimedWait)
        assertEquals(35, (mandatoryPause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", mandatoryPause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val finish = vm.resume()
        assertTrue(finish is NscripterVmYield.Dialogue)
        assertEquals("ABC\n", (finish as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(finish.scene.clickIndicatorVisible)
    }


    @Test
    fun supportsNarcissuSeventeenArgumentSetwindowBackdropVisibilityFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #999999, 0, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#999999", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }


}
 }text, 1
            erasetextbtn
            textexbtn 1
            getcursorpos %x, %y
            getcursorpos2 %x, %y
            locate 0, 0
            br
            automode_time 250
            game
            *start
            bg "bg.jpg", 1
            lsp 1, "sprite.png", 0, 0, :c
            lsph 2, "hidden.png", 2, 2, :a
            csp 1
            print
            windowback
            windoweffect 10, 200
            effect 2, 10, 500
            defaultspeed 50, 20, 0
            menusetwindow 20, 22, 1, 2, 0, 1, #222222
            textgosub *yes
            setwindow 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, "#ffffff", 0, 320, 639, 479
            setwindow3 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479
            setwindow4 16, 16, 500, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479, 0
            clickstr "。!?", 2
            selectcolor "#ffff00", "#ffffff"
            btn 1, "OK", 10, 10, 100, 40
            spbtn 2, 3
            exbtn 2, 3, "P2"
            exbtn_d "C2"
            btnwait %0
            textbtnwait %1
            csel "Yes", *yes, "No", *no
            rmenu "Save", save, "Load", load
            dwave 0, "a.wav"
            dwaveloop 1, "b.mp3"
            dwavestop 1
            stop
            numalias zero, 0
            intlimit %0, 0, 5
            add %0, 1
            if %0 > 0 goto *yes
            for %1 = 1 to 2
            next
            goto *yes
            gosub *yes
            return
            wait 10
            caption "title"
            game
            end
            nsa
            savefileexist %2, 0
            savenumber 8
            saveon
            savetime 0, %3, %4, %5, %6
            btndef "～"
            erasetextwindow 1
            mov 0, 99
            jumpb
            jumpf
            mp3loop "music.mp3"
            mp3 "once.mp3"
            bgm "bgm.mp3"
            textshow
            texthide
            vsp 2, 1
            textclear
            repaint
            click
            *yes
            end
            *no
            end
        """.trimIndent()
        val program = NscripterScriptProgram.parse(source)
        val recognized = program.instructions.map { it.command }.toSet()
        assertTrue(NscripterScriptProgram.supportedCommands.all { it in recognized })
        assertTrue(program.instructions.none { it.command == "text" })
    }

    @Test
    fun mapsAllSeventeenSetwindow4ArgumentsToThe800By600Canvas() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 24, 340, 624, 4, 26, 28, 1, 2, 18, 1, 1, #181818, 0, 315, 799, 599, 0
            positioned text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val initial = vm.resume()
        assertTrue(initial is NscripterVmYield.TimedWait)
        assertEquals(18, vm.snapshot().textWindow.speed)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(24, window.textX)
        assertEquals(340, window.textY)
        assertEquals(24, window.columns)
        assertEquals(624, window.textAreaWidthPixels)
        assertEquals(4, window.lines)
        assertEquals(26, window.fontSizeX)
        assertEquals(28, window.fontSizeY)
        assertEquals(1, window.pitchX)
        assertEquals(2, window.pitchY)
        assertEquals(18, window.speed)
        assertTrue(window.bold)
        assertTrue(window.shadow)
        assertFalse(window.isWindow)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun rendersAllSevenCselChoicesInsideTheExistingTextWindow() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            selectcolor #FFFF00, #D0D0D0
            game
            *start
            О разделе игры
            csel "О начальной концепции", *concept, "О разработке", *development, "О персонажах", *characters, "О музыке", *music, "О переводе", *translation, "Благодарности", *thanks, "Назад", *back
            *concept
            selected
            end
            *development
            end
            *characters
            end
            *music
            end
            *translation
            end
            *thanks
            end
            *back
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val intro = vm.resume()
        assertTrue(intro is NscripterVmYield.Dialogue)
        vm.acceptTap()
        val selection = vm.resume()
        assertTrue(selection is NscripterVmYield.ChoiceWait)
        val scene = vm.snapshot()
        assertEquals(7, scene.choices.size)
        assertEquals("О разделе игры", scene.dialogue.trim())
        assertEquals("#FFFF00", scene.selectMouseOverColor)
        assertEquals("#D0D0D0", scene.selectMouseOffColor)
        assertEquals("О начальной концепции", scene.choices.first().label)
        assertEquals("Назад", scene.choices.last().label)
    }

    @Test
    fun preservesAtSlashUnderscoreAndBackslashTextWaitSemantics() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            clickstr "!", 1
            game
            *start
            Первый блок@
            Благодарим вас_!/
            "Narcissu" — продолжение текста\
            Новая страница
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val paused = vm.resume()
        assertTrue(paused is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\n", (paused as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(paused.scene.clickIndicatorVisible)

        vm.acceptTap()
        val page = vm.resume()
        assertTrue(page is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\nБлагодарим вас!\"Narcissu\" — продолжение текста\n", (page as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(page.scene.clickIndicatorVisible)

        vm.acceptTap()
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("Новая страница", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun keepsAlphaZeroSetwindowBackdropTransparentAndUsesActualWindowBounds() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #00000000, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#00000000", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun supportsSeventeenArgumentSetwindow4PixelWidthAndClearLogFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 10, 20, 300, 4, 12, 16, 3, 4, 0, 1, 1, #000000, 5, 6, 305, 250, 1
            Text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(300, window.textAreaWidthPixels)
        assertEquals(25, window.columns)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(301, window.width)
        assertEquals(245, window.height)
    }

    @Test
    fun positionsClickIndicatorImmediatelyAfterLastCharacterUsingSetwindowPitch() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 10, 20, 10, 4, 12, 16, 3, 4, 0, 0, 1, #000000, 0, 0, 200, 200
            ABC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        val scene = (first as NscripterVmYield.Dialogue).scene
        assertTrue(scene.clickIndicatorVisible)
        assertEquals(55, scene.clickIndicatorX)
        assertEquals(20, scene.clickIndicatorY)
    }

    @Test
    fun typewriterUsesSetwindowAndDefaultspeedAndFirstTapFinishesCurrentLine() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 40, 0, 1, #000000, 0, 0, 300, 200
            A!s5B!sdC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(40, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        vm.completeTimedWait()
        val second = vm.resume()
        assertTrue(second is NscripterVmYield.TimedWait)
        assertEquals(5, (second as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", second.scene.dialogue)

        vm.completeTimedWait()
        val third = vm.resume()
        assertTrue(third is NscripterVmYield.TimedWait)
        assertEquals(20, (third as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("ABC", third.scene.dialogue)

        assertTrue(vm.acceptTap())
        assertEquals("ABC\n", vm.snapshot().dialogue)
        assertFalse(vm.snapshot().isTyping)
        assertTrue(vm.snapshot().clickIndicatorVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun inlineWaitTagIgnoresTapUntilSpecifiedPauseFinishes() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 0, 0, 1, #000000, 0, 0, 300, 200
            A!w 40B@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val pause = vm.resume()
        assertTrue(pause is NscripterVmYield.TimedWait)
        assertEquals(40, (pause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", pause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val afterPause = vm.resume()
        assertTrue(afterPause is NscripterVmYield.Dialogue)
        assertEquals("AB\n", (afterPause as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(afterPause.scene.clickIndicatorVisible)
    }

    @Test
    fun setwindowMinusOneUsesSelectedDefaultTextSpeed() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, -1, 0, 0, #999999, 0, 0, 799, 599
            AB@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(20, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", first.scene.dialogue)
    }

    @Test
    fun backgroundCommandRunsItsDefinedDisplayEffect() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 4, 13, 900
            game
            *start
            bg "scene.jpg", 4
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals("scene.jpg", (frame as NscripterVmYield.Frame).scene.background)
        assertEquals(13, frame.effectType)
        assertEquals(900, frame.effectDurationMillis)
    }

    @Test
    fun textGosubRunsAtScriptClickWaitsAndReturnsToCaller() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertEquals("Hello\n", (beforeMenu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        // A click inside textgosub handles its own wait instead of recursing.
        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun compatibilityDirectivesAreAcceptedAndAudioDefaultsAreForwarded() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            spi "jpgplgin.dll|jpg"
            versionstr "NarcissuRus 1.0"
            cdfadeout 500
            defmp3vol 65
            defsevol 70
            defvoicevol 80
            globalon
            kidokuskip
            killmenu 0
            mode_ext
            mode_wave_demo
            usewheel
            game
            *start
            ready
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().useWheel)
        val volumeActions = vm.takeAudioActions()
        assertEquals(listOf(65, 70, 80), volumeActions.map { it.volumePercent })
        assertEquals(listOf(50, -1, 0), volumeActions.map { it.channel })
    }

    @Test
    fun textButtonWaitAcceptsLinkedTextAndBlankTapAsZero() {
        fun runWithSelection(selection: Int): String {
            val program = NscripterScriptProgram.parse(
                """
                *define
                textgosub *native_menu
                game
                *start
                Open menu@
                textclear
                if %menu_result == 2 goto *selected
                if %menu_result == 0 goto *blank
                wrong-result
                end
                *selected
                selected-second-item
                end
                *blank
                blank-tap
                end
                *native_menu
                textclear
                <1Save> <2Load>
                textbtnwait %menu_result
                texec
                return
                """.trimIndent()
            )
            val vm = NscripterVirtualMachine(program, MemorySaveStore())
            assertTrue(vm.resume() is NscripterVmYield.Dialogue)
            assertTrue(vm.acceptTap()) // enters textgosub from the click-wait
            val wait = vm.resume()
            assertTrue(wait is NscripterVmYield.ButtonWait)
            assertTrue((wait as NscripterVmYield.ButtonWait).textButton)
            assertTrue(wait.scene.textButtonWaitActive)
            assertEquals("Save Load", wait.scene.dialogue)
            assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })
            assertEquals(listOf("Save", "Load"), wait.scene.textButtons.map {
                wait.scene.dialogue.substring(it.start, it.end)
            })

            if (selection == 0) assertTrue(vm.acceptTap()) else vm.acceptButton(selection)
            val result = vm.resume()
            assertTrue(result is NscripterVmYield.Dialogue)
            return (result as NscripterVmYield.Dialogue).scene.dialogue
        }

        assertEquals("selected-second-item", runWithSelection(2))
        assertEquals("blank-tap", runWithSelection(0))
    }

    @Test
    fun textButtonsWorkDuringBtnwaitAndTextbtnoffOnlyDisablesNextBtnwait() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            <1Save> <2Load>
            btnwait %button
            if %button == 2 goto *selected
            not-selected
            end
            *selected
            selected
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.buttonWaitActive)
        assertTrue(wait.scene.textButtonsEnabled)
        assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })

        vm.acceptButton(2)
        val selected = vm.resume()
        assertTrue(selected is NscripterVmYield.Dialogue)
        assertEquals("selected", (selected as NscripterVmYield.Dialogue).scene.dialogue)

        val disabledProgram = NscripterScriptProgram.parse(
            """
            *start
            textbtnoff
            <1Save>
            btnwait %button
            end
            """.trimIndent()
        )
        val disabledVm = NscripterVirtualMachine(disabledProgram, MemorySaveStore())
        val disabledWait = disabledVm.resume()
        assertTrue(disabledWait is NscripterVmYield.ButtonWait)
        assertFalse(disabledWait.scene.textButtonsEnabled)
        assertTrue(disabledVm.acceptTap())
        disabledVm.resume()
        assertTrue(disabledVm.snapshot().textButtonsEnabled)
    }

    @Test
    fun textbtnwaitSelectionKeepsImageButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "menu-buttons.png"
            btn 7, 20, 30, 100, 44, 0, 0
            <1Save>
            textbtnwait %pressed
            after-selection
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.textButtonWaitActive)
        assertEquals(1, wait.scene.buttons.size)
        vm.acceptButton(1)
        assertEquals(1, vm.snapshot().buttons.size)
        assertFalse(vm.snapshot().textButtonWaitActive)
    }

    @Test
    fun ordinaryWaitCanBeResumedWithoutLosingItsDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            wait 275
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(275, (first as NscripterVmYield.TimedWait).milliseconds)
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.TimedWait)
        assertEquals(275, (resumed as NscripterVmYield.TimedWait).milliseconds)
        vm.completeTimedWait()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun automodeRmenuActionUsesConfiguredAutomaticAdvanceDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            automode_time 250
            rmenu "Auto", automode
            game
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.performMenuAction("automode"))
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.TimedWait)
        assertEquals(250, (wait as NscripterVmYield.TimedWait).milliseconds)
        vm.completeTimedWait()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun windoweraseHidesTextWindowUntilNextTapThenRestoresIt() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.performMenuAction("windowerase"))
        val erased = vm.resume()
        assertTrue(erased is NscripterVmYield.Dialogue)
        assertFalse(erased.scene.textWindowVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun predeclaredImageButtonsDoNotBlockNormalDialogueTap() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            lsp 4, "menu-button.png", 40, 50
            bsp 4
            Hello@
            after-text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertEquals("Hello\\n", (first as NscripterVmYield.Dialogue).scene.dialogue)
        assertEquals(4, first.scene.buttons.single().buttonNumber)
        // Definitions exist before btnwait, but an ordinary text click must still advance.
        assertTrue(vm.acceptTap())
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("after-text", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun btndefChangeClearsPriorButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "first.png"
            btn 1, 10, 20, 30, 40, 0, 0
            btndef "second.png"
            btnwait %button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertEquals("second.png", wait.scene.buttonDefinition)
        assertTrue(wait.scene.buttons.isEmpty())
    }

    @Test
    fun getcursorposReturnsTheNextCharacterInsertionCoordinates() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 18, 20, 4, 12, 16, 0, 2, 0, 0, 0, transparent, 0, 0, 300, 200
            Hello@
            getcursorpos %x, %y
            if %x == 12 goto *check_y
            wrong-x
            end
            *check_y
            if %y == 36 goto *correct
            wrong-y
            end
            *correct
            cursor-correct
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("cursor-correct", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun rmenuIsParsedSeparatelyFromTextGosubAndRgosubRunsOnSystemMenuGesture() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            rmenu "Save", save, "Load", load, "Close text", windowerase
            textgosub *text_callback
            rgosub *right_click_callback
            game
            *start
            Base text@
            after-callback
            end
            *text_callback
            textclear
            text-routine@
            return
            *right_click_callback
            textclear
            right-click-routine@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertTrue(vm.hasRightClickGosub())
        assertTrue(vm.hasRightClickMenu())
        assertEquals(listOf("save", "load", "windowerase"), vm.snapshot().menu.map { it.action })

        assertTrue(vm.invokeRightClickGosub())
        val rightClick = vm.resume()
        assertTrue(rightClick is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine\n", (rightClick as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(vm.acceptTap()) // finish the right-click callback's own click wait
        val returnedToCallerWait = vm.resume()
        assertTrue(returnedToCallerWait is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine", (returnedToCallerWait as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap()) // the original caller wait is restored
        val afterRightClick = vm.resume()
        assertTrue(afterRightClick is NscripterVmYield.Dialogue)
        assertEquals("after-callback", (afterRightClick as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun standardBtndefBtnCreatesImageHotspotAndBtnwaitReturnsButtonNumber() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            btndef "menu-buttons.png"
            game
            *start
            btn 7, 20, 30, 100, 44, 0, 88
            btnwait %pressed
            if %pressed == 7 goto *clicked
            wrong-button
            end
            *clicked
            correct-button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        val button = wait.scene.buttons.single()
        assertEquals(7, button.buttonNumber)
        assertEquals(20, button.x)
        assertEquals(30, button.y)
        assertEquals(100, button.width)
        assertEquals(44, button.height)
        assertEquals("menu-buttons.png", button.buttonImage)
        assertEquals(0, button.sourceX)
        assertEquals(88, button.sourceY)

        vm.acceptButton(7)
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("correct-button", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun printUsesConfiguredEffectTypeAndDuration() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 2, 10, 750
            game
            *start
            bg "scene.jpg", 1
            print 2
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals(10, (frame as NscripterVmYield.Frame).effectType)
        assertEquals(750, frame.effectDurationMillis)
        assertEquals("scene.jpg", frame.scene.background)
    }

    @Test
    fun textgosubInvokesNativeMenuRoutineAndReturnsToInterruptedScript() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            menusetwindow 18, 22, 1, 3, 0, 1, #222222
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertEquals(18, vm.snapshot().menuWindowStyle.fontSizeX)
        assertEquals("#222222", vm.snapshot().menuWindowStyle.color)

        assertTrue(vm.invokeTextGosub())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun hexColorSetwindowDoesNotCreateBackdropSurface() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 8, 16, 20, 4, 26, 26, 0, 2, 0, 1, 1, #999999, 0, 0, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertFalse(vm.snapshot().textWindow.isWindow)
    }

    @Test
    fun supportsFourteenArgumentImageBackdropSetwindow() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 24, 20, 4, 26, 26, 0, 2, 0, 1, 1, "window.png", 5, 6
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals("window.png", window.backgroundImage)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(640, window.width)
        assertEquals(480, window.height)
        assertTrue(window.isWindow)
    }

    @Test
    fun tapDuringTypewriterCompletesCharactersButPreservesFollowingInlineWait() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 50, 0, 0, transparent, 0, 0, 300, 200
            AB!w 35!s0C@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        assertTrue(vm.acceptTap())
        val mandatoryPause = vm.resume()
        assertTrue(mandatoryPause is NscripterVmYield.TimedWait)
        assertEquals(35, (mandatoryPause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", mandatoryPause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val finish = vm.resume()
        assertTrue(finish is NscripterVmYield.Dialogue)
        assertEquals("ABC\n", (finish as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(finish.scene.clickIndicatorVisible)
    }


    @Test
    fun supportsNarcissuSeventeenArgumentSetwindowBackdropVisibilityFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #999999, 0, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#999999", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }


}
}text, 1
            erasetextbtn
            textexbtn 1
            getcursorpos %x, %y
            getcursorpos2 %x, %y
            locate 0, 0
            br
            automode_time 250
            game
            *start
            bg "bg.jpg", 1
            lsp 1, "sprite.png", 0, 0, :c
            lsph 2, "hidden.png", 2, 2, :a
            csp 1
            print
            windowback
            windoweffect 10, 200
            effect 2, 10, 500
            defaultspeed 50, 20, 0
            menusetwindow 20, 22, 1, 2, 0, 1, #222222
            textgosub *yes
            setwindow 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, "#ffffff", 0, 320, 639, 479
            setwindow3 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479
            setwindow4 16, 16, 500, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479, 0
            clickstr "。!?", 2
            selectcolor "#ffff00", "#ffffff"
            btn 1, "OK", 10, 10, 100, 40
            spbtn 2, 3
            exbtn 2, 3, "P2"
            exbtn_d "C2"
            btnwait %0
            textbtnwait %1
            csel "Yes", *yes, "No", *no
            rmenu "Save", save, "Load", load
            dwave 0, "a.wav"
            dwaveloop 1, "b.mp3"
            dwavestop 1
            stop
            numalias zero, 0
            intlimit %0, 0, 5
            add %0, 1
            if %0 > 0 goto *yes
            for %1 = 1 to 2
            next
            goto *yes
            gosub *yes
            return
            wait 10
            caption "title"
            game
            end
            nsa
            savefileexist %2, 0
            savenumber 8
            saveon
            savetime 0, %3, %4, %5, %6
            btndef "～"
            erasetextwindow 1
            mov 0, 99
            jumpb
            jumpf
            mp3loop "music.mp3"
            mp3 "once.mp3"
            bgm "bgm.mp3"
            textshow
            texthide
            vsp 2, 1
            textclear
            repaint
            click
            *yes
            end
            *no
            end
        """.trimIndent()
        val program = NscripterScriptProgram.parse(source)
        val recognized = program.instructions.map { it.command }.toSet()
        assertTrue(NscripterScriptProgram.supportedCommands.all { it in recognized })
        assertTrue(program.instructions.none { it.command == "text" })
    }

    @Test
    fun mapsAllSeventeenSetwindow4ArgumentsToThe800By600Canvas() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 24, 340, 624, 4, 26, 28, 1, 2, 18, 1, 1, #181818, 0, 315, 799, 599, 0
            positioned text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val initial = vm.resume()
        assertTrue(initial is NscripterVmYield.TimedWait)
        assertEquals(18, vm.snapshot().textWindow.speed)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(24, window.textX)
        assertEquals(340, window.textY)
        assertEquals(24, window.columns)
        assertEquals(624, window.textAreaWidthPixels)
        assertEquals(4, window.lines)
        assertEquals(26, window.fontSizeX)
        assertEquals(28, window.fontSizeY)
        assertEquals(1, window.pitchX)
        assertEquals(2, window.pitchY)
        assertEquals(18, window.speed)
        assertTrue(window.bold)
        assertTrue(window.shadow)
        assertFalse(window.isWindow)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun rendersAllSevenCselChoicesInsideTheExistingTextWindow() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            selectcolor #FFFF00, #D0D0D0
            game
            *start
            О разделе игры
            csel "О начальной концепции", *concept, "О разработке", *development, "О персонажах", *characters, "О музыке", *music, "О переводе", *translation, "Благодарности", *thanks, "Назад", *back
            *concept
            selected
            end
            *development
            end
            *characters
            end
            *music
            end
            *translation
            end
            *thanks
            end
            *back
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val intro = vm.resume()
        assertTrue(intro is NscripterVmYield.Dialogue)
        vm.acceptTap()
        val selection = vm.resume()
        assertTrue(selection is NscripterVmYield.ChoiceWait)
        val scene = vm.snapshot()
        assertEquals(7, scene.choices.size)
        assertEquals("О разделе игры", scene.dialogue.trim())
        assertEquals("#FFFF00", scene.selectMouseOverColor)
        assertEquals("#D0D0D0", scene.selectMouseOffColor)
        assertEquals("О начальной концепции", scene.choices.first().label)
        assertEquals("Назад", scene.choices.last().label)
    }

    @Test
    fun preservesAtSlashUnderscoreAndBackslashTextWaitSemantics() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            clickstr "!", 1
            game
            *start
            Первый блок@
            Благодарим вас_!/
            "Narcissu" — продолжение текста\
            Новая страница
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val paused = vm.resume()
        assertTrue(paused is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\n", (paused as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(paused.scene.clickIndicatorVisible)

        vm.acceptTap()
        val page = vm.resume()
        assertTrue(page is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\nБлагодарим вас!\"Narcissu\" — продолжение текста\n", (page as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(page.scene.clickIndicatorVisible)

        vm.acceptTap()
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("Новая страница", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun keepsAlphaZeroSetwindowBackdropTransparentAndUsesActualWindowBounds() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #00000000, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#00000000", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun supportsSeventeenArgumentSetwindow4PixelWidthAndClearLogFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 10, 20, 300, 4, 12, 16, 3, 4, 0, 1, 1, #000000, 5, 6, 305, 250, 1
            Text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(300, window.textAreaWidthPixels)
        assertEquals(25, window.columns)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(301, window.width)
        assertEquals(245, window.height)
    }

    @Test
    fun positionsClickIndicatorImmediatelyAfterLastCharacterUsingSetwindowPitch() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 10, 20, 10, 4, 12, 16, 3, 4, 0, 0, 1, #000000, 0, 0, 200, 200
            ABC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        val scene = (first as NscripterVmYield.Dialogue).scene
        assertTrue(scene.clickIndicatorVisible)
        assertEquals(55, scene.clickIndicatorX)
        assertEquals(20, scene.clickIndicatorY)
    }

    @Test
    fun typewriterUsesSetwindowAndDefaultspeedAndFirstTapFinishesCurrentLine() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 40, 0, 1, #000000, 0, 0, 300, 200
            A!s5B!sdC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(40, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        vm.completeTimedWait()
        val second = vm.resume()
        assertTrue(second is NscripterVmYield.TimedWait)
        assertEquals(5, (second as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", second.scene.dialogue)

        vm.completeTimedWait()
        val third = vm.resume()
        assertTrue(third is NscripterVmYield.TimedWait)
        assertEquals(20, (third as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("ABC", third.scene.dialogue)

        assertTrue(vm.acceptTap())
        assertEquals("ABC\n", vm.snapshot().dialogue)
        assertFalse(vm.snapshot().isTyping)
        assertTrue(vm.snapshot().clickIndicatorVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun inlineWaitTagIgnoresTapUntilSpecifiedPauseFinishes() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 0, 0, 1, #000000, 0, 0, 300, 200
            A!w 40B@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val pause = vm.resume()
        assertTrue(pause is NscripterVmYield.TimedWait)
        assertEquals(40, (pause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", pause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val afterPause = vm.resume()
        assertTrue(afterPause is NscripterVmYield.Dialogue)
        assertEquals("AB\n", (afterPause as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(afterPause.scene.clickIndicatorVisible)
    }

    @Test
    fun setwindowMinusOneUsesSelectedDefaultTextSpeed() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, -1, 0, 0, #999999, 0, 0, 799, 599
            AB@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(20, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", first.scene.dialogue)
    }

    @Test
    fun backgroundCommandRunsItsDefinedDisplayEffect() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 4, 13, 900
            game
            *start
            bg "scene.jpg", 4
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals("scene.jpg", (frame as NscripterVmYield.Frame).scene.background)
        assertEquals(13, frame.effectType)
        assertEquals(900, frame.effectDurationMillis)
    }

    @Test
    fun textGosubRunsAtScriptClickWaitsAndReturnsToCaller() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertEquals("Hello\n", (beforeMenu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        // A click inside textgosub handles its own wait instead of recursing.
        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun compatibilityDirectivesAreAcceptedAndAudioDefaultsAreForwarded() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            spi "jpgplgin.dll|jpg"
            versionstr "NarcissuRus 1.0"
            cdfadeout 500
            defmp3vol 65
            defsevol 70
            defvoicevol 80
            globalon
            kidokuskip
            killmenu 0
            mode_ext
            mode_wave_demo
            usewheel
            game
            *start
            ready
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().useWheel)
        val volumeActions = vm.takeAudioActions()
        assertEquals(listOf(65, 70, 80), volumeActions.map { it.volumePercent })
        assertEquals(listOf(50, -1, 0), volumeActions.map { it.channel })
    }

    @Test
    fun textButtonWaitAcceptsLinkedTextAndBlankTapAsZero() {
        fun runWithSelection(selection: Int): String {
            val program = NscripterScriptProgram.parse(
                """
                *define
                textgosub *native_menu
                game
                *start
                Open menu@
                textclear
                if %menu_result == 2 goto *selected
                if %menu_result == 0 goto *blank
                wrong-result
                end
                *selected
                selected-second-item
                end
                *blank
                blank-tap
                end
                *native_menu
                textclear
                <1Save> <2Load>
                textbtnwait %menu_result
                texec
                return
                """.trimIndent()
            )
            val vm = NscripterVirtualMachine(program, MemorySaveStore())
            assertTrue(vm.resume() is NscripterVmYield.Dialogue)
            assertTrue(vm.acceptTap()) // enters textgosub from the click-wait
            val wait = vm.resume()
            assertTrue(wait is NscripterVmYield.ButtonWait)
            assertTrue((wait as NscripterVmYield.ButtonWait).textButton)
            assertTrue(wait.scene.textButtonWaitActive)
            assertEquals("Save Load", wait.scene.dialogue)
            assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })
            assertEquals(listOf("Save", "Load"), wait.scene.textButtons.map {
                wait.scene.dialogue.substring(it.start, it.end)
            })

            if (selection == 0) assertTrue(vm.acceptTap()) else vm.acceptButton(selection)
            val result = vm.resume()
            assertTrue(result is NscripterVmYield.Dialogue)
            return (result as NscripterVmYield.Dialogue).scene.dialogue
        }

        assertEquals("selected-second-item", runWithSelection(2))
        assertEquals("blank-tap", runWithSelection(0))
    }

    @Test
    fun textButtonsWorkDuringBtnwaitAndTextbtnoffOnlyDisablesNextBtnwait() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            <1Save> <2Load>
            btnwait %button
            if %button == 2 goto *selected
            not-selected
            end
            *selected
            selected
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.buttonWaitActive)
        assertTrue(wait.scene.textButtonsEnabled)
        assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })

        vm.acceptButton(2)
        val selected = vm.resume()
        assertTrue(selected is NscripterVmYield.Dialogue)
        assertEquals("selected", (selected as NscripterVmYield.Dialogue).scene.dialogue)

        val disabledProgram = NscripterScriptProgram.parse(
            """
            *start
            textbtnoff
            <1Save>
            btnwait %button
            end
            """.trimIndent()
        )
        val disabledVm = NscripterVirtualMachine(disabledProgram, MemorySaveStore())
        val disabledWait = disabledVm.resume()
        assertTrue(disabledWait is NscripterVmYield.ButtonWait)
        assertFalse(disabledWait.scene.textButtonsEnabled)
        assertTrue(disabledVm.acceptTap())
        disabledVm.resume()
        assertTrue(disabledVm.snapshot().textButtonsEnabled)
    }

    @Test
    fun automodeRmenuActionUsesConfiguredAutomaticAdvanceDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            automode_time 250
            rmenu "Auto", automode
            game
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.performMenuAction("automode"))
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.TimedWait)
        assertEquals(250, (wait as NscripterVmYield.TimedWait).milliseconds)
        vm.completeTimedWait()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun windoweraseHidesTextWindowUntilNextTapThenRestoresIt() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.performMenuAction("windowerase"))
        val erased = vm.resume()
        assertTrue(erased is NscripterVmYield.Dialogue)
        assertFalse(erased.scene.textWindowVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun predeclaredImageButtonsDoNotBlockNormalDialogueTap() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            lsp 4, "menu-button.png", 40, 50
            bsp 4
            Hello@
            after-text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertEquals("Hello\\n", (first as NscripterVmYield.Dialogue).scene.dialogue)
        assertEquals(4, first.scene.buttons.single().buttonNumber)
        // Definitions exist before btnwait, but an ordinary text click must still advance.
        assertTrue(vm.acceptTap())
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("after-text", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun btndefChangeClearsPriorButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "first.png"
            btn 1, 10, 20, 30, 40, 0, 0
            btndef "second.png"
            btnwait %button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertEquals("second.png", wait.scene.buttonDefinition)
        assertTrue(wait.scene.buttons.isEmpty())
    }

    @Test
    fun getcursorposReturnsTheNextCharacterInsertionCoordinates() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 18, 20, 4, 12, 16, 0, 2, 0, 0, 0, transparent, 0, 0, 300, 200
            Hello@
            getcursorpos %x, %y
            if %x == 12 goto *check_y
            wrong-x
            end
            *check_y
            if %y == 36 goto *correct
            wrong-y
            end
            *correct
            cursor-correct
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("cursor-correct", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun rmenuIsParsedSeparatelyFromTextGosubAndRgosubRunsOnSystemMenuGesture() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            rmenu "Save", save, "Load", load, "Close text", windowerase
            textgosub *text_callback
            rgosub *right_click_callback
            game
            *start
            Base text@
            after-callback
            end
            *text_callback
            textclear
            text-routine@
            return
            *right_click_callback
            textclear
            right-click-routine@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertTrue(vm.hasRightClickGosub())
        assertTrue(vm.hasRightClickMenu())
        assertEquals(listOf("save", "load", "windowerase"), vm.snapshot().menu.map { it.action })

        assertTrue(vm.invokeRightClickGosub())
        val rightClick = vm.resume()
        assertTrue(rightClick is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine\n", (rightClick as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(vm.acceptTap()) // finish the right-click callback's own click wait
        val returnedToCallerWait = vm.resume()
        assertTrue(returnedToCallerWait is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine", (returnedToCallerWait as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap()) // the original caller wait is restored
        val afterRightClick = vm.resume()
        assertTrue(afterRightClick is NscripterVmYield.Dialogue)
        assertEquals("after-callback", (afterRightClick as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun standardBtndefBtnCreatesImageHotspotAndBtnwaitReturnsButtonNumber() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            btndef "menu-buttons.png"
            game
            *start
            btn 7, 20, 30, 100, 44, 0, 88
            btnwait %pressed
            if %pressed == 7 goto *clicked
            wrong-button
            end
            *clicked
            correct-button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        val button = wait.scene.buttons.single()
        assertEquals(7, button.buttonNumber)
        assertEquals(20, button.x)
        assertEquals(30, button.y)
        assertEquals(100, button.width)
        assertEquals(44, button.height)
        assertEquals("menu-buttons.png", button.buttonImage)
        assertEquals(0, button.sourceX)
        assertEquals(88, button.sourceY)

        vm.acceptButton(7)
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("correct-button", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun printUsesConfiguredEffectTypeAndDuration() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 2, 10, 750
            game
            *start
            bg "scene.jpg", 1
            print 2
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals(10, (frame as NscripterVmYield.Frame).effectType)
        assertEquals(750, frame.effectDurationMillis)
        assertEquals("scene.jpg", frame.scene.background)
    }

    @Test
    fun textgosubInvokesNativeMenuRoutineAndReturnsToInterruptedScript() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            menusetwindow 18, 22, 1, 3, 0, 1, #222222
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertEquals(18, vm.snapshot().menuWindowStyle.fontSizeX)
        assertEquals("#222222", vm.snapshot().menuWindowStyle.color)

        assertTrue(vm.invokeTextGosub())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun hexColorSetwindowDoesNotCreateBackdropSurface() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 8, 16, 20, 4, 26, 26, 0, 2, 0, 1, 1, #999999, 0, 0, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertFalse(vm.snapshot().textWindow.isWindow)
    }

    @Test
    fun supportsFourteenArgumentImageBackdropSetwindow() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 24, 20, 4, 26, 26, 0, 2, 0, 1, 1, "window.png", 5, 6
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals("window.png", window.backgroundImage)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(640, window.width)
        assertEquals(480, window.height)
        assertTrue(window.isWindow)
    }

    @Test
    fun tapDuringTypewriterCompletesCharactersButPreservesFollowingInlineWait() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 50, 0, 0, transparent, 0, 0, 300, 200
            AB!w 35!s0C@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        assertTrue(vm.acceptTap())
        val mandatoryPause = vm.resume()
        assertTrue(mandatoryPause is NscripterVmYield.TimedWait)
        assertEquals(35, (mandatoryPause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", mandatoryPause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val finish = vm.resume()
        assertTrue(finish is NscripterVmYield.Dialogue)
        assertEquals("ABC\n", (finish as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(finish.scene.clickIndicatorVisible)
    }


    @Test
    fun supportsNarcissuSeventeenArgumentSetwindowBackdropVisibilityFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #999999, 0, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#999999", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }


}
}text, 1
            erasetextbtn
            textexbtn 1
            getcursorpos %x, %y
            getcursorpos2 %x, %y
            locate 0, 0
            br
            automode_time 250
            game
            *start
            bg "bg.jpg", 1
            lsp 1, "sprite.png", 0, 0, :c
            lsph 2, "hidden.png", 2, 2, :a
            csp 1
            print
            windowback
            windoweffect 10, 200
            effect 2, 10, 500
            defaultspeed 50, 20, 0
            menusetwindow 20, 22, 1, 2, 0, 1, #222222
            textgosub *yes
            setwindow 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, "#ffffff", 0, 320, 639, 479
            setwindow3 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479
            setwindow4 16, 16, 500, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479, 0
            clickstr "。!?", 2
            selectcolor "#ffff00", "#ffffff"
            btn 1, "OK", 10, 10, 100, 40
            spbtn 2, 3
            exbtn 2, 3, "P2"
            exbtn_d "C2"
            btnwait %0
            textbtnwait %1
            csel "Yes", *yes, "No", *no
            rmenu "Save", save, "Load", load
            dwave 0, "a.wav"
            dwaveloop 1, "b.mp3"
            dwavestop 1
            stop
            numalias zero, 0
            intlimit %0, 0, 5
            add %0, 1
            if %0 > 0 goto *yes
            for %1 = 1 to 2
            next
            goto *yes
            gosub *yes
            return
            wait 10
            caption "title"
            game
            end
            nsa
            savefileexist %2, 0
            savenumber 8
            saveon
            savetime 0, %3, %4, %5, %6
            btndef "～"
            erasetextwindow 1
            mov 0, 99
            jumpb
            jumpf
            mp3loop "music.mp3"
            mp3 "once.mp3"
            bgm "bgm.mp3"
            textshow
            texthide
            vsp 2, 1
            textclear
            repaint
            click
            *yes
            end
            *no
            end
        """.trimIndent()
        val program = NscripterScriptProgram.parse(source)
        val recognized = program.instructions.map { it.command }.toSet()
        assertTrue(NscripterScriptProgram.supportedCommands.all { it in recognized })
        assertTrue(program.instructions.none { it.command == "text" })
    }

    @Test
    fun mapsAllSeventeenSetwindow4ArgumentsToThe800By600Canvas() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 24, 340, 624, 4, 26, 28, 1, 2, 18, 1, 1, #181818, 0, 315, 799, 599, 0
            positioned text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val initial = vm.resume()
        assertTrue(initial is NscripterVmYield.TimedWait)
        assertEquals(18, vm.snapshot().textWindow.speed)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(24, window.textX)
        assertEquals(340, window.textY)
        assertEquals(24, window.columns)
        assertEquals(624, window.textAreaWidthPixels)
        assertEquals(4, window.lines)
        assertEquals(26, window.fontSizeX)
        assertEquals(28, window.fontSizeY)
        assertEquals(1, window.pitchX)
        assertEquals(2, window.pitchY)
        assertEquals(18, window.speed)
        assertTrue(window.bold)
        assertTrue(window.shadow)
        assertFalse(window.isWindow)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun rendersAllSevenCselChoicesInsideTheExistingTextWindow() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            selectcolor #FFFF00, #D0D0D0
            game
            *start
            О разделе игры
            csel "О начальной концепции", *concept, "О разработке", *development, "О персонажах", *characters, "О музыке", *music, "О переводе", *translation, "Благодарности", *thanks, "Назад", *back
            *concept
            selected
            end
            *development
            end
            *characters
            end
            *music
            end
            *translation
            end
            *thanks
            end
            *back
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val intro = vm.resume()
        assertTrue(intro is NscripterVmYield.Dialogue)
        vm.acceptTap()
        val selection = vm.resume()
        assertTrue(selection is NscripterVmYield.ChoiceWait)
        val scene = vm.snapshot()
        assertEquals(7, scene.choices.size)
        assertEquals("О разделе игры", scene.dialogue.trim())
        assertEquals("#FFFF00", scene.selectMouseOverColor)
        assertEquals("#D0D0D0", scene.selectMouseOffColor)
        assertEquals("О начальной концепции", scene.choices.first().label)
        assertEquals("Назад", scene.choices.last().label)
    }

    @Test
    fun preservesAtSlashUnderscoreAndBackslashTextWaitSemantics() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            clickstr "!", 1
            game
            *start
            Первый блок@
            Благодарим вас_!/
            "Narcissu" — продолжение текста\
            Новая страница
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val paused = vm.resume()
        assertTrue(paused is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\n", (paused as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(paused.scene.clickIndicatorVisible)

        vm.acceptTap()
        val page = vm.resume()
        assertTrue(page is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\nБлагодарим вас!\"Narcissu\" — продолжение текста\n", (page as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(page.scene.clickIndicatorVisible)

        vm.acceptTap()
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("Новая страница", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun keepsAlphaZeroSetwindowBackdropTransparentAndUsesActualWindowBounds() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #00000000, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#00000000", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun supportsSeventeenArgumentSetwindow4PixelWidthAndClearLogFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 10, 20, 300, 4, 12, 16, 3, 4, 0, 1, 1, #000000, 5, 6, 305, 250, 1
            Text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(300, window.textAreaWidthPixels)
        assertEquals(25, window.columns)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(301, window.width)
        assertEquals(245, window.height)
    }

    @Test
    fun positionsClickIndicatorImmediatelyAfterLastCharacterUsingSetwindowPitch() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 10, 20, 10, 4, 12, 16, 3, 4, 0, 0, 1, #000000, 0, 0, 200, 200
            ABC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        val scene = (first as NscripterVmYield.Dialogue).scene
        assertTrue(scene.clickIndicatorVisible)
        assertEquals(55, scene.clickIndicatorX)
        assertEquals(20, scene.clickIndicatorY)
    }

    @Test
    fun typewriterUsesSetwindowAndDefaultspeedAndFirstTapFinishesCurrentLine() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 40, 0, 1, #000000, 0, 0, 300, 200
            A!s5B!sdC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(40, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        vm.completeTimedWait()
        val second = vm.resume()
        assertTrue(second is NscripterVmYield.TimedWait)
        assertEquals(5, (second as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", second.scene.dialogue)

        vm.completeTimedWait()
        val third = vm.resume()
        assertTrue(third is NscripterVmYield.TimedWait)
        assertEquals(20, (third as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("ABC", third.scene.dialogue)

        assertTrue(vm.acceptTap())
        assertEquals("ABC\n", vm.snapshot().dialogue)
        assertFalse(vm.snapshot().isTyping)
        assertTrue(vm.snapshot().clickIndicatorVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun inlineWaitTagIgnoresTapUntilSpecifiedPauseFinishes() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 0, 0, 1, #000000, 0, 0, 300, 200
            A!w 40B@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val pause = vm.resume()
        assertTrue(pause is NscripterVmYield.TimedWait)
        assertEquals(40, (pause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", pause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val afterPause = vm.resume()
        assertTrue(afterPause is NscripterVmYield.Dialogue)
        assertEquals("AB\n", (afterPause as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(afterPause.scene.clickIndicatorVisible)
    }

    @Test
    fun setwindowMinusOneUsesSelectedDefaultTextSpeed() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, -1, 0, 0, #999999, 0, 0, 799, 599
            AB@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(20, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", first.scene.dialogue)
    }

    @Test
    fun backgroundCommandRunsItsDefinedDisplayEffect() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 4, 13, 900
            game
            *start
            bg "scene.jpg", 4
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals("scene.jpg", (frame as NscripterVmYield.Frame).scene.background)
        assertEquals(13, frame.effectType)
        assertEquals(900, frame.effectDurationMillis)
    }

    @Test
    fun textGosubRunsAtScriptClickWaitsAndReturnsToCaller() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertEquals("Hello\n", (beforeMenu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        // A click inside textgosub handles its own wait instead of recursing.
        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun compatibilityDirectivesAreAcceptedAndAudioDefaultsAreForwarded() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            spi "jpgplgin.dll|jpg"
            versionstr "NarcissuRus 1.0"
            cdfadeout 500
            defmp3vol 65
            defsevol 70
            defvoicevol 80
            globalon
            kidokuskip
            killmenu 0
            mode_ext
            mode_wave_demo
            usewheel
            game
            *start
            ready
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().useWheel)
        val volumeActions = vm.takeAudioActions()
        assertEquals(listOf(65, 70, 80), volumeActions.map { it.volumePercent })
        assertEquals(listOf(50, -1, 0), volumeActions.map { it.channel })
    }

    @Test
    fun textButtonWaitAcceptsLinkedTextAndBlankTapAsZero() {
        fun runWithSelection(selection: Int): String {
            val program = NscripterScriptProgram.parse(
                """
                *define
                textgosub *native_menu
                game
                *start
                Open menu@
                textclear
                if %menu_result == 2 goto *selected
                if %menu_result == 0 goto *blank
                wrong-result
                end
                *selected
                selected-second-item
                end
                *blank
                blank-tap
                end
                *native_menu
                textclear
                <1Save> <2Load>
                textbtnwait %menu_result
                texec
                return
                """.trimIndent()
            )
            val vm = NscripterVirtualMachine(program, MemorySaveStore())
            assertTrue(vm.resume() is NscripterVmYield.Dialogue)
            assertTrue(vm.acceptTap()) // enters textgosub from the click-wait
            val wait = vm.resume()
            assertTrue(wait is NscripterVmYield.ButtonWait)
            assertTrue((wait as NscripterVmYield.ButtonWait).textButton)
            assertTrue(wait.scene.textButtonWaitActive)
            assertEquals("Save Load", wait.scene.dialogue)
            assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })
            assertEquals(listOf("Save", "Load"), wait.scene.textButtons.map {
                wait.scene.dialogue.substring(it.start, it.end)
            })

            if (selection == 0) assertTrue(vm.acceptTap()) else vm.acceptButton(selection)
            val result = vm.resume()
            assertTrue(result is NscripterVmYield.Dialogue)
            return (result as NscripterVmYield.Dialogue).scene.dialogue
        }

        assertEquals("selected-second-item", runWithSelection(2))
        assertEquals("blank-tap", runWithSelection(0))
    }

    @Test
    fun textButtonsWorkDuringBtnwaitAndTextbtnoffOnlyDisablesNextBtnwait() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            <1Save> <2Load>
            btnwait %button
            if %button == 2 goto *selected
            not-selected
            end
            *selected
            selected
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.buttonWaitActive)
        assertTrue(wait.scene.textButtonsEnabled)
        assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })

        vm.acceptButton(2)
        val selected = vm.resume()
        assertTrue(selected is NscripterVmYield.Dialogue)
        assertEquals("selected", (selected as NscripterVmYield.Dialogue).scene.dialogue)

        val disabledProgram = NscripterScriptProgram.parse(
            """
            *start
            textbtnoff
            <1Save>
            btnwait %button
            end
            """.trimIndent()
        )
        val disabledVm = NscripterVirtualMachine(disabledProgram, MemorySaveStore())
        val disabledWait = disabledVm.resume()
        assertTrue(disabledWait is NscripterVmYield.ButtonWait)
        assertFalse(disabledWait.scene.textButtonsEnabled)
        assertTrue(disabledVm.acceptTap())
        disabledVm.resume()
        assertTrue(disabledVm.snapshot().textButtonsEnabled)
    }

    @Test
    fun textbtnwaitSelectionKeepsImageButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "menu-buttons.png"
            btn 7, 20, 30, 100, 44, 0, 0
            <1Save>
            textbtnwait %pressed
            after-selection
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.textButtonWaitActive)
        assertEquals(1, wait.scene.buttons.size)
        vm.acceptButton(1)
        assertEquals(1, vm.snapshot().buttons.size)
        assertFalse(vm.snapshot().textButtonWaitActive)
    }

    @Test
    fun ordinaryWaitCanBeResumedWithoutLosingItsDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            wait 275
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(275, (first as NscripterVmYield.TimedWait).milliseconds)
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.TimedWait)
        assertEquals(275, (resumed as NscripterVmYield.TimedWait).milliseconds)
        vm.completeTimedWait()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun automodeRmenuActionUsesConfiguredAutomaticAdvanceDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            automode_time 250
            rmenu "Auto", automode
            game
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.performMenuAction("automode"))
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.TimedWait)
        assertEquals(250, (wait as NscripterVmYield.TimedWait).milliseconds)
        vm.completeTimedWait()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun windoweraseHidesTextWindowUntilNextTapThenRestoresIt() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.performMenuAction("windowerase"))
        val erased = vm.resume()
        assertTrue(erased is NscripterVmYield.Dialogue)
        assertFalse(erased.scene.textWindowVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun predeclaredImageButtonsDoNotBlockNormalDialogueTap() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            lsp 4, "menu-button.png", 40, 50
            bsp 4
            Hello@
            after-text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertEquals("Hello\\n", (first as NscripterVmYield.Dialogue).scene.dialogue)
        assertEquals(4, first.scene.buttons.single().buttonNumber)
        // Definitions exist before btnwait, but an ordinary text click must still advance.
        assertTrue(vm.acceptTap())
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("after-text", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun btndefChangeClearsPriorButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "first.png"
            btn 1, 10, 20, 30, 40, 0, 0
            btndef "second.png"
            btnwait %button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertEquals("second.png", wait.scene.buttonDefinition)
        assertTrue(wait.scene.buttons.isEmpty())
    }

    @Test
    fun getcursorposReturnsTheNextCharacterInsertionCoordinates() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 18, 20, 4, 12, 16, 0, 2, 0, 0, 0, transparent, 0, 0, 300, 200
            Hello@
            getcursorpos %x, %y
            if %x == 12 goto *check_y
            wrong-x
            end
            *check_y
            if %y == 36 goto *correct
            wrong-y
            end
            *correct
            cursor-correct
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("cursor-correct", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun rmenuIsParsedSeparatelyFromTextGosubAndRgosubRunsOnSystemMenuGesture() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            rmenu "Save", save, "Load", load, "Close text", windowerase
            textgosub *text_callback
            rgosub *right_click_callback
            game
            *start
            Base text@
            after-callback
            end
            *text_callback
            textclear
            text-routine@
            return
            *right_click_callback
            textclear
            right-click-routine@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertTrue(vm.hasRightClickGosub())
        assertTrue(vm.hasRightClickMenu())
        assertEquals(listOf("save", "load", "windowerase"), vm.snapshot().menu.map { it.action })

        assertTrue(vm.invokeRightClickGosub())
        val rightClick = vm.resume()
        assertTrue(rightClick is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine\n", (rightClick as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(vm.acceptTap()) // finish the right-click callback's own click wait
        val returnedToCallerWait = vm.resume()
        assertTrue(returnedToCallerWait is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine", (returnedToCallerWait as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap()) // the original caller wait is restored
        val afterRightClick = vm.resume()
        assertTrue(afterRightClick is NscripterVmYield.Dialogue)
        assertEquals("after-callback", (afterRightClick as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun standardBtndefBtnCreatesImageHotspotAndBtnwaitReturnsButtonNumber() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            btndef "menu-buttons.png"
            game
            *start
            btn 7, 20, 30, 100, 44, 0, 88
            btnwait %pressed
            if %pressed == 7 goto *clicked
            wrong-button
            end
            *clicked
            correct-button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        val button = wait.scene.buttons.single()
        assertEquals(7, button.buttonNumber)
        assertEquals(20, button.x)
        assertEquals(30, button.y)
        assertEquals(100, button.width)
        assertEquals(44, button.height)
        assertEquals("menu-buttons.png", button.buttonImage)
        assertEquals(0, button.sourceX)
        assertEquals(88, button.sourceY)

        vm.acceptButton(7)
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("correct-button", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun printUsesConfiguredEffectTypeAndDuration() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 2, 10, 750
            game
            *start
            bg "scene.jpg", 1
            print 2
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals(10, (frame as NscripterVmYield.Frame).effectType)
        assertEquals(750, frame.effectDurationMillis)
        assertEquals("scene.jpg", frame.scene.background)
    }

    @Test
    fun textgosubInvokesNativeMenuRoutineAndReturnsToInterruptedScript() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            menusetwindow 18, 22, 1, 3, 0, 1, #222222
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertEquals(18, vm.snapshot().menuWindowStyle.fontSizeX)
        assertEquals("#222222", vm.snapshot().menuWindowStyle.color)

        assertTrue(vm.invokeTextGosub())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun hexColorSetwindowDoesNotCreateBackdropSurface() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 8, 16, 20, 4, 26, 26, 0, 2, 0, 1, 1, #999999, 0, 0, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertFalse(vm.snapshot().textWindow.isWindow)
    }

    @Test
    fun supportsFourteenArgumentImageBackdropSetwindow() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 24, 20, 4, 26, 26, 0, 2, 0, 1, 1, "window.png", 5, 6
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals("window.png", window.backgroundImage)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(640, window.width)
        assertEquals(480, window.height)
        assertTrue(window.isWindow)
    }

    @Test
    fun tapDuringTypewriterCompletesCharactersButPreservesFollowingInlineWait() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 50, 0, 0, transparent, 0, 0, 300, 200
            AB!w 35!s0C@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        assertTrue(vm.acceptTap())
        val mandatoryPause = vm.resume()
        assertTrue(mandatoryPause is NscripterVmYield.TimedWait)
        assertEquals(35, (mandatoryPause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", mandatoryPause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val finish = vm.resume()
        assertTrue(finish is NscripterVmYield.Dialogue)
        assertEquals("ABC\n", (finish as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(finish.scene.clickIndicatorVisible)
    }


    @Test
    fun supportsNarcissuSeventeenArgumentSetwindowBackdropVisibilityFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #999999, 0, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#999999", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }


}
}text, 1
            erasetextbtn
            textexbtn 1
            getcursorpos %x, %y
            getcursorpos2 %x, %y
            locate 0, 0
            br
            automode_time 250
            game
            *start
            bg "bg.jpg", 1
            lsp 1, "sprite.png", 0, 0, :c
            lsph 2, "hidden.png", 2, 2, :a
            csp 1
            print
            windowback
            windoweffect 10, 200
            effect 2, 10, 500
            defaultspeed 50, 20, 0
            menusetwindow 20, 22, 1, 2, 0, 1, #222222
            textgosub *yes
            setwindow 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, "#ffffff", 0, 320, 639, 479
            setwindow3 16, 16, 20, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479
            setwindow4 16, 16, 500, 4, 26, 26, 0, 0, 0, 0, 0, #ffffff, 0, 320, 639, 479, 0
            clickstr "。!?", 2
            selectcolor "#ffff00", "#ffffff"
            btn 1, "OK", 10, 10, 100, 40
            spbtn 2, 3
            exbtn 2, 3, "P2"
            exbtn_d "C2"
            btnwait %0
            textbtnwait %1
            csel "Yes", *yes, "No", *no
            rmenu "Save", save, "Load", load
            dwave 0, "a.wav"
            dwaveloop 1, "b.mp3"
            dwavestop 1
            stop
            numalias zero, 0
            intlimit %0, 0, 5
            add %0, 1
            if %0 > 0 goto *yes
            for %1 = 1 to 2
            next
            goto *yes
            gosub *yes
            return
            wait 10
            caption "title"
            game
            end
            nsa
            savefileexist %2, 0
            savenumber 8
            saveon
            savetime 0, %3, %4, %5, %6
            btndef "～"
            erasetextwindow 1
            mov 0, 99
            jumpb
            jumpf
            mp3loop "music.mp3"
            mp3 "once.mp3"
            bgm "bgm.mp3"
            textshow
            texthide
            vsp 2, 1
            textclear
            repaint
            click
            *yes
            end
            *no
            end
        """.trimIndent()
        val program = NscripterScriptProgram.parse(source)
        val recognized = program.instructions.map { it.command }.toSet()
        assertTrue(NscripterScriptProgram.supportedCommands.all { it in recognized })
        assertTrue(program.instructions.none { it.command == "text" })
    }

    @Test
    fun mapsAllSeventeenSetwindow4ArgumentsToThe800By600Canvas() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 24, 340, 624, 4, 26, 28, 1, 2, 18, 1, 1, #181818, 0, 315, 799, 599, 0
            positioned text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val initial = vm.resume()
        assertTrue(initial is NscripterVmYield.TimedWait)
        assertEquals(18, vm.snapshot().textWindow.speed)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(24, window.textX)
        assertEquals(340, window.textY)
        assertEquals(24, window.columns)
        assertEquals(624, window.textAreaWidthPixels)
        assertEquals(4, window.lines)
        assertEquals(26, window.fontSizeX)
        assertEquals(28, window.fontSizeY)
        assertEquals(1, window.pitchX)
        assertEquals(2, window.pitchY)
        assertEquals(18, window.speed)
        assertTrue(window.bold)
        assertTrue(window.shadow)
        assertFalse(window.isWindow)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun rendersAllSevenCselChoicesInsideTheExistingTextWindow() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            selectcolor #FFFF00, #D0D0D0
            game
            *start
            О разделе игры
            csel "О начальной концепции", *concept, "О разработке", *development, "О персонажах", *characters, "О музыке", *music, "О переводе", *translation, "Благодарности", *thanks, "Назад", *back
            *concept
            selected
            end
            *development
            end
            *characters
            end
            *music
            end
            *translation
            end
            *thanks
            end
            *back
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val intro = vm.resume()
        assertTrue(intro is NscripterVmYield.Dialogue)
        vm.acceptTap()
        val selection = vm.resume()
        assertTrue(selection is NscripterVmYield.ChoiceWait)
        val scene = vm.snapshot()
        assertEquals(7, scene.choices.size)
        assertEquals("О разделе игры", scene.dialogue.trim())
        assertEquals("#FFFF00", scene.selectMouseOverColor)
        assertEquals("#D0D0D0", scene.selectMouseOffColor)
        assertEquals("О начальной концепции", scene.choices.first().label)
        assertEquals("Назад", scene.choices.last().label)
    }

    @Test
    fun preservesAtSlashUnderscoreAndBackslashTextWaitSemantics() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            clickstr "!", 1
            game
            *start
            Первый блок@
            Благодарим вас_!/
            "Narcissu" — продолжение текста\
            Новая страница
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val paused = vm.resume()
        assertTrue(paused is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\n", (paused as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(paused.scene.clickIndicatorVisible)

        vm.acceptTap()
        val page = vm.resume()
        assertTrue(page is NscripterVmYield.Dialogue)
        assertEquals("Первый блок\nБлагодарим вас!\"Narcissu\" — продолжение текста\n", (page as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(page.scene.clickIndicatorVisible)

        vm.acceptTap()
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("Новая страница", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun keepsAlphaZeroSetwindowBackdropTransparentAndUsesActualWindowBounds() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #00000000, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#00000000", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }

    @Test
    fun supportsSeventeenArgumentSetwindow4PixelWidthAndClearLogFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow4 10, 20, 300, 4, 12, 16, 3, 4, 0, 1, 1, #000000, 5, 6, 305, 250, 1
            Text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals(300, window.textAreaWidthPixels)
        assertEquals(25, window.columns)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(301, window.width)
        assertEquals(245, window.height)
    }

    @Test
    fun positionsClickIndicatorImmediatelyAfterLastCharacterUsingSetwindowPitch() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 10, 20, 10, 4, 12, 16, 3, 4, 0, 0, 1, #000000, 0, 0, 200, 200
            ABC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        val scene = (first as NscripterVmYield.Dialogue).scene
        assertTrue(scene.clickIndicatorVisible)
        assertEquals(55, scene.clickIndicatorX)
        assertEquals(20, scene.clickIndicatorY)
    }

    @Test
    fun typewriterUsesSetwindowAndDefaultspeedAndFirstTapFinishesCurrentLine() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 40, 0, 1, #000000, 0, 0, 300, 200
            A!s5B!sdC@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(40, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        vm.completeTimedWait()
        val second = vm.resume()
        assertTrue(second is NscripterVmYield.TimedWait)
        assertEquals(5, (second as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", second.scene.dialogue)

        vm.completeTimedWait()
        val third = vm.resume()
        assertTrue(third is NscripterVmYield.TimedWait)
        assertEquals(20, (third as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("ABC", third.scene.dialogue)

        assertTrue(vm.acceptTap())
        assertEquals("ABC\n", vm.snapshot().dialogue)
        assertFalse(vm.snapshot().isTyping)
        assertTrue(vm.snapshot().clickIndicatorVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun inlineWaitTagIgnoresTapUntilSpecifiedPauseFinishes() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 0, 0, 1, #000000, 0, 0, 300, 200
            A!w 40B@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val pause = vm.resume()
        assertTrue(pause is NscripterVmYield.TimedWait)
        assertEquals(40, (pause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", pause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val afterPause = vm.resume()
        assertTrue(afterPause is NscripterVmYield.Dialogue)
        assertEquals("AB\n", (afterPause as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(afterPause.scene.clickIndicatorVisible)
    }

    @Test
    fun setwindowMinusOneUsesSelectedDefaultTextSpeed() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, -1, 0, 0, #999999, 0, 0, 799, 599
            AB@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals(20, (first as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("A", first.scene.dialogue)
    }

    @Test
    fun backgroundCommandRunsItsDefinedDisplayEffect() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 4, 13, 900
            game
            *start
            bg "scene.jpg", 4
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals("scene.jpg", (frame as NscripterVmYield.Frame).scene.background)
        assertEquals(13, frame.effectType)
        assertEquals(900, frame.effectDurationMillis)
    }

    @Test
    fun textGosubRunsAtScriptClickWaitsAndReturnsToCaller() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertEquals("Hello\n", (beforeMenu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        // A click inside textgosub handles its own wait instead of recursing.
        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun compatibilityDirectivesAreAcceptedAndAudioDefaultsAreForwarded() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            spi "jpgplgin.dll|jpg"
            versionstr "NarcissuRus 1.0"
            cdfadeout 500
            defmp3vol 65
            defsevol 70
            defvoicevol 80
            globalon
            kidokuskip
            killmenu 0
            mode_ext
            mode_wave_demo
            usewheel
            game
            *start
            ready
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().useWheel)
        val volumeActions = vm.takeAudioActions()
        assertEquals(listOf(65, 70, 80), volumeActions.map { it.volumePercent })
        assertEquals(listOf(50, -1, 0), volumeActions.map { it.channel })
    }

    @Test
    fun textButtonWaitAcceptsLinkedTextAndBlankTapAsZero() {
        fun runWithSelection(selection: Int): String {
            val program = NscripterScriptProgram.parse(
                """
                *define
                textgosub *native_menu
                game
                *start
                Open menu@
                textclear
                if %menu_result == 2 goto *selected
                if %menu_result == 0 goto *blank
                wrong-result
                end
                *selected
                selected-second-item
                end
                *blank
                blank-tap
                end
                *native_menu
                textclear
                <1Save> <2Load>
                textbtnwait %menu_result
                texec
                return
                """.trimIndent()
            )
            val vm = NscripterVirtualMachine(program, MemorySaveStore())
            assertTrue(vm.resume() is NscripterVmYield.Dialogue)
            assertTrue(vm.acceptTap()) // enters textgosub from the click-wait
            val wait = vm.resume()
            assertTrue(wait is NscripterVmYield.ButtonWait)
            assertTrue((wait as NscripterVmYield.ButtonWait).textButton)
            assertTrue(wait.scene.textButtonWaitActive)
            assertEquals("Save Load", wait.scene.dialogue)
            assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })
            assertEquals(listOf("Save", "Load"), wait.scene.textButtons.map {
                wait.scene.dialogue.substring(it.start, it.end)
            })

            if (selection == 0) assertTrue(vm.acceptTap()) else vm.acceptButton(selection)
            val result = vm.resume()
            assertTrue(result is NscripterVmYield.Dialogue)
            return (result as NscripterVmYield.Dialogue).scene.dialogue
        }

        assertEquals("selected-second-item", runWithSelection(2))
        assertEquals("blank-tap", runWithSelection(0))
    }

    @Test
    fun textButtonsWorkDuringBtnwaitAndTextbtnoffOnlyDisablesNextBtnwait() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            <1Save> <2Load>
            btnwait %button
            if %button == 2 goto *selected
            not-selected
            end
            *selected
            selected
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertTrue(wait.scene.buttonWaitActive)
        assertTrue(wait.scene.textButtonsEnabled)
        assertEquals(listOf(1, 2), wait.scene.textButtons.map { it.number })

        vm.acceptButton(2)
        val selected = vm.resume()
        assertTrue(selected is NscripterVmYield.Dialogue)
        assertEquals("selected", (selected as NscripterVmYield.Dialogue).scene.dialogue)

        val disabledProgram = NscripterScriptProgram.parse(
            """
            *start
            textbtnoff
            <1Save>
            btnwait %button
            end
            """.trimIndent()
        )
        val disabledVm = NscripterVirtualMachine(disabledProgram, MemorySaveStore())
        val disabledWait = disabledVm.resume()
        assertTrue(disabledWait is NscripterVmYield.ButtonWait)
        assertFalse(disabledWait.scene.textButtonsEnabled)
        assertTrue(disabledVm.acceptTap())
        disabledVm.resume()
        assertTrue(disabledVm.snapshot().textButtonsEnabled)
    }

    @Test
    fun automodeRmenuActionUsesConfiguredAutomaticAdvanceDelay() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            automode_time 250
            rmenu "Auto", automode
            game
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.performMenuAction("automode"))
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.TimedWait)
        assertEquals(250, (wait as NscripterVmYield.TimedWait).milliseconds)
        vm.completeTimedWait()
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun windoweraseHidesTextWindowUntilNextTapThenRestoresIt() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            Hello@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.performMenuAction("windowerase"))
        val erased = vm.resume()
        assertTrue(erased is NscripterVmYield.Dialogue)
        assertFalse(erased.scene.textWindowVisible)
        assertTrue(vm.acceptTap())
        assertTrue(vm.snapshot().textWindowVisible)
        assertTrue(vm.resume() is NscripterVmYield.Finished)
    }

    @Test
    fun predeclaredImageButtonsDoNotBlockNormalDialogueTap() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            lsp 4, "menu-button.png", 40, 50
            bsp 4
            Hello@
            after-text
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertEquals("Hello\\n", (first as NscripterVmYield.Dialogue).scene.dialogue)
        assertEquals(4, first.scene.buttons.single().buttonNumber)
        // Definitions exist before btnwait, but an ordinary text click must still advance.
        assertTrue(vm.acceptTap())
        val next = vm.resume()
        assertTrue(next is NscripterVmYield.Dialogue)
        assertEquals("after-text", (next as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun btndefChangeClearsPriorButtonDefinitions() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            btndef "first.png"
            btn 1, 10, 20, 30, 40, 0, 0
            btndef "second.png"
            btnwait %button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        assertEquals("second.png", wait.scene.buttonDefinition)
        assertTrue(wait.scene.buttons.isEmpty())
    }

    @Test
    fun getcursorposReturnsTheNextCharacterInsertionCoordinates() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 18, 20, 4, 12, 16, 0, 2, 0, 0, 0, transparent, 0, 0, 300, 200
            Hello@
            getcursorpos %x, %y
            if %x == 12 goto *check_y
            wrong-x
            end
            *check_y
            if %y == 36 goto *correct
            wrong-y
            end
            *correct
            cursor-correct
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertTrue(vm.acceptTap())
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("cursor-correct", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun rmenuIsParsedSeparatelyFromTextGosubAndRgosubRunsOnSystemMenuGesture() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            rmenu "Save", save, "Load", load, "Close text", windowerase
            textgosub *text_callback
            rgosub *right_click_callback
            game
            *start
            Base text@
            after-callback
            end
            *text_callback
            textclear
            text-routine@
            return
            *right_click_callback
            textclear
            right-click-routine@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertTrue(vm.hasRightClickGosub())
        assertTrue(vm.hasRightClickMenu())
        assertEquals(listOf("save", "load", "windowerase"), vm.snapshot().menu.map { it.action })

        assertTrue(vm.invokeRightClickGosub())
        val rightClick = vm.resume()
        assertTrue(rightClick is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine\n", (rightClick as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(vm.acceptTap()) // finish the right-click callback's own click wait
        val returnedToCallerWait = vm.resume()
        assertTrue(returnedToCallerWait is NscripterVmYield.Dialogue)
        assertEquals("right-click-routine", (returnedToCallerWait as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap()) // the original caller wait is restored
        val afterRightClick = vm.resume()
        assertTrue(afterRightClick is NscripterVmYield.Dialogue)
        assertEquals("after-callback", (afterRightClick as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun standardBtndefBtnCreatesImageHotspotAndBtnwaitReturnsButtonNumber() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            btndef "menu-buttons.png"
            game
            *start
            btn 7, 20, 30, 100, 44, 0, 88
            btnwait %pressed
            if %pressed == 7 goto *clicked
            wrong-button
            end
            *clicked
            correct-button
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val wait = vm.resume()
        assertTrue(wait is NscripterVmYield.ButtonWait)
        val button = wait.scene.buttons.single()
        assertEquals(7, button.buttonNumber)
        assertEquals(20, button.x)
        assertEquals(30, button.y)
        assertEquals(100, button.width)
        assertEquals(44, button.height)
        assertEquals("menu-buttons.png", button.buttonImage)
        assertEquals(0, button.sourceX)
        assertEquals(88, button.sourceY)

        vm.acceptButton(7)
        val result = vm.resume()
        assertTrue(result is NscripterVmYield.Dialogue)
        assertEquals("correct-button", (result as NscripterVmYield.Dialogue).scene.dialogue)
    }

    @Test
    fun printUsesConfiguredEffectTypeAndDuration() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            effect 2, 10, 750
            game
            *start
            bg "scene.jpg", 1
            print 2
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val frame = vm.resume()
        assertTrue(frame is NscripterVmYield.Frame)
        assertEquals(10, (frame as NscripterVmYield.Frame).effectType)
        assertEquals(750, frame.effectDurationMillis)
        assertEquals("scene.jpg", frame.scene.background)
    }

    @Test
    fun textgosubInvokesNativeMenuRoutineAndReturnsToInterruptedScript() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            textgosub *native_menu
            menusetwindow 18, 22, 1, 3, 0, 1, #222222
            game
            *start
            Hello@
            textclear
            after-menu
            end
            *native_menu
            textclear
            Native menu@
            return
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val beforeMenu = vm.resume()
        assertTrue(beforeMenu is NscripterVmYield.Dialogue)
        assertTrue(vm.hasTextGosub())
        assertEquals(18, vm.snapshot().menuWindowStyle.fontSizeX)
        assertEquals("#222222", vm.snapshot().menuWindowStyle.color)

        assertTrue(vm.invokeTextGosub())
        val menu = vm.resume()
        assertTrue(menu is NscripterVmYield.Dialogue)
        assertEquals("Native menu\n", (menu as NscripterVmYield.Dialogue).scene.dialogue)

        assertTrue(vm.acceptTap())
        val resumed = vm.resume()
        assertTrue(resumed is NscripterVmYield.Dialogue)
        assertEquals("after-menu", (resumed as NscripterVmYield.Dialogue).scene.dialogue)
    }


    @Test
    fun hexColorSetwindowDoesNotCreateBackdropSurface() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 8, 16, 20, 4, 26, 26, 0, 2, 0, 1, 1, #999999, 0, 0, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        assertFalse(vm.snapshot().textWindow.isWindow)
    }

    @Test
    fun supportsFourteenArgumentImageBackdropSetwindow() {
        val program = NscripterScriptProgram.parse(
            """
            *start
            setwindow 12, 24, 20, 4, 26, 26, 0, 2, 0, 1, 1, "window.png", 5, 6
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertEquals("window.png", window.backgroundImage)
        assertEquals(5, window.x)
        assertEquals(6, window.y)
        assertEquals(640, window.width)
        assertEquals(480, window.height)
        assertTrue(window.isWindow)
    }

    @Test
    fun tapDuringTypewriterCompletesCharactersButPreservesFollowingInlineWait() {
        val program = NscripterScriptProgram.parse(
            """
            *define
            defaultspeed 50, 20, 0
            game
            *start
            setwindow 0, 0, 20, 4, 12, 16, 0, 0, 50, 0, 0, transparent, 0, 0, 300, 200
            AB!w 35!s0C@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        val first = vm.resume()
        assertTrue(first is NscripterVmYield.TimedWait)
        assertEquals("A", (first as NscripterVmYield.TimedWait).scene.dialogue)

        assertTrue(vm.acceptTap())
        val mandatoryPause = vm.resume()
        assertTrue(mandatoryPause is NscripterVmYield.TimedWait)
        assertEquals(35, (mandatoryPause as NscripterVmYield.TimedWait).milliseconds)
        assertEquals("AB", mandatoryPause.scene.dialogue)
        assertFalse(vm.acceptTap())

        vm.completeTimedWait()
        val finish = vm.resume()
        assertTrue(finish is NscripterVmYield.Dialogue)
        assertEquals("ABC\n", (finish as NscripterVmYield.Dialogue).scene.dialogue)
        assertTrue(finish.scene.clickIndicatorVisible)
    }


    @Test
    fun supportsNarcissuSeventeenArgumentSetwindowBackdropVisibilityFlag() {
        val program = NscripterScriptProgram.parse(
            """
            ;mode800
            *start
            setwindow 24, 340, 24, 4, 26, 28, 1, 2, 0, 1, 1, #999999, 0, 0, 315, 799, 599
            Text@
            end
            """.trimIndent()
        )
        val vm = NscripterVirtualMachine(program, MemorySaveStore())
        assertTrue(vm.resume() is NscripterVmYield.Dialogue)
        val window = vm.snapshot().textWindow
        assertFalse(window.isWindow)
        assertEquals("#999999", window.color)
        assertEquals(0, window.x)
        assertEquals(315, window.y)
        assertEquals(800, window.width)
        assertEquals(285, window.height)
    }


}
