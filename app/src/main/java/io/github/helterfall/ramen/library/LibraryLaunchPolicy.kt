package io.github.helterfall.ramen.library

/**
 * Controls which detected game formats expose the library launch action.
 *
 * YU-RIS is launchable experimentally as soon as the engine is identified.
 * A partial YPF header detection is still useful for attempting playback:
 * the player can report missing or invalid archive contents in its diagnostic log.
 */
object LibraryLaunchPolicy {
    fun shouldShowLaunchButton(
        engineId: String,
        compatibilityStatus: String
    ): Boolean = when {
        engineId == "yu-ris" -> true
        compatibilityStatus == "SUPPORTED_LIMITED" -> true
        engineId == "system-nnn-spt" && compatibilityStatus == "PARSER_AVAILABLE" -> true
        else -> false
    }
}
