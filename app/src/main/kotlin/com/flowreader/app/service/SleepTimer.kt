package com.flowreader.app.service

import com.flowreader.app.data.store.SleepMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Sleep timer (ARCHITECTURE.md §4.5).
 *
 * Modes: 15 / 30 / 45 / 60 minutes, stop-at-chapter-end, off (default).
 * Timed mode ticks every 1 s, updating [remainingMs] (drives the dock chip
 * "定时 · 还剩 N 分钟", the top-bar util "N 分钟", and the status line).
 * On fire: the mode resets to off and [onFire] runs — the caller (Reader
 * engine) pauses narration + flow and fades ambience out over 1.5 s
 * ([audio.AmbiencePlayer.fadeOutAllAndStop]), then toasts
 * "睡眠定时到时 · 全部已停止，明天见".
 *
 * Chapter-end mode has no countdown: when the Reader engine reaches
 * `onChapterEnd()` it calls [fireChapterEnd] instead of showing the end
 * card / auto-next countdown, with the toast
 * "本章读完 · 睡眠定时已停止一切，明天见".
 *
 * Persistence (spec A7): the mode + end time live in DataStore
 * (SettingsStore). On restart, [restore] resumes a still-future timed
 * sleep, or treats a past end time as already fired (mode off). A timed
 * sleep does not need to survive process death beyond this restore.
 *
 * This class owns no Android service: the ReaderViewModel creates it and
 * the PlaybackService only needs to know playback stopped (via the
 * listener's pause path). Changing mode or tapping 关 cancels any timer.
 */
class SleepTimer(private val scope: CoroutineScope) {
    private val _mode = MutableStateFlow(SleepMode.OFF)
    val mode: StateFlow<SleepMode> = _mode.asStateFlow()

    /** Remaining millis for a timed sleep; null when off / chapter-end mode. */
    private val _remainingMs = MutableStateFlow<Long?>(null)
    val remainingMs: StateFlow<Long?> = _remainingMs.asStateFlow()

    /** Whole remaining minutes, rounded up (for the "还剩 N 分钟" labels). */
    val remainingMinutes: Int?
        get() = _remainingMs.value?.let { ((it + 59_999) / 60_000).toInt().coerceAtLeast(1) }

    private var tickJob: Job? = null
    private var endEpochMs: Long = 0L
    private var onFire: (() -> Unit)? = null

    /**
     * Start a timed sleep. [onFire] runs once when the timer fires.
     * Never throws: a non-positive duration is a no-op, and an
     * unsupported minute value rounds to the nearest supported mode
     * (15/30/45/60) while the timer itself still fires at the requested
     * duration — a stray value from the UI must not crash the reader.
     */
    fun startMinutes(minutes: Int, onFire: () -> Unit) {
        cancel()
        if (minutes <= 0) return
        val mode = when (minutes) {
            15 -> SleepMode.MIN_15
            30 -> SleepMode.MIN_30
            45 -> SleepMode.MIN_45
            60 -> SleepMode.MIN_60
            else -> nearestSupportedMode(minutes)
        }
        _mode.value = mode
        endEpochMs = System.currentTimeMillis() + minutes * 60_000L
        this.onFire = onFire
        startTicker()
    }

    private fun nearestSupportedMode(minutes: Int): SleepMode =
        listOf(
            15 to SleepMode.MIN_15,
            30 to SleepMode.MIN_30,
            45 to SleepMode.MIN_45,
            60 to SleepMode.MIN_60,
        ).minByOrNull { abs(it.first - minutes) }?.second ?: SleepMode.MIN_15

    /**
     * Debug only (spec §9 checklist item 7: "test with a debug short timer").
     * A timed sleep of [seconds] seconds; reported as the nearest minute
     * mode for the UI labels. Never exposed in the Sleep panel.
     * A non-positive value is a no-op, never a crash.
     */
    fun startTestTimer(seconds: Long, onFire: () -> Unit) {
        cancel()
        if (seconds <= 0) return
        _mode.value = SleepMode.MIN_15
        endEpochMs = System.currentTimeMillis() + seconds * 1_000L
        this.onFire = onFire
        startTicker()
    }

    /** Start chapter-end mode. The engine calls [fireChapterEnd] at chapter end. */
    fun startChapterEnd(onFire: () -> Unit) {
        cancel()
        _mode.value = SleepMode.CHAPTER_END
        endEpochMs = 0L
        this.onFire = onFire
        _remainingMs.value = null
    }

    /** Cancel any running timer (mode change, tapping 关, manual stop). */
    fun cancel() {
        tickJob?.cancel()
        tickJob = null
        _mode.value = SleepMode.OFF
        _remainingMs.value = null
        endEpochMs = 0L
        onFire = null
    }

    /** End time for persistence (0 when no timed sleep is running). */
    fun currentEndEpochMs(): Long = endEpochMs

    /** Called by the Reader engine from `onChapterEnd()` in CHAPTER_END mode. */
    fun fireChapterEnd() {
        if (_mode.value != SleepMode.CHAPTER_END) return
        fire()
    }

    /**
     * Restore a persisted timer after restart. Returns true when a timed
     * sleep was resumed; false when there was nothing to restore (or the
     * end time already passed — treated as fired, mode off). Never throws:
     * a corrupt persisted value just means "no timer".
     */
    fun restore(mode: SleepMode, persistedEndEpochMs: Long, onFire: () -> Unit): Boolean {
        return try {
            cancel()
            if (mode == SleepMode.CHAPTER_END) {
                startChapterEnd(onFire)
                return true
            }
            if (mode.minutes == null || persistedEndEpochMs <= 0) return false
            val remaining = persistedEndEpochMs - System.currentTimeMillis()
            if (remaining <= 0) return false // end time passed: treated as fired
            _mode.value = mode
            endEpochMs = persistedEndEpochMs
            this.onFire = onFire
            startTicker()
            true
        } catch (_: Exception) {
            cancel()
            false
        }
    }

    private fun startTicker() {
        // Launching on a cancelled scope throws; a dead scope just means
        // the timer cannot run (app shutting down) — never a crash.
        tickJob = runCatching {
            scope.launch {
                while (true) {
                    val remaining = endEpochMs - System.currentTimeMillis()
                    if (remaining <= 0) {
                        fire()
                        return@launch
                    }
                    _remainingMs.value = remaining
                    delay(1_000)
                }
            }
        }.getOrNull()
    }

    private fun fire() {
        tickJob?.cancel()
        tickJob = null
        _mode.value = SleepMode.OFF
        _remainingMs.value = null
        endEpochMs = 0L
        val callback = onFire
        onFire = null
        // The fire callback pauses narration / fades ambience; if it
        // throws, the timer has already reset — do not let the exception
        // escape into the ticker coroutine (an uncaught coroutine
        // exception kills the process).
        runCatching { callback?.invoke() }
    }
}
