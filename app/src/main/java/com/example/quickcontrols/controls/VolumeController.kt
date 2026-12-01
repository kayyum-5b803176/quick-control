package com.example.quickcontrols.controls

import android.content.Context
import android.media.AudioManager
import com.example.quickcontrols.R

/**
 * Adjusts whichever audio stream the user most plausibly means right now, instead of
 * making them pick a channel. Telephony wins over media; media wins over silence.
 */
class VolumeController(context: Context) {

    private val audioManager: AudioManager =
        context.applicationContext.getSystemService(AudioManager::class.java)

    data class State(
        val stream: Int,
        val percent: Int,
        val labelRes: Int
    )

    /** Picks the stream to control based on the current audio mode and playback state. */
    fun activeStream(): Int = when {
        audioManager.mode == AudioManager.MODE_IN_CALL ||
            audioManager.mode == AudioManager.MODE_IN_COMMUNICATION -> AudioManager.STREAM_VOICE_CALL

        audioManager.mode == AudioManager.MODE_RINGTONE -> AudioManager.STREAM_RING

        audioManager.isMusicActive -> AudioManager.STREAM_MUSIC

        // Nothing is playing: media is the stream the user almost always wants to pre-set.
        else -> AudioManager.STREAM_MUSIC
    }

    fun state(): State {
        val stream = activeStream()
        return State(stream, percentFor(stream), labelFor(stream))
    }

    /**
     * Raises or lowers the active stream by one system volume notch.
     * Flag 0 suppresses the system volume HUD; the panel renders its own readout.
     */
    fun adjust(raise: Boolean): State {
        val stream = activeStream()
        val direction = if (raise) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        try {
            audioManager.adjustStreamVolume(stream, direction, 0)
        } catch (e: SecurityException) {
            // Raising STREAM_RING out of Do Not Disturb needs notification-policy access,
            // which this app intentionally does not request. Fall through and just report.
        }
        return State(stream, percentFor(stream), labelFor(stream))
    }

    private fun percentFor(stream: Int): Int {
        val max = audioManager.getStreamMaxVolume(stream)
        if (max <= 0) return 0
        val current = audioManager.getStreamVolume(stream)
        return ((current * 100f) / max).toInt().coerceIn(0, 100)
    }

    private fun labelFor(stream: Int): Int = when (stream) {
        AudioManager.STREAM_VOICE_CALL -> R.string.stream_call
        AudioManager.STREAM_RING -> R.string.stream_ring
        else -> R.string.stream_media
    }
}
