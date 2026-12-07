package com.flowreader.app.ui.reader

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flowreader.app.data.model.Chapter
import com.flowreader.app.data.model.SleepMode
import com.flowreader.app.data.model.minutes
import com.flowreader.app.service.PlaybackControlListener
import com.flowreader.app.ui.AppState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class ReaderPanel { NONE, SOUND, VOICE, FONT, SLEEP, NODES }

/** Which panel (if any) a Home shortcut asked the Reader to open with. */
enum class OpenPanel { NONE, SOUND, VOICE, FONT, SLEEP, NODES }

data class ReaderState(
    val chapterNumber: Int = 2,
    val chapterIndex: Int = 1, // index into book.chapters
    val paraIndex: Int = 0,
    val unitIndex: Int = 0,
    val playing: Boolean = false,
    val panel: ReaderPanel = ReaderPanel.NONE,
    val minimal: Boolean = false,
    val ballHidden: Boolean = false,
    val countdown: Int = 0, // 0 = inactive, else seconds remaining
    val chapterEnded: Boolean = false,
    val sleepFired: Boolean = false,
    /** Tokenised focus units per paragraph (paragraphs only). */
    val units: List<List<FocusUnit>> = emptyList(),
)

/**
 * Reader engine — ARCHITECTURE.md §3.
 *
 * - Focus marker: strictly one English word / 1–2 Chinese chars at a time
 *   (Tokenizer longest-match rule). No TTS dependency for the visual
 *   follow-along; TTS audio is wired by the voice agent, which can collect
 *   [speakRequest] (one paragraph text per advance while ttsOn) and drive
 *   focus from onRangeStart via [syncFocusToChar].
 * - SINGLE-CLOCK RULE (#4): the focus position has exactly one driver at a
 *   time. While TTS is on and the engine is reporting word boundaries
 *   (onRangeStart), the spoken position IS the focus position — the timer
 *   stepper below may only catch up to the last unit the voice confirmed
 *   and can never step past it; [syncFocusToChar] also pulls the marker
 *   BACK if the stepper ever ran ahead. When TTS is off, or the engine
 *   never emits boundaries, the timer stepper is the clock (the "never
 *   silent" fallback). The two clocks are never both free-running.
 * - Tap a paragraph / single word jumps and restarts from there.
 * - Chapter auto-advance: 3 s cancellable countdown; end-of-book card on
 *   the last chapter.
 */
class ReaderViewModel : ViewModel(), PlaybackControlListener {

    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    /** Paragraph text to speak (voice agent collects); emitted when a paragraph starts while ttsOn. */
    private val _speakRequest = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val speakRequest: SharedFlow<String> = _speakRequest.asSharedFlow()

    /** Scroll requests: paragraph index to bring into view (normal mode). */
    private val _scrollToPara = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    val scrollToPara: SharedFlow<Int> = _scrollToPara.asSharedFlow()

    /** Scroll requests: flow index (incl. charts) for node-rail jumps. */
    private val _scrollToFlow = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    val scrollToFlow: SharedFlow<Int> = _scrollToFlow.asSharedFlow()

    private var focusJob: Job? = null
    private var countdownJob: Job? = null
    private var sleepJob: Job? = null
    private var chapter: Chapter? = null
    private var speakSeq = 0

    // --- Single-clock focus state (#4). Written from the TTS callback
    // thread (syncFocusToChar) and read on the ViewModel coroutine thread,
    // hence @Volatile. ---
    /** Last focus unit the TTS engine confirmed speaking, for the current paragraph (-1 = none yet). */
    @Volatile
    private var ttsConfirmedUnit: Int = -1
    /** True once any onRangeStart boundary arrived for the current paragraph. */
    @Volatile
    private var ttsHeardForPara: Boolean = false
    /** Uptime (ms) of the last onRangeStart boundary — stalls are detected from this. */
    @Volatile
    private var lastTtsHeardAtMs: Long = 0L
    /** Paragraph index the in-flight utterance was requested for; boundaries
     * from any other paragraph (stale drain after a jump) are ignored. */
    @Volatile
    private var speakParaIndex: Int = -1

    /** Reset the TTS-clock bookkeeping when the paragraph / playback restarts. */
    private fun resetTtsClock() {
        ttsConfirmedUnit = -1
        ttsHeardForPara = false
        lastTtsHeardAtMs = 0L
        speakParaIndex = -1
    }

