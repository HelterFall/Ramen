package io.github.helterfall.ramen.runtime.hsp3

/**
 * Sandboxed compatibility facade for HSP imports.
 *
 * This intentionally does not use JNI, reflection, System.loadLibrary, or
 * platform DLL loading. A small set of window/menu APIs is modeled with
 * virtual handles; all other imports remain explicit zero-result stubs or
 * unsupported calls.
 */
class Hsp3ExternalCallShim(
    private val logger: (String) -> Unit = {}
) {
    data class Result(
        val returnValue: Long,
        val recognized: Boolean,
        val diagnostic: String
    )

    private data class ScriptWindow(
        val className: String,
        var title: String?
    )

    private val menuHandles = linkedSetOf<Long>()
    /** Windows created explicitly through this script's virtual CreateWindowEx calls. */
    private val scriptWindows = linkedMapOf<Long, ScriptWindow>()
    private val windowStyles = mutableMapOf(VIRTUAL_MAIN_WINDOW_HANDLE to DEFAULT_WINDOW_STYLE)
    private var nextVirtualHandle = FIRST_MENU_HANDLE

    fun invoke(libraryName: String, functionName: String, argumentCount: Int): Result =
        invoke(libraryName, functionName, List(argumentCount.coerceAtLeast(0)) { null })

    fun invoke(
        libraryName: String,
        functionName: String,
        arguments: List<Hsp3RuntimeValue?>
    ): Result {
        val library = normalizeLibrary(libraryName)
        val function = functionName.trim()
        val argumentCount = arguments.size
        val virtualResult = if (library == "user32.dll") {
            invokeVirtualUser32(function, arguments)
        } else null
        if (virtualResult != null) {
            val message = "Win32 virtual API: $library!$function($argumentCount args) returned ${virtualResult.returnValue}."
            return virtualResult.copy(diagnostic = message)
        }

        val recognized = library in SUPPORTED_LIBRARIES &&
            function.lowercase() in SAFE_ZERO_STUBS
        val message = if (recognized) {
            "Win32/HSP shim: $library!$function($argumentCount args) returned 0."
        } else {
            "Unknown external call: $library!$function($argumentCount args); logged and returned 0."
        }
        if (!recognized) logger(message)
        return Result(returnValue = 0L, recognized = recognized, diagnostic = message)
    }

    /** Models the window/menu calls used by legacy HSP applications without loading Win32. */
    private fun invokeVirtualUser32(
        functionName: String,
        arguments: List<Hsp3RuntimeValue?>
    ): Result? {
        val name = functionName.lowercase()
        fun arg(index: Int): Long = arguments.getOrNull(index)?.asInt()?.toLong() ?: 0L
        fun stringArg(index: Int): String? =
            (arguments.getOrNull(index) as? Hsp3RuntimeValue.StringValue)?.value
        fun result(value: Long): Result =
            Result(value, recognized = true, diagnostic = "")

        return when (name) {
            "createpopupmenu", "createmenu" -> {
                if (arguments.isNotEmpty()) return null
                val handle = nextVirtualHandle++
                menuHandles += handle
                result(handle)
            }
            "appendmenua", "appendmenuw" -> {
                if (arguments.size != 4) return null
                result(if (arg(0) in menuHandles) 1L else 0L)
            }
            "checkmenuradioitem" -> {
                if (arguments.size != 5) return null
                result(if (arg(0) in menuHandles) 1L else 0L)
            }
            "checkmenuitem" -> {
                if (arguments.size != 3) return null
                result(if (arg(0) in menuHandles) 1L else 0L)
            }
            "destroymenu" -> {
                if (arguments.size != 1) return null
                result(if (menuHandles.remove(arg(0))) 1L else 0L)
            }
            "setmenu" -> {
                if (arguments.size != 2) return null
                result(if (arg(0) == VIRTUAL_MAIN_WINDOW_HANDLE && arg(1) in menuHandles) 1L else 0L)
            }
            "drawmenubar" -> {
                if (arguments.size != 1) return null
                result(if (arg(0) == VIRTUAL_MAIN_WINDOW_HANDLE) 1L else 0L)
            }
            "getwindowlonga", "getwindowlongw", "getwindowlongptra", "getwindowlongptrw" -> {
                if (arguments.size != 2) return null
                val hwnd = arg(0)
                val index = arg(1).toInt()
                result(if (hwnd == VIRTUAL_MAIN_WINDOW_HANDLE || hwnd in scriptWindows) {
                    if (index == GWL_STYLE) windowStyles[hwnd] ?: DEFAULT_WINDOW_STYLE else 0L
                } else 0L)
            }
            "setwindowlonga", "setwindowlongw", "setwindowlongptra", "setwindowlongptrw" -> {
                if (arguments.size != 3) return null
                val hwnd = arg(0)
                val index = arg(1).toInt()
                if ((hwnd != VIRTUAL_MAIN_WINDOW_HANDLE && hwnd !in scriptWindows) || index != GWL_STYLE) {
                    return result(0L)
                }
                val previous = windowStyles[hwnd] ?: DEFAULT_WINDOW_STYLE
                windowStyles[hwnd] = arg(2)
                result(previous)
            }
            "createwindowexa", "createwindowexw" -> {
                // Create a script-owned virtual HWND; never expose an Android/JVM native window.
                if (arguments.size != 12) return null
                val className = stringArg(1) ?: return result(0L)
                val handle = nextVirtualHandle++
                scriptWindows[handle] = ScriptWindow(className, stringArg(2))
                windowStyles[handle] = arg(3)
                result(handle)
            }
            "findwindowa", "findwindoww" -> {
                if (arguments.size != 2) return null
                // Win32 FindWindow searches actual top-level windows. In this sandbox,
                // only windows explicitly created by the script are visible here;
                // the host Canvas window must not look like another game instance.
                val className = stringArg(0)
                val title = stringArg(1)
                val match = scriptWindows.entries.firstOrNull { (_, window) ->
                    (className == null || window.className.equals(className, ignoreCase = true)) &&
                        (title == null || window.title.equals(title, ignoreCase = true))
                }
                result(match?.key ?: 0L)
            }
            "destroywindow" -> {
                if (arguments.size != 1) return null
                val handle = arg(0)
                val removed = scriptWindows.remove(handle) != null
                windowStyles.remove(handle)
                result(if (removed) 1L else 0L)
            }
            "getactivewindow", "getforegroundwindow" -> {
                if (arguments.isNotEmpty()) return null
                result(VIRTUAL_MAIN_WINDOW_HANDLE)
            }
            "getdesktopwindow" -> {
                if (arguments.isNotEmpty()) return null
                result(VIRTUAL_DESKTOP_WINDOW_HANDLE)
            }
            "iswindow" -> {
                if (arguments.size != 1) return null
                val handle = arg(0)
                result(if (handle == VIRTUAL_MAIN_WINDOW_HANDLE ||
                    handle == VIRTUAL_DESKTOP_WINDOW_HANDLE || handle in scriptWindows) 1L else 0L)
            }
            "setwindowpos" -> {
                if (arguments.size != 7) return null
                val handle = arg(0)
                result(if (handle == VIRTUAL_MAIN_WINDOW_HANDLE || handle in scriptWindows) 1L else 0L)
            }
            "movewindow" -> {
                if (arguments.size != 6) return null
                val handle = arg(0)
                result(if (handle == VIRTUAL_MAIN_WINDOW_HANDLE || handle in scriptWindows) 1L else 0L)
            }
            "invalidaterect" -> {
                if (arguments.size != 3) return null
                val handle = arg(0)
                result(if (handle == VIRTUAL_MAIN_WINDOW_HANDLE || handle in scriptWindows) 1L else 0L)
            }
            "setwindowtexta", "setwindowtextw" -> {
                if (arguments.size != 2) return null
                val handle = arg(0)
                val scriptWindow = scriptWindows[handle]
                if (scriptWindow != null) scriptWindow.title = stringArg(1)
                result(if (handle == VIRTUAL_MAIN_WINDOW_HANDLE || scriptWindow != null) 1L else 0L)
            }
            else -> null
        }
    }

    /**
     * Routes a TYPE_USERDEF call through its HPIDAT registration.
     * The HPIDAT function name is a plugin initializer, not the command
     * export: commandId is the plugin-local ID carried by the CS token.
     * Native plugin code is never loaded by the Android host.
     */
    fun invokeHpiPluginCommand(
        pluginIndex: Int,
        pluginType: Int,
        libraryName: String,
        initializerFunction: String,
        commandId: Int,
        arguments: List<Hsp3RuntimeValue?>
    ): Result {
        val library = normalizeLibrary(libraryName)
        val message = "HPI virtual command: HPIDAT[$pluginIndex] $library!$initializerFunction; " +
            "HSP type=$pluginType, command ID=$commandId, ${arguments.size} args. " +
            "No Android handler is registered for this plugin command; returned 0."
        logger(message)
        return Result(returnValue = 0L, recognized = false, diagnostic = message)
    }

    private fun normalizeLibrary(name: String): String {
        val normalized = name.trim().substringAfterLast('/').substringAfterLast('\\').lowercase()
        return if (normalized.startsWith("<") || normalized.endsWith(".dll") || normalized.endsWith(".hpi")) {
            normalized
        } else {
            "$normalized.dll"
        }
    }

    companion object {
        private val SUPPORTED_LIBRARIES = setOf(
            "kernel32.dll", "user32.dll", "winmm.dll", "gdi32.dll", "shell32.dll",
            "ole32.dll", "oleaut32.dll", "comctl32.dll", "comdlg32.dll", "advapi32.dll",
            "version.dll", "shlwapi.dll", "imm32.dll", "msvcrt.dll", "hsp3.dll",
            "hsp3dish.dll", "hsp3win.dll"
        )

        /** Safe no-op/zero-result APIs; no operating-system side effects are performed. */
        private val SAFE_ZERO_STUBS = setOf(
            "gettickcount", "gettickcount64", "timegettime", "getlastError".lowercase(),
            "setlasterror", "getmodulehandlea", "getmodulehandlew", "getcommandlinea",
            "getcommandlinew", "getcurrentprocessid", "getcurrentthreadid", "getversion",
            "getversionexA".lowercase(), "getsystemmetrics", "getasynckeystate", "getkeystate",
            "getcursorpos", "getforegroundwindow", "iswindow", "getactivewindow",
            "getdesktopwindow", "getdc", "releasedc", "getdevicecaps", "createpen",
            "createbrushindirect", "deleteobject", "selectobject", "bitblt", "stretchblt",
            "textouta", "textoutw", "drawtexta", "drawtextw", "messageboxa", "messageboxw",
            "shellexecutea", "shellexecutew", "shgetfolderpatha", "shgetfolderpathw",
            "playsounda", "playsoundw", "waveoutopen", "waveoutclose", "waveoutwrite",
            "waveoutreset", "waveoutprepareheader", "waveoutunprepareheader", "timebeginperiod",
            "timeendperiod", "sleep", "settimer", "killtimer", "showwindow", "setwindowpos",
            "movewindow", "destroywindow", "registerclassa", "registerclassw",
            "createwindowexa", "createwindowexw", "coinitialize", "couninitialize",
            "cocreateinstance", "sysallocstring", "sysfreestring", "getfileattributesa",
            "getfileattributesw", "createfilea", "createfilew", "closehandle", "readfile",
            "writefile", "setfilepointer", "getfilesize", "getwindowsdirectorya",
            "getwindowsdirectoryw", "getsystemdirectorya", "getsystemdirectoryw",
            "hspfunc_prm_getv", "hspfunc_prm_geti", "hspfunc_prm_getdi", "hspfunc_prm_gets",
            "hspfunc_prm_getds", "hspfunc_val_realloc", "hspfunc_fread", "hspfunc_fsize",
            "hspfunc_getbmscr", "hspfunc_getobj", "hspfunc_setobj", "hspfunc_addobj",
            "hspfunc_puterror", "hspfunc_getproc", "hspfunc_seekproc", "hspfunc_prm_next",
            "hspfunc_prm_get", "hspfunc_prm_getd", "hspfunc_prm_getdd", "hspfunc_prm_getlb",
            "hspfunc_prm_getpval", "hspfunc_malloc", "hspfunc_free", "hspfunc_expand",
            "hspfunc_hspevent", "hspfunc_registvar", "hspfunc_setpc", "hspfunc_call",
            "hspfunc_mref", "hspfunc_dim", "hspfunc_redim", "hspfunc_array",
            "hspfunc_varname", "hspfunc_seekvar"
        ).map { it.lowercase() }.toSet() - setOf(
            // These APIs need non-zero handles/results and must not be reported as
            // successful zero-return stubs. Supported forms are handled above.
            "setwindowpos", "movewindow", "showwindow", "createwindowexa",
            "createwindowexw", "destroywindow", "registerclassa", "registerclassw",
            "getforegroundwindow", "iswindow", "getactivewindow", "getdesktopwindow"
        )

        const val VIRTUAL_MAIN_WINDOW_HANDLE = 0x10001L
        const val VIRTUAL_DESKTOP_WINDOW_HANDLE = 0x10002L
        const val VIRTUAL_INSTANCE_HANDLE = 0x10003L
        const val VIRTUAL_DEVICE_CONTEXT_HANDLE = 0x10004L
        private const val FIRST_MENU_HANDLE = 0x20000L
        private const val GWL_STYLE = -16
        private const val DEFAULT_WINDOW_STYLE = 0x00CF0000L
    }
}
