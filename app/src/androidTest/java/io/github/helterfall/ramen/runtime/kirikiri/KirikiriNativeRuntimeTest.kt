package io.github.helterfall.ramen.runtime.kirikiri

import android.graphics.SurfaceTexture
import android.view.MotionEvent
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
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

    @Test
    fun scriptsExecStorageRunsAnEntryFromTheMountedKotlinXp3Provider() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val archiveFile = File.createTempFile("ramen-native-xp3-", ".xp3", context.cacheDir)
        archiveFile.writeBytes(buildSingleEntryXp3(
            entryName = "scenario/startup.tjs",
            script = "var ramen_xp3_script_value = 40 + 2; var ramen_xp3_script_text = \"あ\";\n"
        ))

        KirikiriXp3ContentSource.openFile(archiveFile).use { provider ->
            KirikiriNativeRuntime().use { runtime ->
                runtime.mountXp3Provider(provider)
                runtime.execute(
                    source = """
                        var ramen_xp3_script_path = "xp3://runtime/game.xp3>scenario/startup.tjs";
                        if (!Storages.isExistentStorage(ramen_xp3_script_path))
                            throw new Error("Storages did not find the XP3 scenario");
                        Scripts.execStorage(ramen_xp3_script_path);
                        if (ramen_xp3_script_value != 42)
                            throw new Error("TJS2 did not execute the XP3 script");
                        if (ramen_xp3_script_text != "あ")
                            throw new Error("TJS2 did not decode the CP932 XP3 script text");
                    """.trimIndent(),
                    sourceName = "ramen://android-xp3-vfs-smoke.tjs"
                )
                runtime.unmountXp3Provider()
            }
        }
        archiveFile.delete()
    }

    @Test
    fun scriptsExecStorageReadsAnExistingGameDirectoryThroughJni() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val gameRoot = File(context.cacheDir, "ramen-direct-game-${System.nanoTime()}")
        val scenarioDirectory = File(gameRoot, "scenario")
        check(scenarioDirectory.mkdirs())
        File(scenarioDirectory, "startup.tjs").writeText(
            "var ramen_direct_game_value = 20 + 22; var ramen_direct_game_text = \"あ\";\n",
            KIRIKIRI_SCRIPT_CHARSET
        )

        try {
            KirikiriNativeRuntime().use { runtime ->
                runtime.mountGameDirectory(gameRoot)
                runtime.execute(
                    source = """
                        var ramen_direct_game_path = "game://active/scenario/startup.tjs";
                        if (!Storages.isExistentStorage(ramen_direct_game_path))
                            throw new Error("Storages did not find the direct game file");
                        Scripts.execStorage(ramen_direct_game_path);
                        if (ramen_direct_game_value != 42)
                            throw new Error("TJS2 did not execute the direct game script");
                        if (ramen_direct_game_text != "あ")
                            throw new Error("TJS2 did not decode the CP932 game script text");
                    """.trimIndent(),
                    sourceName = "ramen://android-direct-game-vfs-smoke.tjs"
                )
                runtime.unmountGameDirectory()
            }
        } finally {
            gameRoot.deleteRecursively()
        }
    }

    @Test
    fun androidWindowLayerBridgeCompositesAndDeliversTouch() {
        val texture = SurfaceTexture(0)
        texture.setDefaultBufferSize(96, 64)
        val surface = Surface(texture)
        try {
            KirikiriNativeRuntime().use { runtime ->
                runtime.attachSurface(surface)
                runtime.execute(
                    source = """
                        var ramen_touch_count = 0;
                        var ramen_window = new Window(96, 64);
                        var ramen_layer = new Layer(ramen_window, null);
                        ramen_layer.fillRect(0, 0, 96, 64, 0x00000000);
                        ramen_layer.fillRect(0, 0, 96, 64, 0x00FF0000);
                        ramen_window.onTouchDown = function(x, y, cx, cy, id) {
                            ramen_touch_count = ramen_touch_count + 1;
                        };
                        ramen_window.update();
                    """.trimIndent(),
                    sourceName = "ramen://android-window-layer-bridge.tjs"
                )
                runtime.dispatchTouchFromView(
                    action = MotionEvent.ACTION_DOWN,
                    x = 12f,
                    y = 18f,
                    pointerId = 0,
                    viewWidth = 96,
                    viewHeight = 64
                )
                runtime.execute(
                    source = """
                        if (ramen_touch_count != 1)
                            throw new Error("Android touch was not delivered to Window.onTouchDown");
                    """.trimIndent(),
                    sourceName = "ramen://android-window-touch-assert.tjs"
                )
            }
        } finally {
            surface.release()
            texture.release()
        }
    }

    @Test
    fun androidTvpCompatibilityClassesAndCommonPluginLinksAreRegistered() {
        KirikiriNativeRuntime().use { runtime ->
            runtime.execute(
                source = """
                    var ramen_window_stub = new Window();
                    var ramen_layer_stub = new Layer(ramen_window_stub, null);
                    var ramen_wave_stub = new WaveSoundBuffer();
                    ramen_layer_stub.drawText(0, 0, "Android font bridge", 0xFFFFFF);
                    if (!Plugins.link("fstat.dll")) throw new Error("fstat link failed");
                    if (!Plugins.link("csvParser.dll")) throw new Error("csvParser link failed");
                    if (!Plugins.link("wuvorbis.dll")) throw new Error("wuvorbis link failed");
                    if (!Plugins.link("extrans.dll")) throw new Error("extrans link failed");
                    if (Plugins.link("unknown-plugin.dll")) throw new Error("unknown plugin was accepted");
                """.trimIndent(),
                sourceName = "ramen://android-tvp-stub-registration-smoke.tjs"
            )
        }
    }

    private fun buildSingleEntryXp3(entryName: String, script: String): ByteArray {
        val archive = ByteArrayOutputStream()
        archive.write(XP3_MAGIC)
        writeLongLe(archive, 0L) // original XP3 index pointer, patched below

        val scriptBytes = script.toByteArray(KIRIKIRI_SCRIPT_CHARSET)
        val dataOffset = archive.size().toLong()
        archive.write(scriptBytes)

        val body = ByteArrayOutputStream()
        val info = ByteArrayOutputStream()
        writeIntLe(info, 0L) // flags: plaintext entry
        writeLongLe(info, scriptBytes.size.toLong())
        writeLongLe(info, scriptBytes.size.toLong())
        val nameBytes = entryName.toByteArray(StandardCharsets.UTF_16LE)
        writeShortLe(info, entryName.length)
        info.write(nameBytes)
        writeChunk(body, "info", info.toByteArray())

        val segment = ByteArrayOutputStream()
        writeIntLe(segment, 0L) // raw segment
        writeLongLe(segment, dataOffset)
        writeLongLe(segment, scriptBytes.size.toLong())
        writeLongLe(segment, scriptBytes.size.toLong())
        writeChunk(body, "segm", segment.toByteArray())

        val adler = ByteArrayOutputStream()
        writeIntLe(adler, 0x1234ABCDL)
        writeChunk(body, "adlr", adler.toByteArray())

        val fileChunk = ByteArrayOutputStream()
        writeChunk(fileChunk, "File", body.toByteArray())
        val rawIndex = fileChunk.toByteArray()
        val indexOffset = archive.size().toLong()
        archive.write(0) // raw index block
        writeLongLe(archive, rawIndex.size.toLong())
        archive.write(rawIndex)

        val result = archive.toByteArray()
        putLongLe(result, 11, indexOffset)
        return result
    }

    private fun writeChunk(output: ByteArrayOutputStream, tag: String, payload: ByteArray) {
        output.write(tag.toByteArray(StandardCharsets.US_ASCII))
        writeLongLe(output, payload.size.toLong())
        output.write(payload)
    }

    private fun writeShortLe(output: ByteArrayOutputStream, value: Int) {
        output.write(value and 0xFF)
        output.write((value ushr 8) and 0xFF)
    }

    private fun writeIntLe(output: ByteArrayOutputStream, value: Long) {
        repeat(4) { output.write(((value ushr (8 * it)) and 0xFF).toInt()) }
    }

    private fun writeLongLe(output: ByteArrayOutputStream, value: Long) {
        repeat(8) { output.write(((value ushr (8 * it)) and 0xFF).toInt()) }
    }

    private fun putLongLe(target: ByteArray, offset: Int, value: Long) {
        repeat(8) { target[offset + it] = (value ushr (8 * it)).toByte() }
    }

    companion object {
        private val KIRIKIRI_SCRIPT_CHARSET: Charset = Charset.forName("windows-31j")
        private val XP3_MAGIC = byteArrayOf(
            0x58, 0x50, 0x33, 0x0D, 0x0A, 0x20, 0x0A,
            0x1A, 0x8B.toByte(), 0x67, 0x01
        )
    }
}
