package com.flowreader.app.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.media3.session.MediaSession
import com.flowreader.app.MainActivity

/**
 * Owns the [MediaSession] for lock-screen / headphone-remote controls
 * (ARCHITECTURE.md §4.4).
 *
 * The session wraps a [ReaderPlayer]; in media3 1.4.1 transport commands
 * (play / pause / next / previous) go straight to the player — there is no
 * `onPlay`/`onSkipToNext` in `MediaSession.Callback` — and the player
 * forwards them to the [PlaybackControlListener] (the ReaderViewModel).
 * No session-callback override is needed for transport control.
 *
 * Metadata (spec §4.4): title = current chapter title,
 * artist = book title ("2027 Postgraduate Politics — Core Memorization
 * Notes · ed. Xu Tao" for the sample book; the imported book title after
 * import), album = "FlowReader". Playback state mirrors `playing`.
 *
 * Tapping the notification opens [MainActivity] (the single activity).
 */
class MediaSessionManager(context: Context, val player: ReaderPlayer) {
    private val appContext = context.applicationContext

    val session: MediaSession

    init {
        val sessionActivity = PendingIntent.getActivity(
            appContext,
            0,
            Intent(appContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(appContext, player)
            .setId("flowreader-session")
            .setSessionActivity(sessionActivity)
            .build()
    }

    /** Update lock-screen metadata (call on chapter change / import). */
    fun setNowPlaying(bookTitle: String, chapterTitle: String, paraIndex: Int, totalParas: Int) {
        player.setNowPlaying(bookTitle, chapterTitle, paraIndex, totalParas)
    }

    /** Mirror the Reader engine's `playing` state to the lock screen. */
    fun setPlaying(isPlaying: Boolean) {
        player.setPlaying(isPlaying)
    }

    fun release() {
        runCatching { session.release() }
        runCatching { player.release() }
    }
}
