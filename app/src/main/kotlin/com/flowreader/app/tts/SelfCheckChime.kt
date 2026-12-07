package com.flowreader.app.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Sound self-check chime (ARCHITECTURE.md §4.1, "声音自检 / 播放铃声").
 *
 * The preview synthesises this chime in WebAudio; on Android it is generated
 * the same way (do NOT use a recorded file — the chime is a diagnostic, not
 * a SFX asset): three sine notes C5–E5–G5 (523.25 / 659.25 / 783.99 Hz),
 * staggered 0.16 s, 0.38 s each, 0.22 gain.
 *
 * Returns true when the chime was actually queued to the audio hardware.
 */
object SelfCheckChime {
    private val FREQUENCIES = doubleArrayOf(523.25, 659.25, 783.99)
    private const val NOTE_DURATION_SEC = 0.38
    private const val STAGGER_SEC = 0.16
    private const val GAIN = 0.22
    private const val SAMPLE_RATE = 44100

    /** Total chime length in ms (last note starts at 0.32 s, lasts 0.38 s). */
    val DURATION_MS: Long = ((STAGGER_SEC * 2 + NOTE_DURATION_SEC) * 1000).toLong()

    fun play(scope: CoroutineScope): Boolean {
        return try {
            val totalSamples = (DURATION_MS * SAMPLE_RATE / 1000).toInt()
            val pcm = ShortArray(totalSamples)
            for (n in FREQUENCIES.indices) {
                val startSample = (STAGGER_SEC * n * SAMPLE_RATE).toInt()
                val noteSamples = (NOTE_DURATION_SEC * SAMPLE_RATE).toInt()
                val freq = FREQUENCIES[n]
                for (i in 0 until noteSamples) {
                    val idx = startSample + i
                    if (idx >= totalSamples) break
                    // Short raised-cosine envelope: 20 ms fade-in, 150 ms fade-out.
                    val t = i.toDouble() / SAMPLE_RATE
                    val fadeIn = (i / (0.02 * SAMPLE_RATE)).coerceIn(0.0, 1.0)
                    val fadeOut = ((noteSamples - i) / (0.15 * SAMPLE_RATE)).coerceIn(0.0, 1.0)
                    val envelope = minOf(fadeIn, fadeOut)
                    val sample = sin(2.0 * PI * freq * t) * GAIN * envelope
                    pcm[idx] = (pcm[idx] + (sample * Short.MAX_VALUE).toInt())
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, pcm.size)
            track.play()
            scope.launch(Dispatchers.IO) {
                delay(DURATION_MS + 100)
                runCatching { track.stop() }
                runCatching { track.release() }
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
