package com.flowreader.app.service

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.flowreader.app.CrashContext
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
        CrashContext.note("service: onCreate")
        // MediaSession creation can fail (e.g. no session available, a
        // released player); the service must survive it as "no lock-screen
        // controls" instead of crashing the app.
        try {
            val app = application as? FlowReaderApp ?: return
            val player = ReaderPlayer(this).also {
                it.controlListener = app.container.playbackControlListener
            }
            mediaSessionManager = MediaSessionManager(this, player).also {
                app.container.mediaSessionManager = it
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create MediaSession; lock-screen controls unavailable", e)
            CrashContext.note("service: MediaSession failed ${e.javaClass.simpleName}")
            mediaSessionManager = null
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        runCatching { mediaSessionManager?.session }.getOrNull()

    override fun onDestroy() {
        runCatching {
            (application as? FlowReaderApp)?.let { app ->
                if (app.container.mediaSessionManager === mediaSessionManager) {
                    app.container.mediaSessionManager = null
                }
            }
        }
        runCatching { mediaSessionManager?.release() }
        mediaSessionManager = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PlaybackService"

        /** Start the service (foreground) when playback/TTS/ambience activates. */
        fun start(context: Context) {
            // startForegroundService can throw on Android 12+ when called
            // from the background (ForegroundServiceStartNotAllowedException)
            // — playback still works in-app, only the lock-screen session
            // is lost, so log and continue instead of crashing.
            // NOTE: on Android 12+ this must be called while the app is in
            // the foreground (it is — PlaybackHost only starts it while
            // playing / ambience is active on screen). A start from a
            // backgrounded / killed process would be refused by the system.
            runCatching {
                ContextCompat.startForegroundService(
                    context.applicationContext,
                    Intent(context.applicationContext, PlaybackService::class.java),
                )
            }.onFailure {
                Log.w(TAG, "Could not start PlaybackService", it)
                CrashContext.note("service: start refused ${it.javaClass.simpleName}")
            }
        }

        /** Stop the service when playback, TTS and ambience are all stopped. */
        fun stop(context: Context) {
            runCatching {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, PlaybackService::class.java),
                )
            }.onFailure { Log.w(TAG, "Could not stop PlaybackService", it) }
        }
    }
}
