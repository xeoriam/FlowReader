package com.flowreader.app.tts

import android.content.Context
import android.util.Log
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Orchestrator for in-app neural speech — the single place [ReaderTts]
 * talks to the Kokoro / Piper synthesizers.
 *
 * Routing rule (acceptance #3, v1.2 §1b): when the Voice panel's engine is
 * `"builtin"` and the model for the paragraph language is downloaded +
 * verified *and* the espeak-ng phonemizer is available, narration and
 * trials speak through the neural engine; otherwise the caller falls
 * back to the system voice (see [ReaderTts.speakParagraph]) and the
 * reason is visible on the diagnostics line — never silent, never faked.
 *
 * The phonemizer is bundled in this build (espeak-ng 1.52.0,
 * `libespeak-ng.so` per ABI + `espeak-ng-data` assets — see
 * [Phonemizer] and [NeuralVoices.PHONEMIZER_AVAILABLE]), so
 * [neuralReady] is true on a device once the model is downloaded and
 * the native init succeeds. What has NOT happened yet is a real-device
 * spoken test (see [NeuralVoices.SYNTHESIS_RUNTIME_AVAILABLE]) — the
 * wiring is complete, the audible proof is still owed.
 *
 * Threading: synthesis + inference run on an IO scope; playback
 * callbacks ([onFocusChar]) are forwarded as they arrive (the player
 * already marshals completion to Main). One neural utterance at a time:
 * starting a new one cancels the previous job and stops its audio.
 */
class NeuralTtsEngine(context: Context) {

    private val appContext = context.applicationContext
    private val downloader = EngineDownloader.getInstance(appContext)
    private val modelsDir = File(appContext.filesDir, "neural-voices")
    private val phonemizer: Phonemizer =
        EspeakNgPhonemizer(File(modelsDir, "espeak-ng-data"))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var currentJob: Job? = null

    @Volatile
    private var stopped: Boolean = false

    private val kokoro: KokoroSynthesizer by lazy {
        KokoroSynthesizer(
            downloader.engineDir(EngineDownloader.EngineId.KOKORO_EN),
            phonemizer,
        )
    }
    private val piper: PiperSynthesizer by lazy {
        PiperSynthesizer(
            downloader.engineDir(EngineDownloader.EngineId.PIPER_ZH),
            phonemizer,
        )
    }

    /** Callbacks mirroring [ReaderTts.Listener] for one neural utterance. */
    interface NeuralListener {
        fun onFocusChar(charIndex: Int)
        fun onParagraphStarted()
        fun onParagraphDone()
        fun onError(message: String)
    }

    /**
     * True when a neural speak for [language] can actually start: the
     * model is downloaded + verified, the phonemizer is available, and
     * the ONNX runtime is in the build. False for any missing piece.
     */
    fun neuralReady(language: DetectedLanguage): Boolean {
        if (!NeuralVoices.ONNX_RUNTIME_AVAILABLE) return false
        if (!phonemizer.isAvailable) return false
        return when (language) {
            DetectedLanguage.ENGLISH ->
                downloader.isDownloaded(EngineDownloader.EngineId.KOKORO_EN)
            DetectedLanguage.CHINESE ->
                downloader.isDownloaded(EngineDownloader.EngineId.PIPER_ZH)
        }
    }

    /**
     * Why neural speech is unavailable for [language] (user-facing,
     * Chinese-first), or null when [neuralReady] is true. Used for the
     * diagnostics line when falling back to the system voice.
     */
    fun neuralUnavailableReason(language: DetectedLanguage): String? {
        if (neuralReady(language)) return null
        if (!NeuralVoices.ONNX_RUNTIME_AVAILABLE) {
            return "神经合成运行库未接入本版本 · 试听与朗读暂用系统语音"
        }
        if (!phonemizer.isAvailable) {
            val downloaded = when (language) {
                DetectedLanguage.ENGLISH ->
                    downloader.isDownloaded(EngineDownloader.EngineId.KOKORO_EN)
                DetectedLanguage.CHINESE ->
                    downloader.isDownloaded(EngineDownloader.EngineId.PIPER_ZH)
            }
            return if (downloaded) {
                "模型已下载 · 但发音前端 espeak-ng 初始化失败，神经语音暂不可用 · 试听与朗读暂用系统语音"
            } else {
                phonemizer.unavailableReason ?: "神经语音暂不可用 · 试听与朗读暂用系统语音"
            }
        }
        return when (language) {
            DetectedLanguage.ENGLISH -> "英文神经语音模型未下载 · 试听与朗读暂用系统语音"
            DetectedLanguage.CHINESE -> "中文神经语音模型未下载 · 试听与朗读暂用系统语音"
        }
    }

    /**
     * Start a neural utterance. Returns true when the job was accepted
     * (synthesis runs async; completion / failure arrive on [listener]).
     * The caller must have checked [neuralReady] first; if the job later
     * fails (e.g. ONNX error mid-paragraph) it reports through
     * [NeuralListener.onError] and the caller falls back to its timer
     * stepper — the same contract as the system-TTS `onError` path.
     */
    fun speak(
        text: String,
        language: DetectedLanguage,
        voiceId: String,
        speed: Float,
        listener: NeuralListener,
    ): Boolean {
        if (!neuralReady(language)) return false
        stop()
        stopped = false
        currentJob = scope.launch {
            try {
                listener.onParagraphStarted()
                when (language) {
                    DetectedLanguage.ENGLISH -> kokoro.speak(
                        text = text,
                        voiceId = voiceId,
                        speed = speed,
                        onFocusChar = { listener.onFocusChar(it) },
                        isStopped = { stopped },
                    )
                    DetectedLanguage.CHINESE -> piper.speak(
                        text = text,
                        speed = speed,
                        onFocusChar = { listener.onFocusChar(it) },
                        isStopped = { stopped },
                    )
                }
                if (!stopped) listener.onParagraphDone()
            } catch (e: NeuralSynthesisException) {
                Log.e(TAG, "neural speak failed: ${e.message}", e)
                if (!stopped) listener.onError(e.message ?: "神经语音合成失败")
            } catch (e: Exception) {
                Log.e(TAG, "neural speak failed", e)
                if (!stopped) {
                    listener.onError("神经语音合成失败（${e.message ?: "未知错误"}）· 已改用计时推进")
                }
            }
        }
        return true
    }

    /** True while a neural utterance is playing. */
    fun isSpeaking(): Boolean = kokoro.isSpeaking || piper.isSpeaking

    /** Stop the current neural utterance (if any). */
    fun stop() {
        stopped = true
        currentJob?.cancel()
        currentJob = null
        kokoro.stop()
        piper.stop()
    }

    /** One-line neural status for the Voice panel (via [ReaderTts.engineStatusLine]). */
    fun engineLine(language: DetectedLanguage): String = when {
        neuralReady(language) -> when (language) {
            DetectedLanguage.ENGLISH -> "神经语音：Kokoro（已下载 · 本机合成）"
            DetectedLanguage.CHINESE -> "神经语音：Piper 中文（已下载 · 本机合成）"
        }
        downloader.isDownloaded(
            if (language == DetectedLanguage.ENGLISH) {
                EngineDownloader.EngineId.KOKORO_EN
            } else {
                EngineDownloader.EngineId.PIPER_ZH
            },
        ) -> "神经语音：模型已下载 · 发音前端不可用，待修复后可用"
        else -> "神经语音：模型未下载"
    }

    /** Release sessions, player and scope (call from [ReaderTts.shutdown]). */
    fun release() {
        stop()
        runCatching { kokoro.release() }
        runCatching { piper.release() }
        scope.cancel()
    }

    companion object {
        private const val TAG = "NeuralTtsEngine"
    }
}
