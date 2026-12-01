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
    fun sixteenTimesScalesEveryDelayWithoutDroppingBelowOneMillisecond() {
        assertEquals(6L, systemNnnScaledPlaybackDelayMillis(24L, 4))
        assertEquals(15L, systemNnnScaledPlaybackDelayMillis(60L, 4))
        assertEquals(2L, systemNnnScaledPlaybackDelayMillis(24L, 16))
        assertEquals(4L, systemNnnScaledPlaybackDelayMillis(60L, 16))
        assertEquals(85L, systemNnnScaledPlaybackDelayMillis(1_350L, 16))
        assertEquals(1L, systemNnnScaledPlaybackDelayMillis(1L, 16))
    }

    @Test
    fun invalidOrZeroInputsRemainSafe() {
        assertEquals(1L, systemNnnScaledPlaybackDelayMillis(0L, 16))
        assertEquals(24L, systemNnnScaledPlaybackDelayMillis(24L, 0))
    }
}
