package com.flowreader.app.tts

/**
 * Phase-2 neural voices — Kokoro-82M (English) + Piper zh_CN-huayan-medium
 * (Chinese). STUB IN v1 — do NOT fake it (ARCHITECTURE.md §4.3).
 *
 * The preview's Download buttons do real downloads; the native v1 does NOT
 * implement the download + ONNX synthesis yet, so there is deliberately no
 * download function here that pretends to work. The Voice panel must label
 * the built-in rows honestly ("coming in a later version" / "not downloaded
 * yet") and narration stays on the system voice ([ReaderTts]).
 *
 * When phase 2 lands, this file grows:
 * - Chinese: Piper `zh_CN-huayan-medium` (~63 MB, MIT),
 *   `https://huggingface.co/rhasspy/piper-voices/resolve/main/zh/zh_CN/huayan/medium/zh_CN-huayan-medium.onnx`
 * - English: Kokoro-82M (`onnx-community/Kokoro-82M-v1.0-ONNX`, Apache 2.0,
 *   ~92 MB quantised), voice ids `af_heart` (default), `af_bella`,
 *   `am_michael`, `bf_emma`
 * - Download via DownloadManager/WorkManager with progress, cached to
 *   internal storage; synthesis via ONNX Runtime Android.
 * Known hard part (spec §4.3): Piper on Android needs the espeak-ng
 * phoneme frontend; if it proves infeasible, Piper stays
 * download-and-cache with system-voice narration, stated honestly.
 */
object NeuralVoices {
    /** v1 truth: no neural engine is bundled or downloaded. */
    const val IS_AVAILABLE: Boolean = false

    /** Status line for the Voice panel built-in rows — honest, never "ready". */
    const val STATUS_LINE: String = "内置语音尚未下载（后续版本提供）· 当前使用系统语音朗读"

    /** Voice ids the phase-2 implementation will offer (Kokoro). */
    val KOKORO_VOICE_IDS: List<String> = listOf("af_heart", "af_bella", "am_michael", "bf_emma")

    /** Default Kokoro voice id (spec §8.4). */
    const val DEFAULT_KOKORO_VOICE_ID: String = "af_heart"

    /** Piper model id (phase 2). */
    const val PIPER_MODEL_ID: String = "zh_CN-huayan-medium"
}