    init {
        viewModelScope.launch {
            // An uncaught throw here (e.g. a malformed chapter reaching
            // loadChapter) would kill the process: viewModelScope children
            // report to the default uncaught handler. Guard the body so a
            // bad book degrades to "no chapter loaded" instead of a crash.
            AppState.book.collect { book ->
                runCatching {
                    val b = book ?: return@collect
                    if (chapter == null) {
                        val target = b.chapters.firstOrNull { it.number == 2 } ?: b.chapters.firstOrNull { it.hasSampleContent }
                        if (target != null) loadChapter(target, play = false, silent = true)
                    }
                }.onFailure { Log.w(TAG, "Initial chapter load failed", it) }
            }
        }
        startSleepTicker()
    }

    // ---------- chapter ----------

    fun chapter(): Chapter? = chapter

    fun loadChapterByNumber(number: Int, para: Int = 0, play: Boolean = false, silent: Boolean = false, openPanel: OpenPanel = OpenPanel.NONE, minimal: Boolean = false) {
        val book = AppState.book.value ?: return
        if (book.chapters.isEmpty()) return
        // Redirect rows: chapters without sample content open their preview neighbour.
        val target = book.chapters.firstOrNull { it.number == number && it.hasSampleContent }
            ?: book.chapters.firstOrNull { it.number == number }
            ?: return
        val resolved = if (target.hasSampleContent) target else {
            if (number < 2) book.chapters.firstOrNull { it.number == 2 } ?: target
            else book.chapters.firstOrNull { it.number == 3 } ?: target
        }
        loadChapter(resolved, para = para, play = play, silent = silent)
        _state.value = _state.value.copy(
            panel = when (openPanel) {
                OpenPanel.SOUND -> ReaderPanel.SOUND
                OpenPanel.VOICE -> ReaderPanel.VOICE
                OpenPanel.FONT -> ReaderPanel.FONT
                OpenPanel.SLEEP -> ReaderPanel.SLEEP
                OpenPanel.NODES -> ReaderPanel.NODES
                OpenPanel.NONE -> _state.value.panel
            },
            minimal = minimal,
        )
    }

    private fun loadChapter(ch: Chapter, para: Int = 0, play: Boolean = false, silent: Boolean = false) {
        stopFocus()
        stopCountdown()
        resetTtsClock()
        chapter = ch
        // Tokenising is per-paragraph and guarded: one pathological
        // paragraph (e.g. a huge unbroken run from a bad import) must not
        // lose the whole chapter — it just gets no focus units.
        val units = ch.paragraphs.map { p ->
            runCatching { Tokenizer.tokenize(p.text) }.getOrElse {
                Log.w(TAG, "Tokenize failed for a paragraph in ch.${ch.number}", it)
                emptyList()
            }
        }
        val startPara = para.coerceIn(0, maxOf(0, ch.paraCount - 1))
        _state.value = _state.value.copy(
            chapterNumber = ch.number,
            chapterIndex = ch.index,
            paraIndex = startPara,
            unitIndex = 0,
            playing = play,
            units = units,
            countdown = 0,
            chapterEnded = false,
            sleepFired = false,
        )
        AppState.recordHistory(ch.bookId, ch.index, startPara)
        com.flowreader.app.CrashContext.note("reader: ch.${ch.number} para $startPara")
        if (!silent) {
            val lang = AppState.language.value
            AppState.showToast(
                com.flowreader.app.ui.I18n.t("toast.reading", lang, if (lang == "en") ch.titleEn else ch.titleZh),
            )
        }
        _scrollToPara.tryEmit(startPara)
        if (play) {
            maybeSpeak()
            startFocus()
        }
    }

    fun nextChapter(play: Boolean = true) {
        val book = AppState.book.value ?: return
        val cur = chapter ?: return
        val next = book.chapters.firstOrNull { it.number == cur.number + 1 && it.hasSampleContent } ?: return
        loadChapter(next, play = play)
    }

    fun hasNextChapter(): Boolean {
        val book = AppState.book.value ?: return false
        val cur = chapter ?: return false
        return book.chapters.any { it.number == cur.number + 1 && it.hasSampleContent }
    }

    fun isLastChapter(): Boolean = !hasNextChapter()

