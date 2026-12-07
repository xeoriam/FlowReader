package com.flowreader.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * Audio-focus handling for ambience + narration.
 *
 * - Gain (`AUDIOFOCUS_GAIN`) while anything is playing; abandon when all stops.
 * - Transient loss / ducking: the owner pauses ([onPauseForFocusLoss]) and
 *   resumes on gain only if it paused for focus loss ([onResumeAfterFocusLoss]).
 * - Permanent loss: pause and do not auto-resume.
 */
class AudioFocus(context: Context) {
    interface Listener {
        fun onPauseForFocusLoss()
        fun onResumeAfterFocusLoss()
    }

    var listener: Listener? = null

    // getSystemService(AUDIO_SERVICE) is documented non-null, but a null /
    // wrong-typed service must degrade to "no focus" rather than crash
    // the app at construction time.
    private val audioManager: AudioManager? = runCatching {
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }.getOrNull()
    private var focusRequest: AudioFocusRequest? = null
    private var pausedForFocusLoss = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        // This runs on the main thread from the system; a crashing
        // listener must never propagate out of the callback.
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (pausedForFocusLoss) {
                    pausedForFocusLoss = false
                    runCatching { listener?.onResumeAfterFocusLoss() }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                pausedForFocusLoss = true
                runCatching { listener?.onPauseForFocusLoss() }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedForFocusLoss = false
                runCatching { listener?.onPauseForFocusLoss() }
            }
        }
    }

    /** Request focus; returns true when granted (or already held). */
    fun request(): Boolean {
        val manager = audioManager ?: return false
        if (focusRequest != null) return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            val result = runCatching { manager.requestAudioFocus(request) }
                .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                focusRequest = request
                true
            } else {
                false
            }
        } else {
            @Suppress("DEPRECATION")
            val result = runCatching {
                manager.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN,
                )
            }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
            result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    fun abandon() {
        val manager = audioManager
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { manager?.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                manager?.abandonAudioFocus(focusChangeListener)
            }
        }
        focusRequest = null
        pausedForFocusLoss = false
    }
}
