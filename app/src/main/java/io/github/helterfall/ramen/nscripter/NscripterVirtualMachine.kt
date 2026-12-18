package io.github.helterfall.ramen.nscripter

import java.io.IOException
import java.io.Serializable
import java.util.Calendar
import java.util.Locale

data class NscripterSpriteState(
    val number: Int, val image: String, val x: Int, val y: Int,
    val opacity: Int = 255, val visible: Boolean = true,
    val transparency: String = "a", val maskFile: String? = null, val colorKey: String? = null,
    val layer: Int = 0, val scaleX: Int = 100, val scaleY: Int = 100,
    val rotationDegrees: Int = 0, val cellCount: Int = 1,
    val frameDurationsMillis: List<Int> = emptyList(), val loopMode: Int = 3,
    val bitmapWidth: Int = 1, val bitmapHeight: Int = 1,
    val stringSprite: NscripterStringSprite? = null
) : Serializable

data class NscripterHotspot(
    val buttonNumber: Int, val x: Int, val y: Int, val width: Int, val height: Int,
    val spriteNumber: Int? = null,
    val label: String = "",
    val buttonImage: String? = null,
    val sourceX: Int = 0,
    val sourceY: Int = 0
) : Serializable

data class NscripterTextButton(
    val number: Int,
    val start: Int,
    val end: Int
) : Serializable

data class NscripterChoice(val label: String, val destination: String) : Serializable
data class NscripterMenuItem(val label: String, val action: String) : Serializable
data class NscripterMenuWindowStyle(
    val fontSizeX: Int = 26, val fontSizeY: Int = 26,
    val pitchX: Int = 0, val pitchY: Int = 2,
    val bold: Boolean = true, val shadow: Boolean = true,
    val color: String = "#999999"
) : Serializable
data class NscripterEffectDefinition(
    val effectType: Int, val durationMillis: Int, val maskFile: String? = null,
    val effectColor: String? = null
) : Serializable

data class NscripterTextWindow(
    val x: Int = 0, val y: Int = 0, val width: Int = 640, val height: Int = 480,
    val textX: Int = 8, val textY: Int = 16, val columns: Int = 23,
    val lines: Int = 16, val fontSizeX: Int = 26, val fontSizeY: Int = 26,
    val pitchX: Int = 0, val pitchY: Int = 2, val speed: Int = 0,
    val bold: Boolean = true, val shadow: Boolean = true,
    val isWindow: Boolean = false, val color: String = "#999999",
    val backgroundImage: String? = null,
    val textAreaWidthPixels: Int? = null
) : Serializable

data class NscripterSceneState(
    val background: String? = null, val backgroundColor: String? = "#000000",
    val backgroundEffect: Int = 1, val sprites: List<NscripterSpriteState> = emptyList(),
    val buttons: List<NscripterHotspot> = emptyList(),
    val choices: List<NscripterChoice> = emptyList(),
    val menu: List<NscripterMenuItem> = emptyList(), val dialogue: String = "",
    val textButtons: List<NscripterTextButton> = emptyList(),
    val buttonWaitActive: Boolean = false,
    val textButtonWaitActive: Boolean = false,
    val textButtonsEnabled: Boolean = true,
    val pressedTextButtonNumber: Int? = null,
    val linkColor: String = "#FFFF00",
    val linkHoverColor: String = "#00FFFF",
    val rightClickEnabled: Boolean = true,
    val speaker: String? = null, val caption: String = "Ramen",
    val textWindow: NscripterTextWindow = NscripterTextWindow(),
    val textWindowVisible: Boolean = true, val windowBack: Boolean = false,
    val windowEffect: Int = 10, val windowEffectMillis: Int = 0,
    val buttonDefinition: String? = null,
    val eraseTextWindowDuringEffect: Boolean = true,
    val selectMouseOverColor: String = "#FFFF00",
    val selectMouseOffColor: String = "#FFFFFF",
    val clickIndicatorVisible: Boolean = false,
    val clickIndicatorX: Int = 0, val clickIndicatorY: Int = 0,
    val isTyping: Boolean = false,
    val menuWindowStyle: NscripterMenuWindowStyle = NscripterMenuWindowStyle(),
    val useWheel: Boolean = false,
    val quakeAmplitude: Int = 0, val quakeDurationMillis: Int = 0,
    val quakeAxis: String = "both", val quakeSequence: Int = 0
) : Serializable

data class NscripterSavedGame(
    val programCounter: Int, val integerVariables: HashMap<String, Int>,
    val stringVariables: HashMap<String, String>, val scene: NscripterSceneState,
    val savedAtEpochMillis: Long
) : Serializable

interface NscripterSaveStore {
    fun exists(slot: Int): Boolean
    fun save(slot: Int, savedGame: NscripterSavedGame)
    fun load(slot: Int): NscripterSavedGame?
}

sealed class NscripterVmYield {
    data class Frame(
        val scene: NscripterSceneState,
        val effectDurationMillis: Int = 0,
        val effectType: Int = 1,
        val effectMaskFile: String? = null,
        val effectColor: String? = null
    ) : NscripterVmYield()
    data class Dialogue(val scene: NscripterSceneState) : NscripterVmYield()
    data class TimedWait(val milliseconds: Int, val scene: NscripterSceneState) : NscripterVmYield()
    data class ButtonWait(val scene: NscripterSceneState, val textButton: Boolean) : NscripterVmYield()
    data class ChoiceWait(val scene: NscripterSceneState) : NscripterVmYield()
    data class Finished(val scene: NscripterSceneState) : NscripterVmYield()
}

data class NscripterAudioAction(
    val channel: Int, val fileName: String?, val loop: Boolean, val stop: Boolean,
    val volumePercent: Int? = null
)

