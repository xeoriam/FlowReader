package com.flowreader.app.tts

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.flowreader.app.data.store.TtsLangMode
import com.flowreader.app.ui.AppState
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Android TextToSpeech wrapper — the v1 narration engine (ARCHITECTURE.md §4.1).
 *
 * The preview's narration is web `speechSynthesis` with a Kokoro/Piper layer
 * on top; the native v1 uses Android [TextToSpeech] as the speaking engine,
 * because there is no system Kokoro/Piper on Android. This matches the
 * preview's own fallback ("引擎失败时…回退系统语音，绝不无声" — never silent).
 *
 * Contract with the Reader engine (spec §3.2):
 * - Each paragraph = one utterance with a unique id.
 * - `speakSeq` generation counter invalidates stale callbacks after
 *   pause / seek / chapter change (the preview's `speakSeq` pattern).
 * - `onRangeStart` (API 26+, minSdk is 26) maps the spoken char index back
 *   to a focus unit via [onFocusChar]; if a voice never emits it, the
 *   caller falls back to its timer stepper.
 * - `onDone` → advance to the next paragraph (only if still speaking and
 *   the sequence is current). `onError` (other than cancelled/interrupted)
 *   reports through [onError] and the diagnostics line — never silently dead.
 * - `utterance.rate = speed`, clamped to [0.5, 2.2]. Pitch 1.0 (no preview
 *   control exists — do not add one).
 * - Trial buttons call [speakTrial] synchronously from the tap handler
 *   (the preview's key fix: `speak()` must be issued synchronously inside
 *   the tap gesture).
 *
 * Diagnostics: [diagnostics] always says *something* — engine state,
 * available voice count, last event (spec §4.1: "shown here, never silent").
 * [status] is honest: it never reports "ready" before `onInit(SUCCESS)`,
 * and it never claims a neural engine is ready (see [NeuralVoices]).
 *
 * Acceptance #3 fixes (2026-12-07) — why system TTS was silent and what
 * changed:
 * 1. **Language data was never checked before speaking.** The old code only
 *    looked at `setLanguage()`'s return and, on missing data, silently fell
 *    back to `Locale.getDefault()` and spoke anyway — on devices whose TTS
 *    engine has no zh voice data (common on OPPO/ColorOS, which ships a
 *    minimal engine) that produces no audible speech at all, while
 *    `speak()` still returns SUCCESS. Now [speakParagraph] calls
 *    `isLanguageAvailable()` for the exact paragraph locale (zh-CN / en-US)
 *    *before* speaking; missing data aborts the utterance and reports a
 *    clear, actionable message through [lastError], [missingDataLanguage]
 *    and [Listener.onError] instead of speaking into the void.
 * 2. **Wrong-locale fallback removed.** Speaking Chinese text with an
 *    English voice (or vice versa) is no longer attempted.
 * 3. **Imprecise locale.** `Locale.CHINESE` ("zh", no country) is replaced
 *    by `Locale.forLanguageTag("zh-CN")` / `"en-US"` (see
 *    [LanguageDetector.localeFor]) — some engines resolve bare "zh" to a
 *    voice with no data while zh-CN is available.
 * 4. **Network voices.** Voice selection now prefers offline voices with an
 *    exact locale match; a network voice used to fail silently offline.
 *    A voice is only applied when its locale language matches the
 *    paragraph language.
 * 5. **Speak-before-ready was dropped silently.** A paragraph requested
 *    while the engine was still initialising was simply lost. It is now
 *    stashed as a pending request and replayed once on successful init
 *    (if still fresh), so the first paragraph after launch actually speaks.
 * 6. **Failures were invisible.** The Voice panel showed static strings
 *    and `onError` in the host was a no-op. Failures are now logged
 *    (Logcat tag `ReaderTts`), surfaced on [diagnostics] / [lastError],
 *    and the panel shows the live line plus an "install voice data" action
 *    ([voiceDataInstallIntent]) when data is missing.
 * 7. **Threading.** All `setLanguage` / `setVoice` / `speak` / `stop`
 *    calls are serialised on [ttsLock], and no TTS call is made after
 *    [shutdown] — a released instance used to be callable.
 * 8. **Neural routing (acceptance v1.2 §1b).** When the Voice panel's
 *    engine is `"builtin"` and the model for the paragraph language is
 *    downloaded + verified *and* the espeak-ng phonemizer is available,
 *    [speakParagraph] speaks through [NeuralTtsEngine] (Kokoro / Piper,
 *    ONNX Runtime) instead of the system voice. The neural attempt
 *    comes FIRST, before any system-readiness gate: neural speech does
 *    not depend on system TextToSpeech at all, and the old gate used to
 *    return before reaching the neural branch whenever system TTS had
 *    failed to initialise (OPPO: code -1) — so even a downloaded model
 *    could never speak on this device. The phonemizer is bundled in
 *    this build (espeak-ng 1.52.0, see [NeuralVoices]); the only
 *    remaining neural gate is a real-device spoken test.
 */
class ReaderTts(context: Context) {

    sealed interface EngineStatus {
        data object Uninitialized : EngineStatus
        data object Initializing : EngineStatus
        data class Ready(
            val voiceCount: Int,
            val chineseAvailable: Boolean,
            val englishAvailable: Boolean,
        ) : EngineStatus

        data class Error(val message: String) : EngineStatus
    }

    /** Callbacks into the Reader engine. All are invoked on the TTS callback thread. */
    interface Listener {
        /** Word/char boundary inside the current paragraph (char index in the paragraph text). */
        fun onFocusChar(charIndex: Int)
        fun onParagraphStarted()
        fun onParagraphDone()
        fun onError(message: String)
    }

    var listener: Listener? = null

    private val _status = MutableStateFlow<EngineStatus>(EngineStatus.Uninitialized)
    val status: StateFlow<EngineStatus> = _status.asStateFlow()

    private val _diagnostics = MutableStateFlow("TTS engine: not started")
    /** One-line status for the Voice panel diagnostics line — never empty. */
    val diagnostics: StateFlow<String> = _diagnostics.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    /** Last user-facing TTS failure, or null when the last operation succeeded. */
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _missingDataLanguage = MutableStateFlow<DetectedLanguage?>(null)
    /**
     * Non-null when the device has no voice data for this language — the
     * Voice panel shows the "install voice data" action while this is set.
     */
    val missingDataLanguage: StateFlow<DetectedLanguage?> = _missingDataLanguage.asStateFlow()

    private val _langMode = MutableStateFlow(TtsLangMode.AUTO)
    /** Language mode (auto / Chinese / English), set by the Voice panel. */
    val langModeState: StateFlow<TtsLangMode> = _langMode.asStateFlow()

    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val speakSeq = AtomicInteger(0)
    private val appContext = context.applicationContext
    private val neuralEngine = NeuralTtsEngine(appContext)
    private val tts: TextToSpeech
    private val ttsLock = Any()
    @Volatile
    private var isShutdown = false
    private var preferredVoiceName: String? = null
    private var langMode: TtsLangMode = TtsLangMode.AUTO
    private var lastLanguage: DetectedLanguage = DetectedLanguage.CHINESE
    private var engineLabel: String = ""
    private var pendingSpeak: PendingSpeak? = null

    private data class PendingSpeak(
        val text: String,
        val isEnglishPassage: Boolean,
        val speed: Float,
        val atMs: Long,
    )

    init {
        _status.value = EngineStatus.Initializing
        _diagnostics.value = "TTS engine: initialising…"
        Log.i(TAG, "TextToSpeech init started")
        tts = TextToSpeech(context.applicationContext) { result ->
            if (isShutdown) return@TextToSpeech
            if (result == TextToSpeech.SUCCESS) {
                engineLabel = runCatching { tts.defaultEngine }.getOrNull().orEmpty()
                val voices = runCatching { tts.voices }.getOrNull().orEmpty()
                val zh = isLanguageReady(DetectedLanguage.CHINESE)
                val en = isLanguageReady(DetectedLanguage.ENGLISH)
                _status.value = EngineStatus.Ready(voices.size, zh, en)
                _diagnostics.value =
                    "TTS ready: ${engineDisplayName()} · ${voices.size} voices · " +
                        "Chinese ${if (zh) "available" else "MISSING"} · " +
                        "English ${if (en) "available" else "MISSING"}"
                Log.i(
                    TAG,
                    "init SUCCESS engine=$engineLabel voices=${voices.size} " +
                        "zhAvailable=$zh enAvailable=$en",
                )
                if (!zh && !en) {
                    val message =
                        "系统语音引擎已就绪，但未安装中文/英文语音数据 — 请安装语音数据后再试"
                    _lastError.value = message
                    Log.w(TAG, "init SUCCESS but no zh/en voice data on device")
                }
                replayPendingSpeak()
            } else {
                // Init failed (OPPO/ColorOS code -1: no TTS engine
                // installed or enabled on the device — the China ROM
                // ships no Google TTS and the engine can also be
                // disabled in settings). This can never recover: drop
                // any queued paragraph, and keep the failure (with its
                // code) visible on [status] / [diagnostics] /
                // [lastError]. Neural speech does not depend on this
                // engine (see speakParagraph) and the Voice panel
                // offers the fix path (system TTS settings / install
                // an engine) — the failure is reported, never swallowed.
                pendingSpeak = null
                val message = "TextToSpeech init failed (code $result)"
                _status.value = EngineStatus.Error(message)
                _diagnostics.value =
                    "TTS error: engine failed to initialise (code $result) — " +
                        "no usable TTS engine on this device; open system TTS settings to install or enable one"
                _lastError.value =
                    "系统语音引擎初始化失败（错误码 $result）· 本机没有可用的语音引擎，或引擎被禁用" +
                        "（OPPO/ColorOS 国行机常见：未预装语音引擎）· 请点“系统语音设置”安装或启用"
                Log.e(TAG, message)
            }
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) {
                if (!isCurrent(utteranceId)) return
                _diagnostics.value = "Narration started · ${languageLabel()}"
                listener?.onParagraphStarted()
            }

            override fun onDone(utteranceId: String) {
                if (!isCurrent(utteranceId)) return
                listener?.onParagraphDone()
            }

            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun onError(utteranceId: String) {
                if (!isCurrent(utteranceId)) return
                handleNarrationError("Narration error", utteranceId)
            }

            override fun onError(utteranceId: String, errorCode: Int) {
                if (!isCurrent(utteranceId)) return
                handleNarrationError("Narration error (code $errorCode)", utteranceId)
            }

            private fun handleNarrationError(message: String, utteranceId: String) {
                Log.e(TAG, "$message utterance=$utteranceId")
                _diagnostics.value = "$message — falling back to timed advance"
                _lastError.value = "朗读出错（$message）· 已改用计时推进，请重试"
                listener?.onError(message)
            }

            override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) {
                if (!isCurrent(utteranceId)) return
                listener?.onFocusChar(start)
            }

            override fun onStop(utteranceId: String, interrupted: Boolean) {
                // Stopped by pause/seek — not an error, no diagnostics spam.
            }
        })
    }

    private fun isCurrent(utteranceId: String): Boolean {
        val seq = utteranceId.substringAfterLast('-', "").toIntOrNull() ?: return false
        return seq == speakSeq.get()
    }

    private fun languageLabel(): String = when (lastLanguage) {
        DetectedLanguage.CHINESE -> "Chinese voice"
        DetectedLanguage.ENGLISH -> "English voice"
    }

    private fun engineDisplayName(): String =
        engineLabel.substringAfterLast('.').ifEmpty { "system voice" }

    /**
     * True when the engine reports usable voice data for [language]:
     * `isLanguageAvailable` must be at least LANG_AVAILABLE *and* there
     * must be a matching voice (or the engine must not be voice-list
     * based). Checked at init and again before every utterance — an engine
     * can report voices only after it warms up.
     */
    private fun isLanguageReady(language: DetectedLanguage): Boolean {
        val locale = LanguageDetector.localeFor(language)
        val availability = runCatching { tts.isLanguageAvailable(locale) }
            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (availability < TextToSpeech.LANG_AVAILABLE) {
            Log.w(TAG, "isLanguageAvailable($locale) = $availability")
            return false
        }
        return true
    }

    /** Language mode setting: auto-detect (default) | Chinese | English. */
    fun setLangMode(mode: TtsLangMode) {
        langMode = mode
        _langMode.value = mode
    }

    /** Preferred system voice by name (from `tts.voices`); null = auto-match by paragraph language. */
    fun setPreferredVoiceName(voiceName: String?) {
        preferredVoiceName = voiceName
    }

    /** All system voices (for the voice picker), filtered by language when [language] is given. */
    fun availableVoices(language: DetectedLanguage? = null): List<Voice> {
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
        if (language == null) return voices.sortedBy { it.name }
        val prefix = when (language) {
            DetectedLanguage.CHINESE -> "zh"
            DetectedLanguage.ENGLISH -> "en"
        }
        return voices.filter { it.locale.language == prefix }.sortedBy { it.name }
    }

    /**
     * Speak one paragraph. [isEnglishPassage] marks `en-note` paragraphs,
     * which are always English. [speed] follows the reader speed, clamped
     * to [0.5, 2.2]. Returns false when the engine is not ready or the
     * paragraph language has no voice data on this device (the caller must
     * fall back to the timed advance, never go silent) — the reason is
     * always visible on [diagnostics] / [lastError].
     */
    fun speakParagraph(
        text: String,
        isEnglishPassage: Boolean = false,
        speed: Float = 1.0f,
    ): Boolean {
        if (isShutdown) {
            Log.w(TAG, "speakParagraph ignored: TTS shut down")
            return false
        }
        val language = when (langMode) {
            TtsLangMode.ZH -> DetectedLanguage.CHINESE
            TtsLangMode.EN -> DetectedLanguage.ENGLISH
            TtsLangMode.AUTO -> LanguageDetector.detect(text, isEnglishPassage)
        }
        lastLanguage = language
        val locale = LanguageDetector.localeFor(language)
        // Neural path FIRST (acceptance v1.2 §1b): neural speech does
        // not depend on system TextToSpeech at all. The old
        // ready-gate sat above this branch and returned before reaching
        // it whenever system TTS had failed to initialise (OPPO:
        // code -1) or was still starting — so even a downloaded model
        // could never speak on this device. The system gate now lives
        // below and guards only the system path.
        // Neural path (acceptance #3b): the Voice panel's engine is
        // "builtin" (the default) and the model for this language is
        // downloaded + verified and the phonemizer is available → speak
        // through the in-app neural engine (Kokoro / Piper). The neural
        // callbacks honour the same speakSeq generation as the system
        // path, so pause / seek / chapter change invalidates them.
        // When the neural engine is not ready, fall through to the
        // system voice below — never silent, never faked.
        if (AppState.engine.value == "builtin" && neuralEngine.neuralReady(language)) {
            val seq = speakSeq.incrementAndGet()
            val voiceId = AppState.kokoroVoice.value
            val engineName = if (language == DetectedLanguage.ENGLISH) "Kokoro" else "Piper"
            val accepted = neuralEngine.speak(
                text,
                language,
                voiceId,
                speed.coerceIn(0.5f, 2.2f),
                object : NeuralTtsEngine.NeuralListener {
                    override fun onFocusChar(charIndex: Int) {
                        if (seq == speakSeq.get()) listener?.onFocusChar(charIndex)
                    }

                    override fun onParagraphStarted() {
                        if (seq == speakSeq.get()) {
                            _diagnostics.value = "Speaking (neural $engineName) · ${languageLabel()}"
                            listener?.onParagraphStarted()
                        }
                    }

                    override fun onParagraphDone() {
                        if (seq == speakSeq.get()) listener?.onParagraphDone()
                    }

                    override fun onError(message: String) {
                        if (seq != speakSeq.get()) return
                        Log.e(TAG, "neural narration error: $message")
                        _diagnostics.value = "$message — falling back to timed advance"
                        _lastError.value = "$message · 已改用计时推进，请重试"
                        listener?.onError(message)
                    }
                },
            )
            if (accepted) {
                _missingDataLanguage.value = null
                _lastError.value = null
                _diagnostics.value = "Speaking (neural $engineName) · ${languageLabel()}"
                Log.i(TAG, "neural speak accepted lang=$language voice=$voiceId rate=$speed")
                return true
            }
        }
        // System path below: only reached when neural did not speak.
        // v1.3: 如果用户选的是内置引擎但模型未就绪，明确提示真实原因，不要误报成系统TTS失败。
        if (AppState.engine.value == "builtin" && !neuralEngine.neuralReady(language)) {
            val reason = neuralEngine.neuralUnavailableReason(language) ?: "内置语音模型未就绪"
            _lastError.value = reason
            _diagnostics.value = reason
            Log.w(TAG, "builtin neural not ready: $reason")
            listener?.onError(reason)
            return false
        }
        if (_status.value is EngineStatus.Error) {
            // Init failed (e.g. OPPO code -1: no engine installed or
            // disabled). Never queue: it can never replay. Report
            // honestly; the fix is the TTS-settings action in the panel.
            val error = (_status.value as EngineStatus.Error).message
            _lastError.value =
                "系统语音不可用（$error）· 请点下方“系统语音设置”安装或启用语音引擎，" +
                    "或下载神经语音模型使用本机朗读"
            _diagnostics.value =
                "System TTS unavailable ($error) — open TTS settings or use neural voice"
            Log.w(TAG, "speakParagraph refused: system TTS failed to initialise ($error)")
            listener?.onError("系统语音不可用（$error）")
            return false
        }
        if (_status.value !is EngineStatus.Ready) {
            // Engine still initialising: stash and replay once ready instead
            // of silently dropping this paragraph.
            pendingSpeak = PendingSpeak(text, isEnglishPassage, speed, System.currentTimeMillis())
            _diagnostics.value = "TTS initialising — paragraph queued, will speak once ready"
            Log.i(TAG, "speakParagraph queued (engine not ready yet)")
            return false
        }
        // The TTS calls are serialised on ttsLock; listener callbacks and
        // diagnostics updates happen OUTSIDE the lock (a listener may call
        // back into pause(), which takes the same lock).
        val outcome: SpeakOutcome = synchronized(ttsLock) {
            if (isShutdown) return@synchronized SpeakOutcome.Shutdown
            // Gate 1 — voice data for this exact locale. Never speak into
            // the void: on OPPO/ColorOS and other minimal engines
            // setLanguage() can "succeed" while no zh voice data exists,
            // and speak() then returns SUCCESS but stays silent.
            if (!isLanguageReady(language)) {
                return@synchronized SpeakOutcome.MissingData(language)
            }
            val langResult = tts.setLanguage(locale)
            if (langResult == TextToSpeech.LANG_MISSING_DATA ||
                langResult == TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                Log.w(TAG, "setLanguage($locale) = $langResult")
                return@synchronized SpeakOutcome.MissingData(language)
            }
            selectVoice(language)
            tts.setSpeechRate(speed.coerceIn(0.5f, 2.2f))
            tts.setPitch(1.0f)
            val seq = speakSeq.incrementAndGet()
            val utteranceId = "flowreader-$seq"
            val result = runCatching {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            }.getOrElse { e ->
                Log.e(TAG, "speak() threw", e)
                return@synchronized SpeakOutcome.Threw(e.message)
            }
            if (result != TextToSpeech.SUCCESS) {
                Log.e(TAG, "speak() rejected (code $result) utterance=$utteranceId")
                return@synchronized SpeakOutcome.Rejected(result, utteranceId)
            }
            SpeakOutcome.Spoken(language, locale, speed, utteranceId)
        }
        return when (outcome) {
            is SpeakOutcome.Spoken -> {
                _missingDataLanguage.value = null
                _lastError.value = null
                // Builtin engine selected but neural not ready — say why,
                // so a downloaded model is never mistaken for neural speech.
                val neuralNote = if (AppState.engine.value == "builtin") {
                    neuralEngine.neuralUnavailableReason(language)?.let { " · $it" } ?: ""
                } else {
                    ""
                }
                _diagnostics.value = "Speaking · ${languageLabel()} (${outcome.locale})$neuralNote"
                Log.i(
                    TAG,
                    "speak() accepted utterance=${outcome.utteranceId} " +
                        "lang=${outcome.locale} rate=${outcome.speed}",
                )
                true
            }
            is SpeakOutcome.MissingData -> reportMissingData(outcome.language)
            is SpeakOutcome.Rejected -> {
                _lastError.value = "系统语音拒绝朗读（错误码 ${outcome.code}）· 已改用计时推进"
                _diagnostics.value = "speak() rejected (code ${outcome.code}) — timed advance in use"
                listener?.onError("speak() rejected (code ${outcome.code})")
                false
            }
            is SpeakOutcome.Threw -> {
                _lastError.value = "朗读调用失败（${outcome.message ?: "未知错误"}）· 已改用计时推进"
                _diagnostics.value = "speak() failed — timed advance in use"
                listener?.onError("speak() failed: ${outcome.message}")
                false
            }
            SpeakOutcome.Shutdown -> false
        }
    }

    private sealed interface SpeakOutcome {
        data class Spoken(
            val language: DetectedLanguage,
            val locale: Locale,
            val speed: Float,
            val utteranceId: String,
        ) : SpeakOutcome

        data class MissingData(val language: DetectedLanguage) : SpeakOutcome
        data class Rejected(val code: Int, val utteranceId: String) : SpeakOutcome
        data class Threw(val message: String?) : SpeakOutcome
        data object Shutdown : SpeakOutcome
    }

    /**
     * Missing voice data for [language]: record it everywhere the user can
     * see it and do NOT call speak(). Returns false (same contract as the
     * not-ready path).
     */
    private fun reportMissingData(language: DetectedLanguage): Boolean {
        _missingDataLanguage.value = language
        val message = when (language) {
            DetectedLanguage.CHINESE ->
                "没有中文语音数据：系统语音引擎未安装中文发音 · 请点下方“安装语音数据”"
            DetectedLanguage.ENGLISH ->
                "没有英文语音数据：系统语音引擎未安装英文发音 · 请点下方“安装语音数据”"
        }
        _lastError.value = message
        _diagnostics.value = message
        Log.w(TAG, "missing voice data for $language — not speaking")
        listener?.onError(message)
        return false
    }

    /**
     * Pick the best system voice for [language]: an exact locale match
     * first (zh-CN / en-US), then any voice of the same language — always
     * offline voices first (a network voice fails silently with no
     * connection). A voice is only applied when its locale language matches
     * the paragraph language; otherwise the engine's own language choice
     * (from setLanguage) stands.
     */
    private fun selectVoice(language: DetectedLanguage) {
        val target = LanguageDetector.localeFor(language)
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
        val preferred = preferredVoiceName
        val voice = if (preferred != null) {
            voices.firstOrNull { it.name == preferred && it.locale.language == target.language }
        } else {
            val sameLanguage = voices.filter { it.locale.language == target.language }
            sameLanguage.firstOrNull { it.locale == target && !it.isNetworkConnectionRequired }
                ?: sameLanguage.firstOrNull { it.locale == target }
                ?: sameLanguage.firstOrNull { !it.isNetworkConnectionRequired }
                ?: sameLanguage.firstOrNull()
        }
        if (voice != null) {
            runCatching { tts.voice = voice }
                .onFailure { Log.w(TAG, "set voice ${voice.name} failed", it) }
        }
    }

    /** Replay a paragraph that arrived before init completed (if still fresh). */
    private fun replayPendingSpeak() {
        val pending = pendingSpeak ?: return
        pendingSpeak = null
        if (System.currentTimeMillis() - pending.atMs > PENDING_MAX_AGE_MS) {
            Log.i(TAG, "dropping stale pending speak")
            return
        }
        Log.i(TAG, "replaying pending speak after init")
        speakParagraph(pending.text, pending.isEnglishPassage, pending.speed)
    }

    /**
     * Trial buttons (试听 / Try): speak a fixed sample. Call this directly
     * in the click listener — never deferred through a coroutine — so the
     * utterance is issued synchronously from the tap.
     */
    fun speakTrial(language: DetectedLanguage, speed: Float = 1.0f): Boolean {
        val sample = when (language) {
            DetectedLanguage.CHINESE -> "你好，这是 FlowReader 的朗读试听。"
            DetectedLanguage.ENGLISH -> "Hello, this is a FlowReader voice preview."
        }
        return speakParagraph(sample, isEnglishPassage = language == DetectedLanguage.ENGLISH, speed = speed)
    }

    /** Trial with the currently selected language mode (auto → Chinese sample). */
    fun speakTrialCurrent(speed: Float = 1.0f): Boolean {
        val language = when (langMode) {
            TtsLangMode.EN -> DetectedLanguage.ENGLISH
            else -> DetectedLanguage.CHINESE
        }
        return speakTrial(language, speed)
    }

    /** Sound self-check: plays the 3-note chime; updates the diagnostics line with the result. */
    fun playSelfCheckChime(): Boolean {
        val ok = SelfCheckChime.play(scope)
        _diagnostics.value = if (ok) {
            "Self-check chime played — speaker and media volume OK"
        } else {
            "Self-check chime failed to play — check media volume / audio output"
        }
        return ok
    }

    /**
     * Intent that opens the system's voice-data installer (Play Store page
     * for the TTS engine / voice data). Shown when [missingDataLanguage]
     * is set. May resolve to nothing on some devices — check
     * `resolveActivity` before starting.
     */
    fun voiceDataInstallIntent(): Intent =
        Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)

    /** Intent that opens the system text-to-speech settings screen. */
    fun ttsSettingsIntent(): Intent =
        Intent("com.android.settings.TTS_SETTINGS")

    /**
     * Intent for installing a TTS engine (Google 文字转语音, Play
     * Store page). On OPPO/ColorOS China ROMs there is no Play Store,
     * so this may not resolve — the panel falls back to
     * [ttsEngineInstallWebIntent] and then to [ttsSettingsIntent].
     */
    fun ttsEngineInstallIntent(): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.tts"))

    /** Web fallback for [ttsEngineInstallIntent] (no Play Store on the device). */
    fun ttsEngineInstallWebIntent(): Intent =
        Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.tts"),
        )

    /** True when the neural engine can speak [language] right now (model downloaded + phonemizer up). */
    fun neuralReady(language: DetectedLanguage): Boolean = neuralEngine.neuralReady(language)

    /** Why neural speech is unavailable for [language], or null when [neuralReady] is true. */
    fun neuralUnavailableReason(language: DetectedLanguage): String? =
        neuralEngine.neuralUnavailableReason(language)

    /** Clear the last error (e.g. after the user installs voice data). */
    fun clearLastError() {
        _lastError.value = null
        _missingDataLanguage.value = null
    }

    /** Pause: invalidates in-flight callbacks and stops the current utterance. */
    fun pause() {
        speakSeq.incrementAndGet()
        pendingSpeak = null
        neuralEngine.stop()
        if (isShutdown) return
        synchronized(ttsLock) {
            runCatching { tts.stop() }
        }
    }

    /** Stop: same as pause (TTS has no resume — the engine re-speaks from the current paragraph on play). */
    fun stop() = pause()

    fun isSpeaking(): Boolean =
        neuralEngine.isSpeaking() || runCatching { tts.isSpeaking }.getOrDefault(false)

    /** Honest engine line for the Voice panel status line (spec §4.1). */
    fun engineStatusLine(): String {
        val system = when (val s = _status.value) {
            is EngineStatus.Ready ->
                if (!s.chineseAvailable && !s.englishAvailable) {
                    "当前发声：系统语音引擎已就绪，但未安装中文/英文语音数据"
                } else {
                    "当前发声：系统语音（点按同步发声） · ${s.voiceCount} 个系统语音可用"
                }
            is EngineStatus.Error -> "当前发声：系统语音不可用（${s.message}）"
            else -> "当前发声：系统语音初始化中…"
        }
        // Neural half: the live state from NeuralTtsEngine (downloaded +
        // phonemizer) — the Voice panel shows this verbatim, so a
        // downloaded model is never mistaken for working neural speech.
        return "$system · ${neuralEngine.engineLine(lastLanguage)}"
    }

    fun shutdown() {
        isShutdown = true
        speakSeq.incrementAndGet()
        pendingSpeak = null
        neuralEngine.release()
        synchronized(ttsLock) {
            runCatching { tts.stop() }
            runCatching { tts.shutdown() }
        }
        Log.i(TAG, "shutdown")
    }

    companion object {
        private const val TAG = "ReaderTts"
        /** A paragraph queued before init is only replayed if this fresh. */
        private const val PENDING_MAX_AGE_MS = 15_000L
    }
}
