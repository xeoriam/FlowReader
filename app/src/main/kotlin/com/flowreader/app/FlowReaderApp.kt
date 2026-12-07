package com.flowreader.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.flowreader.app.audio.AmbiencePlayer
import com.flowreader.app.audio.AudioFocus
import com.flowreader.app.audio.SplashAudio
import com.flowreader.app.data.import.BookImporter
import com.flowreader.app.data.local.AppDatabase
import com.flowreader.app.data.local.BookRepository
import com.flowreader.app.data.store.SettingsStore
import com.flowreader.app.service.MediaSessionManager
import com.flowreader.app.service.PlaybackControlListener
import com.flowreader.app.service.SleepTimer
import com.flowreader.app.tts.ReaderTts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application entry point + manual DI container (ARCHITECTURE.md §2:
 * "manual DI; no Hilt needed at this size — keep it simple, one
 * AppContainer").
 *
 * Access from UI code:
 * `(context.applicationContext as FlowReaderApp).container`
 *
 * The container owns: Room, DataStore settings, the book repository,
 * the DOCX importer, system TTS, ambience, splash audio, audio focus,
 * and the sleep timer. The MediaSession lives in [PlaybackService];
 * the service registers its [MediaSessionManager] here on creation, and
 * the ReaderViewModel registers its [PlaybackControlListener] here —
 * the container propagates listener changes to a live session manager.
 *
 * First launch: the bundled sample book (`assets/sample-book.json`) is
 * seeded into Room on a background scope when the database is empty.
 * If the asset is missing or malformed, seeding fails silently and the
 * app simply starts with no sample book in Room.
 */
class FlowReaderApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.seedSampleBookIfNeeded()
    }
}

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    /** App-wide scope for background work (IO/default dispatchers). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Main-thread scope for ExoPlayer / MediaPlayer work. */
    val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val database: AppDatabase by lazy {
        Room.databaseBuilder(appContext, AppDatabase::class.java, "flowreader.db")
            // v1 is unreleased; the scaffold shipped a placeholder schema at
            // version 1, so a destructive migration is safe for dev devices.
            .fallbackToDestructiveMigration()
            .build()
    }

    val settingsStore: SettingsStore by lazy { SettingsStore(appContext) }

    val bookRepository: BookRepository by lazy { BookRepository(database, settingsStore) }

    val bookImporter: BookImporter by lazy { BookImporter(appContext, bookRepository) }

    /** System-TTS narration engine (v1 engine — see tts/ReaderTts.kt). */
    val readerTts: ReaderTts by lazy { ReaderTts(appContext) }

    /** Multi-track ambience mix (Media3 ExoPlayer per track). */
    val ambiencePlayer: AmbiencePlayer by lazy { AmbiencePlayer(appContext, mainScope) }

    /** Splash creak + meow (real recordings, creak first). */
    val splashAudio: SplashAudio by lazy { SplashAudio(appContext) }

    val audioFocus: AudioFocus by lazy { AudioFocus(appContext) }

    /** Sleep timer (15/30/45/60 min + stop at chapter end). */
    val sleepTimer: SleepTimer by lazy { SleepTimer(appScope) }

    /**
     * Set by the ReaderViewModel. Propagated to the live MediaSession
     * player when the PlaybackService is running.
     */
    var playbackControlListener: PlaybackControlListener? = null
        set(value) {
            field = value
            mediaSessionManager?.player?.controlListener = value
        }

    /** Set by PlaybackService.onCreate; cleared in onDestroy. */
    var mediaSessionManager: MediaSessionManager? = null
        set(value) {
            field = value
            value?.player?.controlListener = playbackControlListener
        }

    /** Seed the sample book once, on a background thread. */
    fun seedSampleBookIfNeeded() {
        appScope.launch(Dispatchers.IO) {
            try {
                val json = runCatching {
                    appContext.assets.open("sample-book.json").bufferedReader().use { it.readText() }
                }.getOrNull()
                bookRepository.seedSampleBookIfNeeded(json)
            } catch (_: Exception) {
                // Seeding is best-effort; a missing/malformed asset must not
                // break launch.
            }
        }
    }
}
