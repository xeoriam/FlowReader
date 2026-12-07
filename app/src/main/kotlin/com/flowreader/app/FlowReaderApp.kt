package com.flowreader.app

import android.app.Application
import android.content.Context
import android.util.Log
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
        // Install first: a crash during seeding / DI must still be logged.
        CrashLog.install(this)
        container.seedSampleBookIfNeeded()
    }
}

/**
 * Best-effort crash context for the crash log (acceptance fix #7a).
 *
 * UI code may set these as the user navigates (screen, current book /
 * chapter); the crash handler only ever *reads* them, so a stale or
 * missing value is harmless and just logs as "unknown". Nothing here is
 * required for the app to run — it only makes a crash report actionable.
 */
object CrashContext {
    @Volatile var screen: String? = null
    @Volatile var bookId: String? = null
    @Volatile var bookTitle: String? = null
    @Volatile var chapterIndex: Int? = null
    @Volatile var chapterTitle: String? = null

    fun snapshot(): String = runCatching {
        buildString {
            append("screen=").append(screen ?: "unknown")
            append(" book=").append(bookTitle ?: bookId ?: "unknown")
            chapterTitle?.let { append(" chapter=").append(it) }
            chapterIndex?.let { append(" chapterIndex=").append(it) }
        }
    }.getOrDefault("screen=unknown")

    fun clearReading() {
        bookId = null
        bookTitle = null
        chapterIndex = null
        chapterTitle = null
    }
}

/**
 * Global uncaught-exception handler + local crash log (acceptance fix #7a).
 *
 * - Installed in [FlowReaderApp.onCreate] before anything else runs.
 * - On any uncaught exception (main thread or background): writes the
 *   stack trace + [CrashContext] snapshot to Logcat under a single tag
 *   (`FlowReaderCrash`) and to a local file under
 *   `filesDir/crash-logs/crash-<timestamp>.log` (newest 10 kept).
 * - The handler itself never throws: every step is wrapped in
 *   `runCatching`, so a logging failure cannot mask or multiply the
 *   original crash.
 * - After logging it chains to the previous default handler, so the
 *   system still reports / kills the process exactly as it would
 *   without us (we never swallow a crash and leave the app in a
 *   half-dead state). If there was no previous handler, the process is
 *   killed explicitly so a crashed thread cannot linger.
 *
 * This does not *prevent* crashes — the defensive checks in the
 * repository / import / playback layers do that. It makes the ones
 * that still happen diagnosable from the device (pull
 * `filesDir/crash-logs/` with `adb` or read Logcat tag
 * `FlowReaderCrash`).
 */
object CrashLog {
    const val TAG = "FlowReaderCrash"
    private const val DIR_NAME = "crash-logs"
    private const val MAX_FILES = 10

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { writeLog(appContext, thread, throwable) }
            runCatching {
                Log.e(TAG, "Uncaught on ${thread.name} | ${CrashContext.snapshot()}", throwable)
            }
            val chained = runCatching { previous?.uncaughtException(thread, throwable) }
            if (previous == null || chained.isFailure) {
                // No system handler to take over: do not leave a zombie process.
                runCatching { android.os.Process.killProcess(android.os.Process.myPid()) }
            }
        }
    }

    /** Newest crash-log file, or null when none exists yet. */
    fun latestLogFile(context: Context): File? = runCatching {
        val dir = File(context.filesDir, DIR_NAME)
        dir.listFiles()?.filter { it.isFile }?.maxByOrNull { it.name }
    }.getOrNull()

    /** Text of the newest crash logs (newest first), for diagnostics. */
    fun readRecent(context: Context, maxFiles: Int = 3): List<String> = runCatching {
        val dir = File(context.filesDir, DIR_NAME)
        val files = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.name }.orEmpty()
        files.take(maxFiles.coerceAtLeast(0)).mapNotNull { runCatching { it.readText() }.getOrNull() }
    }.getOrDefault(emptyList())

    private fun writeLog(context: Context, thread: Thread, throwable: Throwable) {
        val dir = File(context.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss-SSS", Locale.US).format(Date())
        val file = File(dir, "crash-$stamp.log")
        val text = buildString {
            appendLine("time=${SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date())}")
            appendLine("thread=${thread.name} (id=${thread.id})")
            appendLine("context: ${CrashContext.snapshot()}")
            appendLine("process=${android.os.Process.myPid()}")
            appendLine("---")
            append(Log.getStackTraceString(throwable))
        }
        file.writeText(text)
        pruneOldLogs(dir)
    }

    private fun pruneOldLogs(dir: File) {
        runCatching {
            val files = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
            if (files.size > MAX_FILES) {
                files.dropLast(MAX_FILES).forEach { runCatching { it.delete() } }
            }
        }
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

    /** True once the first-launch sample-book seed attempt has finished
     * (successfully or not). The UI must not treat "no book yet" as an
     * error while this is false — Room may legitimately be empty until
     * seeding completes (acceptance fix #7b: null book read before
     * seeding finishes). */
    private val _seedingComplete = MutableStateFlow(false)
    val seedingComplete: StateFlow<Boolean> = _seedingComplete.asStateFlow()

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
            } finally {
                _seedingComplete.value = true
            }
        }
    }
}
