package io.github.helterfall.ramen.runtime.hsp3

import io.github.helterfall.ramen.parser.Hsp3ExternalFunctionInfo
import io.github.helterfall.ramen.parser.Hsp3ExternalLibraryManifest
import io.github.helterfall.ramen.parser.Hsp3HpiPluginInfo
import io.github.helterfall.ramen.parser.Hsp3LibraryInfo
import io.github.helterfall.ramen.parser.Hsp3ModuleParameterInfo
import io.github.helterfall.ramen.parser.Hsp3StringEncoding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable

class Hsp3VirtualMachineTest {

    @Test
    fun nativeHspControlsKeepPosAndObjsizeAndBindInputValues() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun variable(index: Int) = Hsp3Expression(Hsp3ExpressionNode.Variable(index))
        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.Assign(1, Hsp3BytecodeDecoder.CALCCODE_EQ, string("initial input")),
                Hsp3Instruction.Assign(2, Hsp3BytecodeDecoder.CALCCODE_EQ, string("initial notes")),
                Hsp3Instruction.SetInt(3, 1),
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_EXTCMD,
                    Hsp3CommandIds.OBJSIZE,
                    listOf(int(180), int(32))
                ),
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_EXTCMD,
                    Hsp3CommandIds.POS,
                    listOf(int(24), int(36))
                ),
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_EXTCMD,
                    Hsp3CommandIds.OBJSIZE,
                    listOf(int(180), int(32), int(40))
                ),
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_EXTCMD,
                    Hsp3CommandIds.INPUT,
                    listOf(variable(1), int(144), int(28), int(64))
                ),
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_EXTCMD,
                    Hsp3CommandIds.MESBOX,
                    listOf(variable(2), int(180), int(72), int(1), int(2048))
                ),
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_EXTCMD,
                    Hsp3CommandIds.LISTBOX,
                    listOf(variable(3), int(88), string("First\nSecond"))
                ),
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_EXTCMD,
                    Hsp3CommandIds.COMBOX,
                    listOf(variable(3), int(72), string("First\nSecond"))
                ),
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(4, snapshot.virtualObjects.size)

        val input = snapshot.virtualObjects[0]
        assertEquals(Hsp3VmObjectType.INPUT, input.type)
        assertEquals(24, input.x)
        assertEquals(36, input.y)
        assertEquals(144, input.width)
        assertEquals(28, input.height)
        assertEquals("initial input", input.text)
        assertEquals(1, input.variableIndex)
        assertEquals(64, input.maxLength)

        val mesbox = snapshot.virtualObjects[1]
        assertEquals(Hsp3VmObjectType.MESBOX, mesbox.type)
        assertEquals(24, mesbox.x)
        assertEquals(76, mesbox.y)
        assertEquals(180, mesbox.width)
        assertEquals(72, mesbox.height)
        assertEquals("initial notes", mesbox.text)

        assertEquals(Hsp3VmObjectType.LISTBOX, snapshot.virtualObjects[2].type)
        assertEquals(148, snapshot.virtualObjects[2].y)
        assertEquals(88, snapshot.virtualObjects[2].height)
        assertEquals(listOf("First", "Second"), snapshot.virtualObjects[2].items)
        assertEquals(Hsp3VmObjectType.COMBOBOX, snapshot.virtualObjects[3].type)
        assertEquals(236, snapshot.virtualObjects[3].y)
        assertEquals(24, snapshot.virtualObjects[3].height)
        assertEquals(72, snapshot.virtualObjects[3].dropDownHeight)
    }

    @Test
    fun buttonActivationRunsItsLabelAndObjinfoSendmsgUpdatesBoundInputVariable() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun variable(index: Int) = Hsp3Expression(Hsp3ExpressionNode.Variable(index))
        fun function(id: Int, vararg args: Hsp3Expression?) =
            Hsp3Expression(Hsp3ExpressionNode.Function(id, args.toList()))
        val instructions = listOf(
            Hsp3Instruction.Assign(1, Hsp3BytecodeDecoder.CALCCODE_EQ, string("before")),
            Hsp3Instruction.Assign(2, Hsp3BytecodeDecoder.CALCCODE_EQ, string("updated from sendmsg")),
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_EXTCMD,
                Hsp3CommandIds.POS,
                listOf(int(18), int(28))
            ),
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_EXTCMD,
                Hsp3CommandIds.INPUT,
                listOf(variable(1), int(160), int(28), int(80))
            ),
            Hsp3Instruction.Assign(
                3,
                0,
                Hsp3Expression(
                    Hsp3ExpressionNode.ExternalFunction(
                        Hsp3BytecodeDecoder.TYPE_EXTSYSVAR,
                        0x101,
                        listOf(int(0), int(2))
                    )
                )
            ),
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_DLLCTRL,
                0x07,
                listOf(variable(3), int(0x000C), int(0), function(0x00C, variable(2)))
            ),
            Hsp3Instruction.Assign(4, Hsp3BytecodeDecoder.CALCCODE_EQ, string("empty")),
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_DLLCTRL,
                0x07,
                listOf(variable(3), int(0x000D), int(80), function(0x00C, variable(4)))
            ),
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_EXTCMD,
                Hsp3CommandIds.BUTTON,
                listOf(
                    string("Continue"),
                    Hsp3Expression(Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.LabelValue(64)))
                ),
                buttonUsesGosub = true
            ).also { it.sourceCodeOffset = 40 },
            Hsp3Instruction.AwaitFor(60_000L).also { it.sourceCodeOffset = 48 },
            Hsp3Instruction.SetInt(9, 1).also { it.sourceCodeOffset = 52 },
            Hsp3Instruction.End,
            Hsp3Instruction.SetInt(8, 77).also { it.sourceCodeOffset = 64 },
            Hsp3Instruction.Return().also { it.sourceCodeOffset = 68 },
            Hsp3Instruction.End
        )
        val vm = Hsp3VirtualMachine(RecordingGraphics())
        val initial = vm.runSlice(instructions, instructionBudget = 100)
        assertEquals(Hsp3VmStatus.YIELDED, initial.status)
        assertEquals("updated from sendmsg", initial.values[1]?.asString())
        assertEquals("updated from sendmsg", initial.values[4]?.asString())
        assertEquals("updated from sendmsg", initial.virtualObjects[0].text)
        assertTrue(initial.diagnostics.any { it.contains("sendmsg") && it.contains("4 args") })

        vm.updateVirtualObjectText(0, "typed from Compose")
        vm.activateVirtualObject(1)
        val afterClick = vm.runSlice(instructions, instructionBudget = 100)
        assertEquals(Hsp3VmStatus.ENDED, afterClick.status)
        assertEquals(77, afterClick.variables[8])
        assertEquals(1, afterClick.variables[9])
        assertEquals("typed from Compose", afterClick.values[1]?.asString())
    }

    @Test
    fun nativeButtonDefaultsToGotoWhenNoGosubModifierIsSpecified() {
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        val target = Hsp3Instruction.SetInt(6, 123).also { it.sourceCodeOffset = 64 }
        val instructions = listOf(
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_EXTCMD,
                Hsp3CommandIds.BUTTON,
                listOf(
                    string("Open"),
                    Hsp3Expression(
                        Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.LabelValue(64))
                    )
                )
            ).also { it.sourceCodeOffset = 40 },
            Hsp3Instruction.AwaitFor(60_000L).also { it.sourceCodeOffset = 48 },
            Hsp3Instruction.End.also { it.sourceCodeOffset = 52 },
            target,
            Hsp3Instruction.End.also { it.sourceCodeOffset = 68 }
        )
        val vm = Hsp3VirtualMachine(RecordingGraphics())
        val initial = vm.runSlice(instructions, instructionBudget = 100)
        assertEquals(Hsp3VmStatus.YIELDED, initial.status)
        assertTrue(vm.activateVirtualObject(0))

        val finished = vm.runSlice(instructions, instructionBudget = 100)
        assertEquals(Hsp3VmStatus.ENDED, finished.status)
        assertEquals(123, finished.variables[6])
    }

    @Test
    fun virtualWin32MenuDisplaysEntriesAndDispatchesWmCommandToOncmd() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun variable(index: Int) = Hsp3Expression(Hsp3ExpressionNode.Variable(index))
        fun function(id: Int, vararg args: Hsp3Expression?) =
            Hsp3Expression(Hsp3ExpressionNode.Function(id, args.toList()))
        val names = listOf("CreateMenu", "AppendMenuA", "SetMenu")
        val manifest = Hsp3ExternalLibraryManifest(
            libraries = listOf(Hsp3LibraryInfo(0, 0, 0, "user32.dll", "")),
            functions = names.mapIndexed { index, name ->
                Hsp3ExternalFunctionInfo(
                    index = index,
                    libraryIndex = 0,
                    subId = -3,
                    parameterIndex = 0,
                    parameterCount = if (index == 0) 0 else if (index == 1) 4 else 2,
                    nameIndex = index,
                    name = name,
                    libraryName = "user32.dll",
                    stackBytes = 0,
                    flags = 0
                )
            },
            plugins = emptyList(),
            moduleParameterCount = 0,
            functionInfo2SizeBytes = 0,
            variablePluginTypeCount = 0,
            diagnostics = emptyList()
        )
        val instructions = listOf(
            Hsp3Instruction.Assign(2, Hsp3BytecodeDecoder.CALCCODE_EQ, string("Exit")),
            Hsp3Instruction.Assign(
                1,
                Hsp3BytecodeDecoder.CALCCODE_EQ,
                Hsp3Expression(
                    Hsp3ExpressionNode.ExternalFunction(
                        Hsp3BytecodeDecoder.TYPE_DLLFUNC,
                        0,
                        emptyList()
                    )
                )
            ),
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_DLLFUNC,
                1,
                listOf(variable(1), int(0), int(42), function(0x00C, variable(2)))
            ),
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_DLLFUNC,
                2,
                listOf(
                    int(Hsp3ExternalCallShim.VIRTUAL_MAIN_WINDOW_HANDLE.toInt()),
                    variable(1)
                )
            ),
            Hsp3Instruction.OnCmdRegister(32, int(0x0111), gosub = false),
            Hsp3Instruction.AwaitFor(60_000L),
            Hsp3Instruction.SetInt(5, 99).also { it.sourceCodeOffset = 32 },
            Hsp3Instruction.End
        )
        val vm = Hsp3VirtualMachine(RecordingGraphics(), externalLibraries = manifest)
        val initial = vm.runSlice(instructions, instructionBudget = 100)
        assertEquals(Hsp3VmStatus.YIELDED, initial.status)
        assertTrue(initial.menu.attached)
        assertEquals(1, initial.menu.items.size)
        assertEquals(42, initial.menu.items.single().id)
        assertEquals("Exit", initial.menu.items.single().text)

        vm.dispatchVirtualMenuCommand(42)
        val afterSelection = vm.runSlice(instructions, instructionBudget = 100)
        assertEquals(Hsp3VmStatus.ENDED, afterSelection.status)
        assertEquals(99, afterSelection.variables[5])
    }

    @Test
    fun lightweightFrameSnapshotSkipsCopyingGrowingVmStateButKeepsControlFields() {
        val vm = Hsp3VirtualMachine(RecordingGraphics())
        val frame = vm.runSlice(
            listOf(
                Hsp3Instruction.SetInt(7, 42),
                Hsp3Instruction.AwaitFor(100L)
            ),
            includeState = false
        )

        assertEquals(Hsp3VmStatus.YIELDED, frame.status)
        assertEquals(2, frame.programCounter)
        assertEquals(100L, frame.yieldDelayMillis)
        assertTrue(frame.variables.isEmpty())
        assertTrue(frame.values.isEmpty())
        assertTrue(frame.arrayValues.isEmpty())
        assertTrue(frame.diagnostics.isEmpty())

        // Detailed state remains available on demand for diagnostics and tests.
        val detailed = vm.snapshot()
        assertEquals(42, detailed.variables[7])
        assertEquals(Hsp3RuntimeValue.IntegerValue(42), detailed.values[7])
    }

    @Test
    fun diagnosticInstructionTraceKeepsOnlyLastTwentyFiveWithOriginalTokenMetadata() {
        fun integer(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        val instructions = (0 until 30).map { index ->
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_DLLCTRL,
                0x06,
                listOf(integer(index), integer(1), integer(2), integer(3))
            ).also {
                it.sourceCodeOffset = index * 8
                it.sourceTokenType = Hsp3BytecodeDecoder.TYPE_DLLCTRL
                it.sourceTokenId = 0x06L
            }
        } + Hsp3Instruction.End

        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(),
            collectRuntimeDiagnostics = true
        ).runSlice(instructions, instructionBudget = 100, includeState = false)

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(25, snapshot.instructionTrace.size)
        assertEquals(6, snapshot.instructionTrace.first().programCounter)
        assertEquals(29, snapshot.instructionTrace[23].programCounter)
        assertEquals(30, snapshot.instructionTrace.last().programCounter)
        assertEquals(17, snapshot.instructionTrace.first().tokenType)
        assertEquals(6L, snapshot.instructionTrace.first().id)
        assertEquals(4, snapshot.instructionTrace.first().arguments.size)
    }

    @Test
    fun diagnosticFileAccessLogCapturesExistPicloadBloadMmloadAndDmmCalls() {
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun integer(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        val storage = object : Hsp3FileStorage {
            override fun read(name: String): ByteArray? =
                if (name.contains("missing", ignoreCase = true)) null else byteArrayOf(1, 2, 3, 4)
            override fun size(name: String): Long? =
                if (name.contains("missing", ignoreCase = true)) null else 4L
            override fun write(name: String, offset: Int, bytes: ByteArray) = Unit
        }
        val manifest = Hsp3ExternalLibraryManifest(
            libraries = listOf(Hsp3LibraryInfo(0, 0, 0, "dmm.dll", "")),
            functions = listOf(
                Hsp3ExternalFunctionInfo(
                    index = 0, libraryIndex = 0, subId = -3, parameterIndex = 0,
                    parameterCount = 1, nameIndex = 0, name = "dmm_open",
                    libraryName = "dmm.dll", stackBytes = 0, flags = 0
                )
            ),
            plugins = emptyList(),
            moduleParameterCount = 0,
            functionInfo2SizeBytes = 0,
            variablePluginTypeCount = 0,
            diagnostics = emptyList()
        )
        val instructions = listOf(
            Hsp3Instruction.FileExists(string("graphic\\missing-title.png")),
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_EXTCMD,
                Hsp3CommandIds.PICLOAD,
                listOf(string("Graphic\\Background.PNG"), integer(0))
            ),
            Hsp3Instruction.FileTransfer(
                Hsp3BytecodeDecoder.INTCMD_BLOAD,
                string("user\\profile.dat"),
                destinationVariable = 4,
                size = integer(4),
                fileOffset = integer(0)
            ),
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_EXTCMD,
                Hsp3CommandIds.MMLOAD,
                listOf(string("Sound\\BGM\\theme.ogg"), integer(0), integer(0))
            ),
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_DLLFUNC,
                0,
                listOf(string("graphic\\dmm-cache.bin"))
            ),
            Hsp3Instruction.End
        )
        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(),
            fileStorage = storage,
            externalLibraries = manifest,
            collectRuntimeDiagnostics = true
        ).runSlice(instructions, instructionBudget = 100, includeState = false)

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(5L, snapshot.fileAccessAttemptsTotal)
        assertTrue(snapshot.fileAccessAttempts.any {
            it.operation == "exist" && it.path == "graphic\\missing-title.png" && it.result == "not_found"
        })
        assertTrue(snapshot.fileAccessAttempts.any {
            it.operation == "picload" && it.path == "Graphic\\Background.PNG" && it.result == "opened"
        })
        assertTrue(snapshot.fileAccessAttempts.any {
            it.operation == "bload" && it.path == "user\\profile.dat"
        })
        assertTrue(snapshot.fileAccessAttempts.any {
            it.operation == "mmload" && it.path == "Sound\\BGM\\theme.ogg"
        })
        assertTrue(snapshot.fileAccessAttempts.any {
            it.operation == "dmm_external" && it.path == "graphic\\dmm-cache.bin"
        })
    }

    @Test
    fun typeDllCtrlSixAndSevenAreBuiltInControlCommandsNotFinfoRows() {
        val functions = List(24) { index ->
            Hsp3ExternalFunctionInfo(
                index = index,
                libraryIndex = if (index < 6) -1 else 0,
                subId = if (index == 7) -7 else -3,
                parameterIndex = 0,
                parameterCount = 4,
                nameIndex = index,
                name = "function_$index",
                libraryName = if (index < 6) "<HSP module>" else "external.dll",
                stackBytes = 0,
                flags = 0
            )
        }
        val manifest = Hsp3ExternalLibraryManifest(
            libraries = listOf(Hsp3LibraryInfo(0, 0, 0, "external.dll", "")),
            functions = functions,
            plugins = emptyList(),
            moduleParameterCount = 0,
            functionInfo2SizeBytes = 0,
            variablePluginTypeCount = 0,
            diagnostics = emptyList()
        )
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(),
            externalLibraries = manifest
        ).runSlice(
            listOf(
                Hsp3Instruction.NativeCommand(17, 6, emptyList()),
                Hsp3Instruction.NativeCommand(17, 7, listOf(int(1), int(2), int(3), int(4))),
                Hsp3Instruction.NativeCommand(17, 0x1007, emptyList()),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue(snapshot.diagnostics.any { it.contains("winobj") && it.contains("id=0x06") })
        assertTrue(snapshot.diagnostics.any { it.contains("sendmsg") && it.contains("4 args") })
        assertTrue(snapshot.diagnostics.any { it.contains("FINFO[7]") })
        assertTrue(snapshot.diagnostics.none { it.contains("<unknown external type 17>") })
        assertTrue(snapshot.diagnostics.none { it.contains("FINFO[6]") })
    }

    @Test
    fun hmmDllAudioExportsAreAcceptedAsSilentVirtualStubs() {
        val names = listOf(
            "HMMINIT", "DMINIT", "DMLOADFNAME", "DMPLAY", "DMSTOP",
            "DSINIT", "DSLOADFNAME", "DSPLAY", "DSSTOP", "DMEND"
        )
        val manifest = Hsp3ExternalLibraryManifest(
            libraries = listOf(Hsp3LibraryInfo(0, 0, 0, "lib/hmm.dll", "")),
            functions = names.mapIndexed { index, name ->
                Hsp3ExternalFunctionInfo(
                    index = index,
                    libraryIndex = 0,
                    subId = -2,
                    parameterIndex = 0,
                    parameterCount = 0,
                    nameIndex = index,
                    name = name,
                    libraryName = "hmm.dll",
                    stackBytes = 0,
                    flags = 0
                )
            },
            plugins = emptyList(),
            moduleParameterCount = 0,
            functionInfo2SizeBytes = 0,
            variablePluginTypeCount = 0,
            diagnostics = emptyList()
        )
        val instructions = names.indices.map { index ->
            Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_DLLFUNC,
                index,
                emptyList()
            )
        } + Hsp3Instruction.End

        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(),
            externalLibraries = manifest
        ).runSlice(instructions)

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue(snapshot.diagnostics.any { it.contains("HMM.DLL virtual stub: HMMINIT") })
        assertTrue(snapshot.diagnostics.any { it.contains("HMM.DLL virtual stub: DMPLAY") })
        assertTrue(snapshot.diagnostics.none { it.contains("<unknown function>") })
        assertTrue(snapshot.diagnostics.none { it.contains("Unsupported external call hmm.dll") })
    }

    @Test
    fun runsScreenBufferBlitTextAndRedrawCommands() {
        val graphics = RecordingGraphics()
        val vm = Hsp3VirtualMachine(graphics)
        val instructions = listOf(
            Hsp3Instruction.Screen(0, 800, 600),
            Hsp3Instruction.Buffer(23, 800, 600),
            Hsp3Instruction.SelectSurface(23),
            Hsp3Instruction.Color(255, 255, 255),
            Hsp3Instruction.Pos(8, 12),
            Hsp3Instruction.Boxf(0, 0, 20, 20),
            Hsp3Instruction.Mes("HSP3"),
            Hsp3Instruction.Gcopy(0, 0, 0, 16, 16, 24, 24),
            Hsp3Instruction.Redraw(true),
            Hsp3Instruction.Wait
        )

        val snapshot = vm.runSlice(instructions)

        assertEquals(Hsp3VmStatus.YIELDED, snapshot.status)
        assertEquals(10, snapshot.programCounter)
        assertTrue(graphics.calls.contains("screen:0:800x600"))
        assertTrue(graphics.calls.contains("buffer:23:800x600"))
        assertTrue(graphics.calls.contains("boxf:0,0,20,20"))
        assertTrue(graphics.calls.contains("mes:HSP3"))
        assertTrue(graphics.calls.contains("gcopy:0:0,0,16,16:24,24"))
        assertTrue(graphics.calls.contains("redraw:true"))
    }

    @Test
    fun dispatchesRequiredNativeDrawingCommandsToGraphicsBackend() {
        val graphics = RecordingGraphics()
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun decimal(value: Double) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.DoubleValue(value))
        )
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun command(id: Int, vararg values: Hsp3Expression?) =
            Hsp3Instruction.NativeCommand(9, id, values.toList())
        val snapshot = Hsp3VirtualMachine(graphics).runSlice(
            listOf(
                command(Hsp3CommandIds.PICLOAD, string("bg.png"), int(0)),
                command(Hsp3CommandIds.CELLLOAD, string("sprites.png")),
                command(Hsp3CommandIds.CELDIV, int(1), int(32), int(32), int(16), int(16)),
                command(Hsp3CommandIds.GCOPY, int(1), int(0), int(0), int(32), int(48)),
                command(Hsp3CommandIds.GZOOM, int(64), int(96), int(1), int(0), int(0), int(32), int(48), int(1)),
                command(Hsp3CommandIds.GROTATE, int(1), int(0), int(0), decimal(0.5), int(32), int(48)),
                command(Hsp3CommandIds.CELPUT, int(1), int(2), decimal(1.0), decimal(1.0), decimal(0.0)),
                command(Hsp3CommandIds.GMODE, int(3), int(16), int(16), int(128)),
                command(Hsp3CommandIds.BOXF, int(1), int(2), int(3), int(4)),
                command(Hsp3CommandIds.MES, string("hello"), int(1)),
                command(Hsp3CommandIds.REDRAW, int(1)),
                command(Hsp3CommandIds.REDRAW, int(2)),
                command(Hsp3CommandIds.REDRAW, int(3)),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue(graphics.calls.contains("picload:bg.png:0"))
        assertTrue(graphics.calls.contains("celload:sprites.png:-2:0"))
        assertTrue(graphics.calls.contains("celdiv:1:32x32:16,16"))
        assertTrue(graphics.calls.any { it.startsWith("gcopy:1:") })
        assertTrue(graphics.calls.contains("gzoom:64x96:1:32x48"))
        assertTrue(graphics.calls.contains("grotate:1:0.5:32x48"))
        assertTrue(graphics.calls.contains("celput:1:2:1.0:1.0:0.0"))
        assertTrue(graphics.calls.contains("gmode:3:16x16:128"))
        assertTrue(graphics.calls.contains("boxf:1,2,3,4"))
        assertTrue(graphics.calls.contains("mes:hello:1"))
        assertTrue(graphics.calls.contains("redraw:true"))
        assertTrue(graphics.calls.contains("redraw:false"))
    }

    @Test
    fun repeatLoopAndSubroutineUpdateVariables() {
        val vm = Hsp3VirtualMachine(RecordingGraphics())
        val instructions = listOf(
            Hsp3Instruction.Repeat(2),
            Hsp3Instruction.AddInt(0, 1),
            Hsp3Instruction.Loop,
            Hsp3Instruction.Gosub(6),
            Hsp3Instruction.Jump(8),
            Hsp3Instruction.End,
            Hsp3Instruction.AddInt(1, 7),
            Hsp3Instruction.Return(),
            Hsp3Instruction.End
        )

        val snapshot = vm.runSlice(instructions)

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(2, snapshot.variables[0])
        assertEquals(7, snapshot.variables[1])
    }

    @Test
    fun randomizeIntcmdSeedResetsTheRuntimeRandomSequence() {
        fun integer(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun randomResult(): Int {
            val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
                listOf(
                    Hsp3Instruction.Randomize(integer(0x27)),
                    Hsp3Instruction.Assign(
                        variable = 0,
                        operator = Hsp3BytecodeDecoder.CALCCODE_EQ,
                        expression = Hsp3Expression(Hsp3ExpressionNode.Function(0x001, listOf(integer(10))))
                    ),
                    Hsp3Instruction.End
                )
            )
            assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
            return snapshot.variables.getValue(0)
        }

        assertEquals(randomResult(), randomResult())
    }

    @Test
    fun stickUsesRisingEdgeAndNonTriggerMask() {
        var heldMask = 0b0011
        val vm = Hsp3VirtualMachine(
            RecordingGraphics(),
            Hsp3InputProvider { heldMask }
        )
        val instructions = listOf(
            Hsp3Instruction.Stick(5, nonTriggerMask = 0b0100),
            Hsp3Instruction.Wait,
            Hsp3Instruction.Jump(0)
        )

        val first = vm.runSlice(instructions)
        assertEquals(0b0011, first.variables[5])

        heldMask = 0b0011
        val second = vm.runSlice(instructions)
        assertEquals(0b0000, second.variables[5])
    }

    @Test
    fun getkeyMapsTouchGamepadAliasesToOpenHspKeyCodes() {
        val mask = (1 shl 5) or (1 shl 11) or (1 shl 7) // Enter, Z and Escape
        val vm = Hsp3VirtualMachine(
            RecordingGraphics(),
            Hsp3InputProvider { mask }
        )
        fun key(code: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(code))
        )
        val snapshot = vm.runSlice(
            listOf(
                Hsp3Instruction.GetKey(0, key(13)),
                Hsp3Instruction.GetKey(1, key(90)),
                Hsp3Instruction.GetKey(2, key(27)),
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(1, snapshot.variables[0])
        assertEquals(1, snapshot.variables[1])
        assertEquals(1, snapshot.variables[2])
    }

    @Test
    fun bloadAndBsaveTransferBytesThroughSdimBuffer() {
        val storage = MemoryFileStorage(
            mutableMapOf(
                "source.bin" to byteArrayOf(65, 66, 67, 0, 88),
                "save.bin" to ByteArray(8)
            )
        )
        fun integer(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(),
            fileStorage = storage
        ).runSlice(
            listOf(
                Hsp3Instruction.Dimension(8, listOf(integer(12)), stringBuffer = true),
                Hsp3Instruction.FileTransfer(
                    Hsp3BytecodeDecoder.INTCMD_BLOAD, string("source.bin"), 8,
                    size = integer(4), fileOffset = integer(1)
                ),
                Hsp3Instruction.FileTransfer(
                    Hsp3BytecodeDecoder.INTCMD_BSAVE, string("save.bin"), 8,
                    size = integer(4), fileOffset = integer(2)
                ),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(Hsp3RuntimeValue.StringValue("BC"), snapshot.values[8])
        assertEquals(
            listOf(0, 0, 66, 67, 0, 88, 0, 0),
            storage.files.getValue("save.bin").map { it.toInt() and 0xFF }
        )
    }

    @Test
    fun win32DllFunctionUsesZeroReturnCompatibilityShimWithoutNativeLoad() {
        val manifest = Hsp3ExternalLibraryManifest(
            libraries = listOf(Hsp3LibraryInfo(0, 1, 0, "kernel32.dll", "")),
            functions = listOf(
                Hsp3ExternalFunctionInfo(
                    index = 0, libraryIndex = 0, subId = -3, parameterIndex = 0,
                    parameterCount = 0, nameIndex = 13, name = "GetTickCount",
                    libraryName = "kernel32.dll", stackBytes = 4, flags = 0
                )
            ),
            plugins = emptyList(),
            moduleParameterCount = 0,
            functionInfo2SizeBytes = 0,
            variablePluginTypeCount = 0,
            diagnostics = emptyList()
        )
        val logged = mutableListOf<String>()
        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(),
            externalLibraries = manifest,
            externalCallShim = Hsp3ExternalCallShim { logged += it }
        ).runSlice(
            listOf(
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_DLLFUNC, 0, emptyList()
                ),
                Hsp3Instruction.Assign(
                    variable = 0,
                    operator = Hsp3BytecodeDecoder.CALCCODE_EQ,
                    expression = Hsp3Expression(
                        Hsp3ExpressionNode.ExternalFunction(
                            Hsp3BytecodeDecoder.TYPE_DLLFUNC, 0, emptyList()
                        )
                    )
                ),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue(snapshot.diagnostics.any { it.contains("kernel32.dll!GetTickCount") })
        assertTrue(snapshot.diagnostics.any { it.contains("returned 0") })
        assertTrue(logged.isEmpty()) // known stub handled locally; no native loading
    }

    @Test
    fun externalSystemVariablesFollowOpenHspIdsAndExtendedFunctionTable() {
        fun integer(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun external(id: Int, vararg args: Hsp3Expression?) = Hsp3Expression(
            Hsp3ExpressionNode.ExternalFunction(
                Hsp3BytecodeDecoder.TYPE_EXTSYSVAR, id, args.toList()
            )
        )
        val graphics = RecordingGraphics()
        val input = object : Hsp3InputProvider {
            override fun stickMask() = 0
            override fun mousePosition() = 17 to 29
        }
        val snapshot = Hsp3VirtualMachine(graphics, input = input).runSlice(
            listOf(
                Hsp3Instruction.Assign(10, Hsp3BytecodeDecoder.CALCCODE_EQ, external(0)),
                Hsp3Instruction.Assign(11, Hsp3BytecodeDecoder.CALCCODE_EQ, external(1)),
                Hsp3Instruction.Assign(12, Hsp3BytecodeDecoder.CALCCODE_EQ, external(3)),
                Hsp3Instruction.Assign(13, Hsp3BytecodeDecoder.CALCCODE_EQ, external(0x100, integer(10))),
                Hsp3Instruction.Assign(14, Hsp3BytecodeDecoder.CALCCODE_EQ, external(0x102, integer(0))),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(17, snapshot.variables[10])
        assertEquals(29, snapshot.variables[11])
        assertEquals(Hsp3ExternalCallShim.VIRTUAL_MAIN_WINDOW_HANDLE.toInt(), snapshot.variables[12])
        assertEquals(0, snapshot.variables[13])
        assertEquals(Hsp3RuntimeValue.StringValue(""), snapshot.values[14])
        assertTrue(snapshot.diagnostics.none { it.contains("external system variable ID 3") })
    }

    @Test
    fun bareExternalSystemVariablesExposeVirtualHwndInstanceAndDeviceContext() {
        fun externalVariable(id: Int) = Hsp3Expression(
            Hsp3ExpressionNode.SystemVariable(id, external = true)
        )
        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(),
            input = object : Hsp3InputProvider {
                override fun stickMask() = 0
                override fun mousePosition() = 17 to 29
            }
        ).runSlice(
            listOf(
                Hsp3Instruction.Assign(20, Hsp3BytecodeDecoder.CALCCODE_EQ, externalVariable(2)),
                Hsp3Instruction.Assign(21, Hsp3BytecodeDecoder.CALCCODE_EQ, externalVariable(3)),
                Hsp3Instruction.Assign(22, Hsp3BytecodeDecoder.CALCCODE_EQ, externalVariable(4)),
                Hsp3Instruction.Assign(23, Hsp3BytecodeDecoder.CALCCODE_EQ, externalVariable(5)),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(0, snapshot.variables[20]) // mousew
        assertEquals(Hsp3ExternalCallShim.VIRTUAL_MAIN_WINDOW_HANDLE.toInt(), snapshot.variables[21]) // hwnd
        assertEquals(Hsp3ExternalCallShim.VIRTUAL_INSTANCE_HANDLE.toInt(), snapshot.variables[22]) // hinstance
        assertEquals(Hsp3ExternalCallShim.VIRTUAL_DEVICE_CONTEXT_HANDLE.toInt(), snapshot.variables[23]) // hdc
        assertTrue(snapshot.diagnostics.none { it.contains("external system variable ID") })
    }

    @Test
    fun findWindowOnlyReturnsMatchingScriptCreatedWindows() {
        fun int(value: Int) = Hsp3RuntimeValue.IntegerValue(value)
        fun text(value: String) = Hsp3RuntimeValue.StringValue(value)
        val shim = Hsp3ExternalCallShim()
        val className = "ElonaPlusWindow"
        val title = "Elona+ 1.97"
        val find = listOf(text(className), text(title))

        // The host's Canvas window is intentionally not discoverable as a duplicate game window.
        assertEquals(0L, shim.invoke("user32.dll", "FindWindowA", find).returnValue)

        val created = shim.invoke(
            "user32.dll",
            "CreateWindowExA",
            listOf(
                int(0), text(className), text(title), int(0),
                int(0), int(0), int(640), int(480),
                int(0), int(0), int(0), int(0)
            )
        )
        assertTrue(created.recognized)
        assertTrue(created.returnValue > 0L)
        assertTrue(created.returnValue != Hsp3ExternalCallShim.VIRTUAL_MAIN_WINDOW_HANDLE)

        assertEquals(
            created.returnValue,
            shim.invoke("user32.dll", "FindWindowA", listOf(text(className.lowercase()), text(title.lowercase()))).returnValue
        )
        assertEquals(
            0L,
            shim.invoke("user32.dll", "FindWindowA", listOf(text("OtherClass"), text(title))).returnValue
        )
        assertEquals(1L, shim.invoke("user32.dll", "DestroyWindow", listOf(int(created.returnValue.toInt()))).returnValue)
        assertEquals(0L, shim.invoke("user32.dll", "FindWindowA", find).returnValue)
    }

    @Test
    fun unknownHpidatCallIncludesDecodedDllFilenamesFromThePluginTable() {
        val manifest = Hsp3ExternalLibraryManifest(
            libraries = emptyList(),
            functions = emptyList(),
            plugins = listOf(
                Hsp3HpiPluginInfo(
                    index = 0,
                    flag = 2,
                    option = 0,
                    libraryName = "wininet.dll",
                    functionName = "InternetOpenA",
                    libraryNameOffset = 12,
                    functionNameOffset = 25
                )
            ),
            moduleParameterCount = 0,
            functionInfo2SizeBytes = 0,
            variablePluginTypeCount = 0,
            diagnostics = emptyList()
        )
        val snapshot = Hsp3VirtualMachine(
            graphics = RecordingGraphics(),
            externalLibraries = manifest
        ).runSlice(
            listOf(
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_USERDEF,
                    7,
                    emptyList()
                ),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue(snapshot.diagnostics.any {
            it.contains("HPI virtual command: HPIDAT[0] wininet.dll!InternetOpenA")
        })
        assertTrue(snapshot.diagnostics.any {
            it.contains("HSP type=18, command ID=7, 0 args")
        })
        assertTrue(snapshot.diagnostics.none { it.contains("<hpidat #7>") })
    }

    @Test
    fun hpiCommandUsesRegisteredTypeIndexAndPreservesFourPluginArguments() {
        fun integer(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        val manifest = Hsp3ExternalLibraryManifest(
            libraries = emptyList(),
            functions = emptyList(),
            plugins = listOf(
                Hsp3HpiPluginInfo(0, 0, 0, "first.dll", "first_init", 0, 11),
                Hsp3HpiPluginInfo(1, 0, 0, "elona-plugin.dll", "elona_plugin_init", 12, 28)
            ),
            moduleParameterCount = 0,
            functionInfo2SizeBytes = 0,
            variablePluginTypeCount = 0,
            diagnostics = emptyList()
        )
        val snapshot = Hsp3VirtualMachine(
            graphics = RecordingGraphics(),
            externalLibraries = manifest
        ).runSlice(
            listOf(
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_USERDEF + 1,
                    7,
                    listOf(10, 20, 30, 40).map(::integer)
                ),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue(snapshot.diagnostics.any {
            it.contains("HPIDAT[1] elona-plugin.dll!elona_plugin_init")
        })
        assertTrue(snapshot.diagnostics.any {
            it.contains("HSP type=19, command ID=7, 4 args")
        })
        assertTrue(snapshot.diagnostics.none { it.contains("HPIDAT[7]") })
    }

    @Test
    fun hpiCommandWithoutHeaderRecordsReportsTypeDerivedIndexNotCommandId() {
        val arguments = (1..4).map { value ->
            Hsp3Expression(Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value)))
        }
        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_USERDEF,
                    7,
                    arguments
                ),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue(snapshot.diagnostics.any {
            it.contains("token type=18 maps to HPIDAT[0], command ID=7 (4 args)")
        })
        assertTrue(snapshot.diagnostics.none { it.contains("HPIDAT[7]") })
        assertTrue(snapshot.diagnostics.none { it.contains("<hpidat #7>") })
    }

    @Test
    fun unknownDllFunctionIsLoggedAndReturnsZeroWithoutFailingVm() {
        val logged = mutableListOf<String>()
        val shim = Hsp3ExternalCallShim { logged += it }
        val result = shim.invoke("custom-plugin.dll", "UnknownCall", 2)
        assertEquals(0L, result.returnValue)
        assertTrue(!result.recognized)
        assertTrue(logged.single().contains("Unknown external call"))
    }

    @Test
    fun virtualWin32MenuAndWindowCallsReturnValidSandboxHandles() {
        fun int(value: Int) = Hsp3RuntimeValue.IntegerValue(value)
        val shim = Hsp3ExternalCallShim()
        val mainWindow = Hsp3ExternalCallShim.VIRTUAL_MAIN_WINDOW_HANDLE
        val menu = shim.invoke("user32.dll", "CreatePopupMenu", emptyList())
        assertTrue(menu.recognized)
        assertTrue(menu.returnValue > 0L)

        assertEquals(1L, shim.invoke(
            "user32.dll", "AppendMenuA", listOf(int(menu.returnValue.toInt()), int(0), int(10), int(0))
        ).returnValue)
        assertEquals(1L, shim.invoke(
            "user32.dll", "SetMenu", listOf(int(mainWindow.toInt()), int(menu.returnValue.toInt()))
        ).returnValue)
        assertEquals(1L, shim.invoke(
            "user32.dll", "DrawMenuBar", listOf(int(mainWindow.toInt()))
        ).returnValue)

        val wrongArity = shim.invoke(
            "user32.dll", "SetWindowPos", listOf(int(mainWindow.toInt()), int(0))
        )
        assertTrue(!wrongArity.recognized)
        assertTrue(wrongArity.diagnostic.contains("Unknown external call"))
    }

    @Test
    fun unsupportedHspCommandIsLoggedAndSkippedWithoutStoppingTheVm() {
        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.Unsupported(
                    9, 0x77, codeOffset = 0x24, tokenType = 9,
                    detail = "Unsupported HSP command TYPE_EXTCMD 0x77 at CS+0x24."
                ),
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(2, snapshot.executedInstructions)
        assertEquals(null, snapshot.errorMessage)
        assertTrue(snapshot.diagnostics.any { it.contains("0x77") })
    }

    @Test
    fun repeatEvaluatesCountAndInitialValueExpressionsAtRuntime() {
        val vm = Hsp3VirtualMachine(RecordingGraphics())
        val variable = Hsp3Expression(Hsp3ExpressionNode.Variable(0))
        val initial = Hsp3Expression(Hsp3ExpressionNode.Variable(1))
        val snapshot = vm.runSlice(
            listOf(
                Hsp3Instruction.SetInt(0, 3),
                Hsp3Instruction.SetInt(1, 7),
                Hsp3Instruction.Repeat(
                    count = -1,
                    exitInstruction = 5,
                    countExpression = variable,
                    initialValueExpression = initial
                ),
                Hsp3Instruction.Assign(
                    variable = 2,
                    operator = Hsp3BytecodeDecoder.CALCCODE_ADD,
                    expression = Hsp3Expression(Hsp3ExpressionNode.SystemVariable(4))
                ),
                Hsp3Instruction.Loop,
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(24, snapshot.variables[2])
    }

    @Test
    fun waitAndAwaitEvaluateDynamicDelaysAndApplyDifferentUnits() {
        val delay = Hsp3Expression(Hsp3ExpressionNode.Variable(0))
        val vm = Hsp3VirtualMachine(RecordingGraphics())
        val wait = vm.runSlice(
            listOf(
                Hsp3Instruction.SetInt(0, 25),
                Hsp3Instruction.WaitFor(0L, delayExpression = delay, delayMultiplier = 10L)
            )
        )
        assertEquals(Hsp3VmStatus.YIELDED, wait.status)
        assertEquals(250L, wait.yieldDelayMillis)

        val await = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.SetInt(0, 25),
                Hsp3Instruction.AwaitFor(0L, delayExpression = delay, delayMultiplier = 1L)
            )
        )
        assertEquals(Hsp3VmStatus.YIELDED, await.status)
        assertEquals(25L, await.yieldDelayMillis)
    }

    @Test
    fun waitZeroContinuesImmediatelyWithoutAnArtificialHostFrameDelay() {
        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(Hsp3Instruction.WaitFor(0L), Hsp3Instruction.End)
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(0L, snapshot.yieldDelayMillis)
    }

    @Test
    fun exhaustedInstructionBudgetUsesOneMillisecondCooperativeYield() {
        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.AddInt(0, 1),
                Hsp3Instruction.AddInt(0, 1),
                Hsp3Instruction.End
            ),
            instructionBudget = 1
        )
        assertEquals(Hsp3VmStatus.YIELDED, snapshot.status)
        assertEquals(1L, snapshot.yieldDelayMillis)
        assertEquals(1, snapshot.variables[0])
    }

    @Test
    fun awaitSchedulesOnlyTheTimeRemainingSinceThePreviousAwaitCompleted() {
        // First await starts at 100ms and resumes at 200ms. The script reaches
        // the next await at 270ms, so only 30ms of its 100ms cadence remain.
        val ticks = listOf(100L, 200L, 270L)
        var tickIndex = 0
        val vm = Hsp3VirtualMachine(
            RecordingGraphics(),
            monotonicMillis = { ticks[tickIndex++] }
        )
        val instructions = listOf(
            Hsp3Instruction.AwaitFor(100L),
            Hsp3Instruction.AwaitFor(100L),
            Hsp3Instruction.End
        )

        val first = vm.runSlice(instructions)
        assertEquals(Hsp3VmStatus.YIELDED, first.status)
        assertEquals(100L, first.yieldDelayMillis)

        val second = vm.runSlice(instructions)
        assertEquals(Hsp3VmStatus.YIELDED, second.status)
        assertEquals(30L, second.yieldDelayMillis)
    }

    @Test
    fun loopWithoutRepeatIsSkippedWithDiagnosticInsteadOfFailingVm() {
        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(Hsp3Instruction.Loop, Hsp3Instruction.End)
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue(snapshot.diagnostics.any { it.contains("no active repeat") })
    }

    @Test
    fun breakUsesOtExitAndContinueUsesOtLoopAddress() {
        val broken = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.Repeat(10, exitInstruction = 5),
                Hsp3Instruction.AddInt(0, 1),
                Hsp3Instruction.Break(5),
                Hsp3Instruction.AddInt(0, 100),
                Hsp3Instruction.Loop,
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, broken.status)
        assertEquals(1, broken.variables[0])

        val continued = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.Repeat(3, exitInstruction = 5),
                Hsp3Instruction.AddInt(1, 1),
                Hsp3Instruction.Continue(4),
                Hsp3Instruction.AddInt(1, 100),
                Hsp3Instruction.Loop,
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, continued.status)
        assertEquals(3, continued.variables[1])
    }

    @Test
    fun repeatWithoutExplicitOtAddressSupportsHandAuthoredInstructions() {
        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.Repeat(2),
                Hsp3Instruction.AddInt(0, 1),
                Hsp3Instruction.Loop,
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(2, snapshot.variables[0])
    }

    @Test
    fun existStoresFileLengthOrMinusOneInStrsize() {
        val storage = MemoryFileStorage(
            mutableMapOf("save.dat" to byteArrayOf(1, 2, 3, 4))
        )
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun sysvar(index: Int) = Hsp3Expression(Hsp3ExpressionNode.SystemVariable(index))
        val snapshot = Hsp3VirtualMachine(RecordingGraphics(), fileStorage = storage).runSlice(
            listOf(
                Hsp3Instruction.FileExists(string("save.dat")),
                Hsp3Instruction.Assign(0, Hsp3BytecodeDecoder.CALCCODE_EQ, sysvar(6)),
                Hsp3Instruction.FileExists(string("missing.dat")),
                Hsp3Instruction.Assign(1, Hsp3BytecodeDecoder.CALCCODE_EQ, sysvar(6)),
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(4, snapshot.variables[0])
        assertEquals(-1, snapshot.variables[1])
    }

    @Test
    fun instrStrlenAndStrmidUseShiftJisByteOffsets() {
        val source = "A日本B"
        val japanese = "日本語"
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun integer(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun function(id: Int, vararg args: Hsp3Expression?) =
            Hsp3Expression(Hsp3ExpressionNode.Function(id, args.toList()))
        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.Assign(0, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    function(0x002, string(japanese))),
                Hsp3Instruction.Assign(1, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    function(0x00F, string(source), integer(1), string("日本"))),
                Hsp3Instruction.Assign(2, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    function(0x101, string(source), integer(1), integer(4))),
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(
            japanese.toByteArray(java.nio.charset.Charset.forName("Shift_JIS")).size,
            snapshot.variables[0]
        )
        assertEquals(1, snapshot.variables[1])
        assertEquals(Hsp3RuntimeValue.StringValue("日本"), snapshot.values[2])
    }

    @Test
    fun cntMouseXAndMouseYAreReadableSystemVariables() {
        val input = object : Hsp3InputProvider {
            override fun stickMask(): Int = 0
            override fun mousePosition(): Pair<Int, Int> = 123 to 456
        }
        fun sysvar(index: Int, external: Boolean = false) =
            Hsp3Expression(Hsp3ExpressionNode.SystemVariable(index, external))
        val snapshot = Hsp3VirtualMachine(RecordingGraphics(), input).runSlice(
            listOf(
                Hsp3Instruction.Repeat(1, exitInstruction = 5, initialValue = 9),
                Hsp3Instruction.Assign(0, Hsp3BytecodeDecoder.CALCCODE_EQ, sysvar(4)),
                Hsp3Instruction.Assign(1, Hsp3BytecodeDecoder.CALCCODE_EQ, sysvar(0, true)),
                Hsp3Instruction.Assign(2, Hsp3BytecodeDecoder.CALCCODE_EQ, sysvar(1, true)),
                Hsp3Instruction.Loop,
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(9, snapshot.variables[0])
        assertEquals(123, snapshot.variables[1])
        assertEquals(456, snapshot.variables[2])
    }

    @Test
    fun allStartAxGraphicsOpcodeAliasesReachVmHandlers() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun double(value: Double) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.DoubleValue(value))
        )
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun variable(value: Int) = Hsp3Expression(Hsp3ExpressionNode.Variable(value))
        fun native(id: Int, vararg args: Hsp3Expression?) =
            Hsp3Instruction.NativeCommand(Hsp3BytecodeDecoder.TYPE_EXTCMD, id, args.toList())

        val heldMask = 1 shl 5
        val graphics = RecordingGraphics()
        val snapshot = Hsp3VirtualMachine(
            graphics, Hsp3InputProvider { heldMask }
        ).runSlice(
            listOf(
                native(Hsp3CommandIds.MES, string("hello")),
                native(Hsp3CommandIds.TITLE, string("title")),
                native(Hsp3CommandIds.POS, int(4), int(5)),
                native(Hsp3CommandIds.FONT, string("Sans"), int(16), int(0)),
                native(Hsp3CommandIds.PICLOAD, string("background.bmp"), int(0)),
                native(Hsp3CommandIds.COLOR, int(1), int(2), int(3)),
                native(Hsp3CommandIds.REDRAW, int(1)),
                native(Hsp3CommandIds.WIDTH, int(800), int(600)),
                native(Hsp3CommandIds.GSEL, int(0)),
                native(Hsp3CommandIds.GCOPY, int(0), int(0), int(0), int(8), int(8)),
                native(Hsp3CommandIds.GMODE, int(3), int(32), int(32), int(128)),
                native(Hsp3CommandIds.GETKEY, variable(0), int(13)),
                native(Hsp3CommandIds.BUFFER, int(1), int(800), int(600)),
                native(Hsp3CommandIds.SCREEN, int(0), int(640), int(480)),
                native(Hsp3CommandIds.BOXF, int(0), int(0), int(20), int(20)),
                native(Hsp3CommandIds.STICK, variable(4), int(0), int(1)),
                native(Hsp3CommandIds.GRECT, int(1), int(2), double(Math.PI / 2), int(20), int(30)),
                native(Hsp3CommandIds.GROTATE, int(1), int(0), int(0), double(0.5), int(32), int(48)),
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(1, snapshot.variables[0])
        assertEquals(heldMask, snapshot.variables[4])
        assertTrue(graphics.calls.contains("mes:hello:0"))
        assertTrue(graphics.calls.contains("title:title"))
        assertTrue(graphics.calls.contains("pos:4,5"))
        assertTrue(graphics.calls.contains("font:Sans,16,0"))
        assertTrue(graphics.calls.contains("picload:background.bmp:0"))
        assertTrue(graphics.calls.contains("color:1,2,3"))
        assertTrue(graphics.calls.contains("redraw:true"))
        assertTrue(graphics.calls.contains("width:800x600"))
        assertTrue(graphics.calls.contains("gsel:0"))
        assertTrue(graphics.calls.any { it.startsWith("gcopy:0:") })
        assertTrue(graphics.calls.contains("gmode:3:32x32:128"))
        assertTrue(graphics.calls.contains("buffer:1:800x600"))
        assertTrue(graphics.calls.contains("screen:0:640x480"))
        assertTrue(graphics.calls.contains("boxf:0,0,20,20"))
        assertTrue(graphics.calls.any { it.startsWith("grect:1,2,1.5707963267948966,20,30") })
        assertTrue(graphics.calls.contains("grotate:1:0.5:32x48"))
    }

    @Test
    fun mmloadMmplayAndMmstopUseTheAudioBackend() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun native(id: Int, vararg args: Hsp3Expression?) =
            Hsp3Instruction.NativeCommand(Hsp3BytecodeDecoder.TYPE_EXTCMD, id, args.toList())
        val storage = MemoryFileStorage(mutableMapOf("theme.ogg" to byteArrayOf(1, 2, 3, 4)))
        val audio = RecordingAudio()
        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(), fileStorage = storage, audio = audio
        ).runSlice(
            listOf(
                native(Hsp3CommandIds.MMLOAD, string("theme.ogg"), int(2), int(0)),
                native(Hsp3CommandIds.MMPLAY, int(2)),
                native(Hsp3CommandIds.MMSTOP, int(2)),
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(listOf("load:2:4:0", "play:2", "stop:2"), audio.calls)
    }

    @Test
    fun noteselNoteaddNotedelNoteloadNotesaveNotegetAndNoteInfoWorkTogether() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun variable(value: Int) = Hsp3Expression(Hsp3ExpressionNode.Variable(value))
        fun noteCommand(id: Int, vararg args: Hsp3Expression?) =
            Hsp3Instruction.NativeCommand(Hsp3BytecodeDecoder.TYPE_INTCMD, id, args.toList())

        val storage = MemoryFileStorage(
            mutableMapOf(
                "input.txt" to "red\ngreen\nblue".toByteArray(Hsp3StringEncoding.WINDOWS_31J),
                "saved.txt" to ByteArray(0)
            )
        )
        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(),
            fileStorage = storage
        ).runSlice(
            listOf(
                Hsp3Instruction.Dimension(4, listOf(int(128)), stringBuffer = true),
                noteCommand(Hsp3BytecodeDecoder.INTCMD_NOTESEL, variable(4)),
                noteCommand(Hsp3BytecodeDecoder.INTCMD_NOTEADD, string("alpha")),
                noteCommand(Hsp3BytecodeDecoder.INTCMD_NOTEADD, string("beta")),
                noteCommand(Hsp3BytecodeDecoder.INTCMD_NOTEGET, variable(5), int(1)),
                Hsp3Instruction.Assign(
                    6, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    Hsp3Expression(Hsp3ExpressionNode.Function(0x00E, listOf(int(0))))
                ),
                noteCommand(Hsp3BytecodeDecoder.INTCMD_NOTESAVE, string("saved.txt")),
                noteCommand(Hsp3BytecodeDecoder.INTCMD_NOTEDEL, int(0)),
                noteCommand(Hsp3BytecodeDecoder.INTCMD_NOTELOAD, string("input.txt")),
                Hsp3Instruction.Assign(
                    7, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    Hsp3Expression(Hsp3ExpressionNode.Function(0x013, listOf(string("green"), int(0))))
                ),
                noteCommand(Hsp3BytecodeDecoder.INTCMD_NOTEGET, variable(8), int(2)),
                noteCommand(Hsp3BytecodeDecoder.INTCMD_NOTEUNSEL),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(Hsp3RuntimeValue.StringValue("beta"), snapshot.values[5])
        assertEquals(2, snapshot.variables[6])
        assertEquals(1, snapshot.variables[7])
        assertEquals(Hsp3RuntimeValue.StringValue("blue"), snapshot.values[8])
        assertEquals(
            "alpha\nbeta",
            String(storage.files.getValue("saved.txt"), Hsp3StringEncoding.WINDOWS_31J)
        )
    }

    @Test
    fun sdimStringBufferExpandsForNoteloadBeyondInitialCapacity() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun variable(index: Int) = Hsp3Expression(Hsp3ExpressionNode.Variable(index))
        val contents = "noteload expands a 16-byte sdim buffer"
        val storage = MemoryFileStorage(
            mutableMapOf(
                "large.txt" to contents.toByteArray(Hsp3StringEncoding.WINDOWS_31J)
            )
        )

        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(), fileStorage = storage
        ).runSlice(
            listOf(
                Hsp3Instruction.Dimension(4, listOf(int(16)), stringBuffer = true),
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_INTCMD,
                    Hsp3BytecodeDecoder.INTCMD_NOTESEL,
                    listOf(variable(4))
                ),
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_INTCMD,
                    Hsp3BytecodeDecoder.INTCMD_NOTELOAD,
                    listOf(string("large.txt"))
                ),
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_INTCMD,
                    Hsp3BytecodeDecoder.INTCMD_NOTEADD,
                    listOf(string("noteadd also grows the selected buffer"))
                ),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(
            Hsp3RuntimeValue.StringValue(contents + "\nnoteadd also grows the selected buffer"),
            snapshot.values[4]
        )
    }

    @Test
    fun multidimensionalSdimStoresAndExpandsEachStringElement() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun variable(index: Int, vararg indices: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Variable(index, indices.map(::int))
        )

        val expandedText = "independent-sdim-cell-".repeat(5)
        assertTrue(expandedText.toByteArray(Hsp3StringEncoding.WINDOWS_31J).size > 64)

        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                // sdim arr, 64, 4, 3
                Hsp3Instruction.Dimension(
                    4, listOf(int(64), int(4), int(3)), stringBuffer = true
                ),
                Hsp3Instruction.Assign(
                    4,
                    Hsp3BytecodeDecoder.CALCCODE_EQ,
                    string(expandedText),
                    arrayIndices = listOf(int(2), int(1))
                ),
                Hsp3Instruction.Assign(
                    5, Hsp3BytecodeDecoder.CALCCODE_EQ, variable(4, 2, 1)
                ),
                Hsp3Instruction.Assign(
                    4,
                    Hsp3BytecodeDecoder.CALCCODE_EQ,
                    string("separate cell"),
                    arrayIndices = listOf(int(1), int(2))
                ),
                Hsp3Instruction.Assign(
                    6, Hsp3BytecodeDecoder.CALCCODE_EQ, variable(4, 1, 2)
                ),
                // The VM accepts all four OpenHSP sdim dimensions as well.
                Hsp3Instruction.Dimension(
                    7, listOf(int(64), int(2), int(2), int(2), int(2)), stringBuffer = true
                ),
                Hsp3Instruction.Assign(
                    7,
                    Hsp3BytecodeDecoder.CALCCODE_EQ,
                    string("four dimensions"),
                    arrayIndices = listOf(int(1), int(0), int(1), int(1))
                ),
                Hsp3Instruction.Assign(
                    8, Hsp3BytecodeDecoder.CALCCODE_EQ, variable(7, 1, 0, 1, 1)
                ),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(
            Hsp3RuntimeValue.StringValue(expandedText),
            snapshot.arrayValues[4 to listOf(2, 1)]
        )
        assertEquals(Hsp3RuntimeValue.StringValue(expandedText), snapshot.values[5])
        assertEquals(
            Hsp3RuntimeValue.StringValue("separate cell"),
            snapshot.arrayValues[4 to listOf(1, 2)]
        )
        assertEquals(Hsp3RuntimeValue.StringValue("separate cell"), snapshot.values[6])
        assertEquals(
            Hsp3RuntimeValue.StringValue("four dimensions"),
            snapshot.arrayValues[7 to listOf(1, 0, 1, 1)]
        )
        assertEquals(Hsp3RuntimeValue.StringValue("four dimensions"), snapshot.values[8])
    }

    @Test
    fun memcpyAndMemsetCopyAndFillBoundedVariableBufferBytes() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun variable(index: Int) = Hsp3Expression(Hsp3ExpressionNode.Variable(index))
        fun intcmd(id: Int, vararg args: Hsp3Expression?) =
            Hsp3Instruction.NativeCommand(Hsp3BytecodeDecoder.TYPE_INTCMD, id, args.toList())

        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.Dimension(1, listOf(int(1))),
                Hsp3Instruction.Dimension(2, listOf(int(1))),
                Hsp3Instruction.Assign(
                    1, Hsp3BytecodeDecoder.CALCCODE_EQ, int(0)
                ),
                Hsp3Instruction.Assign(
                    2, Hsp3BytecodeDecoder.CALCCODE_EQ, int(0x12345678)
                ),
                intcmd(Hsp3BytecodeDecoder.INTCMD_MEMCPY, variable(1), variable(2),
                    int(2), int(0), int(1)),
                intcmd(Hsp3BytecodeDecoder.INTCMD_MEMSET, variable(1),
                    int(0xAB), int(1), int(0)),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(
            Hsp3RuntimeValue.IntegerValue(0x34AB),
            snapshot.arrayValues[1 to listOf(0)]
        )
    }

    @Test
    fun newmodDelmodAndDeffuncReadWriteMinfoModuleFields() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun variable(index: Int) = Hsp3Expression(Hsp3ExpressionNode.Variable(index))
        fun field(index: Int) = Hsp3Expression(Hsp3ExpressionNode.ModuleField(index))
        val manifest = Hsp3ExternalLibraryManifest(
            libraries = emptyList(),
            functions = listOf(
                Hsp3ExternalFunctionInfo(
                    index = 0, libraryIndex = -3, subId = 0, parameterIndex = 0,
                    parameterCount = 2, nameIndex = 0, name = "counter",
                    libraryName = "<HSP module>", stackBytes = 4, flags = 0
                ),
                Hsp3ExternalFunctionInfo(
                    index = 1, libraryIndex = -1, subId = 0, parameterIndex = 2,
                    parameterCount = 1, nameIndex = 0, name = "increment",
                    libraryName = "<HSP module>", stackBytes = 8, flags = 0
                )
            ),
            plugins = emptyList(),
            moduleParameterCount = 3,
            functionInfo2SizeBytes = 0,
            variablePluginTypeCount = 0,
            diagnostics = emptyList(),
            moduleParameters = listOf(
                Hsp3ModuleParameterInfo(0, -5, 0, -1),
                Hsp3ModuleParameterInfo(1, 4, 0, 0),
                Hsp3ModuleParameterInfo(2, -7, 0, 0)
            )
        )
        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(),
            externalLibraries = manifest
        ).runSlice(
            listOf(
                Hsp3Instruction.ModuleCreate(0, 0, listOf(int(5))),
                Hsp3Instruction.ModuleCall(1, listOf(variable(0)), 3),
                Hsp3Instruction.Jump(7),
                Hsp3Instruction.Assign(1, Hsp3BytecodeDecoder.CALCCODE_EQ, field(1)),
                Hsp3Instruction.ModuleFieldAssign(1, Hsp3BytecodeDecoder.CALCCODE_EQ, int(7)),
                Hsp3Instruction.Assign(2, Hsp3BytecodeDecoder.CALCCODE_EQ, field(1)),
                Hsp3Instruction.Return(),
                Hsp3Instruction.ModuleDelete(0),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(Hsp3RuntimeValue.IntegerValue(5), snapshot.values[1])
        assertEquals(Hsp3RuntimeValue.IntegerValue(7), snapshot.values[2])
        assertEquals(Hsp3RuntimeValue.IntegerValue(0), snapshot.values[0])
    }

    @Test
    fun defcfuncUsesFinfoTargetAndReturnsItsRuntimeValue() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun variable(index: Int) = Hsp3Expression(Hsp3ExpressionNode.Variable(index))
        val manifest = Hsp3ExternalLibraryManifest(
            libraries = emptyList(),
            functions = listOf(
                Hsp3ExternalFunctionInfo(
                    index = 0, libraryIndex = -3, subId = 0, parameterIndex = 0,
                    parameterCount = 2, nameIndex = 0, name = "counter",
                    libraryName = "<HSP module>", stackBytes = 4, flags = 0
                ),
                Hsp3ExternalFunctionInfo(
                    index = 1, libraryIndex = -2, subId = 0, parameterIndex = 2,
                    parameterCount = 1, nameIndex = 0, name = "counter_value",
                    libraryName = "<HSP module>", stackBytes = 8, flags = 0
                )
            ),
            plugins = emptyList(),
            moduleParameterCount = 3,
            functionInfo2SizeBytes = 0,
            variablePluginTypeCount = 0,
            diagnostics = emptyList(),
            moduleParameters = listOf(
                Hsp3ModuleParameterInfo(0, -5, 0, -1),
                Hsp3ModuleParameterInfo(1, 4, 0, 0),
                Hsp3ModuleParameterInfo(2, -7, 0, 0)
            )
        )
        val customFunction = Hsp3Expression(
            Hsp3ExpressionNode.ExternalFunction(
                Hsp3BytecodeDecoder.TYPE_MODCMD,
                1,
                listOf(variable(0)),
                targetCodeOffsetBytes = 0x300
            )
        )
        val functionBody = Hsp3Instruction.ModuleFieldAssign(
            1, Hsp3BytecodeDecoder.CALCCODE_EQ, int(11)
        ).also { it.sourceCodeOffset = 0x300 }
        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(),
            externalLibraries = manifest
        ).runSlice(
            listOf(
                Hsp3Instruction.ModuleCreate(0, 0, listOf(int(5))),
                Hsp3Instruction.Assign(2, Hsp3BytecodeDecoder.CALCCODE_EQ, customFunction),
                Hsp3Instruction.Jump(5),
                functionBody,
                Hsp3Instruction.Return(Hsp3Expression(Hsp3ExpressionNode.ModuleField(1))),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(Hsp3RuntimeValue.IntegerValue(11), snapshot.values[2])
    }

    @Test
    fun oncmdRegistersACommandLabelAndOnGotoBranchesByZeroBasedIndex() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun label(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.LabelValue(value))
        )
        val vm = Hsp3VirtualMachine(RecordingGraphics())
        val registered = vm.runSlice(
            listOf(
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_INTCMD,
                    Hsp3BytecodeDecoder.INTCMD_ONCMD,
                    listOf(label(0x120), int(77))
                ),
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, registered.status)
        assertEquals(0x120, vm.commandEventTarget(77))

        val goto = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.OnBranch(int(1), listOf(1, 3), gosub = false),
                Hsp3Instruction.SetInt(0, 10),
                Hsp3Instruction.End,
                Hsp3Instruction.SetInt(1, 20),
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, goto.status)
        assertEquals(null, goto.variables[0])
        assertEquals(20, goto.variables[1])

        val gosub = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.OnBranch(int(0), listOf(2), gosub = true),
                Hsp3Instruction.End,
                Hsp3Instruction.SetInt(3, 33),
                Hsp3Instruction.Return(),
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, gosub.status)
        assertEquals(33, gosub.variables[3])
    }

    @Test
    fun oncmdRegistersLabelWithTwoArgumentGosubForm() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        val vm = Hsp3VirtualMachine(RecordingGraphics())
        val snapshot = vm.runSlice(
            listOf(
                Hsp3Instruction.OnCmdRegister(
                    targetCodeOffset = 0x456,
                    messageId = int(73),
                    gosub = true
                ),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(0x456, vm.commandEventTarget(73))
        assertEquals(true, vm.commandEventUsesGosub(73))
    }

    @Test
    fun standardWindowCommandsDispatchToAndroidHostHooks() {
        fun int(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun string(value: String) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.StringValue(value))
        )
        fun variable(value: Int) = Hsp3Expression(Hsp3ExpressionNode.Variable(value))
        fun ext(id: Int, vararg args: Hsp3Expression?) =
            Hsp3Instruction.NativeCommand(Hsp3BytecodeDecoder.TYPE_EXTCMD, id, args.toList())

        val graphics = RecordingGraphics()
        val snapshot = Hsp3VirtualMachine(graphics).runSlice(
            listOf(
                Hsp3Instruction.Assign(
                    2, Hsp3BytecodeDecoder.CALCCODE_EQ, string("editable text")
                ),
                ext(0x03, string("Continue?"), int(1), string("Question")),
                ext(0x0E, int(3)),
                ext(0x30, int(0), int(2)),
                ext(0x28, variable(2), int(4), int(5), int(9), int(40)),
                ext(0x33, int(1), int(0)),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue(graphics.calls.contains("dialog:Continue?:1:Question"))
        assertTrue(graphics.calls.contains("syscolor:3"))
        assertEquals(1, snapshot.virtualObjects.size)
        val mesbox = snapshot.virtualObjects.single()
        assertEquals(Hsp3VmObjectType.MESBOX, mesbox.type)
        assertEquals("editable text", mesbox.text)
        assertEquals(4, mesbox.x)
        assertEquals(5, mesbox.y)
        assertEquals(4, mesbox.width)
        assertEquals(5, mesbox.height)
        assertEquals(40, mesbox.maxLength)
        assertTrue(graphics.calls.contains("clrobj:0:2"))
        assertTrue(graphics.calls.contains("objmode:1:0"))
    }

    @Test
    fun typeModcmdIsResolvedThroughTheSandboxedModuleShim() {
        val manifest = Hsp3ExternalLibraryManifest(
            libraries = emptyList(),
            functions = listOf(
                Hsp3ExternalFunctionInfo(
                    index = 0, libraryIndex = -1, subId = 0, parameterIndex = 0,
                    parameterCount = 0, nameIndex = 0, name = "demo_func",
                    libraryName = "<HSP module>", stackBytes = 0, flags = 0
                )
            ),
            plugins = emptyList(),
            moduleParameterCount = 0,
            functionInfo2SizeBytes = 0,
            variablePluginTypeCount = 0,
            diagnostics = emptyList()
        )
        val snapshot = Hsp3VirtualMachine(
            RecordingGraphics(),
            externalLibraries = manifest
        ).runSlice(
            listOf(
                Hsp3Instruction.NativeCommand(
                    Hsp3BytecodeDecoder.TYPE_MODCMD, 0, emptyList()
                ),
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue(snapshot.diagnostics.any { it.contains("<hsp module>!demo_func") })
        assertTrue(snapshot.diagnostics.any { it.contains("returned 0") })
    }


    @Test
    fun implicitPValArraysAutoExpandAndLengthReadsDimensionMetadata() {
        fun integer(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun variable(index: Int) = Hsp3Expression(Hsp3ExpressionNode.Variable(index))
        fun length(functionId: Int, variableIndex: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Function(functionId, listOf(variable(variableIndex)))
        )

        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.Assign(20, Hsp3BytecodeDecoder.CALCCODE_EQ, integer(7)),
                Hsp3Instruction.Assign(
                    20, Hsp3BytecodeDecoder.CALCCODE_EQ, integer(11),
                    arrayIndices = listOf(integer(2))
                ),
                Hsp3Instruction.Assign(
                    20, Hsp3BytecodeDecoder.CALCCODE_EQ, integer(13),
                    arrayIndices = listOf(integer(5))
                ),
                Hsp3Instruction.Assign(
                    0, Hsp3BytecodeDecoder.CALCCODE_EQ, length(0x003, 20)
                ),
                Hsp3Instruction.Dimension(21, listOf(integer(2), integer(3))),
                Hsp3Instruction.Assign(
                    21, Hsp3BytecodeDecoder.CALCCODE_EQ, integer(99),
                    arrayIndices = listOf(integer(1), integer(5))
                ),
                Hsp3Instruction.Assign(
                    1, Hsp3BytecodeDecoder.CALCCODE_EQ, length(0x003, 21)
                ),
                Hsp3Instruction.Assign(
                    2, Hsp3BytecodeDecoder.CALCCODE_EQ, length(0x004, 21)
                ),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(6, snapshot.variables[0])
        assertEquals(2, snapshot.variables[1])
        assertEquals(6, snapshot.variables[2])
        assertEquals(Hsp3RuntimeValue.IntegerValue(7), snapshot.arrayValues[20 to listOf(0)])
        assertEquals(Hsp3RuntimeValue.IntegerValue(11), snapshot.arrayValues[20 to listOf(2)])
        assertEquals(Hsp3RuntimeValue.IntegerValue(13), snapshot.arrayValues[20 to listOf(5)])
        assertEquals(Hsp3RuntimeValue.IntegerValue(99), snapshot.arrayValues[21 to listOf(1, 5)])
    }

    @Test
    fun limitAndLimitfDoNotCrashWhenUpperBoundIsBelowLowerBound() {
        fun integer(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun number(value: Double) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.DoubleValue(value))
        )
        fun intFunction(id: Int, vararg values: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Function(id, values.map(::integer))
        )
        fun doubleFunction(id: Int, vararg values: Double) = Hsp3Expression(
            Hsp3ExpressionNode.Function(id, values.map(::number))
        )

        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.Assign(
                    0, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    intFunction(0x011, 5, 0, -100)
                ),
                Hsp3Instruction.Assign(
                    1, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    intFunction(0x011, -5, 0, -100)
                ),
                Hsp3Instruction.Assign(
                    2, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    intFunction(0x011, 5, 0, 10)
                ),
                Hsp3Instruction.Assign(
                    3, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    doubleFunction(0x189, 5.0, 0.0, -100.0)
                ),
                Hsp3Instruction.Assign(
                    4, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    doubleFunction(0x189, -5.0, 0.0, -100.0)
                ),
                Hsp3Instruction.Assign(
                    5, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    doubleFunction(0x189, 5.0, 0.0, 10.0)
                ),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(-100, snapshot.variables[0])
        assertEquals(0, snapshot.variables[1])
        assertEquals(5, snapshot.variables[2])
        assertEquals(-100.0, snapshot.values[3]?.asDouble())
        assertEquals(0.0, snapshot.values[4]?.asDouble())
        assertEquals(5.0, snapshot.values[5]?.asDouble())
    }

    @Test
    fun seteaseAndGeteaseUseOpenHspEasingState() {
        fun integer(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun number(value: Double) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.DoubleValue(value))
        )
        fun function(value: Int, max: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Function(0x012, listOf(integer(value), integer(max)))
        )
        fun setEase(start: Double, end: Double, type: Int) = Hsp3Instruction.NativeCommand(
            Hsp3BytecodeDecoder.TYPE_INTCMD,
            Hsp3BytecodeDecoder.INTCMD_SETEASE,
            listOf(number(start), number(end), integer(type))
        )

        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                setEase(0.0, 100.0, 1),
                Hsp3Instruction.Assign(1, Hsp3BytecodeDecoder.CALCCODE_EQ, function(2048, 4096)),
                setEase(10.0, 20.0, 4096),
                Hsp3Instruction.Assign(2, Hsp3BytecodeDecoder.CALCCODE_EQ, function(4096, 0)),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertEquals(25, snapshot.variables[1])
        assertEquals(20, snapshot.variables[2])
    }

    @Test
    fun inlineDefcfuncExecutionSharesTheOuterInstructionBudget() {
        val manifest = Hsp3ExternalLibraryManifest(
            libraries = emptyList(),
            functions = listOf(
                Hsp3ExternalFunctionInfo(
                    index = 0, libraryIndex = -2, subId = 0, parameterIndex = 0,
                    parameterCount = 0, nameIndex = 0, name = "run_forever",
                    libraryName = "<HSP module>", stackBytes = 0, flags = 0
                )
            ),
            plugins = emptyList(),
            moduleParameterCount = 0,
            functionInfo2SizeBytes = 0,
            variablePluginTypeCount = 0,
            diagnostics = emptyList()
        )
        val call = Hsp3Expression(
            Hsp3ExpressionNode.ExternalFunction(
                Hsp3BytecodeDecoder.TYPE_MODCMD,
                0,
                emptyList(),
                targetCodeOffsetBytes = 0x200
            )
        )
        val functionLoop = Hsp3Instruction.Jump(2).also { it.sourceCodeOffset = 0x200 }
        val vm = Hsp3VirtualMachine(
            RecordingGraphics(),
            externalLibraries = manifest,
            collectRuntimeDiagnostics = true
        )

        val snapshot = vm.runSlice(
            listOf(
                Hsp3Instruction.Assign(0, Hsp3BytecodeDecoder.CALCCODE_EQ, call),
                Hsp3Instruction.End,
                functionLoop
            ),
            instructionBudget = 5
        )

        assertEquals(Hsp3VmStatus.YIELDED, snapshot.status)
        assertEquals(5L, snapshot.executedInstructions)
        assertTrue(snapshot.runtimeDiagnostics.any {
            it.message.contains("inline execution budget")
        })
    }

    @Test
    fun invalidScreenOperandsAreReportedAndPlaceholderDoesNotBecomeARealSurface() {
        fun integer(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun command(id: Int, vararg args: Hsp3Expression?) =
            Hsp3Instruction.NativeCommand(Hsp3CommandIds.TYPE_EXTCMD, id, args.toList())

        val graphics = Hsp3DiagnosticGraphics { null }
        try {
            val snapshot = Hsp3VirtualMachine(
                graphics = graphics,
                collectRuntimeDiagnostics = true
            ).runSlice(
                listOf(
                    command(Hsp3CommandIds.SCREEN, integer(1), integer(0), integer(0)),
                    command(Hsp3CommandIds.GSEL, integer(1)),
                    command(Hsp3CommandIds.SCREEN, integer(1), integer(64), integer(64)),
                    Hsp3Instruction.End
                )
            )

            assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
            assertEquals(1, snapshot.runtimeDiagnostics.size)
            assertTrue(snapshot.runtimeDiagnostics.single().message.contains("arg[1]=0"))
            assertTrue(snapshot.runtimeDiagnostics.single().message.contains("arg[2]=0"))
            assertEquals(64 to 64, graphics.surfaceSize(1))
        } finally {
            graphics.close()
        }
    }


    @Test
    fun varptrReturnsSandboxedVirtualAddressAndSetsStrsize() {
        fun variable(index: Int) = Hsp3Expression(Hsp3ExpressionNode.Variable(index))
        val snapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(
            listOf(
                Hsp3Instruction.SetInt(20, 123),
                Hsp3Instruction.Assign(
                    0, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    Hsp3Expression(Hsp3ExpressionNode.Function(0x00C, listOf(variable(20))))
                ),
                Hsp3Instruction.Assign(
                    1, Hsp3BytecodeDecoder.CALCCODE_EQ,
                    Hsp3Expression(Hsp3ExpressionNode.SystemVariable(6))
                ),
                Hsp3Instruction.End
            )
        )
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue((snapshot.variables[0] ?: 0) >= 0x10000)
        assertEquals(Int.SIZE_BYTES, snapshot.variables[1])
    }

    private class RecordingAudio : Hsp3AudioPlayer {
        val calls = mutableListOf<String>()
        override fun load(bank: Int, encodedAudio: ByteArray, mode: Int) {
            calls += "load:$bank:${encodedAudio.size}:$mode"
        }
        override fun play(bank: Int) { calls += "play:$bank" }
        override fun stop(bank: Int) { calls += "stop:$bank" }
        override fun close() = Unit
    }

    private class MemoryFileStorage(
        val files: MutableMap<String, ByteArray>
    ) : Hsp3FileStorage {
        override fun read(name: String): ByteArray? = files[name]?.copyOf()

        override fun write(name: String, offset: Int, bytes: ByteArray) {
            val existing = files[name] ?: throw java.io.IOException("Missing output file.")
            val result = existing.copyOf(maxOf(existing.size, offset + bytes.size))
            bytes.copyInto(result, destinationOffset = offset)
            files[name] = result
        }
    }

    @Test
    fun deepNestedGosubAndRepeatStacksDoNotHitArtificialDepthCaps() {
        val gosub = mutableListOf<Hsp3Instruction>()
        val nesting = 300
        for (index in 0 until nesting) {
            gosub += Hsp3Instruction.Gosub(2 + index * 2)
            gosub += if (index == 0) Hsp3Instruction.End else Hsp3Instruction.Return()
        }
        gosub += Hsp3Instruction.Return()
        val callSnapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(gosub, instructionBudget = 10_000)
        assertEquals(Hsp3VmStatus.ENDED, callSnapshot.status)

        val loops = buildList {
            repeat(nesting) { add(Hsp3Instruction.Repeat(1)) }
            repeat(nesting) { add(Hsp3Instruction.Loop) }
            add(Hsp3Instruction.End)
        }
        val loopSnapshot = Hsp3VirtualMachine(RecordingGraphics()).runSlice(loops, instructionBudget = 10_000)
        assertEquals(Hsp3VmStatus.ENDED, loopSnapshot.status)
    }

    @Test
    fun hiddenZeroSizedScreenUsesSafeBackingSurfaceAndOmittedSizesUseOpenHspDefaults() {
        fun integer(value: Int) = Hsp3Expression(
            Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
        )
        fun command(id: Int, vararg args: Hsp3Expression?) = Hsp3Instruction.NativeCommand(
            Hsp3BytecodeDecoder.TYPE_EXTCMD, id, args.toList()
        )

        val graphics = RecordingGraphics()
        val snapshot = Hsp3VirtualMachine(graphics).runSlice(
            listOf(
                command(
                    Hsp3CommandIds.SCREEN,
                    integer(1), integer(0), integer(0), integer(2), integer(-100), integer(-100)
                ),
                command(Hsp3CommandIds.BUFFER, integer(2), null, null),
                command(Hsp3CommandIds.BGSCREEN, integer(3), null, null),
                Hsp3Instruction.End
            )
        )

        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue(graphics.calls.contains("screen:1:1x1"))
        assertTrue(graphics.calls.contains("buffer:2:640x480"))
        assertTrue(graphics.calls.contains("buffer:3:640x480"))
    }

    @Test
    fun nativeWindowAndDrawingCommandsAcceptMultipleWindowIds() {
        fun integer(value: Int) = Hsp3Expression(Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value)))
        fun command(id: Int, vararg args: Int) = Hsp3Instruction.NativeCommand(
            Hsp3BytecodeDecoder.TYPE_EXTCMD, id, args.map { integer(it) }
        )
        val graphics = RecordingGraphics()
        val snapshot = Hsp3VirtualMachine(graphics).runSlice(listOf(
            command(Hsp3CommandIds.SCREEN, 0, 320, 240),
            command(Hsp3CommandIds.SCREEN, 2, 160, 120),
            command(Hsp3CommandIds.BUFFER, 3, 64, 64),
            command(Hsp3CommandIds.BGSCREEN, 4, 80, 80),
            command(Hsp3CommandIds.GSEL, 2),
            command(Hsp3CommandIds.GCOPY, 3, 0, 0, 16, 16),
            command(Hsp3CommandIds.CELDIV, 3, 8, 8, 0, 0),
            command(Hsp3CommandIds.CELPUT, 3, 1, 1, 1, 0),
            command(Hsp3CommandIds.GMODE, 7, 16, 16, 255),
            command(Hsp3CommandIds.LINE, 0, 0, 10, 10),
            command(Hsp3CommandIds.CIRCLE, 0, 0, 8, 8, 1),
            command(Hsp3CommandIds.HSVCOLOR, 120, 255, 255),
            command(Hsp3CommandIds.GRADF, 0, 0, 20, 20, 0, 0x0000FF, 0x00FF00),
            command(Hsp3CommandIds.BMPSAVE, 0),
            Hsp3Instruction.End
        ))
        assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
        assertTrue(graphics.calls.contains("screen:2:160x120"))
        assertTrue(graphics.calls.contains("buffer:3:64x64"))
        assertTrue(graphics.calls.contains("buffer:4:80x80"))
        assertTrue(graphics.calls.contains("gsel:2"))
        assertTrue(graphics.calls.any { it.startsWith("gcopy:3:") })
        assertTrue(graphics.calls.any { it.startsWith("celput:3:") })
    }
    @Test
    fun diagnosticVmCollectsMultipleRuntimeFailuresAndKeepsScanning() {
        val graphics = Hsp3DiagnosticGraphics { null }
        try {
            fun integer(value: Int) = Hsp3Expression(
                Hsp3ExpressionNode.Literal(Hsp3RuntimeValue.IntegerValue(value))
            )
            val first = Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_EXTCMD,
                Hsp3CommandIds.SCREEN,
                listOf(integer(0), integer(9000), integer(120))
            ).also { it.sourceCodeOffset = 0x5E8 }
            val second = Hsp3Instruction.NativeCommand(
                Hsp3BytecodeDecoder.TYPE_EXTCMD,
                Hsp3CommandIds.BUFFER,
                listOf(integer(2), integer(8192), integer(8192))
            ).also { it.sourceCodeOffset = 0x620 }
            val snapshot = Hsp3VirtualMachine(
                graphics = graphics,
                collectRuntimeDiagnostics = true
            ).runSlice(
                listOf(
                    first,
                    second,
                    Hsp3Instruction.SetInt(77, 1234),
                    Hsp3Instruction.End
                )
            )

            assertEquals(Hsp3VmStatus.ENDED, snapshot.status)
            assertEquals(1234, snapshot.variables[77])
            assertEquals(2, snapshot.runtimeDiagnostics.size)
            assertEquals(0x5E8, snapshot.runtimeDiagnostics[0].codeOffset)
            assertEquals(0x620, snapshot.runtimeDiagnostics[1].codeOffset)
            assertEquals(Hsp3CommandIds.TYPE_EXTCMD, snapshot.runtimeDiagnostics[0].commandType)
            assertEquals(Hsp3CommandIds.SCREEN, snapshot.runtimeDiagnostics[0].commandId)
            assertEquals(Hsp3CommandIds.BUFFER, snapshot.runtimeDiagnostics[1].commandId)
            assertTrue(snapshot.runtimeDiagnostics.all {
                it.exceptionType == "IllegalArgumentException" &&
                    it.hostLocation.contains("Hsp3DiagnosticGraphics.createSurface")
            })
            assertTrue(snapshot.runtimeDiagnostics[0].message.contains("9000x120"))
            assertTrue(snapshot.runtimeDiagnostics[1].message.contains("pixels total"))
        } finally {
            graphics.close()
        }
    }

    private class RecordingGraphics : Hsp3Graphics {
        val calls = mutableListOf<String>()
        private var cursorX = 0
        private var cursorY = 0

        override fun currentPosition(): Pair<Int, Int> = cursorX to cursorY

        override fun screen(id: Int, width: Int, height: Int) {
            calls += "screen:$id:${width}x$height"
        }

        override fun buffer(id: Int, width: Int, height: Int) {
            calls += "buffer:$id:${width}x$height"
        }

        override fun gsel(id: Int) {
            calls += "gsel:$id"
        }

        override fun cls(mode: Int) {
            calls += "cls:$mode"
        }

        override fun title(value: String) {
            calls += "title:$value"
        }

        override fun width(width: Int, height: Int) {
            calls += "width:${width}x$height"
        }

        override fun palette(arguments: List<Hsp3RuntimeValue?>) {
            calls += "palette"
        }

        override fun grect(centerX: Int, centerY: Int, angleRadians: Double, width: Int, height: Int) {
            calls += "grect:$centerX,$centerY,$angleRadians,$width,$height"
        }

        override fun picload(name: String) {
            calls += "picload:$name"
        }

        override fun picload(name: String, mode: Int) {
            calls += "picload:$name:$mode"
        }

        override fun celload(name: String, id: Int, mode: Int): Int {
            calls += "celload:$name:$id:$mode"
            return if (id >= 0) id else 7
        }

        override fun celdiv(id: Int, cellWidth: Int, cellHeight: Int, baseX: Int, baseY: Int) {
            calls += "celdiv:$id:${cellWidth}x$cellHeight:$baseX,$baseY"
        }

        override fun gcopy(
            sourceId: Int,
            sourceX: Int,
            sourceY: Int,
            width: Int,
            height: Int,
            destX: Int,
            destY: Int
        ) {
            calls += "gcopy:$sourceId:$sourceX,$sourceY,$width,$height:$destX,$destY"
        }

        override fun gzoom(
            destWidth: Int, destHeight: Int, sourceId: Int, sourceX: Int, sourceY: Int,
            sourceWidth: Int, sourceHeight: Int, quality: Int
        ) {
            calls += "gzoom:${destWidth}x$destHeight:$sourceId:${sourceWidth}x$sourceHeight"
        }

        override fun grotate(
            sourceId: Int, sourceX: Int, sourceY: Int, angleRadians: Double,
            destWidth: Int, destHeight: Int
        ) {
            calls += "grotate:$sourceId:$angleRadians:${destWidth}x$destHeight"
        }

        override fun celput(id: Int, cellIndex: Int, zoomX: Double, zoomY: Double, angleRadians: Double) {
            calls += "celput:$id:$cellIndex:$zoomX:$zoomY:$angleRadians"
        }

        override fun gmode(mode: Int, copyWidth: Int, copyHeight: Int, alpha: Int) {
            calls += "gmode:$mode:${copyWidth}x$copyHeight:$alpha"
        }

        override fun boxf(x1: Int, y1: Int, x2: Int, y2: Int) {
            calls += "boxf:$x1,$y1,$x2,$y2"
        }

        override fun mes(value: String) {
            calls += "mes:$value"
        }

        override fun mes(value: String, flags: Int) {
            calls += "mes:$value:$flags"
        }

        override fun pos(x: Int, y: Int) {
            cursorX = x
            cursorY = y
            calls += "pos:$x,$y"
        }

        override fun color(red: Int, green: Int, blue: Int) {
            calls += "color:$red,$green,$blue"
        }

        override fun font(name: String, size: Int, style: Int) {
            calls += "font:$name,$size,$style"
        }

        override fun gmode(mode: Int, alpha: Int) {
            calls += "gmode:$mode,$alpha"
        }

        override fun redraw(enabled: Boolean) {
            calls += "redraw:$enabled"
        }

        override fun dialog(message: String, type: Int, title: String): Int {
            calls += "dialog:$message:$type:$title"
            return 1
        }

        override fun syscolor(index: Int) {
            calls += "syscolor:$index"
        }

        override fun mesbox(value: String, x: Int, y: Int, flags: Int, maxLength: Int) {
            calls += "mesbox:$value:$x,$y:$flags:$maxLength"
        }

        override fun clrobj(start: Int, end: Int) {
            calls += "clrobj:$start:$end"
        }

        override fun objmode(mode: Int, tabMove: Int) {
            calls += "objmode:$mode:$tabMove"
        }

        override fun close() = Unit
    }
}