class NscripterVirtualMachine internal constructor(
    private val program: NscripterScriptProgram,
    private val saveStore: NscripterSaveStore,
    private val traceRecorder: NscripterSceneTraceIO? = null,
    private val spriteDimensions: (String, String) -> Pair<Int, Int>? = { _, _ -> null }
) {
    private data class DeferredIfActions(
        val actions: List<String>,
        val source: NscripterInstruction
    )
    private data class LoopFrame(
        val variable: String, val endValue: Int, val step: Int, val bodyPc: Int
    )
    private enum class WaitState { NONE, TAP, TAP_CONTINUE, PAGE, TIMER, TYPEWRITER, BUTTON, TEXT_BUTTON, CHOICE }
    private data class TextPrintStep(
        val text: String? = null, val delayMillis: Int = 0, val skippable: Boolean = true
    )

    private var pc = program.defineInstruction ?: program.startInstruction
    private var waitState = WaitState.NONE
    private var buttonResultVariable: String? = null
    private var deleteButtonsAfterWait = false
    private val loops = ArrayList<LoopFrame>()
    private val callStack = java.util.ArrayDeque<Int>()
    private val deferredIfActions = HashMap<Int, DeferredIfActions>()
    private val integerVariables = HashMap<String, Int>()
    private val stringVariables = HashMap<String, String>()
    private val numericAliases = HashMap<String, Int>()
    private val integerLimits = HashMap<String, IntRange>()
    private val audioActions = ArrayList<NscripterAudioAction>()
    private var saveEnabled = true
    private var saveCapacity = 9
    private var clickWaitCharacters = ""
    private var clickWaitPageThreshold = 0
    private var defaultSpeeds = listOf(50, 20, 0)
    private var selectedDefaultSpeed = 20
    private val effectDefinitions = HashMap<Int, NscripterEffectDefinition>()
    private var textGosubDestination: String? = null
    private var textGosubCallStackDepth: Int? = null
    private var rightClickGosubDestination: String? = null
    private var rightClickGosubCallStackDepth: Int? = null
    private var textGosubReturnWait: WaitState? = null
    private var rightClickGosubReturnWait: WaitState? = null
    private var pendingTextClearAfterLine = false
    private var nextTextButtonNumber = 1
    private var skipMode = false
    private var autoMode = false
    private var autoModeTimeMillis = 1500
    private var restoreTextWindowAfterErase = false
    private var disableTextButtonsForNextWait = false
    private var pendingTextSteps: List<TextPrintStep>? = null
    private var pendingTextIndex = 0
    private var pendingWaitMillis = 0
    private var pendingTextFinishWait = WaitState.NONE
    private var pendingTextShowCursor = false
    private var pendingCursorDialogue = ""
    private var currentPrintPauseSkippable = true
    var archiveEnabled: Boolean = true
        private set
    private var scene = NscripterSceneState(
        textWindow = NscripterTextWindow(
            width = program.screenWidth, height = program.screenHeight
        )
    )

    fun resume(): NscripterVmYield {
        if (skipMode && textGosubCallStackDepth == null && rightClickGosubCallStackDepth == null) {
            when (waitState) {
                WaitState.TAP, WaitState.PAGE, WaitState.TAP_CONTINUE, WaitState.TIMER -> {
                    val oldWait = waitState
                    waitState = WaitState.NONE
                    scene = scene.copy(
                        dialogue = if (oldWait == WaitState.PAGE || oldWait == WaitState.TAP) "" else scene.dialogue,
                        textButtons = if (oldWait == WaitState.PAGE || oldWait == WaitState.TAP) emptyList() else scene.textButtons,
                        clickIndicatorVisible = false
                    )
                }
                WaitState.TYPEWRITER -> fastForwardPendingText()
                WaitState.NONE, WaitState.BUTTON, WaitState.TEXT_BUTTON, WaitState.CHOICE -> Unit
            }
        }
        when (waitState) {
            WaitState.TAP, WaitState.TAP_CONTINUE, WaitState.PAGE ->
                return NscripterVmYield.Dialogue(scene)
            WaitState.TIMER -> return NscripterVmYield.TimedWait(pendingWaitMillis, scene)
            WaitState.TYPEWRITER -> return NscripterVmYield.TimedWait(pendingWaitMillis, scene)
            WaitState.BUTTON, WaitState.TEXT_BUTTON ->
                return NscripterVmYield.ButtonWait(scene, waitState == WaitState.TEXT_BUTTON)
            WaitState.CHOICE -> return NscripterVmYield.ChoiceWait(scene)
            WaitState.NONE -> Unit
        }

        pendingTextSteps?.let {
            val pendingYield = advancePendingText()
            if (pendingYield != null) return pendingYield
        }

        var executed = 0
        while (pc in program.instructions.indices && executed++ < MAX_COMMANDS_PER_SLICE) {
            val instructionPc = pc
            val instruction = program.instructions[pc++]
            val args = splitNscripterArguments(instruction.arguments)
            if (traceRecorder?.isTraceRecording == true) {
                traceRecorder.recordTrace(
                    "vm_instruction",
                    linkedMapOf(
                        "pcBefore" to instructionPc,
                        "pcAfterFetch" to pc,
                        "sourceLine" to instruction.sourceLine,
                        "command" to instruction.command,
                        "arguments" to instruction.arguments.take(4_000),
                        "speaker" to instruction.speaker,
                        "waitState" to waitState.name,
                        "callStack" to callStack.toList(),
                        "integerVariables" to integerVariables.toSortedMap(),
                        "stringVariables" to stringVariables.toSortedMap().mapValues { it.value.take(2_000) },
                        "scene" to scene.toTraceSnapshot()
                    )
                )
            }
            when (instruction.command) {
                "text" -> {
                    if (pendingTextClearAfterLine) {
                        scene = scene.copy(
                            dialogue = "", textButtons = emptyList(),
                            clickIndicatorVisible = false, clickIndicatorX = 0, clickIndicatorY = 0
                        )
                        pendingTextClearAfterLine = false
                    }
                    val rawText = interpolate(instruction.arguments).trimEnd()
                    val pageWait = rawText.endsWith("\\")
                    val clickWait = rawText.endsWith("@")
                    val suppressNewline = rawText.endsWith("/")
                    val visibleText = if (pageWait || clickWait || suppressNewline) rawText.dropLast(1) else rawText
                    val suppressedClickChar = visibleText.length >= 2 &&
                        visibleText.last() in clickWaitCharacters &&
                        visibleText[visibleText.lastIndex - 1] == '_'
                    val displayTextWithButtons = if (suppressedClickChar) {
                        visibleText.removeRange(visibleText.lastIndex - 1, visibleText.lastIndex)
                    } else visibleText
                    val (displayText, inlineButtons) = parseInlineTextButtons(displayTextWithButtons)
                    val clickCharacter = displayText.lastOrNull()?.let { it in clickWaitCharacters } == true &&
                        !suppressedClickChar
                    val nextCommand = program.instructions.getOrNull(pc)?.command
                    val nextIsText = nextCommand == "text"
                    val nextIsButtonWait = nextCommand == "btnwait" ||
                        nextCommand == "textbtnwait" || nextCommand == "btnwait2"
                    val pageByClickCharacter = clickCharacter && clickWaitPageThreshold > 0 &&
                        (scene.dialogue.count { it == '\n' } + displayText.count { it == '\n' }) >=
                        (scene.textWindow.lines - clickWaitPageThreshold).coerceAtLeast(1)
                    val appendNewline = !suppressNewline &&
                        (nextIsText || pageWait || clickWait || clickCharacter)
                    pendingCursorDialogue = scene.dialogue + displayText
                    val appendedText = displayText + if (appendNewline) "\n" else ""
                    val buttonOffset = scene.dialogue.length
                    pendingTextSteps = createTextPrintSteps(appendedText)
                    pendingTextIndex = 0
                    pendingTextFinishWait = when {
                        pageWait || pageByClickCharacter -> WaitState.PAGE
                        clickWait || clickCharacter -> WaitState.TAP_CONTINUE
                        !nextIsText && !nextIsButtonWait && !suppressNewline -> WaitState.TAP_CONTINUE
                        else -> WaitState.NONE
                    }
                    pendingTextShowCursor =
                        pageWait || clickWait || clickCharacter || !nextIsText && !nextIsButtonWait && !suppressNewline
                    currentPrintPauseSkippable = true
                    scene = scene.copy(
                        speaker = instruction.speaker ?: scene.speaker,
                        choices = emptyList(),
                        textButtons = scene.textButtons + inlineButtons.map {
                            it.copy(start = it.start + buttonOffset, end = it.end + buttonOffset)
                        },
                        clickIndicatorVisible = false,
                        isTyping = pendingTextSteps!!.isNotEmpty()
                    )
                    val pendingYield = advancePendingText()
                    if (pendingYield != null) return pendingYield
                }
                "bg" -> {
                    val image = args.firstOrNull()?.let(::resolveString)
                    val effect = args.getOrNull(1)?.let(::value) ?: 1
                    scene = if (image.isNullOrBlank()) {
                        scene.copy(background = null, backgroundColor = "#000000", backgroundEffect = effect)
                    } else if (image.equals("black", true) || image.equals("white", true) || image.startsWith("#")) {
                        scene.copy(background = null, backgroundColor = image, backgroundEffect = effect)
                    } else {
                        scene.copy(background = image, backgroundColor = null, backgroundEffect = effect)
                    }
                    resolveEffectFrame(effect)?.let { return it }
                }
                "lsp", "lsph" -> executeSpriteLoad(instruction, args, affine = false)
                "lsp2" -> executeSpriteLoad(instruction, args, affine = true)
                "msp", "msp2" -> executeSpriteMove(instruction, args, affine = instruction.command == "msp2")
                "csp", "csp2" -> executeSpriteClear(
                    value(args.firstOrNull() ?: "0"),
                    affine = instruction.command == "csp2"
                )
                "vsp" -> {
                    requireArgs(instruction, args, 2)
                    val number = value(args[0])
                    val visible = value(args[1]) != 0
                    scene = scene.copy(sprites = scene.sprites.map { sprite ->
                        if (sprite.layer == 0 && sprite.number == number) sprite.copy(visible = visible) else sprite
                    })
                }
                "quake", "quakey", "quakex" -> return executeQuake(instruction, args)
                "textclear" -> scene = scene.copy(
                    dialogue = "", speaker = null, textButtons = emptyList(),
                    textButtonWaitActive = false, clickIndicatorVisible = false,
                    isTyping = false, clickIndicatorX = 0, clickIndicatorY = 0
                )
                "repaint" -> return NscripterVmYield.Frame(scene)
                "print" -> {
                    val effectId = args.firstOrNull()?.let(::value) ?: 1
                    val color = args.getOrNull(1)?.let(::resolveString)?.takeIf { it.startsWith("#") }
                    resolveEffectFrame(effectId, color)?.let { return it }
                }
                "windowback" -> scene = scene.copy(windowBack = true)
                "btndef" -> {
                    val rawDefinition = args.firstOrNull()
                    val keepExistingDefinition = rawDefinition == null ||
                        nscripterUnquote(rawDefinition).equals("clear", true)
                    val definition = rawDefinition?.let(::resolveString)
                    scene = scene.copy(
                        // ONScripter's btndef clear/bclear forms leave the
                        // loaded image untouched; a filename replaces it.
                        buttonDefinition = if (keepExistingDefinition) scene.buttonDefinition else definition,
                        buttons = emptyList()
                    )
                }
                "bclear" -> {
                    // Clear registered button hit regions, not the btndef image.
                    scene = scene.copy(buttons = emptyList())
                }
                "erasetextwindow" -> scene = scene.copy(
                    eraseTextWindowDuringEffect = args.firstOrNull()?.let(::value)?.let { it != 0 } ?: true
                )
                "windoweffect" -> scene = scene.copy(
                    windowEffect = args.getOrNull(0)?.let(::value) ?: 10,
                    windowEffectMillis = args.getOrNull(1)?.let(::value)?.coerceIn(0, 10000) ?: 0
                )
                "setwindow", "setwindow3", "setwindow4" -> {
                    val command = instruction.command
                    val isSetwindow4 = command == "setwindow4"
                    val colorOrImage = resolveString(args.getOrNull(11) ?: "")
                    val imageBackdrop = !colorOrImage.startsWith("#") &&
                        !colorOrImage.equals("transparent", true) &&
                        !colorOrImage.equals("none", true)
                    // Narcissu's PC script also uses a 17-argument setwindow
                    // extension with an explicit backdrop visibility flag.
                    // Keep that distinct from official ONScripter setwindow4.
                    val narcissuExtendedWindow = command == "setwindow" && args.size == 17
                    val expectedCount = when {
                        narcissuExtendedWindow -> 17
                        isSetwindow4 && imageBackdrop -> 15
                        isSetwindow4 -> 17
                        imageBackdrop -> 14
                        else -> 16
                    }
                    if (args.size != expectedCount) {
                        throw IOException(
                            instruction.command + " expects " + expectedCount +
                                " arguments for this window form, found " + args.size + "."
                        )
                    }
                    val clearHistory = isSetwindow4 && args.lastOrNull()?.let(::value) == 1
                    val boundsStart = if (narcissuExtendedWindow) 13 else 12
                    val hasColorBounds = !imageBackdrop
                    val hasImageOrigin = imageBackdrop
                    val left = if (hasColorBounds || hasImageOrigin) value(args[boundsStart]) else 0
                    val top = if (hasColorBounds || hasImageOrigin) value(args[boundsStart + 1]) else 0
                    // Image-form setwindow supplies the backdrop origin, not a crop rectangle.
                    // Preserve the full logical canvas size and place it at the requested origin.
                    val right = if (hasColorBounds) value(args[boundsStart + 2]) else left + program.screenWidth - 1
                    val bottom = if (hasColorBounds) value(args[boundsStart + 3]) else top + program.screenHeight - 1
                    // ONScripter's #rrggbb form is transparent and removes the
                    // backdrop; the Narcissu extension flag does not override that.
                    val backdropVisible = when {
                        colorOrImage.startsWith("#") -> false
                        narcissuExtendedWindow -> value(args[12]) != 0
                        else -> !colorOrImage.equals("transparent", true) &&
                            !colorOrImage.equals("none", true) &&
                            colorOrImage.isNotBlank()
                    }
                    val fontWidth = value(args[4]).coerceAtLeast(1)
                    val textWidthPixels = if (isSetwindow4) value(args[2]).coerceAtLeast(1) else null
                    val columnCount = if (textWidthPixels != null) {
                        ((textWidthPixels + fontWidth - 1) / fontWidth).coerceAtLeast(1)
                    } else value(args[2]).coerceAtLeast(1)
                    scene = scene.copy(
                        textWindow = NscripterTextWindow(
                            x = left, y = top,
                            width = (right - left + 1).coerceAtLeast(1),
                            height = (bottom - top + 1).coerceAtLeast(1),
                            textX = value(args[0]), textY = value(args[1]),
                            columns = columnCount, lines = value(args[3]).coerceAtLeast(1),
                            fontSizeX = fontWidth, fontSizeY = value(args[5]).coerceAtLeast(1),
                            pitchX = value(args[6]), pitchY = value(args[7]),
                            // -1 is the NScripter sentinel for the selected defaultspeed.
                            speed = value(args[8]).coerceIn(-1, 1000),
                            bold = value(args[9]) != 0,
                            shadow = value(args[10]) != 0,
                            isWindow = backdropVisible,
                            color = colorOrImage,
                            backgroundImage = colorOrImage.takeIf { imageBackdrop },
                            textAreaWidthPixels = textWidthPixels
                        ),
                        textWindowVisible = true,
                        dialogue = if (clearHistory) "" else scene.dialogue,
                        clickIndicatorVisible = if (clearHistory) false else scene.clickIndicatorVisible,
                        clickIndicatorX = if (clearHistory) 0 else scene.clickIndicatorX,
                        clickIndicatorY = if (clearHistory) 0 else scene.clickIndicatorY
                    )
                }
                "menusetwindow" -> {
                    requireArgs(instruction, args, 7)
                    scene = scene.copy(menuWindowStyle = NscripterMenuWindowStyle(
                        fontSizeX = value(args[0]), fontSizeY = value(args[1]),
                        pitchX = value(args[2]), pitchY = value(args[3]),
                        bold = value(args[4]) != 0, shadow = value(args[5]) != 0,
                        color = resolveString(args[6])
                    ))
                }
                "defaultspeed" -> {
                    requireArgs(instruction, args, 3)
                    defaultSpeeds = args.take(3).map { value(it).coerceIn(0, 1000) }
                    selectedDefaultSpeed = defaultSpeeds[1]
                }
                "textspeed" -> {
                    requireArgs(instruction, args, 1)
                    scene = scene.copy(textWindow = scene.textWindow.copy(
                        speed = value(args[0]).coerceIn(0, 1000)
                    ))
                }
                "defmp3vol" -> audioActions += NscripterAudioAction(
                    NSCRIPTER_BGM_CHANNEL, null, false, false,
                    value(args.firstOrNull() ?: "100").coerceIn(0, 100)
                )
                "defsevol" -> audioActions += NscripterAudioAction(
                    -1, null, false, false,
                    value(args.firstOrNull() ?: "100").coerceIn(0, 100)
                )
                "defvoicevol" -> audioActions += NscripterAudioAction(
                    0, null, false, false,
                    value(args.firstOrNull() ?: "100").coerceIn(0, 100)
                )
                "usewheel" -> scene = scene.copy(useWheel = true)
                // These are configuration/platform declarations with no separate
                // runtime action on Android: image plugins are native decoders,
                // CD-DA and Windows menus/modes are not part of this player.
                "spi", "versionstr", "cdfadeout", "globalon", "kidokuskip",
                "killmenu", "mode_ext", "mode_wave_demo" -> Unit
                "automode_time" -> {
                    autoModeTimeMillis = value(args.firstOrNull() ?: "1500").coerceIn(100, 60000)
                }
                "effect" -> {
                    requireArgs(instruction, args, 2)
                    val id = value(args[0])
                    val effectType = value(args[1])
                    val duration = args.getOrNull(2)?.let(::value) ?: 0
                    val mask = args.getOrNull(3)?.let(::resolveString)
                    val color = args.getOrNull(4)?.let(::resolveString)?.takeIf { it.startsWith("#") }
                    effectDefinitions[id] = NscripterEffectDefinition(
                        effectType = effectType,
                        durationMillis = duration.coerceIn(0, 10000),
                        maskFile = mask,
                        effectColor = color
                    )
                }
                "textgosub" -> {
                    val rawLabel = args.firstOrNull()
                        ?: throw IOException("textgosub requires a label.")
                    val label = rawLabel.trim().removePrefix("*").lowercase(Locale.ROOT)
                    if (label !in program.labels) {
                        throw IOException("Unknown textgosub label '*" + label + "'.")
                    }
                    textGosubDestination = label
                }
                "selectcolor" -> {
                    requireArgs(instruction, args, 2)
                    scene = scene.copy(
                        selectMouseOverColor = resolveString(args[0]),
                        selectMouseOffColor = resolveString(args[1])
                    )
                }
                "linkcolor" -> {
                    requireArgs(instruction, args, 2)
                    scene = scene.copy(
                        linkColor = resolveString(args[0]),
                        linkHoverColor = resolveString(args[1])
                    )
                }
                "getcursorpos", "getcursorpos2" -> {
                    requireArgs(instruction, args, 2)
                    val positionText = if (instruction.command == "getcursorpos2") {
                        val text = scene.dialogue.trimEnd('\n', '\r')
                        if (text.isNotEmpty()) text.dropLast(1) else text
                    } else scene.dialogue
                    val (cursorX, cursorY) = textCursor(positionText)
                    setInteger(normalizeVariable(args[0]), cursorX)
                    setInteger(normalizeVariable(args[1]), cursorY)
                }
                "locate" -> {
                    requireArgs(instruction, args, 2)
                    val window = scene.textWindow
                    val column = value(args[0]).coerceAtLeast(0)
                    val row = value(args[1]).coerceAtLeast(0)
                    scene = scene.copy(textWindow = window.copy(
                        textX = window.x + column * (window.fontSizeX.coerceAtLeast(1) + window.pitchX),
                        textY = window.y + row * (window.fontSizeY.coerceAtLeast(1) + window.pitchY)
                    ))
                }
                "br" -> scene = scene.copy(dialogue = scene.dialogue + "\n")

                "textbtnstart" -> nextTextButtonNumber = value(args.firstOrNull() ?: "1").coerceAtLeast(0)
                "textbtnoff" -> disableTextButtonsForNextWait = true
                "gettextbtnstr" -> {
                    requireArgs(instruction, args, 2)
                    val variable = normalizeVariable(args[0])
                    val number = value(args[1])
                    val button = scene.textButtons.firstOrNull { it.number == number }
                    stringVariables[variable] = button?.let {
                        scene.dialogue.substring(it.start.coerceIn(0, scene.dialogue.length), it.end.coerceIn(it.start, scene.dialogue.length))
                    }.orEmpty()
                }
                "erasetextbtn" -> scene = scene.copy(textButtons = emptyList(), pressedTextButtonNumber = null)
                "textexbtn" -> Unit
                "roff" -> scene = scene.copy(rightClickEnabled = false)
                "rmode" -> scene = scene.copy(rightClickEnabled = value(args.firstOrNull() ?: "1") != 0)
                "rgosub" -> {
                    val rawLabel = args.firstOrNull() ?: throw IOException("rgosub requires a label.")
                    val label = rawLabel.trim().removePrefix("*").lowercase(Locale.ROOT)
                    if (label !in program.labels) throw IOException("Unknown rgosub label '*$label'.")
                    rightClickGosubDestination = label
                }
                "clickstr" -> {
                    requireArgs(instruction, args, 2)
                    clickWaitCharacters = resolveString(args[0])
                    clickWaitPageThreshold = value(args[1]).coerceAtLeast(0)
                }
                "btn" -> {
                    requireArgs(instruction, args, 2)
                    val id = value(args[0])
                    val button = if (args.size >= 7) {
                        // ONScripter: btn number, x, y, width, height, sourceX, sourceY
                        NscripterHotspot(
                            buttonNumber = id,
                            x = value(args[1]),
                            y = value(args[2]),
                            width = value(args[3]).coerceAtLeast(1),
                            height = value(args[4]).coerceAtLeast(1),
                            buttonImage = scene.buttonDefinition,
                            sourceX = value(args[5]),
                            sourceY = value(args[6])
                        )
                    } else if (args[1].trim().toIntOrNull() != null) {
                        NscripterHotspot(
                            id, value(args[1]), value(args.getOrNull(2) ?: "0"),
                            value(args.getOrNull(3) ?: "140").coerceAtLeast(1),
                            value(args.getOrNull(4) ?: "42").coerceAtLeast(1)
                        )
                    } else {
                        NscripterHotspot(
                            id, value(args.getOrNull(2) ?: "0"), value(args.getOrNull(3) ?: "0"),
                            value(args.getOrNull(4) ?: "180").coerceAtLeast(1),
                            value(args.getOrNull(5) ?: "44").coerceAtLeast(1),
                            label = resolveString(args[1])
                        )
                    }
                    scene = scene.copy(buttons = scene.buttons.filterNot { it.buttonNumber == id } + button)
                }
                "bsp" -> {
                    requireArgs(instruction, args, 1)
                    val spriteNo = value(args[0])
                    val sprite = scene.sprites.firstOrNull { it.number == spriteNo }
                        ?: throw IOException("bsp references missing sprite " + spriteNo)
                    scene = scene.copy(
                        buttons = scene.buttons.filterNot { it.buttonNumber == spriteNo } +
                            NscripterHotspot(
                                buttonNumber = spriteNo,
                                x = sprite.x, y = sprite.y,
                                width = nscripterSpriteButtonHitWidth(sprite.bitmapWidth, sprite.cellCount),
                                height = sprite.bitmapHeight,
                                spriteNumber = spriteNo
                            )
                    )
                }
                "spbtn" -> {
                    requireArgs(instruction, args, 2)
                    val spriteNo = value(args[0])
                    val id = value(args[1])
                    val sprite = scene.sprites.firstOrNull { it.number == spriteNo } ?: continue
                    scene = scene.copy(buttons = scene.buttons.filterNot { it.buttonNumber == id } +
                        NscripterHotspot(
                            id, sprite.x, sprite.y,
                            nscripterSpriteButtonHitWidth(sprite.bitmapWidth, sprite.cellCount),
                            sprite.bitmapHeight, spriteNo
                        ))
                }
                "cellcheckspbtn" -> {
                    requireArgs(instruction, args, 2)
                    val spriteNo = value(args[0])
                    val id = value(args[1])
                    val sprite = scene.sprites.firstOrNull { it.number == spriteNo } ?: continue
                    val remainingButtons = scene.buttons.filterNot { it.buttonNumber == id }
                    scene = scene.copy(
                        buttons = if (sprite.cellCount >= 2) {
                            remainingButtons + NscripterHotspot(
                                id, sprite.x, sprite.y,
                                nscripterSpriteButtonHitWidth(sprite.bitmapWidth, sprite.cellCount),
                                sprite.bitmapHeight, spriteNo
                            )
                        } else {
                            remainingButtons
                        }
                    )
                }
                "exbtn" -> {
                    requireArgs(instruction, args, 3)
                    val spriteNo = value(args[0])
                    val id = value(args[1])
                    val sprite = scene.sprites.firstOrNull { it.number == spriteNo }
                        ?: throw IOException("exbtn references missing sprite " + spriteNo)
                    scene = scene.copy(buttons = scene.buttons.filterNot { it.buttonNumber == id } +
                        NscripterHotspot(
                            id, sprite.x, sprite.y,
                            nscripterSpriteButtonHitWidth(sprite.bitmapWidth, sprite.cellCount),
                            sprite.bitmapHeight, spriteNo
                        ))
                    applySpriteControl(resolveString(args[2]))
                }
                "exbtn_d" -> applySpriteControl(resolveString(args.firstOrNull() ?: ""))
                "btnwait", "btnwait2" -> {
                    buttonResultVariable = args.firstOrNull()
                    waitState = WaitState.BUTTON
                    // ONScripter's btnwait removes active button definitions
                    // after a positive selection; btnwait2 leaves them intact.
                    deleteButtonsAfterWait = instruction.command == "btnwait"
                    val buttonSprites = scene.buttons.mapNotNull { it.spriteNumber }.toSet()
                    scene = scene.copy(
                        sprites = scene.sprites.map { sprite ->
                            if (sprite.number in buttonSprites) sprite.copy(visible = true) else sprite
                        },
                        buttonWaitActive = true,
                        textButtonsEnabled = !disableTextButtonsForNextWait
                    )
                    disableTextButtonsForNextWait = false
                    return NscripterVmYield.ButtonWait(scene, false)
                }
                "textbtnwait" -> {
                    buttonResultVariable = args.firstOrNull()
                    waitState = WaitState.TEXT_BUTTON
                    val buttonSprites = scene.buttons.mapNotNull { it.spriteNumber }.toSet()
                    scene = scene.copy(
                        sprites = scene.sprites.map { sprite ->
                            if (sprite.number in buttonSprites) sprite.copy(visible = true) else sprite
                        },
                        buttonWaitActive = true,
                        textButtonWaitActive = true,
                        textButtonsEnabled = !disableTextButtonsForNextWait
                    )
                    disableTextButtonsForNextWait = false
                    return NscripterVmYield.ButtonWait(scene, true)
                }
                "texec" -> {
                    when (textGosubReturnWait) {
                        WaitState.PAGE -> scene = scene.copy(
                            dialogue = "", textButtons = emptyList(),
                            clickIndicatorVisible = false, clickIndicatorX = 0, clickIndicatorY = 0
                        )
                        WaitState.TAP, WaitState.TAP_CONTINUE -> scene = scene.copy(
                            dialogue = scene.dialogue + "\n",
                            textButtons = emptyList(),
                            clickIndicatorVisible = false, clickIndicatorX = 0, clickIndicatorY = 0
                        )
                        else -> Unit
                    }
                    textGosubReturnWait = null
                }
                "texec2" -> {
                    pendingTextClearAfterLine = true
                    textGosubReturnWait = null
                }
                "csel", "select" -> {
                    val pairs = args.chunked(2)
                    val choices = pairs.mapNotNull { pair ->
                        if (pair.size != 2) null else NscripterChoice(
                            resolveString(pair[0]), pair[1].trim().removePrefix("*").lowercase()
                        )
                    }
                    if (choices.isEmpty()) throw IOException("csel requires choice/label pairs.")
                    scene = scene.copy(choices = choices, textButtonWaitActive = false)
                    waitState = WaitState.CHOICE
                    return NscripterVmYield.ChoiceWait(scene)
                }
                "rmenu" -> {
                    scene = scene.copy(menu = args.chunked(2).mapNotNull { pair ->
                        if (pair.size != 2) null
                        else NscripterMenuItem(
                            resolveString(pair[0]),
                            nscripterUnquote(pair[1]).trim().removePrefix("*").lowercase(Locale.ROOT)
                        )
                    })
                }
                // killmenu edits the legacy desktop menubar; Android has no
                // NScripter menubar, and it must not delete rmenu context items.
                "killmenu" -> Unit
                "dwave", "dwaveloop" -> {
                    val channel = args.getOrNull(0)?.let(::value) ?: 0
                    val file = args.getOrNull(1)?.let(::resolveString)
                    if (!file.isNullOrBlank()) audioActions += NscripterAudioAction(
                        channel, file, instruction.command == "dwaveloop", false
                    )
                }
                "dwavestop" -> audioActions += NscripterAudioAction(
                    args.firstOrNull()?.let(::value) ?: 0, null, false, true
                )
                "bgm", "mp3", "mp3loop" -> {
                    val file = args.firstOrNull()?.let(::resolveString)
                    if (!file.isNullOrBlank()) {
                        audioActions += NscripterAudioAction(
                            NSCRIPTER_BGM_CHANNEL, file,
                            instruction.command == "mp3loop" || instruction.command == "bgm",
                            false
                        )
                    }
                }
                "click" -> {
                    scene = scene.copy(
                        dialogue = "", speaker = null, choices = emptyList(),
                        textButtons = emptyList(), textButtonWaitActive = false,
                        clickIndicatorVisible = false, isTyping = false
                    )
                    waitState = WaitState.TAP
                    return NscripterVmYield.Dialogue(scene)
                }
                "textshow" -> scene = scene.copy(textWindowVisible = true)
                "texthide" -> scene = scene.copy(textWindowVisible = false)
                "stop" -> audioActions += NscripterAudioAction(-1, null, false, true)
                "numalias" -> {
                    requireArgs(instruction, args, 2)
                    numericAliases[args[0].trim().lowercase(Locale.ROOT)] = value(args[1])
                }
                "intlimit" -> {
                    requireArgs(instruction, args, 3)
                    val key = normalizeVariable(args[0])
                    val min = value(args[1])
                    val max = value(args[2])
                    if (min > max) throw IOException("intlimit minimum exceeds maximum.")
                    integerLimits[key] = min..max
                    setInteger(key, integerVariables[key] ?: 0)
                }
                "add" -> {
                    requireArgs(instruction, args, 2)
                    val raw = args[0].trim()
                    val key = normalizeVariable(raw)
                    if (raw.startsWith("\$")) stringVariables[key] =
                        (stringVariables[key] ?: "") + resolveString(args[1])
                    else setInteger(key, (integerVariables[key] ?: 0) + value(args[1]))
                }
                "sub" -> {
                    requireArgs(instruction, args, 2)
                    val raw = args[0].trim()
                    if (raw.startsWith("\$")) {
                        throw IOException("sub requires a numeric variable, not a string variable.")
                    }
                    val key = normalizeVariable(raw)
                    setInteger(key, (integerVariables[key] ?: 0) - value(args[1]))
                }
                "itoa" -> {
                    requireArgs(instruction, args, 2)
                    val target = args[0].trim()
                    if (!target.startsWith("\$")) {
                        throw IOException("itoa requires a string variable as its first argument.")
                    }
                    stringVariables[normalizeVariable(target)] = value(args[1]).toString()
                }
                "mov" -> {
                    requireArgs(instruction, args, 2)
                    val target = args[0].trim()
                    val key = normalizeVariable(target)
                    if (target.startsWith("\$")) stringVariables[key] = resolveString(args[1])
                    else setInteger(key, value(args[1]))
                }
                "jumpb" -> jumpToMarker(backward = true)
                "jumpf" -> jumpToMarker(backward = false)
                "tilde" -> Unit
                "if" -> executeIf(instruction)?.let { return it }
                "for" -> beginFor(instruction)
                "next" -> finishFor()
                "goto" -> jump(args.firstOrNull())
                "gosub" -> { callStack.addLast(pc); jump(args.firstOrNull()) }
                "return" -> {
                    if (callStack.isEmpty()) throw IOException("return without gosub.")
                    pc = callStack.removeLast()
                    executeDeferredIfActionsAfterReturn()?.let { return it }
                    if (textGosubCallStackDepth == callStack.size) {
                        textGosubCallStackDepth = null
                        textGosubReturnWait = null
                    }
                    if (rightClickGosubCallStackDepth == callStack.size) {
                        rightClickGosubCallStackDepth = null
                        waitState = rightClickGosubReturnWait ?: WaitState.NONE
                        rightClickGosubReturnWait = null
                        // rgosub is a gosub attached to an input wait: return
                        // to that wait before executing the caller's next line.
                        when (waitState) {
                            WaitState.TAP, WaitState.TAP_CONTINUE, WaitState.PAGE ->
                                return NscripterVmYield.Dialogue(scene)
                            WaitState.TIMER -> return NscripterVmYield.TimedWait(0, scene)
                            WaitState.TYPEWRITER ->
                                return NscripterVmYield.TimedWait(pendingWaitMillis, scene)
                            WaitState.BUTTON, WaitState.TEXT_BUTTON ->
                                return NscripterVmYield.ButtonWait(scene, waitState == WaitState.TEXT_BUTTON)
                            WaitState.CHOICE -> return NscripterVmYield.ChoiceWait(scene)
                            WaitState.NONE -> Unit
                        }
                    }
                }
                "wait" -> {
                    val millis = value(args.firstOrNull() ?: "0").coerceIn(0, 60000)
                    pendingWaitMillis = millis
                    waitState = WaitState.TIMER
                    return NscripterVmYield.TimedWait(millis, scene)
                }
                "caption" -> scene = scene.copy(caption = resolveString(args.firstOrNull() ?: "Ramen"))
                "game" -> {
                    deferredIfActions.clear()
                    pc = program.startInstruction
                }
                "end" -> return NscripterVmYield.Finished(scene)
                "nsa" -> archiveEnabled = true
                "savefileexist" -> {
                    requireArgs(instruction, args, 2)
                    setInteger(normalizeVariable(args[0]), if (saveStore.exists(value(args[1]))) 1 else 0)
                }
                "savenumber" -> saveCapacity = value(args.firstOrNull() ?: "9").coerceIn(1, 20)
                "saveon" -> saveEnabled = true
                "savetime" -> {
                    requireArgs(instruction, args, 5)
                    val stored = saveStore.load(value(args[0]))
                    val calendar = Calendar.getInstance()
                    if (stored != null) calendar.timeInMillis = stored.savedAtEpochMillis
                    val values = if (stored == null) listOf(0, 0, 0, 0) else listOf(
                        calendar.get(Calendar.MONTH) + 1,
                        calendar.get(Calendar.DAY_OF_MONTH),
                        calendar.get(Calendar.HOUR_OF_DAY),
                        calendar.get(Calendar.MINUTE)
                    )
                    args.drop(1).take(4).zip(values).forEach { pair ->
                        setInteger(normalizeVariable(pair.first), pair.second)
                    }
                }
                else -> {
                    // Static parser recognized a valid NScripter command whose
                    // runtime behavior is not implemented yet. Skip it safely;
                    // it must never be displayed as a dialogue line.
                }
            }
        }

        if (executed >= MAX_COMMANDS_PER_SLICE) {
            throw IOException("NScripter instruction budget exceeded (possible infinite loop).")
        }
        return NscripterVmYield.Finished(scene)
    }

    fun acceptTap(): Boolean {
        recordVmInput("tap")
        // Button waits own the next input even if a stale typing flag remains
        // set on the displayed scene. A blank tap is button result 0, not a
        // request to fast-forward and leave textbtnwait permanently active.
        if (waitState == WaitState.BUTTON || waitState == WaitState.TEXT_BUTTON) {
            if (pendingTextSteps != null) fastForwardPendingText()
            if (waitState == WaitState.BUTTON || waitState == WaitState.TEXT_BUTTON) {
                val wasImageButtonWait = waitState == WaitState.BUTTON
                buttonResultVariable?.let { setInteger(normalizeVariable(it), 0) }
                buttonResultVariable = null
                waitState = WaitState.NONE
                deleteButtonsAfterWait = false
                scene = scene.copy(
                    buttonWaitActive = false,
                    textButtonWaitActive = false,
                    textButtonsEnabled = if (wasImageButtonWait) true else scene.textButtonsEnabled
                )
                return true
            }
        }
        if (scene.isTyping) {
            if (waitState == WaitState.TYPEWRITER && !currentPrintPauseSkippable) return false
            fastForwardPendingText()
            return true
        }
        return when (waitState) {
            WaitState.TAP, WaitState.PAGE, WaitState.TAP_CONTINUE -> {
                autoMode = false
                if (restoreTextWindowAfterErase) {
                    restoreTextWindowAfterErase = false
                    waitState = WaitState.NONE
                    scene = scene.copy(
                        textWindowVisible = true,
                        dialogue = "",
                        textButtons = emptyList(),
                        clickIndicatorVisible = false,
                        clickIndicatorX = 0, clickIndicatorY = 0
                    )
                    return true
                }
                if (textGosubDestination != null && textGosubCallStackDepth == null &&
                    rightClickGosubCallStackDepth == null) {
                    enterTextGosub(waitState)
                } else {
                    val clearPage = waitState == WaitState.TAP || waitState == WaitState.PAGE
                    waitState = WaitState.NONE
                    scene = scene.copy(
                        dialogue = if (clearPage) "" else scene.dialogue,
                        textButtons = if (clearPage) emptyList() else scene.textButtons,
                        clickIndicatorVisible = false,
                        clickIndicatorX = 0, clickIndicatorY = 0, isTyping = false
                    )
                    true
                }
            }
            WaitState.TIMER -> {
                autoMode = false
                waitState = WaitState.NONE
                true
            }
            else -> false
        }
    }
    fun completeTimedWait() {
        if (waitState == WaitState.TIMER || waitState == WaitState.TYPEWRITER) {
            waitState = WaitState.NONE
            pendingWaitMillis = 0
            currentPrintPauseSkippable = true
        }
    }

    fun hasTextGosub(): Boolean = textGosubDestination != null
    fun hasRightClickGosub(): Boolean = rightClickGosubDestination != null
    fun isRightClickEnabled(): Boolean = scene.rightClickEnabled
    fun isWaitingForButtonInput(): Boolean =
        waitState == WaitState.BUTTON || waitState == WaitState.TEXT_BUTTON
    fun canHandleRightClick(): Boolean = scene.rightClickEnabled || isWaitingForButtonInput()

    /**
     * ONScripter reports a right-click as -1 while btnwait/textbtnwait is
     * active. The context menu is only entered from a text click-wait.
     */
    fun acceptRightClickButtonInput(): Boolean {
        if (!isWaitingForButtonInput()) return false
        buttonResultVariable?.let { setInteger(normalizeVariable(it), -1) }
        buttonResultVariable = null
        waitState = WaitState.NONE
        deleteButtonsAfterWait = false
        scene = scene.copy(buttonWaitActive = false, textButtonWaitActive = false)
        return true
    }

    fun invokeTextGosub(): Boolean = enterTextGosub(waitState.takeIf { it != WaitState.NONE })
    fun invokeRightClickGosub(): Boolean = enterRightClickGosub()

    private fun enterTextGosub(triggerWait: WaitState? = null): Boolean {
        val destination = textGosubDestination ?: return false
        if (textGosubCallStackDepth != null) return false
        finishPendingCharactersForCallback()
        textButtonWaitVariableReset()
        waitState = WaitState.NONE
        textGosubReturnWait = triggerWait
        textGosubCallStackDepth = callStack.size
        callStack.addLast(pc)
        jump(destination)
        return true
    }

    private fun enterRightClickGosub(): Boolean {
        if (!scene.rightClickEnabled) return false
        val destination = rightClickGosubDestination ?: return false
        if (rightClickGosubCallStackDepth != null) return false
        finishPendingCharactersForCallback()
        rightClickGosubReturnWait = waitState
        waitState = WaitState.NONE
        rightClickGosubCallStackDepth = callStack.size
        callStack.addLast(pc)
        jump(destination)
        return true
    }

    private fun finishPendingCharactersForCallback() {
        if (pendingTextSteps == null) return
        val steps = pendingTextSteps.orEmpty()
        while (pendingTextIndex < steps.size) {
            steps[pendingTextIndex++].text?.let { text ->
                scene = scene.copy(dialogue = scene.dialogue + text)
            }
        }
        pendingTextSteps = null
        scene = scene.copy(isTyping = false, clickIndicatorVisible = false)
    }

    private fun textButtonWaitVariableReset() {
        if (waitState == WaitState.TEXT_BUTTON) {
            buttonResultVariable?.let { setInteger(normalizeVariable(it), 0) }
            buttonResultVariable = null
        }
        scene = scene.copy(buttonWaitActive = false, textButtonWaitActive = false)
    }

    fun acceptButton(number: Int) {
        recordVmInput("button", mapOf("number" to number))
        if (waitState != WaitState.BUTTON && waitState != WaitState.TEXT_BUTTON) return
        val wasImageButtonWait = waitState == WaitState.BUTTON
        buttonResultVariable?.let { setInteger(normalizeVariable(it), number) }
        buttonResultVariable = null
        waitState = WaitState.NONE
        val deleteSelectedButtons = deleteButtonsAfterWait && number > 0
        deleteButtonsAfterWait = false
        scene = scene.copy(
            // btnwait deletes after a positive selection; btnwait2 and
            // textbtnwait retain definitions for the next input cycle.
            buttons = if (deleteSelectedButtons) emptyList() else scene.buttons,
            buttonWaitActive = false,
            textButtonWaitActive = false,
            textButtonsEnabled = if (wasImageButtonWait) true else scene.textButtonsEnabled
        )
    }

    fun acceptChoice(index: Int) {
        recordVmInput("choice", mapOf("index" to index))
        if (waitState != WaitState.CHOICE) return
        val selected = scene.choices.getOrNull(index) ?: return
        waitState = WaitState.NONE
        scene = scene.copy(choices = emptyList(), clickIndicatorVisible = false)
        jump(selected.destination)
    }

    fun performMenuAction(action: String, slot: Int = 1): Boolean {
        recordVmInput("menu_action", mapOf("action" to action, "slot" to slot))
        val safeSlot = slot.coerceIn(0, saveCapacity - 1)
        when (action.lowercase()) {
            "save" -> {
                if (!saveEnabled) return false
                saveStore.save(safeSlot, createSave())
                return true // keep the caller's click/button wait active
            }
            "load" -> {
                val saved = saveStore.load(safeSlot) ?: return false
                restoreSave(saved)
                return true
            }
            "lookback" -> return true
            "auto", "automode" -> {
                autoMode = !autoMode
                if (autoMode && waitState in setOf(WaitState.TAP, WaitState.TAP_CONTINUE, WaitState.PAGE)) {
                    pendingWaitMillis = autoModeTimeMillis
                    waitState = WaitState.TIMER
                } else if (!autoMode) {
                    waitState = WaitState.NONE
                    pendingWaitMillis = 0
                }
                return true
            }
            "rmenu" -> return true
            "skip" -> {
                skipMode = !skipMode
                return true
            }
            "windowerase" -> {
                scene = scene.copy(textWindowVisible = false)
                restoreTextWindowAfterErase = true
                waitState = WaitState.TAP
                return true
            }
            "resetdlg" -> {
                scene = scene.copy(dialogue = "", textButtons = emptyList(),
                    clickIndicatorVisible = false, clickIndicatorX = 0, clickIndicatorY = 0)
            }
            "reset" -> {
                pc = program.startInstruction
                loops.clear()
                callStack.clear()
                deferredIfActions.clear()
                textGosubCallStackDepth = null
                rightClickGosubCallStackDepth = null
                waitState = WaitState.NONE
                scene = NscripterSceneState(textWindow = NscripterTextWindow(
                    width = program.screenWidth, height = program.screenHeight
                ))
            }
            "end" -> {
                pc = program.instructions.size
                waitState = WaitState.NONE
                return true
            }
            else -> return false
        }
        waitState = WaitState.NONE
        return true
    }

    private fun recordVmInput(input: String, details: Map<String, Any?> = emptyMap()) {
        val recorder = traceRecorder ?: return
        if (!recorder.isTraceRecording) return
        recorder.recordTrace(
            "vm_input",
            linkedMapOf(
                "input" to input,
                "pc" to pc,
                "waitState" to waitState.name,
                "details" to details,
                "scene" to scene.toTraceSnapshot()
            )
        )
    }

    fun takeAudioActions(): List<NscripterAudioAction> {
        val copy = audioActions.toList()
        audioActions.clear()
        return copy
    }

    fun traceExecutionSnapshot(): Map<String, Any?> = linkedMapOf(
        "programCounter" to pc,
        "instructionCount" to program.instructions.size,
        "waitState" to waitState.name,
        "callStack" to callStack.toList(),
        "integerVariables" to integerVariables.toSortedMap(),
        "stringVariables" to stringVariables.toSortedMap().mapValues { it.value.take(2_000) },
        "skipMode" to skipMode,
        "autoMode" to autoMode,
        "autoModeTimeMillis" to autoModeTimeMillis,
        "selectedDefaultSpeed" to selectedDefaultSpeed,
        "defaultSpeeds" to defaultSpeeds,
        "archiveEnabled" to archiveEnabled,
        "textGosubDestination" to textGosubDestination,
        "rightClickGosubDestination" to rightClickGosubDestination
    )

    fun snapshot(): NscripterSceneState = scene
    fun saveSlots(): Int = saveCapacity
    fun hasRightClickMenu(): Boolean = scene.menu.isNotEmpty()
    fun isWaitingForTextButton(): Boolean = waitState == WaitState.TEXT_BUTTON

    private fun executeIf(instruction: NscripterInstruction): NscripterVmYield? {
        val (condition, actionText) = splitIfConditionAndActions(instruction.arguments)
        if (!evaluateCondition(condition) || actionText.isNullOrBlank()) return null
        return executeIfActions(NscripterScriptProgram.splitCommandStatements(actionText), instruction)
    }

    private fun executeIfActions(
        actions: List<String>,
        source: NscripterInstruction
    ): NscripterVmYield? {
        for ((index, rawAction) in actions.withIndex()) {
            val action = rawAction.trim()
            if (action.isEmpty()) continue
            val match = Regex("^([A-Za-z_][A-Za-z0-9_]*)\\s*(.*)$").matchEntire(action)
                ?: throw IOException("Invalid command in if at line " + source.sourceLine + ": " + action)
            val command = match.groupValues[1].lowercase(Locale.ROOT)
            val result = executeInlineIfCommand(command, match.groupValues[2].trim(), source)
            if (command == "gosub") {
                val remaining = actions.drop(index + 1).filter { it.isNotBlank() }
                if (remaining.isNotEmpty()) {
                    deferredIfActions[(callStack.size - 1).coerceAtLeast(0)] =
                        DeferredIfActions(remaining, source)
                }
                return result
            }
            if (result != null || command == "goto" || command == "return") return result
        }
        return null
    }

    private fun executeDeferredIfActionsAfterReturn(): NscripterVmYield? {
        val continuation = deferredIfActions.remove(callStack.size) ?: return null
        return executeIfActions(continuation.actions, continuation.source)
    }

    /**
     * Splits at the first top-level token that turns the preceding text into a
     * valid condition. It does not depend on an explicit command allow-list.
     */
    private fun splitIfConditionAndActions(arguments: String): Pair<String, String?> {
        var quote: Char? = null
        var escaped = false
        var depth = 0
        for (index in arguments.indices) {
            val char = arguments[index]
            if (escaped) {
                escaped = false
                continue
            }
            if (char == '\\') {
                escaped = true
                continue
            }
            if (quote != null) {
                if (char == quote) quote = null
                continue
            }
            if (char == '"' || char.code == 96) {
                quote = char
                continue
            }
            if (char == '(') {
                depth++
                continue
            }
            if (char == ')') {
                depth = (depth - 1).coerceAtLeast(0)
                continue
            }
            if (depth != 0 || !char.isWhitespace()) continue

            var candidateStart = index
            while (candidateStart < arguments.length && arguments[candidateStart].isWhitespace()) {
                candidateStart++
            }
            val command = Regex("^([A-Za-z_][A-Za-z0-9_]*)\\b")
                .find(arguments.substring(candidateStart))?.groupValues?.get(1)
            if (command != null) {
                val condition = arguments.substring(0, index).trim()
                if (condition.isNotEmpty() && runCatching { evaluateCondition(condition) }.isSuccess) {
                    return condition to arguments.substring(candidateStart).trim()
                }
            }
        }
        return arguments.trim() to null
    }

    private fun executeInlineIfCommand(
        command: String,
        arguments: String,
        source: NscripterInstruction
    ): NscripterVmYield? {
        val action = source.copy(command = command, arguments = arguments)
        val args = splitNscripterArguments(arguments)
        when (command) {
            "bg" -> {
                val image = args.firstOrNull()?.let(::resolveString)
                val effect = args.getOrNull(1)?.let(::value) ?: 1
                scene = if (image.isNullOrBlank()) {
                    scene.copy(background = null, backgroundColor = "#000000", backgroundEffect = effect)
                } else if (image.equals("black", true) || image.equals("white", true) || image.startsWith("#")) {
                    scene.copy(background = null, backgroundColor = image, backgroundEffect = effect)
                } else {
                    scene.copy(background = image, backgroundColor = null, backgroundEffect = effect)
                }
            }
            "lsp", "lsph" -> executeSpriteLoad(action, args, affine = false)
            "lsp2" -> executeSpriteLoad(action, args, affine = true)
            "msp", "msp2" -> executeSpriteMove(action, args, affine = command == "msp2")
            "csp", "csp2" -> executeSpriteClear(
                value(args.firstOrNull() ?: "0"), affine = command == "csp2"
            )
            "vsp" -> {
                requireArgs(action, args, 2)
                val number = value(args[0])
                val visible = value(args[1]) != 0
                scene = scene.copy(sprites = scene.sprites.map {
                    if (it.layer == 0 && it.number == number) it.copy(visible = visible) else it
                })
            }
            "quake", "quakey", "quakex" -> return executeQuake(action, args)
            "print" -> {
                val effectId = args.firstOrNull()?.let(::value) ?: 1
                val color = args.getOrNull(1)?.let(::resolveString)?.takeIf { it.startsWith("#") }
                resolveEffectFrame(effectId, color)?.let { return it }
            }
            "textshow" -> scene = scene.copy(textWindowVisible = true)
            "texthide" -> scene = scene.copy(textWindowVisible = false)
            "textclear" -> scene = scene.copy(dialogue = "", speaker = null)
            "windowback" -> scene = scene.copy(windowBack = true)
            "bgm", "mp3", "mp3loop" -> {
                val file = args.firstOrNull()?.let(::resolveString)
                if (!file.isNullOrBlank()) audioActions += NscripterAudioAction(
                    NSCRIPTER_BGM_CHANNEL, file,
                    command == "bgm" || command == "mp3loop",
                    false
                )
            }
            "dwave", "dwaveloop" -> {
                val file = args.getOrNull(1)?.let(::resolveString)
                if (!file.isNullOrBlank()) audioActions += NscripterAudioAction(
                    args.firstOrNull()?.let(::value) ?: 0,
                    file, command == "dwaveloop", false
                )
            }
            "dwavestop" -> audioActions += NscripterAudioAction(
                args.firstOrNull()?.let(::value) ?: 0, null, false, true
            )
            "bgmstop" -> audioActions += NscripterAudioAction(NSCRIPTER_BGM_CHANNEL, null, false, true)
            "stop" -> audioActions += NscripterAudioAction(-1, null, false, true)
            "mov" -> {
                requireArgs(action, args, 2)
                val target = args[0].trim()
                val key = normalizeVariable(target)
                if (target.startsWith("\$")) stringVariables[key] = resolveString(args[1])
                else setInteger(key, value(args[1]))
            }
            "add" -> {
                requireArgs(action, args, 2)
                val target = args[0].trim()
                val key = normalizeVariable(target)
                if (target.startsWith("\$")) stringVariables[key] =
                    (stringVariables[key] ?: "") + resolveString(args[1])
                else setInteger(key, (integerVariables[key] ?: 0) + value(args[1]))
            }
            "sub" -> {
                requireArgs(action, args, 2)
                val target = args[0].trim()
                if (target.startsWith("\$")) {
                    throw IOException("sub requires a numeric variable, not a string variable.")
                }
                val key = normalizeVariable(target)
                setInteger(key, (integerVariables[key] ?: 0) - value(args[1]))
            }
            "itoa" -> {
                requireArgs(action, args, 2)
                val target = args[0].trim()
                if (!target.startsWith("\$")) {
                    throw IOException("itoa requires a string variable as its first argument.")
                }
                stringVariables[normalizeVariable(target)] = value(args[1]).toString()
            }
            "goto" -> jump(args.firstOrNull())
            "jumpb" -> jumpToMarker(backward = true)
            "jumpf" -> jumpToMarker(backward = false)
            "gosub" -> { callStack.addLast(pc); jump(args.firstOrNull()) }
            "return" -> {
                if (callStack.isEmpty()) throw IOException("return without gosub.")
                pc = callStack.removeLast()
                executeDeferredIfActionsAfterReturn()?.let { return it }
            }
            "click" -> {
                scene = scene.copy(dialogue = "", speaker = null, choices = emptyList())
                waitState = WaitState.TAP
                return NscripterVmYield.Dialogue(scene)
            }
            "wait" -> {
                val millis = value(args.firstOrNull() ?: "0").coerceIn(0, 60000)
                waitState = WaitState.TIMER
                return NscripterVmYield.TimedWait(millis, scene)
            }
            "repaint", "print" -> return NscripterVmYield.Frame(scene)
            "caption" -> scene = scene.copy(caption = resolveString(args.firstOrNull() ?: "Ramen"))
            "end" -> return NscripterVmYield.Finished(scene)
            else -> Unit
        }
        return null
    }

    private fun executeSpriteLoad(
        instruction: NscripterInstruction,
        args: List<String>,
        affine: Boolean
    ) {
        val required = if (affine) 7 else 4
        requireArgs(instruction, args, required)
        if (args.size > required + 1) {
            throw IOException(instruction.command + " accepts $required required arguments and one optional transparency value.")
        }
        val number = value(args[0])
        if (number !in 0..999) throw IOException(instruction.command + " sprite number must be in 0..999.")

        val imageTag = NscripterImageTagParser.parse(resolveString(args[1]))
        val bitmapDimensions = if (imageTag.stringSprite == null) {
            runCatching { spriteDimensions(imageTag.fileName, imageTag.transparency) }.getOrNull()
        } else null
        val opacity = args.getOrNull(required)
            ?.takeIf { it.isNotBlank() }
            ?.let(::value)
            ?.coerceIn(0, 255) ?: 255
        val sprite = NscripterSpriteState(
            number = number,
            image = imageTag.fileName,
            x = value(args[2]),
            y = value(args[3]),
            opacity = opacity,
            visible = instruction.command == "lsp" || instruction.command == "lsp2",
            transparency = imageTag.transparency,
            maskFile = imageTag.maskFile,
            colorKey = imageTag.colorKey,
            layer = if (affine) 1 else 0,
            scaleX = if (affine) value(args[4]).coerceIn(1, 1000) else 100,
            scaleY = if (affine) value(args[5]).coerceIn(1, 1000) else 100,
            rotationDegrees = if (affine) value(args[6]) else 0,
            cellCount = imageTag.cellCount,
            frameDurationsMillis = imageTag.frameDurationsMillis,
            loopMode = imageTag.loopMode,
            bitmapWidth = bitmapDimensions?.first?.coerceAtLeast(1) ?: 1,
            bitmapHeight = bitmapDimensions?.second?.coerceAtLeast(1) ?: 1,
            stringSprite = imageTag.stringSprite
        )
        scene = scene.copy(
            sprites = scene.sprites.filterNot { it.number == number && it.layer == sprite.layer } + sprite
        )
    }

    private fun executeSpriteMove(
        instruction: NscripterInstruction,
        args: List<String>,
        affine: Boolean
    ) {
        val required = if (affine) 6 else 3
        requireArgs(instruction, args, required)
        if (args.size > required + 1) {
            throw IOException(instruction.command + " accepts $required required arguments and one optional transparency delta.")
        }
        val number = value(args[0])
        val deltaOpacity = args.getOrNull(required)?.let(::value)
        val targetLayer = if (affine) 1 else 0
        scene = scene.copy(sprites = scene.sprites.map { sprite ->
            if (sprite.number != number || sprite.layer != targetLayer) {
                sprite
            } else {
                val nextOpacity = deltaOpacity?.let { delta ->
                    (if (sprite.opacity < 0) 255 + delta else sprite.opacity + delta).coerceIn(0, 255)
                } ?: sprite.opacity
                sprite.copy(
                    x = sprite.x + value(args[1]),
                    y = sprite.y + value(args[2]),
                    scaleX = if (affine) (sprite.scaleX + value(args[3])).coerceIn(1, 1000) else sprite.scaleX,
                    scaleY = if (affine) (sprite.scaleY + value(args[4])).coerceIn(1, 1000) else sprite.scaleY,
                    rotationDegrees = if (affine) sprite.rotationDegrees + value(args[5]) else sprite.rotationDegrees,
                    opacity = nextOpacity
                )
            }
        })
    }

    private fun executeSpriteClear(number: Int, affine: Boolean) {
        val layer = if (affine) 1 else 0
        scene = scene.copy(
            sprites = scene.sprites.filterNot { sprite ->
                sprite.layer == layer && (number < 0 || sprite.number == number)
            }
        )
    }

    private fun executeQuake(
        instruction: NscripterInstruction,
        args: List<String>
    ): NscripterVmYield.TimedWait {
        requireArgs(instruction, args, 2)
        val amplitude = value(args[0]).coerceIn(0, 64)
        val duration = value(args[1]).coerceIn(amplitude * 4, 60000)
        scene = scene.copy(
            quakeAmplitude = amplitude,
            quakeDurationMillis = duration,
            quakeAxis = when (instruction.command) {
                "quakey" -> "y"
                "quakex" -> "x"
                else -> "both"
            },
            quakeSequence = scene.quakeSequence + 1
        )
        waitState = WaitState.TIMER
        pendingWaitMillis = duration
        return NscripterVmYield.TimedWait(duration, scene)
    }

    private fun jumpToMarker(backward: Boolean) {
        val markerIndex = if (backward) {
            (pc - 2 downTo 0).firstOrNull { program.instructions[it].command == "tilde" }
        } else {
            (pc until program.instructions.size).firstOrNull {
                program.instructions[it].command == "tilde"
            }
        } ?: throw IOException("jump" + (if (backward) "b" else "f") + " has no matching '~' marker.")
        pc = markerIndex + 1
    }

    private fun beginFor(instruction: NscripterInstruction) {
        val match = Regex("^\\s*(%[A-Za-z0-9_]+)\\s*=\\s*(.+?)\\s+to\\s+(.+?)(?:\\s+step\\s+(.+))?\\s*$", RegexOption.IGNORE_CASE)
            .matchEntire(instruction.arguments) ?: throw IOException("Invalid for syntax at line " + instruction.sourceLine)
        val key = normalizeVariable(match.groupValues[1])
        val first = value(match.groupValues[2])
        val last = value(match.groupValues[3])
        val step = match.groupValues[4].takeIf { it.isNotBlank() }?.let(::value) ?: 1
        if (step == 0) throw IOException("for step cannot be zero.")
        setInteger(key, first)
        val enters = if (step > 0) first <= last else first >= last
        if (enters) loops += LoopFrame(key, last, step, pc)
        else pc = findMatchingNext(pc) + 1
    }

    private fun finishFor() {
        val frame = loops.lastOrNull() ?: return
        val next = (integerVariables[frame.variable] ?: 0) + frame.step
        setInteger(frame.variable, next)
        val repeats = if (frame.step > 0) next <= frame.endValue else next >= frame.endValue
        if (repeats) pc = frame.bodyPc else loops.removeAt(loops.lastIndex)
    }

    private fun findMatchingNext(from: Int): Int {
        var nested = 0
        for (index in from until program.instructions.size) {
            when (program.instructions[index].command) {
                "for" -> nested++
                "next" -> if (nested == 0) return index else nested--
            }
        }
        throw IOException("for has no matching next.")
    }

    private fun evaluateCondition(expression: String): Boolean =
        ConditionExpressionParser(expression, ::value).parse()

    private class ConditionExpressionParser(
        private val expression: String,
        private val resolveValue: (String) -> Int
    ) {
        private val tokens = ArrayList<String>()
        private var cursor = 0

        init {
            val pattern = Regex("\\|\\||&&|==|!=|>=|<=|[()!<>=]|-?0[xX][0-9A-Fa-f]+|-?\\d+|%[A-Za-z0-9_]+|[$][A-Za-z0-9_]+|[A-Za-z_][A-Za-z0-9_]*")
            var offset = 0
            for (match in pattern.findAll(expression)) {
                if (expression.substring(offset, match.range.first).isNotBlank()) {
                    throw IOException("Unsupported if condition: " + expression)
                }
                tokens += match.value
                offset = match.range.last + 1
            }
            if (tokens.isEmpty() || expression.substring(offset).isNotBlank()) {
                throw IOException("Unsupported if condition: " + expression)
            }
        }

        fun parse(): Boolean {
            val result = parseOr()
            if (cursor != tokens.size) throw IOException("Unsupported if condition: " + expression)
            return result
        }

        private fun parseOr(): Boolean {
            var result = parseAnd()
            while (peek() == "||") {
                consume("||")
                val right = parseAnd()
                result = result || right
            }
            return result
        }

        private fun parseAnd(): Boolean {
            var result = parseComparison()
            while (peek() == "&&") {
                consume("&&")
                val right = parseComparison()
                result = result && right
            }
            return result
        }

        private fun parseComparison(): Boolean {
            val left = parseValueOrGroup()
            val operator = peek()
            if (operator != null && operator in setOf("==", "=", "!=", ">", "<", ">=", "<=")) {
                consume()
                val right = parseValueOrGroup()
                return when (operator) {
                    "=", "==" -> left == right
                    "!=" -> left != right
                    ">" -> left > right
                    "<" -> left < right
                    ">=" -> left >= right
                    "<=" -> left <= right
                    else -> false
                }
            }
            return left != 0
        }

        private fun parseValueOrGroup(): Int {
            if (peek() == "!") {
                consume("!")
                return if (parseValueOrGroup() == 0) 1 else 0
            }
            if (peek() == "(") {
                consume("(")
                val result = parseOr()
                consume(")")
                return if (result) 1 else 0
            }
            val token = consume()
            if (token in setOf(")", "&&", "||", "==", "=", "!=", ">", "<", ">=", "<=")) {
                throw IOException("Expected value in if condition: " + expression)
            }
            return resolveValue(token)
        }

        private fun peek(): String? = tokens.getOrNull(cursor)

        private fun consume(expected: String? = null): String {
            val token = tokens.getOrNull(cursor)
                ?: throw IOException("Incomplete if condition: " + expression)
            if (expected != null && token != expected) {
                throw IOException("Expected '$expected' in if condition: " + expression)
            }
            cursor++
            return token
        }
    }

    private fun advancePendingText(): NscripterVmYield? {
        val steps = pendingTextSteps ?: return null
        while (pendingTextIndex < steps.size) {
            val step = steps[pendingTextIndex++]
            if (step.text != null) {
                scene = scene.copy(dialogue = scene.dialogue + step.text, isTyping = true)
                currentPrintPauseSkippable = true
            } else {
                currentPrintPauseSkippable = step.skippable
            }
            if (step.delayMillis > 0) {
                pendingWaitMillis = step.delayMillis
                waitState = WaitState.TYPEWRITER
                return NscripterVmYield.TimedWait(step.delayMillis, scene)
            }
        }
        finishPendingText()
        return when (waitState) {
            WaitState.NONE -> null
            WaitState.TIMER -> NscripterVmYield.TimedWait(pendingWaitMillis, scene)
            else -> NscripterVmYield.Dialogue(scene)
        }
    }

    private fun fastForwardPendingText() {
        val steps = pendingTextSteps ?: return
        while (pendingTextIndex < steps.size) {
            val step = steps[pendingTextIndex++]
            if (step.text == null && !step.skippable && step.delayMillis > 0) {
                currentPrintPauseSkippable = false
                pendingWaitMillis = step.delayMillis
                waitState = WaitState.TYPEWRITER
                return
            }
            if (step.text != null) scene = scene.copy(dialogue = scene.dialogue + step.text)
        }
        finishPendingText()
    }

    private fun finishPendingText() {
        pendingTextSteps = null
        pendingTextIndex = 0
        pendingWaitMillis = 0
        val showCursor = pendingTextShowCursor
        val requestedWait = pendingTextFinishWait
        val destinationWait = if (autoMode && requestedWait in setOf(
                WaitState.TAP, WaitState.TAP_CONTINUE, WaitState.PAGE
            )) {
            pendingWaitMillis = autoModeTimeMillis
            WaitState.TIMER
        } else requestedWait
        pendingTextShowCursor = false
        pendingTextFinishWait = WaitState.NONE
        val cursor = if (showCursor) textCursor(pendingCursorDialogue) else 0 to 0
        scene = scene.copy(
            isTyping = false,
            clickIndicatorVisible = showCursor,
            clickIndicatorX = cursor.first,
            clickIndicatorY = cursor.second
        )
        waitState = destinationWait
    }

    private fun resolveEffectFrame(
        effectId: Int,
        colorOverride: String? = null
    ): NscripterVmYield.Frame? {
        if (effectId <= 1) return null
        val definition = effectDefinitions[effectId]
        val directType = effectId.takeIf { it in 2..18 }
        val duration = definition?.durationMillis ?: if (directType != null) 500 else 0
        if (duration <= 0) return null
        val type = definition?.effectType ?: directType ?: 1
        val mask = definition?.maskFile
        if (type == 15 || type == 18) {
            if (mask.isNullOrBlank()) {
                // The renderer's deterministic fallback for a mask-less effect
                // is the ordinary crossfade, matching upstream's non-mask fallback.
                return NscripterVmYield.Frame(scene, duration.coerceIn(0, 10000), 10)
            }
        }
        return NscripterVmYield.Frame(
            scene = scene,
            effectDurationMillis = duration.coerceIn(0, 10000),
            effectType = type,
            effectMaskFile = mask,
            effectColor = colorOverride ?: definition?.effectColor
        )
    }

    private fun textCursor(text: String): Pair<Int, Int> {
        val window = scene.textWindow
        val columns = window.columns.coerceAtLeast(1)
        // getcursorpos is called while NScripter's font cursor may sit at EOL.
        // Handle a terminal newline explicitly instead of depending on split()
        // to retain a trailing empty segment on every Kotlin implementation.
        val endsAtNewline = text.endsWith('\n')
        val cursorText = if (endsAtNewline) text.dropLast(1) else text
        val lines = cursorText.split('\n')
        var row = 0
        for (line in lines.dropLast(1)) {
            val count = line.codePointCount(0, line.length)
            row += (count + columns - 1).div(columns).coerceAtLeast(1)
        }
        val lastLine = lines.lastOrNull().orEmpty()
        val count = lastLine.codePointCount(0, lastLine.length)
        val column: Int
        if (endsAtNewline) {
            row += (count + columns - 1).div(columns).coerceAtLeast(1)
            column = 0
        } else {
            row += count / columns
            column = count % columns
        }
        val x = window.textX + column * (window.fontSizeX.coerceAtLeast(1) + window.pitchX)
        val y = window.textY + row * (window.fontSizeY.coerceAtLeast(1) + window.pitchY)
        return x.coerceAtLeast(0) to y.coerceAtLeast(0)
    }

    private fun parseInlineTextButtons(text: String): Pair<String, List<NscripterTextButton>> {
        val output = StringBuilder()
        val buttons = ArrayList<NscripterTextButton>()
        var cursor = 0
        while (cursor < text.length) {
            if (text[cursor] == '<') {
                val close = text.indexOf('>', cursor + 1)
                if (close > cursor + 1) {
                    val body = text.substring(cursor + 1, close)
                    val numberMatch = Regex("^(\\d+)(.*)$", setOf(RegexOption.DOT_MATCHES_ALL)).matchEntire(body)
                    val explicitNumber = numberMatch?.groupValues?.get(1)?.toIntOrNull()
                    val label = numberMatch?.groupValues?.get(2) ?: body
                    if (label.isNotEmpty()) {
                        val number = explicitNumber ?: nextTextButtonNumber
                        if (explicitNumber == null) nextTextButtonNumber++
                        else nextTextButtonNumber = maxOf(nextTextButtonNumber, explicitNumber + 1)
                        val start = output.length
                        output.append(label)
                        buttons += NscripterTextButton(number, start, output.length)
                        cursor = close + 1
                        continue
                    }
                }
            }
            output.append(text[cursor])
            cursor++
        }
        return output.toString() to buttons
    }

    private fun createTextPrintSteps(text: String): List<TextPrintStep> {
        val steps = ArrayList<TextPrintStep>()
        val configuredSpeed = scene.textWindow.speed
        var speed = if (configuredSpeed < 0) selectedDefaultSpeed else configuredSpeed.coerceIn(0, 1000)
        var cursor = 0
        val controls = Regex("(?i)!sd|!s\\s*\\d+|![wd]\\s*\\d+")
        while (cursor < text.length) {
            val match = controls.find(text, cursor)
            val end = match?.range?.first ?: text.length
            appendPrintCharacters(text.substring(cursor, end), speed, steps)
            if (match == null) break
            val token = match.value.replace(Regex("\\s+"), "").lowercase(Locale.ROOT)
            when {
                token == "!sd" -> speed = selectedDefaultSpeed
                token.startsWith("!s") ->
                    speed = token.drop(2).toIntOrNull()?.coerceIn(0, 1000) ?: speed
                token.startsWith("!w") || token.startsWith("!d") -> {
                    val pause = token.drop(2).toIntOrNull()?.coerceIn(0, 10000) ?: 0
                    if (pause > 0) {
                        steps += TextPrintStep(
                            text = null,
                            delayMillis = pause,
                            skippable = token.startsWith("!d")
                        )
                    }
                }
            }
            cursor = match.range.last + 1
        }
        return steps
    }

    private fun appendPrintCharacters(
        text: String, speed: Int, output: MutableList<TextPrintStep>
    ) {
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            if (codePoint != '^'.code) {
                val character = String(Character.toChars(codePoint))
                output += TextPrintStep(character, speed.coerceIn(0, 1000))
            }
            index += Character.charCount(codePoint)
        }
    }

    private fun jump(raw: String?) {
        val label = raw?.trim()?.removePrefix("*")?.lowercase()
            ?: throw IOException("Jump requires a destination label.")
        pc = program.labels[label] ?: throw IOException("Unknown NScripter label '*" + label + "'.")
    }

    private fun value(raw: String): Int =
        NumericExpressionParser(raw.trim(), ::resolveNumericAtom).parse()

    private fun resolveNumericAtom(raw: String): Int {
        val token = raw.trim()
        if (token.startsWith("%")) return integerVariables[normalizeVariable(token)] ?: 0
        if (token.startsWith("$")) return stringVariables[normalizeVariable(token)]?.toIntOrNull() ?: 0
        numericAliases[token.removePrefix("%").lowercase(Locale.ROOT)]?.let { return it }
        token.toIntOrNull()?.let { return it }
        token.removePrefix("0x").removePrefix("0X").toIntOrNull(16)?.let { return it }
        throw IOException("Unsupported numeric expression: " + raw)
    }

    private class NumericExpressionParser(
        private val expression: String,
        private val resolveAtom: (String) -> Int
    ) {
        private val tokens = ArrayList<String>()
        private var cursor = 0

        init {
            val pattern = Regex("0[xX][0-9A-Fa-f]+|[0-9]+|%[A-Za-z0-9_]+|[$][A-Za-z0-9_]+|[A-Za-z_][A-Za-z0-9_]*|[()+*/%+-]")
            var offset = 0
            for (match in pattern.findAll(expression)) {
                if (expression.substring(offset, match.range.first).isNotBlank()) {
                    throw IOException("Unsupported numeric expression: " + expression)
                }
                tokens += match.value
                offset = match.range.last + 1
            }
            if (tokens.isEmpty() || expression.substring(offset).isNotBlank()) {
                throw IOException("Unsupported numeric expression: " + expression)
            }
        }

        fun parse(): Int {
            val result = parseSum()
            if (cursor != tokens.size) throw IOException("Unsupported numeric expression: " + expression)
            return result
        }

        private fun parseSum(): Int {
            var result = parseProduct()
            while (peek() == "+" || peek() == "-") {
                val operator = consume()
                val right = parseProduct()
                result = if (operator == "+") result + right else result - right
            }
            return result
        }

        private fun parseProduct(): Int {
            var result = parseUnary()
            while (peek() == "*" || peek() == "/" || peek() == "%") {
                val operator = consume()
                val right = parseUnary()
                result = when (operator) {
                    "*" -> result * right
                    "/" -> {
                        if (right == 0) throw IOException("Division by zero in numeric expression: " + expression)
                        result / right
                    }
                    "%" -> {
                        if (right == 0) throw IOException("Modulo by zero in numeric expression: " + expression)
                        result % right
                    }
                    else -> result
                }
            }
            return result
        }

        private fun parseUnary(): Int {
            return when (peek()) {
                "+" -> { consume(); parseUnary() }
                "-" -> { consume(); -parseUnary() }
                "(" -> {
                    consume()
                    val nested = parseSum()
                    consume(")")
                    nested
                }
                else -> resolveAtom(consume())
            }
        }

        private fun peek(): String? = tokens.getOrNull(cursor)

        private fun consume(expected: String? = null): String {
            val token = tokens.getOrNull(cursor)
                ?: throw IOException("Incomplete numeric expression: " + expression)
            if (expected != null && token != expected) {
                throw IOException("Expected '$expected' in numeric expression: " + expression)
            }
            cursor++
            return token
        }
    }

    /**
     * Resolves a string expression. In addition to ordinary interpolation, ONScripter
     * supports concatenating string literals and string variables with '+'.
     */
    private fun resolveString(raw: String): String {
        val parts = splitStringConcatenation(raw)
            ?: return interpolate(nscripterUnquote(raw))
        return parts.joinToString(separator = "") { part ->
            interpolate(nscripterUnquote(part))
        }
    }

    private fun splitStringConcatenation(raw: String): List<String>? {
        val parts = ArrayList<String>()
        var quote: Char? = null
        var start = 0
        var hasConcatenation = false

        for (index in raw.indices) {
            val character = raw[index]
            if (quote != null) {
                if (character == quote) quote = null
            } else {
                when (character) {
                    '"', '\u0060' -> quote = character
                    '+' -> {
                        parts += raw.substring(start, index)
                        start = index + 1
                        hasConcatenation = true
                    }
                }
            }
        }

        if (quote != null && hasConcatenation) {
            throw IOException("Unterminated quoted string expression: " + raw)
        }
        if (!hasConcatenation) return null
        parts += raw.substring(start)
        if (parts.any { it.isBlank() }) {
            throw IOException("String concatenation contains an empty operand: " + raw)
        }
        return parts
    }

    private fun stripInlineTextControls(raw: String): String =
        raw.replace(Regex("(?i)!sd|!s\\s*\\d+|![wd]\\s*\\d+"), "")
            .replace("^", "")

    private fun interpolate(raw: String): String =
        Regex("([%\\$])([A-Za-z0-9_]+)").replace(nscripterUnquote(raw)) { match ->
            val key = match.groupValues[2].lowercase(Locale.ROOT)
            if (match.groupValues[1] == "%") {
                (integerVariables[key] ?: numericAliases[key] ?: 0).toString()
            } else stringVariables[key] ?: ""
        }

    private fun normalizeVariable(raw: String): String =
        raw.trim().removePrefix("%").removePrefix("\$").lowercase(Locale.ROOT)

    private fun setInteger(key: String, value: Int) {
        integerVariables[key] = integerLimits[key]?.let { value.coerceIn(it.first, it.last) } ?: value
    }

    private fun applySpriteControl(control: String) {
        val sprites = scene.sprites.associateBy { it.number }.toMutableMap()
        Regex("([PC])(\\d+)(?:,(\\d+))?", RegexOption.IGNORE_CASE).findAll(control).forEach { match ->
            val op = match.groupValues[1].uppercase()
            val number = match.groupValues[2].toIntOrNull() ?: return@forEach
            if (op == "C") sprites.remove(number)
            else sprites[number]?.let { sprites[number] = it.copy(visible = true) }
        }
        scene = scene.copy(sprites = sprites.values.sortedBy { it.number })
    }

    private fun createSave(): NscripterSavedGame = NscripterSavedGame(
        pc, HashMap(integerVariables), HashMap(stringVariables), scene, System.currentTimeMillis()
    )

    private fun restoreSave(saved: NscripterSavedGame) {
        pc = saved.programCounter.coerceIn(0, program.instructions.size)
        integerVariables.clear()
        integerVariables.putAll(saved.integerVariables)
        stringVariables.clear()
        stringVariables.putAll(saved.stringVariables)
        scene = saved.scene
        loops.clear()
        callStack.clear()
        textGosubCallStackDepth = null
    }

    private fun requireArgs(instruction: NscripterInstruction, args: List<String>, count: Int) {
        if (args.size < count) throw IOException(
            instruction.command + " requires " + count + " arguments at line " + instruction.sourceLine
        )
    }

    companion object {
        private const val MAX_COMMANDS_PER_SLICE = 100_000
        private const val NSCRIPTER_BGM_CHANNEL = 50
    }
}
