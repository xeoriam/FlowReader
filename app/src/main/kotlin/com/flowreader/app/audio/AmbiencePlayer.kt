package com.flowreader.app.audio

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Multi-track looping ambience mix (ARCHITECTURE.md §5.1).
 *
 * One [ExoPlayer] per active track, `REPEAT_MODE_ONE` looping, multi-track
 * mixing allowed — tapping a tile toggles that track; several can play at
 * once. Fade-in on start (0 → target volume over ~0.5 s), master volume
 * slider 0–1 (default 0.8) scales all active tracks live.
 *
 * Known limitation (spec A11): the MP3s have small encoder padding at the
 * seam; the preview hid it with dual-source crossfading. Plain ExoPlayer
 * looping exposes a faint seam in v1 — accepted, noted, not re-encoded.
 *
 * All player operations run on [scope] (must be a Main-thread scope:
 * ExoPlayer requires a Looper thread). The sleep timer calls
 * [fadeOutAllAndStop]: 1.5 s linear ramp to 0, then pause each track
 * (spec §4.5: 15 steps × 100 ms).
 *
 * No synthesised ambience: only the real recordings in `res/raw/` play.
 */
class AmbiencePlayer(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext

    private val _activeIds = MutableStateFlow<Set<String>>(emptySet())
    /** Ids currently playing (drives the "环境音 · N" chip label). */
    val activeIds: StateFlow<Set<String>> = _activeIds.asStateFlow()

    private val _masterVolume = MutableStateFlow(0.8f)
    val masterVolume: StateFlow<Float> = _masterVolume.asStateFlow()

    private val players = mutableMapOf<String, ExoPlayer>()
    private val fadeJobs = mutableMapOf<String, Job>()
    /** The sleep-timer fade-out job (not per-track, so tracked separately). */
    private var fadeOutJob: Job? = null

    /** Set once [release] runs; after release no new track may start. */
    @Volatile
    private var released: Boolean = false

    /** Set the master volume (0–1); applies live to all active tracks. */
    fun setMasterVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        _masterVolume.value = v
        // Snapshot: a racing stopTrack / release mutates the map, and
        // iterating the live map would throw ConcurrentModificationException.
        for ((id, player) in players.toMap()) {
            fadeJobs[id]?.cancel()
            // A player released by a racing stop must not throw here.
            runCatching { player.volume = v }
        }
    }

    /** Toggle one tile. Returns the new active set. */
    fun toggle(trackId: String): Set<String> {
        if (released) return _activeIds.value
        return if (players.containsKey(trackId)) {
            stopTrack(trackId)
            _activeIds.value
        } else {
            startTrack(trackId)
            _activeIds.value
        }
    }

    fun isActive(trackId: String): Boolean = players.containsKey(trackId)

    fun activeCount(): Int = players.size

    private fun startTrack(trackId: String) {
        if (released) return
        val track = AmbienceTrack.fromId(trackId) ?: return
        if (players.containsKey(trackId)) return
        // android.resource:// URI for the raw file (RawResourceDataSource
        // handles it; buildRawResourceUri is deprecated in media3 1.4).
        val uri = Uri.Builder()
            .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
            .authority(appContext.packageName)
            .appendPath(track.rawResId.toString())
            .build()
        // Player construction / prepare can throw (missing resource,
        // no decoder, released context). A failed track just stays off —
        // it must not crash the ambience panel. A player that fails
        // during setup is released again so it does not leak.
        val player: ExoPlayer
        try {
            player = ExoPlayer.Builder(appContext)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true,
                )
                .build()
        } catch (e: Exception) {
            Log.w(TAG, "Could not create player for ambience track $trackId", e)
            return
        }
        try {
            player.setMediaItem(MediaItem.fromUri(uri))
            player.repeatMode = Player.REPEAT_MODE_ONE
            player.volume = 0f
            player.prepare()
            player.playWhenReady = true
        } catch (e: Exception) {
            runCatching { player.release() }
            Log.w(TAG, "Could not start ambience track $trackId", e)
            return
        }
        // A decode error mid-play used to leave a stuck "active" tile
        // with a dead player; drop the track instead.
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "Ambience track $trackId error: ${error.message}")
                stopTrack(trackId)
            }
        })
        players[trackId] = player
        _activeIds.value = players.keys.toSet()
        // Fade-in: 0 → target over ~0.5 s (12 steps × 40 ms, as in the preview).
        // Each step re-checks that this exact player is still the live one
        // for the track: stopTrack / release may have run between the delay
        // and the volume set, and setting volume on a released player throws.
        val target = _masterVolume.value
        fadeJobs[trackId] = scope.launch {
            val steps = 12
            repeat(steps) { i ->
                delay(40)
                runCatching {
                    if (players[trackId] === player) player.volume = target * (i + 1) / steps
                }
            }
            runCatching {
                if (players[trackId] === player) player.volume = target
            }
        }
    }

    private fun stopTrack(trackId: String) {
        fadeJobs.remove(trackId)?.cancel()
        players.remove(trackId)?.let { player ->
            runCatching { player.stop() }
            runCatching { player.release() }
        }
        _activeIds.value = players.keys.toSet()
    }

    /** Stop every track immediately (no fade). */
    fun stopAll() {
        val ids = players.keys.toList()
        ids.forEach { stopTrack(it) }
    }

    /**
     * Sleep-timer finish: fade all tracks out over 1.5 s (15 steps × 100 ms,
     * linear ramp to 0), then pause each track. After this returns the mix
     * is silent and the players are released.
     *
     * Identity-checked removal: a track restarted while the fade is
     * running owns a *new* player under the same id — the fade must
     * release only the player it captured, never the new one.
     */
    fun fadeOutAllAndStop() {
        val current = players.toMap()
        if (current.isEmpty()) return
        val startVolume = _masterVolume.value
        fadeOutJob?.cancel()
        fadeOutJob = scope.launch {
            val steps = 15
            repeat(steps) { i ->
                delay(100)
                val v = startVolume * (steps - i - 1) / steps
                for (player in current.values) {
                    runCatching { player.volume = v }
                }
            }
            for ((id, player) in current) {
                fadeJobs.remove(id)?.cancel()
                if (players[id] === player) players.remove(id)
                runCatching { player.stop() }
                runCatching { player.release() }
            }
            _activeIds.value = players.keys.toSet()
        }
    }

    /** Pause all tracks (kept, for audio-focus loss); resume with [resumeAll]. */
    fun pauseAll() {
        for (player in players.values.toList()) {
            runCatching { player.playWhenReady = false }
        }
    }

    fun resumeAll() {
        for (player in players.values.toList()) {
            runCatching { player.playWhenReady = true }
        }
    }

    /** Release every track. Idempotent; after this no new track may start. */
    fun release() {
        if (released) return
        released = true
        fadeOutJob?.cancel()
        fadeOutJob = null
        for (job in fadeJobs.values) {
            job.cancel()
        }
        fadeJobs.clear()
        for (player in players.values.toList()) {
            runCatching { player.release() }
        }
        players.clear()
        _activeIds.value = emptySet()
    }

    companion object {
        private const val TAG = "AmbiencePlayer"
    }
}