    fun rereadChapter() {
        val ch = chapter ?: return
        loadChapter(ch, play = _state.value.playing, silent = true)
        AppState.toast("toast.reread")
    }

    // ---------- playback ----------

    fun togglePlay() {
        if (_state.value.playing) pause() else play()
    }

    fun play() {
        if (_state.value.chapterEnded) {
            // Resume from the end card: restart the chapter.
            rereadChapter()
            return
        }
        resetTtsClock()
        _state.value = _state.value.copy(playing = true)
        maybeSpeak()
        startFocus()
    }

    fun pause() {
        speakSeq++ // invalidates in-flight TTS callbacks
        stopFocus()
        _state.value = _state.value.copy(playing = false)
    }

    /** Jump to a paragraph (unit 0) and, if playing, restart from there. */
    fun jumpToPara(para: Int) {
        val ch = chapter ?: return
        // Empty chapter (metadata-only / corrupt import): coerceIn(0, -1)
        // throws, so there is nothing to jump to — return instead.
        if (ch.paraCount == 0) return
        val p = para.coerceIn(0, ch.paraCount - 1)
        stopFocus()
        resetTtsClock()
        _state.value = _state.value.copy(paraIndex = p, unitIndex = 0, chapterEnded = false)
        AppState.recordHistory(ch.bookId, ch.index, p)
        _scrollToPara.tryEmit(p)
        if (_state.value.playing) {
            maybeSpeak()
            startFocus()
        }
    }

    /** Jump to an exact focus unit (tap a single word). */
    fun jumpToUnit(para: Int, unit: Int) {
        val ch = chapter ?: return
        // See jumpToPara: an empty chapter has no valid paragraph range.
        if (ch.paraCount == 0) return
        val p = para.coerceIn(0, ch.paraCount - 1)
        val u = unit.coerceIn(0, maxOf(0, (_state.value.units.getOrNull(p)?.size ?: 1) - 1))
        stopFocus()
        resetTtsClock()
        _state.value = _state.value.copy(paraIndex = p, unitIndex = u, chapterEnded = false)
        AppState.recordHistory(ch.bookId, ch.index, p, u)
        _scrollToPara.tryEmit(p)
        if (_state.value.playing) {
            maybeSpeak()
            startFocus()
        }
    }

    /**
     * TTS agent: the spoken position IS the focus position.
     * Called from ReaderTts.onRangeStart (via PlaybackHost) with the char
     * offset the engine has just started speaking, in the current paragraph.
     * Sets the marker to that unit unconditionally — forward when speech
     * advances, and BACKWARD if the timer stepper ever ran ahead of the
     * voice, so the marker can never sit ahead of what is being spoken.
     * Boundaries from a stale utterance (previous paragraph still draining
     * after a jump / chapter change) are ignored via [speakParaIndex].
     */
    fun syncFocusToChar(charIndex: Int) {
        val s = _state.value
        if (!s.playing) return
        val units = s.units.getOrNull(s.paraIndex) ?: return
        if (units.isEmpty()) return
        if (s.paraIndex != speakParaIndex) return
        val target = Tokenizer.unitIndexForChar(units, charIndex)
        ttsHeardForPara = true
        lastTtsHeardAtMs = SystemClock.elapsedRealtime()
        if (target > ttsConfirmedUnit) ttsConfirmedUnit = target
        if (target != s.unitIndex) _state.value = s.copy(unitIndex = target)
    }

    // ---- PlaybackControlListener (item 6, lock-screen / headphone remote) ----
    // Idempotent per the interface contract: a duplicate call is a no-op
    // when the state already matches.

    override fun onPlayRequested() {
        if (!_state.value.playing) play()
    }

    override fun onPauseRequested() {
        if (_state.value.playing) pause()
    }

    override fun onSeekToParagraphRequested(paraIndex: Int) {
        jumpToPara(paraIndex)
    }

    fun setSpeed(speed: Float) {
        AppState.setSpeed(speed)
        if (_state.value.playing) startFocus() // restart stepper immediately at new pace
    }

    private fun maybeSpeak() {
        if (!AppState.ttsOn.value) return
        val ch = chapter ?: return
        val paraIndex = _state.value.paraIndex
        val text = ch.paragraphs.getOrNull(paraIndex)?.text ?: return
        speakParaIndex = paraIndex
        _speakRequest.tryEmit(text)
    }

