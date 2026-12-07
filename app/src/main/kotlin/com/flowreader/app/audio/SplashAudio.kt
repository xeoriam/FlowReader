package com.flowreader.app.audio

import android.content.Context
import android.media.MediaPlayer
import com.flowreader.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Splash sounds (ARCHITECTURE.md §5.2, §1.1). Real recordings, CC0:
 * - `window-creak.mp3` — "wooden door creak8" by Alpaca_Audio (Freesound, CC0).
 *   The preview trims to 0.17–0.97 s; this helper trims at playback the same
 *   way (seek to 170 ms, stop at 970 ms). Volume 0.9.
 * - `kitten-meow.mp3` — "tiny meow" (Freesound, CC0), 0.507 s, as-is. Volume 1.0.
 *
 * Order is fixed: creak FIRST (at 170 ms, while the window opens), meow at
 * 950 ms (only after the window is open). Tap-to-skip plays the same two
 * sounds immediately, still in order.
 *
 * Note (spec A10): SOURCES.md lists the trimmed creak as 8,757 bytes but the
 * shipped file is 9,693 bytes — the shipped file is used as-is, trimmed at
 * playback as specified.
 */
class SplashAudio(context: Context) {
    private val appContext = context.applicationContext
    private var creakPlayer: MediaPlayer? = null
    private var meowPlayer: MediaPlayer? = null
    private var sequenceJob: Job? = null

    companion object {
        /** Creak starts at 170 ms into the splash (spec §1.1). */
        const val CREAK_AT_MS: Long = 170L

        /** Meow at 950 ms — only after the window is open. */
        const val MEOW_AT_MS: Long = 950L

        /** Creak trim: play 0.17–0.97 s of the file (spec §5.2). */
        const val CREAK_START_MS: Int = 170
        const val CREAK_STOP_MS: Int = 970
    }

    /** Full splash sequence on the spec timeline (creak 170 ms, meow 950 ms). */
    fun playSequence(scope: CoroutineScope) {
        sequenceJob?.cancel()
        sequenceJob = scope.launch {
            delay(CREAK_AT_MS)
            playCreak(scope)
            delay(MEOW_AT_MS - CREAK_AT_MS)
            playMeow()
        }
    }

    /** Tap-to-skip: both sounds immediately, still creak first. */
    fun playImmediately(scope: CoroutineScope) {
        sequenceJob?.cancel()
        sequenceJob = scope.launch {
            playCreak(scope)
            delay(MEOW_AT_MS - CREAK_AT_MS)
            playMeow()
        }
    }

    private fun playCreak(scope: CoroutineScope) {
        releasePlayer(creakPlayer)
        creakPlayer = MediaPlayer.create(appContext, R.raw.window_creak)?.apply {
            setVolume(0.9f, 0.9f)
            runCatching { seekTo(CREAK_START_MS) }
            setOnCompletionListener { releasePlayer(this) }
            start()
        }
        // Stop at the 0.97 s trim point (the file is longer than the trim).
        // MediaPlayer has no built-in trim-stop, so stop explicitly.
        val player = creakPlayer
        stopJob?.cancel()
        stopJob = scope.launch {
            delay((CREAK_STOP_MS - CREAK_START_MS).toLong())
            if (player?.isPlaying == true) {
                runCatching { player.stop() }
            }
            releasePlayer(player)
        }
    }

    private var stopJob: Job? = null

    private fun playMeow() {
        releasePlayer(meowPlayer)
        meowPlayer = MediaPlayer.create(appContext, R.raw.kitten_meow)?.apply {
            setVolume(1.0f, 1.0f)
            setOnCompletionListener { releasePlayer(this) }
            start()
        }
    }

    private fun releasePlayer(player: MediaPlayer?) {
        if (player == null) return
        runCatching { player.stop() }
        runCatching { player.release() }
        if (player === creakPlayer) creakPlayer = null
        if (player === meowPlayer) meowPlayer = null
    }

    fun cancelSequence() {
        sequenceJob?.cancel()
        sequenceJob = null
        stopJob?.cancel()
        stopJob = null
    }

    fun release() {
        cancelSequence()
        releasePlayer(creakPlayer)
        releasePlayer(meowPlayer)
    }
}
