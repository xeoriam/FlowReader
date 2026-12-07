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

    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var pausedForFocusLoss = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (pausedForFocusLoss) {
                    pausedForFocusLoss = false
                    listener?.onResumeAfterFocusLoss()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                pausedForFocusLoss = true
                listener?.onPauseForFocusLoss()
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedForFocusLoss = false
                listener?.onPauseForFocusLoss()
            }
        }
    }

    /** Request focus; returns true when granted (or already held). */
    fun request(): Boolean {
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
            val result = audioManager.requestAudioFocus(request)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                focusRequest = request
                true
            } else {
                false
            }
        } else {
            @Suppress("DEPRECATION")
            val result = audioManager.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN,
            )
            result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    fun abandon() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusChangeListener)
        }
        focusRequest = null
        pausedForFocusLoss = false
    }
}
