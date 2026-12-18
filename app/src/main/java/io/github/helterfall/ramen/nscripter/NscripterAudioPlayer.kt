package io.github.helterfall.ramen.nscripter

import android.content.Context
import android.media.MediaPlayer
import java.io.Closeable

class NscripterAudioPlayer(
    context: Context,
    private val resources: NscripterResourceRepository
) : Closeable {
    private val appContext = context.applicationContext
    private val channels = HashMap<Int, MediaPlayer>()
    private var bgmVolume = 1f
    private var seVolume = 1f
    private var voiceVolume = 1f

    fun apply(actions: List<NscripterAudioAction>) {
        actions.forEach { action ->
            val volumePercent = action.volumePercent
            if (volumePercent != null) {
                setVolume(action.channel, volumePercent)
            } else if (action.stop) {
                if (action.channel < 0) stopAll() else stop(action.channel)
            } else {
                val file = action.fileName ?: return@forEach
                play(action.channel, file, action.loop)
            }
        }
    }

    private fun setVolume(channel: Int, percent: Int) {
        val level = percent.coerceIn(0, 100) / 100f
        when (channel) {
            NSCRIPTER_BGM_CHANNEL -> bgmVolume = level
            0 -> voiceVolume = level
            -1 -> seVolume = level
        }
        channels.forEach { (existingChannel, player) ->
            val applies = when (channel) {
                -1 -> existingChannel != NSCRIPTER_BGM_CHANNEL && existingChannel != 0
                else -> existingChannel == channel
            }
            if (applies) runCatching { player.setVolume(level, level) }
        }
    }

    private fun volumeFor(channel: Int): Float = when (channel) {
        NSCRIPTER_BGM_CHANNEL -> bgmVolume
        0 -> voiceVolume
        else -> seVolume
    }

    private fun play(channel: Int, name: String, loop: Boolean) {
        stop(channel)
        val file = resources.materializeAudio(name) ?: return
        val player = MediaPlayer()
        val volume = volumeFor(channel)
        player.setVolume(volume, volume)
        channels[channel] = player
        player.setOnPreparedListener {
            it.isLooping = loop
            it.start()
        }
        player.setOnCompletionListener { completed ->
            if (channels[channel] === completed) {
                channels.remove(channel)
                completed.release()
            }
        }
        player.setOnErrorListener { failed, _, _ ->
            if (channels[channel] === failed) channels.remove(channel)
            failed.release()
            true
        }
        runCatching {
            player.setDataSource(file.absolutePath)
            player.prepareAsync()
        }.onFailure {
            channels.remove(channel)
            player.release()
        }
    }

    private fun stop(channel: Int) {
        channels.remove(channel)?.let { player ->
            runCatching { if (player.isPlaying) player.stop() }
            player.release()
        }
    }

    private fun stopAll() = channels.keys.toList().forEach(::stop)
    override fun close() = stopAll()

    private companion object {
        const val NSCRIPTER_BGM_CHANNEL = 50
    }
}
