package com.flowreader.app.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.flowreader.app.data.store.TtsLangMode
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
 * and it never claims a neural engine is ready in v1 (see [NeuralVoices]).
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

    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val speakSeq = AtomicInteger(0)
    private val tts: TextToSpeech
    private var preferredVoiceName: String? = null
    private var langMode: TtsLangMode = TtsLangMode.AUTO
    private var lastLanguage: DetectedLanguage = DetectedLanguage.CHINESE

    init {
        _status.value = EngineStatus.Initializing
        _diagnostics.value = "TTS engine: initialising…"
        tts = TextToSpeech(context.applicationContext) { result ->
            if (result == TextToSpeech.SUCCESS) {
                val voices = runCatching { tts.voices }.getOrNull().orEmpty()
                val zh = voices.any { it.locale.language == "zh" } ||
                    tts.isLanguageAvailable(Locale.CHINESE) >= TextToSpeech.LANG_AVAILABLE
                val en = voices.any { it.locale.language == "en" } ||
                    tts.isLanguageAvailable(Locale.US) >= TextToSpeech.LANG_AVAILABLE
                _status.value = EngineStatus.Ready(voices.size, zh, en)
                _diagnostics.value =
                    "TTS ready: system voice · ${voices.size} voices available · " +
                        "Chinese ${if (zh) "available" else "missing"} · " +
                        "English ${if (en) "available" else "missing"}"
            } else {
                _status.value = EngineStatus.Error("TextToSpeech init failed (code $result)")
                _diagnostics.value = "TTS error: engine failed to initialise (code $result) — check system TTS"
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
                handleNarrationError("Narration error")
            }

            override fun onError(utteranceId: String, errorCode: Int) {
                if (!isCurrent(utteranceId)) return
                handleNarrationError("Narration error (code $errorCode)")
            }

            private fun handleNarrationError(message: String) {
                _diagnostics.value = "$message — falling back to timed advance"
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

    /** Language mode setting: auto-detect (default) | Chinese | English. */
    fun setLangMode(mode: TtsLangMode) {
        langMode = mode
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
     * to [0.5, 2.2]. Returns false when the engine is not ready (the caller
     * must fall back to the timed advance, never go silent).
     */
    fun speakParagraph(
        text: String,
        isEnglishPassage: Boolean = false,
        speed: Float = 1.0f,
    ): Boolean {
        if (_status.value !is EngineStatus.Ready) {
            _diagnostics.value = "TTS not ready — timed advance in use"
            return false
        }
        val language = when (langMode) {
            TtsLangMode.ZH -> DetectedLanguage.CHINESE
            TtsLangMode.EN -> DetectedLanguage.ENGLISH
            TtsLangMode.AUTO -> LanguageDetector.detect(text, isEnglishPassage)
        }
        lastLanguage = language
        val locale = LanguageDetector.localeFor(language)
        val langResult = tts.setLanguage(locale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA ||
            langResult == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            _diagnostics.value =
                "No ${language.name.lowercase()} voice data on this device — using default voice"
            tts.language = Locale.getDefault()
        } else {
            selectVoice(language)
        }
        tts.setSpeechRate(speed.coerceIn(0.5f, 2.2f))
        tts.setPitch(1.0f)
        val seq = speakSeq.incrementAndGet()
        val utteranceId = "flowreader-$seq"
        val result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (result != TextToSpeech.SUCCESS) {
            _diagnostics.value = "speak() rejected (code $result) — timed advance in use"
            return false
        }
        return true
    }

    private fun selectVoice(language: DetectedLanguage) {
        val preferred = preferredVoiceName
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
        val voice = if (preferred != null) {
            voices.firstOrNull { it.name == preferred }
        } else {
            val prefix = when (language) {
                DetectedLanguage.CHINESE -> "zh"
                DetectedLanguage.ENGLISH -> "en"
            }
            voices.firstOrNull { it.locale.language == prefix }
        }
        if (voice != null) {
            runCatching { tts.voice = voice }
        }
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

    /** Pause: invalidates in-flight callbacks and stops the current utterance. */
    fun pause() {
        speakSeq.incrementAndGet()
        runCatching { tts.stop() }
    }

    /** Stop: same as pause (TTS has no resume — the engine re-speaks from the current paragraph on play). */
    fun stop() = pause()

    fun isSpeaking(): Boolean = runCatching { tts.isSpeaking }.getOrDefault(false)

    /** Honest engine line for the Voice panel status line (spec §4.1). */
    fun engineStatusLine(): String = when (val s = _status.value) {
        is EngineStatus.Ready -> "当前发声：系统语音（点按同步发声） · ${s.voiceCount} 个系统语音可用"
        is EngineStatus.Error -> "当前发声：系统语音不可用（${s.message}）"
        else -> "当前发声：系统语音初始化中…"
    }

    fun shutdown() {
        speakSeq.incrementAndGet()
        runCatching { tts.stop() }
        runCatching { tts.shutdown() }
    }
}
