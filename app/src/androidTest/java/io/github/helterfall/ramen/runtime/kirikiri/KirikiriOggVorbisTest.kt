package io.github.helterfall.ramen.runtime.kirikiri

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KirikiriOggVorbisTest {
    @Test
    fun rejectsMalformedOggInsteadOfStartingSilentPlayback() {
        KirikiriNativeRuntime().use { runtime ->
            assertThrows(IllegalArgumentException::class.java) {
                runtime.playOggVorbis(ByteArray(32))
            }
        }
    }
}
