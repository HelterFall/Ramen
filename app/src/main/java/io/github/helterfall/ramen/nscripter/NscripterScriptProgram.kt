package io.github.helterfall.ramen.nscripter

import java.io.IOException

data class NscripterInstruction(
    val command: String,
    val arguments: String,
    val sourceLine: Int,
    val speaker: String? = null
)

data class NscripterScriptProgram(
    val instructions: List<NscripterInstruction>,
    val labels: Map<String, Int>,
    val defineInstruction: Int?,
    val startInstruction: Int,
    val screenWidth: Int,
    val screenHeight: Int
) {
    companion object {
        val supportedCommands = setOf(
            "bg", "lsp", "lsph", "lsp2", "msp", "msp2", "csp", "csp2",
            "quake", "quakey", "quakex", "print", "windowback", "windoweffect",
            "setwindow", "btn", "spbtn", "cellcheckspbtn", "exbtn", "exbtn_d", "btnwait", "btnwait2",
            "textbtnwait", "csel", "select", "rmenu", "dwave", "dwaveloop", "dwavestop",
            "stop", "numalias", "intlimit", "add", "sub", "itoa", "if", "for", "next", "goto",
            "gosub", "return", "wait", "caption", "game", "end", "nsa",
            "savefileexist", "savenumber", "saveon", "savetime",
            "mov", "jumpb", "jumpf", "btndef", "erasetextwindow",
            "bgm", "mp3", "mp3loop", "click", "vsp", "textclear", "repaint",
            "textshow", "texthide", "clickstr", "selectcolor", "effect", "defaultspeed",
            "textgosub", "menusetwindow", "setwindow3", "setwindow4",
            "cdfadeout", "defmp3vol", "defsevol", "defvoicevol", "globalon",
            "kidokuskip", "killmenu", "mode_ext", "mode_wave_demo", "spi",
            "usewheel", "versionstr", "rgosub", "roff", "rmode", "rlookback", "linkcolor", "texec", "texec2", "bsp", "bclear",
            "textbtnstart", "textbtnoff", "gettextbtnstr", "erasetextbtn", "textexbtn", "getcursorpos", "getcursorpos2", "locate", "br", "automode_time", "textspeed"
        )

        /**
         * NScripter/ONScripter command vocabulary. This is intentionally wider
         * than supportedCommands: recognized-but-unimplemented commands must
         * never be mistaken for dialogue, especially in the *define section.
         */
        val knownCommands = supportedCommands + setOf(
            "addf", "and", "avi", "aviout", "bgcopy", "bgm", "bgmfadein",
            "bgmfadeout", "bgmloop", "bgmonce", "bgmstop", "bgoverlay",
            "break", "cell", "csp2", "deffont", "definereset", "delay",
            "delete", "div", "dwaveloop2", "dwaveload", "dwaveplay",
            "dwavestopfadeout", "dwaveseek", "dwavevol", "else", "endif",
            "endloop", "fileexist", "filelog", "getcursor", "getmousepos",
            "getparam", "getreg", "getversion", "gosubstr", "inc", "itoa",
            "itoa2", "labelexist", "len", "linepage", "loadgame", "locate",
            "lookbackcolor", "lookbackflush", "lookbackoff", "lookbackon",
            "lsp2", "lsp2sub", "lspfont", "lspstr", "msp", "msp2", "mul",
            "n", "nsadir", "ofscopy", "open", "page", "play", "playonce",
            "playstop", "print2", "printbutton", "printstr", "prnum",
            "prnumclear", "puttext", "quake", "readfile", "readkey", "readreg",
            "readstr", "reset", "rnd", "savegame", "saveoff", "savename",
            "savepoint", "se", "seplay", "select", "selgosub", "setcursor",
            "setwindow3", "shell", "skip", "spchar", "spfont", "spstr",
            "stralias", "strcat", "strcmp", "strcpy", "strsp", "strsub", "sub",
            "title", "transmode", "transbtn", "tateyoko", "timer", "trap",
            "voicedelay", "waittimer", "wave", "waveloop", "wavestop",
            "windowerase", "windowlock", "windowunlock", "writefile",
            "writestr", "yesnobox", "zenkakko", "br", "cl", "clreload",
            "color", "cont", "deldigit", "delsp", "dim", "draw", "drawsp",
            "edit", "font", "fontcolor", "humanorder", "logsp",
            "lookbackbutton", "lookbacksp", "lookbackvoice", "numalias2",
            "save", "effect", "spi", "versionstr", "automode_time",
            "autosaveoff", "autosaveon", "effectblank", "effectcut",
            "effectdown", "effectleft", "effectright", "effectup",
            "effectwave", "english", "globalon", "mode800", "mode320",
            "useescspc", "usewheel", "clickstr", "defaultspeed", "defmp3vol",
            "defsevol", "defvoicevol", "kidokuskip", "killmenu", "menusetwindow",
            "mode_ext", "mode_wave_demo", "selectcolor", "textgosub", "cdfadeout",
            "textspeeddefault", "textoff", "texton", "textshow", "texthide", "windowchip", "btnnowindowerase",
            "noteraseman", "mod", "monocro", "ofscpy", "repaint", "allsphide",
            "allspresume", "vsp", "ld", "tal", "textclear", "textspeed", "textcolor",
            "clickvoice", "autoclick", "click", "lrclick", "clickskippage",
            "mousecursor", "mousemode", "movemousecursor", "abssetcursor",
            "getnextline", "defaultfont", "shadedistance", "setwindow2", "setwindow4",
            "setkinsoku", "addkinsoku", "kinsoku", "language", "systemcall",
            "table", "tablegoto", "r_trap", "lr_trap", "textbtnwait2", "btnwait2",
            "btntime", "btntime2", "automode", "mp3", "mp3loop", "mp3stop",
            "mp3save", "bgmvol", "sevol", "voicevol", "cdfadein", "cdplay", "cdstop"
        )

        @Throws(IOException::class)
        fun parse(source: String): NscripterScriptProgram {
            val instructions = ArrayList<NscripterInstruction>()
            val labels = LinkedHashMap<String, Int>()
            var defineInstruction: Int? = null
            var startInstruction = -1
            var speaker: String? = null
            var inDefineSection = false

            // csel/select lists may span multiple physical lines. A trailing comma
            // keeps the argument list open; continue appending until the final
            // choice/label pair is written without a trailing comma.
            val logicalLines = ArrayList<Pair<Int, String>>()
            val physicalLines = source.lineSequence().toList()
            var physicalIndex = 0
            while (physicalIndex < physicalLines.size) {
                val sourceLine = physicalIndex + 1
                val current = physicalLines[physicalIndex].trim()
                val isChoiceList = Regex("^:?[ \\t]*@?(?:csel|select)\\b", RegexOption.IGNORE_CASE)
                    .containsMatchIn(current)
                if (isChoiceList && current.endsWith(",")) {
                    val merged = StringBuilder(current)
                    physicalIndex++
                    while (merged.toString().trimEnd().endsWith(",") && physicalIndex < physicalLines.size) {
                        val continuation = physicalLines[physicalIndex].trim()
                        physicalIndex++
                        if (continuation.isBlank() || continuation.startsWith(";")) continue
                        merged.append(' ').append(continuation)
                    }
                    logicalLines += sourceLine to merged.toString()
                } else {
                    logicalLines += sourceLine to physicalLines[physicalIndex]
                    physicalIndex++
                }
            }

            logicalLines.forEach { (sourceLine, original) ->
                var line = original.trim()
                if (line.isBlank() || line.startsWith(";")) return@forEach
                if (line.startsWith("#") && !line.startsWith("#(")) {
                    speaker = line.drop(1).trim().takeIf { it.isNotBlank() }
                    return@forEach
                }
                if (line.startsWith("*")) {
                    val label = line.drop(1).trim().substringBefore(' ').lowercase()
                    if (label.isNotBlank()) {
                        if (label == "define") inDefineSection = true
                        if (label == "start") inDefineSection = false
                        if (labels.put(label, instructions.size) != null) {
                            throw IOException("Duplicate NScripter label '*" + label + "' at line " + (sourceLine))
                        }
                        if (label == "define") defineInstruction = instructions.size
                        if (label == "start") startInstruction = instructions.size
                    }
                    return@forEachIndexed
                }

                val inline = line.startsWith(":")
                if (inline) line = line.drop(1)
                val isIfStatement = Regex("^if\\b", RegexOption.IGNORE_CASE).containsMatchIn(line)
                val firstToken = Regex("^([A-Za-z_][A-Za-z0-9_]*)").find(line)?.groupValues?.get(1)
                val commandArguments = firstToken?.let { line.drop(it.length).trimStart() }.orEmpty()
                val commandArgumentLooksLikeCode = commandArguments.firstOrNull()?.let {
                    it.isDigit() || it in "%$*\"" || it == '-' || it.isUpperCase()
                } == true
                // NScripter scripts conventionally write commands in lowercase.
                // A capitalized first word with natural-language arguments is
                // dialogue ("Open the door@"), not the command "open".
                // Still accept mixed-case commands when their arguments have
                // an unambiguous NScripter shape (variable, label, number, quote).
                val commandLine = firstToken != null &&
                    firstToken.lowercase() in knownCommands &&
                    (firstToken == firstToken.lowercase() || commandArgumentLooksLikeCode)
                // ':' separates NScripter statements. Keep if conditions intact; the
                // VM separates their condition from the following command chain.
                val statements = when {
                    isIfStatement -> listOf(line)
                    inline || commandLine -> splitCommandStatements(line)
                    else -> listOf(line)
                }
                for (statementValue in statements) {
                    var statement = statementValue.trim()
                    if (statement.isEmpty() || statement.startsWith(";")) continue
                    if (statement == "~") {
                        instructions += NscripterInstruction("tilde", "", sourceLine, speaker)
                        continue
                    }
                    val forced = statement.startsWith("@") &&
                        Regex("^@([A-Za-z_][A-Za-z0-9_]*)").find(statement)
                            ?.groupValues?.get(1)?.lowercase()?.let { it in knownCommands } == true
                    if (forced) statement = statement.drop(1).trim()
                    val match = Regex("^([A-Za-z_][A-Za-z0-9_]*)(?:\\s+(.*))?$")
                        .matchEntire(statement)
                    val command = match?.groupValues?.get(1)?.lowercase()
                    val arguments = match?.groupValues?.getOrElse(2) { "" }?.trim().orEmpty()
                    val recognizedCommand = command != null && (commandLine || forced)
                    if (recognizedCommand && command in supportedCommands) {
                        instructions += NscripterInstruction(command, arguments, sourceLine, speaker)
                    } else if (recognizedCommand && command in knownCommands) {
                        instructions += NscripterInstruction(command, arguments, sourceLine, speaker)
                    } else if (forced) {
                        throw IOException("Unsupported NScripter command at line " + (sourceLine) + ": " + statement)
                    } else if (inDefineSection) {
                        instructions += NscripterInstruction("unsupported", statement, sourceLine, speaker)
                    } else if (
                        command != null && arguments.isNotBlank() &&
                        arguments.first().let { it.isDigit() || it in "%$*\"" || it == '-' || it.isUpperCase() }
                    ) {
                        // Unknown command-shaped statements with numeric, variable,
                        // quoted, label, or constant arguments are engine directives.
                        // Natural multi-word prose remains player-facing text.
                        instructions += NscripterInstruction(command, arguments, sourceLine, speaker)
                    } else {
                        if (statement.startsWith(">")) statement = statement.drop(1)
                        if (statement.isNotBlank()) {
                            instructions += NscripterInstruction("text", statement, sourceLine, speaker)
                        }
                    }
                }
            }

            if (instructions.isEmpty()) throw IOException("NScripter script contains no executable lines.")
            val mode800 = Regex("(?im)^\\s*;mode800\\b").containsMatchIn(source)
            return NscripterScriptProgram(
                instructions = instructions,
                labels = labels,
                defineInstruction = defineInstruction,
                startInstruction = if (startInstruction >= 0) startInstruction else 0,
                screenWidth = if (mode800) 800 else 640,
                screenHeight = if (mode800) 600 else 480
            )
        }

        internal fun splitCommandStatements(value: String): List<String> {
            val parts = ArrayList<String>()
            var quote: Char? = null
            var escaped = false
            var start = 0
            value.forEachIndexed { index, char ->
                if (escaped) escaped = false
                else if (char == '\\') escaped = true
                else if (quote != null && char == quote) quote = null
                else if (quote == null && (char == '"' || char.code == 96)) quote = char
                else if (quote == null && char == ':') {
                    val next = value.substring(index + 1).trimStart()
                    val nextCommand = Regex("^([A-Za-z_][A-Za-z0-9_]*)").find(next)?.groupValues?.get(1)
                    if (nextCommand != null && nextCommand.lowercase() in knownCommands) {
                        parts += value.substring(start, index)
                        start = index + 1
                    }
                }
            }
            parts += value.substring(start)
            return parts
        }

        internal fun splitStatements(value: String): List<String> {
            val parts = ArrayList<String>()
            var quote: Char? = null
            var escaped = false
            var start = 0
            value.forEachIndexed { index, char ->
                if (escaped) escaped = false
                else if (char == '\\') escaped = true
                else if (quote != null && char == quote) quote = null
                else if (quote == null && (char == '"' || char.code == 96)) quote = char
                else if (quote == null && char == ':') {
                    parts += value.substring(start, index)
                    start = index + 1
                }
            }
            parts += value.substring(start)
            return parts
        }
    }
}

internal fun splitNscripterArguments(value: String): List<String> {
    if (value.isBlank()) return emptyList()
    val result = ArrayList<String>()
    var quote: Char? = null
    var depth = 0
    var escaped = false
    var start = 0
    value.forEachIndexed { index, char ->
        if (escaped) escaped = false
        else if (char == '\\') escaped = true
        else if (quote != null && char == quote) quote = null
        else if (quote == null && (char == '"' || char.code == 96)) quote = char
        else if (quote == null && char == '(') depth++
        else if (quote == null && char == ')') depth = (depth - 1).coerceAtLeast(0)
        else if (quote == null && depth == 0 && char == ',') {
            result += value.substring(start, index).trim()
            start = index + 1
        }
    }
    result += value.substring(start).trim()
    return result
}

internal fun nscripterUnquote(value: String): String {
    val trimmed = value.trim()
    return if (trimmed.length >= 2 &&
        ((trimmed.first() == '"' && trimmed.last() == '"') ||
            (trimmed.first().code == 96 && trimmed.last().code == 96))
    ) trimmed.substring(1, trimmed.length - 1) else trimmed
}
