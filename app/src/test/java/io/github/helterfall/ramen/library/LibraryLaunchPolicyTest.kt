package io.github.helterfall.ramen.library

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryLaunchPolicyTest {
    @Test
    fun yurisWithAvailableYpfParserShowsTrialLaunch() {
        assertTrue(
            LibraryLaunchPolicy.shouldShowLaunchButton(
                engineId = "yu-ris",
                compatibilityStatus = "PARSER_AVAILABLE"
            )
        )
    }

    @Test
    fun yurisWithOnlyDetectedYpfArchiveShowsTrialLaunch() {
        assertTrue(
            LibraryLaunchPolicy.shouldShowLaunchButton(
                engineId = "yu-ris",
                compatibilityStatus = "DETECTED_UNSUPPORTED"
            )
        )
    }

    @Test
    fun yurisLaunchAvailabilityDoesNotDependOnCompatibilityStatus() {
        assertTrue(
            LibraryLaunchPolicy.shouldShowLaunchButton(
                engineId = "yu-ris",
                compatibilityStatus = "UNKNOWN"
            )
        )
    }

    @Test
    fun systemNnnStillRequiresAvailableParser() {
        assertTrue(
            LibraryLaunchPolicy.shouldShowLaunchButton(
                engineId = "system-nnn-spt",
                compatibilityStatus = "PARSER_AVAILABLE"
            )
        )
        assertFalse(
            LibraryLaunchPolicy.shouldShowLaunchButton(
                engineId = "system-nnn-spt",
                compatibilityStatus = "DETECTED_UNSUPPORTED"
            )
        )
    }

    @Test
    fun limitedSupportedRuntimeRemainsLaunchable() {
        assertTrue(
            LibraryLaunchPolicy.shouldShowLaunchButton(
                engineId = "html5",
                compatibilityStatus = "SUPPORTED_LIMITED"
            )
        )
    }

    @Test
    fun unsupportedOtherEngineDoesNotBecomeLaunchable() {
        assertFalse(
            LibraryLaunchPolicy.shouldShowLaunchButton(
                engineId = "tyranoscript",
                compatibilityStatus = "DETECTED_UNSUPPORTED"
            )
        )
    }
}
