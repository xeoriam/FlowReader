package com.flowreader.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.util.Log
import com.flowreader.app.R

/**
 * UI button click sound (acceptance #6) — native Kotlin, SoundPool.
 *
 * ONE sound, uniform everywhere: a short, quiet tap played at a subtle
 * volume on button presses only. It never plays during reading, narration
 * or ambience, and it never overlaps them — it is a 0.3 s one-shot at
 * volume 0.3 on the sonification usage, so it stays out of the way.
 *
 * Source — real recording, freely usable (NOT synthesized, NOT from the
 * blocked Tauri v5.0 SFX set):
 * - `ui_click.mp3` — "Soft Tap" from DailySounds
 *   (https://dailysounds.org/sounds/6199), free for personal and
 *   commercial use, no attribution required (per the sound's page).
 *   The page describes it as a soft tap, done by 0.18 s at −26 LUFS;
 *   the shipped file is trimmed to 0.30 s to drop the trailing silence
 *   (trim only — the recording itself is untouched).
 *
 * No user-facing sound toggle exists in settings yet, so the click is
 * always on but quiet (see [CLICK_VOLUME]). If a toggle is ever added,
 * gate [playClick] on it here — call sites must not change.
 *
 * Every SoundPool call is guarded: a missing resource, a failed load or
 * a released pool degrades to silence, never a crash.
 */
class UiSounds private constructor(context: Context) {
    private val appContext = context.applicationContext

    @Volatile
    private var loaded = false

    private val soundPool: SoundPool? = runCatching {
        SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
    }.onFailure { Log.w(TAG, "Could not create SoundPool for UI clicks", it) }
        .getOrNull()

    private val clickId: Int = soundPool?.let { pool ->
        runCatching {
            // Only one sound is ever loaded, so any successful completion
            // is this click's.
            pool.setOnLoadCompleteListener { _, _, status -> loaded = status == 0 }
            pool.load(appContext, R.raw.ui_click, 1)
        }.onFailure { Log.w(TAG, "Could not load UI click sound", it) }
            .getOrDefault(0)
    } ?: 0

    /** Play the click once, quietly. Safe to call from any tap handler. */
    fun playClick() {
        val pool = soundPool ?: return
        if (!loaded || clickId == 0) return
        runCatching {
            pool.play(clickId, CLICK_VOLUME, CLICK_VOLUME, 1, 0, 1.0f)
        }
    }

    /** Release the pool (app shutdown only — the singleton lives for the app lifetime). */
    fun release() {
        runCatching { soundPool?.release() }
    }

    companion object {
        private const val TAG = "UiSounds"

        /** Quiet on purpose: the file itself is already −26 LUFS. */
        private const val CLICK_VOLUME = 0.3f

        @Volatile
        private var instance: UiSounds? = null

        fun getInstance(context: Context): UiSounds =
            instance ?: synchronized(this) {
                instance ?: UiSounds(context.applicationContext).also { instance = it }
            }
    }
}
