package io.github.helterfall.ramen.runtime.systemnnn

import org.junit.Assert.assertEquals
import org.junit.Test

class SystemNnnPlaybackTimingTest {
    @Test
    fun oneTimesKeepsNativeTimingUnchanged() {
        assertEquals(24L, systemNnnScaledPlaybackDelayMillis(24L, 1))
        assertEquals(60L, systemNnnScaledPlaybackDelayMillis(60L, 1))
    }

    @Test
    fun fourTimesScalesEveryDelayWithoutDroppingBelowOneMillisecond() {
        assertEquals(6L, systemNnnScaledPlaybackDelayMillis(24L, 4))
        assertEquals(15L, systemNnnScaledPlaybackDelayMillis(60L, 4))
        assertEquals(338L, systemNnnScaledPlaybackDelayMillis(1_350L, 4))
        assertEquals(1L, systemNnnScaledPlaybackDelayMillis(1L, 4))
    }

    @Test
    fun invalidOrZeroInputsRemainSafe() {
        assertEquals(1L, systemNnnScaledPlaybackDelayMillis(0L, 4))
        assertEquals(24L, systemNnnScaledPlaybackDelayMillis(24L, 0))
    }
}