    private fun startFocus() {
        stopFocus()
        focusJob = viewModelScope.launch {
            while (true) {
                val s = _state.value
                val ch = chapter ?: break
                if (!s.playing) break
                val units = s.units.getOrNull(s.paraIndex) ?: break
                if (units.isEmpty()) {
                    advancePara()
                    continue
                }
                val para = ch.paragraphs.getOrNull(s.paraIndex) ?: break
                val dur = Tokenizer.paraDurationMs(para.text.length, AppState.speed.value)
                val ms = Tokenizer.unitMs(dur, units.size)
                delay(ms)
                val now = _state.value
                if (!now.playing) break
                // Single-clock clamp (#4): while TTS is speaking and has
                // reported word boundaries for this paragraph, this stepper
                // may only catch up to the last unit the voice confirmed —
                // it waits instead of stepping ahead of speech. A unit step
                // is allowed up to the confirmed unit; advancing to the next
                // paragraph is allowed once the voice confirmed the last
                // unit (its speech then has one step interval to finish).
                // If the engine never emits boundaries, or goes silent for
                // > 1.5 s mid-paragraph, the stepper falls back to its own
                // pace so playback is never stuck (the "never silent"
                // contract). When TTS is off, this is the only clock.
                if (AppState.ttsOn.value && ttsHeardForPara) {
                    // v1.2 #5: stall window 4 s → 1.5 s. When the engine
                    // stops emitting boundaries mid-paragraph, the marker
                    // used to sit frozen up to 4 s behind the voice before
                    // the timer stepper was allowed to catch up; 1.5 s
                    // keeps the pill glued to the spoken word while still
                    // giving a normally-paced engine time to report.
                    val stalled =
                        SystemClock.elapsedRealtime() - lastTtsHeardAtMs > 1_500L
                    if (stalled) {
                        ttsHeardForPara = false
                    } else {
                        val atLastUnit = now.unitIndex + 1 >= units.size
                        val allowed = if (atLastUnit) ttsConfirmedUnit >= units.size - 1
                        else now.unitIndex + 1 <= ttsConfirmedUnit
                        if (!allowed) {
                            delay(60)
                            continue
                        }
                    }
                }
                if (now.unitIndex + 1 < units.size) {
                    _state.value = now.copy(unitIndex = now.unitIndex + 1)
                } else {
                    advancePara()
                }
            }
        }
    }

    private fun stopFocus() {
        focusJob?.cancel()
        focusJob = null
    }

    private fun advancePara() {
        val ch = chapter ?: return
        val s = _state.value
        if (s.paraIndex + 1 < ch.paraCount) {
            val next = s.paraIndex + 1
            resetTtsClock()
            _state.value = s.copy(paraIndex = next, unitIndex = 0)
            AppState.recordHistory(ch.bookId, ch.index, next)
            _scrollToPara.tryEmit(next)
            maybeSpeak()
        } else {
            onChapterEnd()
        }
    }

    // ---------- chapter end / auto-advance ----------

    private fun onChapterEnd() {
        stopFocus()
        speakSeq++
        _state.value = _state.value.copy(playing = false, chapterEnded = true)
        val lang = AppState.language.value
        if (AppState.sleepMode.value == SleepMode.CHAPTER_END) {
            sleepFinish(chapterEnd = true)
            return
        }
        if (AppState.autoNext.value && hasNextChapter()) {
            AppState.showToast(com.flowreader.app.ui.I18n.t("toast.chapter.done.auto", lang))
            startCountdown()
        } else {
            AppState.showToast(
                com.flowreader.app.ui.I18n.t(
                    if (isLastChapter()) "toast.preview.done" else "toast.chapter.done.manual", lang,
                ),
            )
        }
    }

    private fun startCountdown() {
        stopCountdown()
        _state.value = _state.value.copy(countdown = 3)
        countdownJob = viewModelScope.launch {
            for (n in 2 downTo 0) {
                delay(1000)
                if (n == 0) {
                    _state.value = _state.value.copy(countdown = 0)
                    nextChapter(play = true)
                } else {
                    _state.value = _state.value.copy(countdown = n)
                }
            }
        }
    }

