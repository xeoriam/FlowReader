package com.flowreader.app.ui

import android.content.Context
import androidx.datastore.preferences.core.edit
import com.flowreader.app.data.local.BookRepository
import com.flowreader.app.data.local.PreferenceKeys
import com.flowreader.app.data.local.flowReaderDataStore
import com.flowreader.app.data.model.Book
import com.flowreader.app.data.model.Bookmark
import com.flowreader.app.data.model.HistoryEntry
import com.flowreader.app.data.model.ReadingProgress
import com.flowreader.app.data.model.ReviewNode
import com.flowreader.app.data.model.SleepMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Reader font (acceptance #9, 2026-12-07).
 *
 * Every option is a font family already on the device — nothing is
 * downloaded and no font file is bundled in the APK. The three CJK faces
 * Android actually renders distinctly are sans / serif / monospace
 * (Noto Sans CJK / Noto Serif CJK / Noto Sans Mono CJK); the old ROUNDED
 * entry was dropped because no rounded CJK face exists on the device and
 * it used to fall through to the default sans — a fake option. HAND maps
 * to [androidx.compose.ui.text.font.FontFamily.Cursive], which changes
 * Latin/digit glyphs; CJK glyphs fall back to sans (ARCHITECTURE.md A6).
 * SYSTEM is the device default face ([FontFamily.Default]); SANS is the
 * explicit sans-serif face — identical on most devices, distinct on some
 * OEM ROMs. The canonical mapping lives in ui/theme/Type.kt
 * ([FontChoice.toFontFamily]); ReaderScreen/MinimalMode must call it.
 *
 * [key] is the persisted DataStore string (PreferenceKeys.FONT_FAMILY).
 * Legacy "rounded" values (never actually persisted — setFontChoice did
 * not write before this fix) map back to SANS.
 */
enum class FontChoice(val key: String) {
    SYSTEM("system"),
    SANS("sans"),
    SERIF("serif"),
    MONO("mono"),
    HAND("hand");

    companion object {
        fun fromKey(key: String?): FontChoice = when (key) {
            "system" -> SYSTEM
            "sans", "rounded" -> SANS
            "mono" -> MONO
            "hand" -> HAND
            else -> SERIF
        }
    }
}

/**
 * Shared in-memory app state (Home ↔ Reader).
 *
 * Persistence: language + night-manual + font choice/size go through the
 * existing DataStore keys in data/local/Preferences.kt (read-only file —
 * no new keys added there).
 * The book (with its review nodes) comes from Room via [bindActiveBook];
 * bookmarks, history and progress are Room-backed too ([bindUserData] collects
 * the repository flows for the active book), and node renames / soft-deletes
 * / restores write straight back to Room. The in-memory flows below are the
 * UI's read model — they are published from Room, never the source of truth.
 * Night auto-switch (22:00–07:00) is evaluated from the clock; manual wins.
 */
object AppState {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var appContext: Context? = null
    private var initialised = false

    // ---- book ----
    private val _book = MutableStateFlow<Book?>(null)
    val book: StateFlow<Book?> = _book.asStateFlow()

    // ---- i18n ----
    private val _language = MutableStateFlow("zh")
    val language: StateFlow<String> = _language.asStateFlow()

    // ---- reader font ----
    private val _fontChoice = MutableStateFlow(FontChoice.SERIF)
    val fontChoice: StateFlow<FontChoice> = _fontChoice.asStateFlow()
    private val _fontSizeSp = MutableStateFlow(18)
    val fontSizeSp: StateFlow<Int> = _fontSizeSp.asStateFlow()

    // ---- playback settings ----
    private val _speed = MutableStateFlow(1.0f)
    val speed: StateFlow<Float> = _speed.asStateFlow()
    private val _ttsOn = MutableStateFlow(false)
    val ttsOn: StateFlow<Boolean> = _ttsOn.asStateFlow()
    private val _engine = MutableStateFlow("builtin") // builtin | system
    val engine: StateFlow<String> = _engine.asStateFlow()
    private val _kokoroVoice = MutableStateFlow("af_heart")
    val kokoroVoice: StateFlow<String> = _kokoroVoice.asStateFlow()
    private val _autoNext = MutableStateFlow(false)
    val autoNext: StateFlow<Boolean> = _autoNext.asStateFlow()

    // ---- night mode ----
    /** Manual override; null = no manual choice (auto-switch decides, else day). */
    private val _nightManual = MutableStateFlow<Boolean?>(null)
    val nightManual: StateFlow<Boolean?> = _nightManual.asStateFlow()
    private val _nightAuto = MutableStateFlow(false)
    val nightAuto: StateFlow<Boolean> = _nightAuto.asStateFlow()
    private val _night = MutableStateFlow(false)
    val night: StateFlow<Boolean> = _night.asStateFlow()

    // ---- ambience (selection state; actual ExoPlayer playback is the audio agent's) ----
    private val _ambienceActive = MutableStateFlow<Set<String>>(emptySet())
    val ambienceActive: StateFlow<Set<String>> = _ambienceActive.asStateFlow()
    private val _ambienceVolume = MutableStateFlow(0.8f)
    val ambienceVolume: StateFlow<Float> = _ambienceVolume.asStateFlow()

    // ---- sleep timer ----
    private val _sleepMode = MutableStateFlow(SleepMode.OFF)
    val sleepMode: StateFlow<SleepMode> = _sleepMode.asStateFlow()
    private val _sleepEndMs = MutableStateFlow(0L)
    val sleepEndMs: StateFlow<Long> = _sleepEndMs.asStateFlow()
    private val _sleepRemainingMin = MutableStateFlow(0)
    val sleepRemainingMin: StateFlow<Int> = _sleepRemainingMin.asStateFlow()

    // ---- user data (Room-backed read model — published from the repository) ----
    private val _bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())
    val bookmarks: StateFlow<List<Bookmark>> = _bookmarks.asStateFlow()
    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()
    private val _progress = MutableStateFlow<ReadingProgress?>(null)
    val progress: StateFlow<ReadingProgress?> = _progress.asStateFlow()
    private val _nodes = MutableStateFlow<Map<String, List<ReviewNode>>>(emptyMap())
    val nodes: StateFlow<Map<String, List<ReviewNode>>> = _nodes.asStateFlow()
    private val _bookmarkNote = MutableStateFlow("")
    val bookmarkNote: StateFlow<String> = _bookmarkNote.asStateFlow()

    // ---- bookshelf (v1.2 #4): all books (imported + sample) with progress ----
    private val _allBooks = MutableStateFlow<List<BookRepository.BookSummary>>(emptyList())
    val allBooks: StateFlow<List<BookRepository.BookSummary>> = _allBooks.asStateFlow()

    // ---- toast ----
    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toast: SharedFlow<String> = _toast.asSharedFlow()
    fun showToast(msg: String) { _toast.tryEmit(msg) }
    fun toast(key: String, lang: String = _language.value, vararg args: Any) {
        showToast(I18n.t(key, lang, *args))
    }

    fun init(context: Context) {
        if (initialised) return
        initialised = true
        appContext = context.applicationContext
        scope.launch {
            val prefs = appContext!!.flowReaderDataStore.data.first()
            _language.value = prefs[PreferenceKeys.LANGUAGE] ?: "zh"
            prefs[PreferenceKeys.NIGHT_MODE]?.let { _nightManual.value = it }
            // Font choice + size survive restarts (#9): they were in-memory
            // only before this fix, so a restart always reset to serif/18.
            _fontChoice.value = FontChoice.fromKey(prefs[PreferenceKeys.FONT_FAMILY])
            _fontSizeSp.value = (prefs[PreferenceKeys.FONT_SIZE_SP] ?: 18).coerceIn(16, 24)
            reevaluateNight()
        }
    }

    // ---- persistence handoff (item 7) ----
    private var bookBound = false
    private var bookRepository: BookRepository? = null

    /**
     * Bind the active book to Room: collect [BookRepository.observeActiveBook],
     * map each emission to the UI model, and publish it as [book] (with its
     * review nodes as [nodes]). This is the sole source of the book — the
     * in-memory sample-asset load is gone, so an imported book replaces the
     * sample everywhere (Home + Reader) as soon as Room emits it. When the
     * active book id changes (an import), the in-memory history, bookmarks
     * and progress are cleared, matching the Room-side clear in
     * BookRepository.saveImportedBook. Null emissions (no book in Room yet,
     * e.g. while the first-launch seed is still running) are ignored so a
     * slow seed does not blank a book already shown.
     */
    fun bindActiveBook(repository: BookRepository) {
        if (bookBound) return
        bookBound = true
        bookRepository = repository
        scope.launch(Dispatchers.IO) {
            repository.observeActiveBook().collect { bwc ->
                val mapped = try {
                    bwc?.let { repository.mapToUiBook(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (mapped == null) {
                    // No active book. Only clear the UI when the library is
                    // genuinely empty (e.g. the only book was just deleted
                    // from the bookshelf); while books exist, a null is a
                    // transient / seed race and must not blank a shown book.
                    if (runCatching { repository.countBooks() }.getOrDefault(1) == 0) {
                        userDataJob?.cancel()
                        clearHistoryAndBookmarks()
                        _book.value = null
                        _nodes.value = emptyMap()
                    }
                    return@collect
                }
                val prevId = _book.value?.id
                if (prevId != mapped.id) {
                    // Stop the previous book's user-data collectors before
                    // clearing, so a stale emission cannot resurrect it.
                    userDataJob?.cancel()
                    if (prevId != null) clearHistoryAndBookmarks()
                    bindUserData(mapped.id)
                }
                _book.value = mapped
                _nodes.value = mapped.chapters.associate { it.id to it.nodes.map { n -> n.copy() } }
            }
        }
        // Bookshelf list (v1.2 #4): every book with its progress, kept live
        // so an import / delete / reading session updates the shelf.
        scope.launch(Dispatchers.IO) {
            try {
                repository.observeAllBooks().collect { summaries ->
                    _allBooks.value = summaries
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("AppState", "observeAllBooks failed; shelf stays as-is", e)
            }
        }
    }

    /**
     * Make [bookId] the active book (bookshelf tap-to-open). The Room
     * active-book flow re-emits, so Home + Reader follow without a restart.
     */
    fun setActiveBook(bookId: String) {
        val repo = bookRepository ?: return
        scope.launch(Dispatchers.IO) { repo.setActiveBook(bookId) }
    }

    /**
     * Delete an imported book from the bookshelf. [onResult] runs on the
     * main thread with true when the book is gone.
     */
    fun deleteBook(bookId: String, onResult: (Boolean) -> Unit = {}) {
        val repo = bookRepository ?: run { onResult(false); return }
        scope.launch(Dispatchers.IO) {
            val ok = repo.deleteBook(bookId)
            scope.launch { onResult(ok) }
        }
    }

    // ---- user data from Room (items 1–2) ----
    private var userDataJob: Job? = null

    /**
     * Collect the active book's bookmarks, history and progress from Room
     * and publish them as the UI read model. Room is the source of truth:
     * writes (add/delete bookmark, record history, save progress) go to the
     * repository and the collectors re-emit, so the lists survive restarts.
     * Called when the active book id changes; the previous job is cancelled
     * first (see [bindActiveBook]).
     */
    private fun bindUserData(bookId: String) {
        val repo = bookRepository ?: return
        userDataJob?.cancel()
        userDataJob = scope.launch(Dispatchers.IO) {
            combine(
                repo.observeBookmarks(bookId),
                repo.observeHistoryForBook(bookId),
                repo.observeProgress(bookId),
            ) { bms, hist, prog -> Triple(bms, hist, prog) }
                .collect { (bms, hist, prog) ->
                    _bookmarks.value = bms.map {
                        Bookmark(it.id, it.bookId, it.chapterIndex, it.paraIndex, it.note, it.snippet, it.createdAt)
                    }
                    _history.value = hist.map {
                        HistoryEntry(it.bookId, it.chapterIndex, it.paraIndex, it.time)
                    }
                    _progress.value = prog?.let {
                        ReadingProgress(it.bookId, it.chapterIndex, it.paraIndex, it.unitIndex, it.updatedAt)
                    }
                }
        }
    }

    /**
     * Re-read the active book from Room and republish it. Used after a
     * node-JSON import (item 5): the import updates Room node rows, which
     * do not re-emit the book flow, so without this the renamed/restored
     * nodes would not show until the next app start. Safe to call when no
     * chapter is loaded yet — the ViewModel only (re)loads a chapter when
     * it has none, so this never restarts the chapter being read.
     */
    fun refreshActiveBook() {
        val repo = bookRepository ?: return
        scope.launch(Dispatchers.IO) {
            val bwc = repo.observeActiveBook().firstOrNull() ?: return@launch
            val mapped = repo.mapToUiBook(bwc)
            _book.value = mapped
            _nodes.value = mapped.chapters.associate { it.id to it.nodes.map { n -> n.copy() } }
        }
    }

    // ---- setters ----
    fun setLanguage(lang: String) {
        _language.value = lang
        scope.launch { appContext?.flowReaderDataStore?.edit { it[PreferenceKeys.LANGUAGE] = lang } }
    }

    /** Applies immediately (reading text re-reads [fontChoice]) and persists to DataStore (#9). */
    fun setFontChoice(f: FontChoice) {
        _fontChoice.value = f
        scope.launch { appContext?.flowReaderDataStore?.edit { it[PreferenceKeys.FONT_FAMILY] = f.key } }
    }

    /** Applies immediately and persists to DataStore (#9 — size was in-memory only before). */
    fun setFontSizeSp(v: Int) {
        val size = v.coerceIn(16, 24)
        _fontSizeSp.value = size
        scope.launch { appContext?.flowReaderDataStore?.edit { it[PreferenceKeys.FONT_SIZE_SP] = size } }
    }
    fun setSpeed(v: Float) { _speed.value = v.coerceIn(0.5f, 3.0f) }
    fun setTtsOn(on: Boolean) { _ttsOn.value = on }
    fun setEngine(e: String) { _engine.value = e }
    fun setKokoroVoice(v: String) { _kokoroVoice.value = v }
    fun setAutoNext(on: Boolean) { _autoNext.value = on }

    fun setNightManual(night: Boolean?) {
        _nightManual.value = night
        scope.launch {
            appContext?.flowReaderDataStore?.edit {
                if (night == null) it.remove(PreferenceKeys.NIGHT_MODE) else it[PreferenceKeys.NIGHT_MODE] = night
            }
        }
        reevaluateNight()
    }

    fun setNightAuto(on: Boolean) {
        _nightAuto.value = on
        if (on) _nightManual.value = null // auto-switch clears the manual override
        reevaluateNight()
    }

    /** Re-evaluate night from manual override / auto window (22:00–07:00). Call every minute while open. */
    fun reevaluateNight() {
        val manual = _nightManual.value
        _night.value = when {
            manual != null -> manual
            _nightAuto.value -> {
                val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                h >= 22 || h < 7
            }
            else -> false
        }
    }

    fun toggleAmbience(id: String) {
        val cur = _ambienceActive.value.toMutableSet()
        if (cur.contains(id)) cur.remove(id) else cur.add(id)
        _ambienceActive.value = cur
    }

    fun setAmbienceVolume(v: Float) { _ambienceVolume.value = v.coerceIn(0f, 1f) }

    fun setSleepMode(mode: SleepMode) {
        _sleepMode.value = mode
        _sleepEndMs.value = when (mode) {
            SleepMode.MIN_15 -> System.currentTimeMillis() + 15 * 60_000L
            SleepMode.MIN_30 -> System.currentTimeMillis() + 30 * 60_000L
            SleepMode.MIN_45 -> System.currentTimeMillis() + 45 * 60_000L
            SleepMode.MIN_60 -> System.currentTimeMillis() + 60 * 60_000L
            else -> 0L
        }
        updateSleepRemaining()
    }

    fun updateSleepRemaining() {
        val end = _sleepEndMs.value
        _sleepRemainingMin.value = if (end > 0) {
            ((end - System.currentTimeMillis()) / 60_000L).toInt().coerceAtLeast(0)
        } else 0
    }

    fun clearSleep() {
        _sleepMode.value = SleepMode.OFF
        _sleepEndMs.value = 0L
        _sleepRemainingMin.value = 0
    }

    fun setBookmarkNote(v: String) { _bookmarkNote.value = v }

    fun addBookmark(bookId: String, chapterIndex: Int, paraIndex: Int, paraText: String, note: String) {
        val repo = bookRepository
        if (repo == null) {
            // Repository not bound yet (no book loaded) — in-memory fallback.
            val snippet = paraText.replace(Regex("\\s+"), " ").take(44)
            val bm = Bookmark(
                id = "bm-${System.currentTimeMillis()}",
                bookId = bookId, chapterIndex = chapterIndex, paraIndex = paraIndex,
                note = note, snippet = snippet, createdAt = System.currentTimeMillis(),
            )
            _bookmarks.value = listOf(bm) + _bookmarks.value
            _bookmarkNote.value = ""
            return
        }
        scope.launch(Dispatchers.IO) {
            repo.addBookmark(bookId, chapterIndex, paraIndex, paraText, note)
        }
        _bookmarkNote.value = ""
        // The new row arrives via the bindUserData collector (no optimistic
        // add: the repository generates the id, so a local copy would duplicate).
    }

    fun deleteBookmark(id: String) {
        val repo = bookRepository
        if (repo == null) {
            _bookmarks.value = _bookmarks.value.filter { it.id != id }
            return
        }
        scope.launch(Dispatchers.IO) { repo.deleteBookmark(id) }
    }

    fun recordHistory(bookId: String, chapterIndex: Int, paraIndex: Int, unitIndex: Int = 0) {
        val repo = bookRepository
        if (repo == null) {
            // Repository not bound yet — in-memory fallback (same as before).
            val now = System.currentTimeMillis()
            val cur = _history.value.toMutableList()
            val idx = cur.indexOfFirst { it.chapterIndex == chapterIndex }
            if (idx >= 0) {
                cur[idx] = cur[idx].copy(paraIndex = paraIndex, time = now)
                val e = cur.removeAt(idx); cur.add(0, e)
            } else {
                cur.add(0, HistoryEntry(bookId, chapterIndex, paraIndex, now))
            }
            _history.value = cur.take(6)
            _progress.value = ReadingProgress(bookId, chapterIndex, paraIndex, unitIndex, now)
            return
        }
        scope.launch(Dispatchers.IO) {
            repo.recordHistory(bookId, chapterIndex, paraIndex)
            repo.saveProgress(bookId, chapterIndex, paraIndex, unitIndex)
        }
    }

    fun clearHistoryAndBookmarks() {
        _history.value = emptyList()
        _bookmarks.value = emptyList()
        _progress.value = null
    }

    fun renameNode(chapterId: String, nodeId: String, newName: String) {
        // Optimistic in-memory update (instant UI), then persist to Room.
        updateNodes(chapterId) { nodes ->
            nodes.map { if (it.id == nodeId) it.copy(name = newName) else it }
        }
        val repo = bookRepository ?: return
        scope.launch(Dispatchers.IO) { repo.renameNode(nodeId, newName) }
    }

    fun deleteNode(chapterId: String, nodeId: String) {
        updateNodes(chapterId) { nodes ->
            nodes.map { if (it.id == nodeId) it.copy(deleted = true) else it }
        }
        val repo = bookRepository ?: return
        scope.launch(Dispatchers.IO) { repo.deleteNode(nodeId) }
    }

    fun restoreNode(chapterId: String, nodeId: String) {
        updateNodes(chapterId) { nodes ->
            nodes.map { if (it.id == nodeId) it.copy(deleted = false) else it }
        }
        val repo = bookRepository ?: return
        scope.launch(Dispatchers.IO) { repo.restoreNode(nodeId) }
    }

    private fun updateNodes(chapterId: String, f: (List<ReviewNode>) -> List<ReviewNode>) {
        val cur = _nodes.value.toMutableMap()
        cur[chapterId] = f(cur[chapterId].orEmpty())
        _nodes.value = cur
    }
}
