package com.pt2vhf.meshmapper

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.util.Log

private const val VOLUME = 80
private const val HEARD_GAP_MS = 10_000L

/** Short tones at the media volume. */
class Sounds {
    private var tones: ToneGenerator? = null
    private var heardAt: Long? = null

    /** Once for packets that come close together, as a busy network would never be quiet. */
    @Synchronized
    fun heard() {
        val now = SystemClock.elapsedRealtime()
        if (heardAt?.let { now - it < HEARD_GAP_MS } == true) return
        heardAt = now
        play(ToneGenerator.TONE_PROP_BEEP, 150)
    }

    @Synchronized
    fun lost() = play(ToneGenerator.TONE_SUP_ERROR, 1_500)

    private fun play(tone: Int, millis: Int) {
        try {
            val player = tones ?: ToneGenerator(AudioManager.STREAM_MUSIC, VOLUME).also { tones = it }
            player.startTone(tone, millis)
        } catch (e: RuntimeException) {
            // Android refuses when the phone's audio is taken up; the recording matters more than the sound.
            Log.w("Sounds", "No tone", e)
        }
    }

    @Synchronized
    fun close() {
        tones?.release()
        tones = null
    }
}
