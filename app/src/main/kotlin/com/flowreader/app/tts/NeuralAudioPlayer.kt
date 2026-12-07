package com.flowreader.app.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Streaming playback for neural-voice PCM (the one piece both Kokoro and
 * Piper share). The models output float32 mono PCM; this converts to
 * 16-bit PCM and streams it through an [AudioTrack] in `MODE_STREAM`
 * (a whole paragraph can be minutes long — never hold it as one static
 * buffer).
 *
 * Focus: the models give no per-word timestamps, so playback position
 * is reported as elapsed audio time and the caller maps it to a char
 * index proportionally inside the current chunk (an estimate, and
 * labelled as such where it surfaces — the same class of fallback the
 * system-TTS timer stepper already is).
 *
 * One [play] at a time per instance: starting a new playback stops the
 * previous one. [stop] is safe to call from any thread; [release]
 * frees the track.
 */
class NeuralAudioPlayer {

    /** Callbacks for one playback. All invoked on the caller's thread except [onProgress] (IO). */
    interface PlaybackListener {
        /** Elapsed / total audio time in ms (throttled to ~10 Hz). */
        fun onProgress(elapsedMs: Long, totalMs: Long)
        fun onDone()
        fun onError(message: String)
    }

    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private val lock = Any()

    @Volatile
    private var currentTrack: AudioTrack? = null

    @Volatile
    private var currentJob: Job? = null

    @Volatile
    private var stopped: Boolean = false

    @Volatile
    var isPlaying: Boolean = false
        private set

    /**
     * Play [samples] (float32 mono, −1..1) at [sampleRate] Hz.
     * Returns immediately; completion / failure arrive on [listener].
     * Any in-flight playback is stopped first.
     */
    fun play(samples: FloatArray, sampleRate: Int, listener: PlaybackListener) {
        stop()
        stopped = false
        isPlaying = true
        val totalMs = if (sampleRate > 0) samples.size * 1000L / sampleRate else 0L
        currentJob = scope.launch {
            var track: AudioTrack? = null
            try {
                val minBuffer = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(maxOf(minBuffer * 2, sampleRate * 2))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                synchronized(lock) { currentTrack = track }
                track.play()
                // Write in ~100 ms slices so stop() takes effect promptly.
                val sliceFrames = sampleRate / 10
                val pcm = ShortArray(sliceFrames)
                var offset = 0
                var lastReportMs = 0L
                while (offset < samples.size && !stopped && isActive) {
                    val count = minOf(sliceFrames, samples.size - offset)
                    for (i in 0 until count) {
                        val v = (samples[offset + i] * Short.MAX_VALUE)
                            .coerceIn(Short.MIN_VALUE.toFloat(), Short.MAX_VALUE.toFloat())
                        pcm[i] = v.toInt().toShort()
                    }
                    val written = track.write(pcm, 0, count)
                    if (written < 0) {
                        throw IllegalStateException("AudioTrack.write failed ($written)")
                    }
                    offset += count
                    val elapsedMs = offset * 1000L / sampleRate
                    if (elapsedMs - lastReportMs >= PROGRESS_INTERVAL_MS) {
                        lastReportMs = elapsedMs
                        withContext(Dispatchers.Main) {
                            if (!stopped) listener.onProgress(elapsedMs, totalMs)
                        }
                    }
                }
                if (stopped) return@launch
                // Drain: wait until the hardware has played everything
                // written (playbackHeadPosition lags the write cursor).
                val deadline = System.currentTimeMillis() + totalMs + DRAIN_TIMEOUT_MS
                while (isActive && !stopped) {
                    val headMs = track.playbackHeadPosition * 1000L / sampleRate
                    if (headMs >= totalMs) break
                    if (System.currentTimeMillis() > deadline) break
                    withContext(Dispatchers.Main) {
                        if (!stopped) listener.onProgress(headMs.coerceAtMost(totalMs), totalMs)
                    }
                    delay(PROGRESS_INTERVAL_MS)
                }
                if (!stopped) {
                    withContext(Dispatchers.Main) { listener.onDone() }
                }
            } catch (e: Exception) {
                if (!stopped) {
                    Log.e(TAG, "neural playback failed", e)
                    val message = "神经语音播放失败（${e.message ?: "音频输出错误"}）"
                    withContext(Dispatchers.Main) { listener.onError(message) }
                }
            } finally {
                synchronized(lock) {
                    if (currentTrack === track) currentTrack = null
                }
                runCatching { track?.stop() }
                runCatching { track?.release() }
                isPlaying = false
            }
        }
    }

    /**
     * Suspend until [samples] finish playing (or [isStopped] becomes
     * true). [onFocusFraction] receives the played fraction 0..1 of this
     * chunk (~10 Hz). Throws [NeuralSynthesisException] on playback
     * failure. This is the bridge both synthesizers use so chunk
     * playback is written once.
     */
    suspend fun playAndAwait(
        samples: FloatArray,
        sampleRate: Int,
        onFocusFraction: (Double) -> Unit,
        isStopped: () -> Boolean,
    ) {
        suspendCancellableCoroutine<Unit> { cont ->
            var resumed = false
            fun finishOnce(block: () -> Unit) {
                if (!resumed) {
                    resumed = true
                    block()
                }
            }
            cont.invokeOnCancellation { stop() }
            play(
                samples,
                sampleRate,
                object : PlaybackListener {
                    override fun onProgress(elapsedMs: Long, totalMs: Long) {
                        if (isStopped()) {
                            stop()
                            finishOnce { cont.resume(Unit) }
                            return
                        }
                        if (totalMs > 0) {
                            onFocusFraction(
                                (elapsedMs.toDouble() / totalMs).coerceIn(0.0, 1.0),
                            )
                        }
                    }

                    override fun onDone() {
                        onFocusFraction(1.0)
                        finishOnce { cont.resume(Unit) }
                    }

                    override fun onError(message: String) {
                        finishOnce {
                            cont.resumeWithException(NeuralSynthesisException(message))
                        }
                    }
                },
            )
        }
    }

    /** Stop the current playback (if any) and release the track. */
    fun stop() {
        stopped = true
        currentJob?.cancel()
        currentJob = null
        synchronized(lock) {
            runCatching { currentTrack?.pause() }
            runCatching { currentTrack?.flush() }
            runCatching { currentTrack?.stop() }
            runCatching { currentTrack?.release() }
            currentTrack = null
        }
        isPlaying = false
    }

    /** Release everything (call from [ReaderTts.shutdown]). */
    fun release() {
        stop()
        scope.coroutineContext[Job]?.cancel()
    }

    companion object {
        private const val TAG = "NeuralAudioPlayer"
        private const val PROGRESS_INTERVAL_MS = 100L
        private const val DRAIN_TIMEOUT_MS = 3_000L
    }
}
