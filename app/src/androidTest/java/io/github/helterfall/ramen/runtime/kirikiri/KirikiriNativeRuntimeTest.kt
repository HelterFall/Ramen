package io.github.helterfall.ramen.runtime.kirikiri

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KirikiriNativeRuntimeTest {
    @Test
    fun upstreamTjs2VmLoadsAndExecutesAScript() {
        KirikiriNativeRuntime().use { runtime ->
            check(runtime.version.contains("TJS2"))
            runtime.execute(
                source = "var ramen_native_smoke = 6 * 7;",
                sourceName = "ramen://android-instrumentation-smoke.tjs"
            )
        }
    }

    @Test
    fun androidSystemClassIsRegisteredInTjsGlobalScope() {
        KirikiriNativeRuntime().use { runtime ->
            runtime.execute(
                source = """
                    var ramen_android_platform = System.platformName;
                    var ramen_android_os = System.osName;
                    var ramen_android_bits = System.exeBits;
                    var ramen_android_processors = System.processorNum;
                """.trimIndent(),
                sourceName = "ramen://android-system-registration-smoke.tjs"
            )
        }
    }
}