    fun cancelCountdown() {
        stopCountdown()
        _state.value = _state.value.copy(countdown = 0)
        AppState.toast("toast.cancel.auto")
    }

    private fun stopCountdown() {
        countdownJob?.cancel()
        countdownJob = null
    }

    fun setAutoNext(on: Boolean) {
        AppState.setAutoNext(on)
        AppState.toast(if (on) "toast.auto.on" else "toast.auto.off")
        if (!on) cancelCountdownSilently()
    }

    private fun cancelCountdownSilently() {
        stopCountdown()
        if (_state.value.countdown != 0) _state.value = _state.value.copy(countdown = 0)
    }

    // ---------- sleep timer ----------

    private fun startSleepTicker() {
        sleepJob = viewModelScope.launch {
            while (true) {
                delay(1000)
                // A throw in this loop (e.g. a bad sleep state) would be
                // uncaught in viewModelScope and kill the process; the
                // ticker must survive it and keep ticking.
                try {
                    val mode = AppState.sleepMode.value
                    if (mode == SleepMode.OFF) continue
                    AppState.updateSleepRemaining()
                    val end = AppState.sleepEndMs.value
                    if (end > 0 && System.currentTimeMillis() >= end) {
                        sleepFinish(chapterEnd = false)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Sleep ticker iteration failed", e)
                }
            }
        }
    }

    fun setSleepMode(mode: SleepMode) {
        AppState.setSleepMode(mode)
        val lang = AppState.language.value
        when (mode) {
            SleepMode.OFF -> AppState.showToast(com.flowreader.app.ui.I18n.t("toast.sleep.off", lang))
            SleepMode.CHAPTER_END -> AppState.showToast(com.flowreader.app.ui.I18n.t("toast.sleep.chapter", lang))
            else -> AppState.showToast(
                com.flowreader.app.ui.I18n.t("toast.sleep.min", lang, mode.minutes() ?: 0),
            )
        }
    }

    private fun sleepFinish(chapterEnd: Boolean) {
        pause()
        stopCountdown()
        AppState.clearSleep()
        _state.value = _state.value.copy(sleepFired = true)
        AppState.showToast(
            com.flowreader.app.ui.I18n.t(
                if (chapterEnd) "toast.sleep.fired.chapter" else "toast.sleep.fired",
                AppState.language.value,
            ),
        )
    }

    /**
     * One-shot reset for [ReaderState.sleepFired]: the Reader consumes the
     * flag after triggering the ambience fade-out (item 3), so a later
     * sleep timer can fire the fade again.
     */
    fun consumeSleepFired() {
        _state.value = _state.value.copy(sleepFired = false)
    }

    // ---------- panels / minimal / navigation helpers ----------

    fun togglePanel(panel: ReaderPanel) {
        _state.value = _state.value.copy(
            panel = if (_state.value.panel == panel) ReaderPanel.NONE else panel,
        )
    }

    fun closePanels() {
        if (_state.value.panel != ReaderPanel.NONE) {
            _state.value = _state.value.copy(panel = ReaderPanel.NONE)
        }
    }

    fun setMinimal(on: Boolean) {
        _state.value = _state.value.copy(minimal = on)
        if (on) AppState.toast("toast.minimal")
    }

    fun setBallHidden(hidden: Boolean) {
        _state.value = _state.value.copy(ballHidden = hidden)
        if (hidden) AppState.toast("toast.ball.hidden")
    }

    /**
     * Leaving the Reader for Home. Playback is deliberately NOT paused:
     * the ViewModel is activity-scoped, so TTS / ambience keep playing in
     * the background and the lock-screen controls stay live; the user stops
     * playback from the dock or the lock screen. Only the 3 s auto-advance
     * countdown is cancelled, so no chapter change fires while away.
     */
    fun backToHome() {
        stopCountdown()
    }

    /** Node-rail jump: scroll to the node's flow position and set the paragraph. */
    fun jumpToNode(flowIndex: Int, paraIndex: Int?, nodeName: String) {
        if (paraIndex != null) jumpToPara(paraIndex)
        _scrollToFlow.tryEmit(flowIndex)
        AppState.toast("toast.node.jump", AppState.language.value, nodeName)
    }

    override fun onCleared() {
        stopFocus()
        stopCountdown()
        sleepJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val TAG = "ReaderViewModel"
    }
}
