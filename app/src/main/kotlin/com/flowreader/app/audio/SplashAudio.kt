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
 *   The preview trims to 0.17–0.97 s; the shipped file is only 0.800 s long,
 *   so playback seeks to 170 ms and ends naturally at the file's end
 *   (~630 ms of audio). Volume 0.9.
 * - `kitten-meow.mp3` — "tiny meow" (Freesound, CC0), 0.507 s, as-is. Volume 1.0.
 *
 * Order is fixed: creak FIRST (at 170 ms, while the window opens), meow at
 * 950 ms (only after the window is open). Tap-to-skip plays both immediately,
 * still creak first (as in the preview: both fire on the tap, overlapping).
 *
 * Every MediaPlayer call that can throw on a released/completed player
 * (isPlaying/stop) is guarded, so the sequence coroutine can never crash
 * the app after a player has already completed and released itself.
 */
class SplashAudio(context: Context) {
    private val appContext = context.applicationContext
    private var creakPlayer: MediaPlayer? = null
    private var meowPlayer: MediaPlayer? = null
    private var sequenceJob: Job? = null
    private var stopJob: Job? = null

    companion object {
        /** Creak starts at 170 ms into the splash (spec §1.1). */
        const val CREAK_AT_MS: Long = 170L

        /** Meow at 950 ms — only after the window is open. */
        const val MEOW_AT_MS: Long = 950L

        /** Creak trim: play from 0.17 s of the file (spec §5.2). */
        const val CREAK_START_MS: Int = 170

        /** Creak trim end (0.97 s). Past the shipped file's 0.800 s, so the
         * file ends naturally — the stop below is only a safety net. */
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

    /** Tap-to-skip: both sounds at once, still creak first (preview behaviour). */
    fun playImmediately(scope: CoroutineScope) {
        sequenceJob?.cancel()
        sequenceJob = scope.launch {
            playCreak(scope)
            playMeow()
        }
    }

    private fun playCreak(scope: CoroutineScope) {
        releasePlayer(creakPlayer)
        val player = runCatching { MediaPlayer.create(appContext, R.raw.window_creak) }.getOrNull() ?: return
        creakPlayer = player
        // Setup calls can throw on a player that failed to prepare (bad
        // resource); a failed creak just stays silent, it must not crash
        // the splash.
        val setupOk = runCatching {
            player.setVolume(0.9f, 0.9f)
            player.setOnCompletionListener { releasePlayer(player) }
            // Start from the seek position once the (async) seek lands; the
            // fallback below covers a seek callback that never fires.
            player.setOnSeekCompleteListener { runCatching { it.start() } }
            player.seekTo(CREAK_START_MS)
        }.isSuccess
        if (!setupOk) {
            releasePlayer(player)
            return
        }
        // Safety net: start if the seek callback never fired, and stop at the
        // 0.97 s trim point if the file were ever longer than the trim.
        stopJob?.cancel()
        stopJob = scope.launch {
            delay(150)
            runCatching { if (!player.isPlaying) player.start() }
            delay((CREAK_STOP_MS - CREAK_START_MS).toLong())
            runCatching { if (player.isPlaying) player.stop() }
            releasePlayer(player)
        }
    }

    private fun playMeow() {
        releasePlayer(meowPlayer)
        // create() returns null on failure but can also throw (bad
        // resource); start() on a failed player throws too — either way a
        // missing meow stays silent instead of crashing the splash.
        val player = runCatching { MediaPlayer.create(appContext, R.raw.kitten_meow) }.getOrNull() ?: return
        meowPlayer = player
        runCatching {
            player.setVolume(1.0f, 1.0f)
            player.setOnCompletionListener { releasePlayer(player) }
            player.start()
        }.onFailure { releasePlayer(player) }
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
