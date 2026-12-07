package com.flowreader.app.ui.reader

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

/**
 * Sound self-check chime — ARCHITECTURE.md §4.1.
 * 3-note chime (C5–E5–G5 sine, 523.25/659.25/783.99 Hz, staggered 0.16 s,
 * 0.38 s each, 0.22 gain), generated with AudioTrack. Diagnostic, not a SFX asset.
 */
object Chime {
    private val notes = listOf(523.25, 659.25, 783.99)

    suspend fun play() = withContext(Dispatchers.Default) {
        val sampleRate = 44100
        val noteLen = (0.38 * sampleRate).toInt()
        val stagger = (0.16 * sampleRate).toInt()
        val total = noteLen + stagger * (notes.size - 1)
        val pcm = ShortArray(total)
        for ((n, freq) in notes.withIndex()) {
            val start = n * stagger
            for (i in 0 until noteLen) {
                val t = i.toDouble() / sampleRate
                // 20 ms fade-in, 150 ms fade-out envelope
                val env = when {
                    i < 882 -> i / 882.0
                    i > noteLen - 6615 -> (noteLen - i) / 6615.0
                    else -> 1.0
                }
                val v = (sin(2 * PI * freq * t) * 0.22 * env * Short.MAX_VALUE).toInt()
                pcm[start + i] = (pcm[start + i] + v).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(pcm, 0, pcm.size)
        track.play()
        Thread.sleep(((total.toDouble() / sampleRate) * 1000).toLong() + 50)
        track.stop()
        track.release()
    }
}
