package com.flowreader.app.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.flowreader.app.FlowReaderApp

/**
 * Foreground media service (ARCHITECTURE.md §4.4).
 *
 * A [MediaSessionService] backed by [ReaderPlayer] + [MediaSessionManager],
 * so playback continues in the background while the screen is off and the
 * lock screen / headphone remote stay in sync with the app. The service
 * runs with `foregroundServiceType="mediaPlayback"` (already declared in
 * AndroidManifest.xml — **no manifest change was needed** for this
 * implementation; the stub service entry's name and type already match).
 *
 * Lifecycle contract (for the ReaderViewModel):
 * - Call [start] when playback, TTS or ambience becomes active; call [stop]
 *   when all of it stops. The service must only run while something is
 *   active — MediaSessionService posts its notification from the session
 *   player state, so starting it while idle would leave it without a
 *   foreground notification.
 * - The [PlaybackControlListener] is read from `FlowReaderApp.container` in
 *   [onCreate]; the ViewModel must set it before starting the service, and
 *   keep `container.mediaSessionManager` in sync (the container propagates
 *   listener changes to a live manager).
 */
class PlaybackService : MediaSessionService() {

    private var mediaSessionManager: MediaSessionManager? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as FlowReaderApp
        val player = ReaderPlayer(this).also {
            it.controlListener = app.container.playbackControlListener
        }
        mediaSessionManager = MediaSessionManager(this, player).also {
            app.container.mediaSessionManager = it
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSessionManager?.session

    override fun onDestroy() {
        (application as? FlowReaderApp)?.let { app ->
            if (app.container.mediaSessionManager === mediaSessionManager) {
                app.container.mediaSessionManager = null
            }
        }
        mediaSessionManager?.release()
        mediaSessionManager = null
        super.onDestroy()
    }

    companion object {
        /** Start the service (foreground) when playback/TTS/ambience activates. */
        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context.applicationContext,
                Intent(context.applicationContext, PlaybackService::class.java),
            )
        }

        /** Stop the service when playback, TTS and ambience are all stopped. */
        fun stop(context: Context) {
            context.applicationContext.stopService(
                Intent(context.applicationContext, PlaybackService::class.java),
            )
        }
    }
}
