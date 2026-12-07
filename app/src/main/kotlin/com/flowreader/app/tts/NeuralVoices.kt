package com.flowreader.app.tts

/**
 * Phase-2 neural voices — Kokoro-82M (English) + Piper zh_CN-huayan-medium
 * (Chinese). The download itself is real (see [EngineDownloader]); the
 * ONNX inference half is implemented too ([KokoroSynthesizer],
 * [PiperSynthesizer] — sessions, style vectors, chunking, playback),
 * and the phonemizer is bundled: espeak-ng 1.52.0 ships as
 * `libespeak-ng.so` per ABI in `app/src/main/jniLibs/` plus the
 * `espeak-ng-data` assets (see [Phonemizer]). The remaining gate for
 * end-to-end neural speech is a real-device test: a downloaded model
 * has not actually spoken on a phone yet (see
 * [SYNTHESIS_RUNTIME_AVAILABLE]). Until that test passes, the Voice
 * panel must keep showing the honest live state (via
 * [NeuralTtsEngine.neuralReady]) and never report a neural engine as
 * ready while it is false.
 *
 * Model files (verified reachable 2026-12-07; sizes / SHA-256 are the
 * HuggingFace LFS hashes from the repo API):
 *
 * - Chinese, Piper `zh_CN-huayan-medium` (~63 MB, MIT),
 *   repo `rhasspy/piper-voices`:
 *   `zh/zh_CN/huayan/medium/zh_CN-huayan-medium.onnx` (63,201,294 B)
 *   + `.onnx.json` config (4,822 B, sample_rate 22050, espeak `cmn`).
 * - English, Kokoro-82M (Apache 2.0). NOTE: the `hexgrad/Kokoro-82M`
 *   repo contains only the PyTorch `.pth` (327 MB) — no ONNX file at all
 *   (its `onnx/model_q8f16.onnx` path is a 404). The ONNX build lives in
 *   `onnx-community/Kokoro-82M-v1.0-ONNX`: `onnx/model_quantized.onnx`
 *   (92,361,116 B ≈ 92 MB, the size the UI already promises) plus one
 *   522,240 B voice embedding per voice id under `voices/<id>.bin`.
 *   Voice ids: `af_heart` (default), `af_bella`, `am_michael`, `bf_emma`.
 *
 * Downloads go to internal storage (`filesDir/neural-voices/`) via
 * [EngineDownloader]: progress, retry/resume, size + SHA-256 verification,
 * atomic publish. Nothing is bundled in the APK.
 */
object NeuralVoices {
    /** One file of a neural-voice model download. */
    data class ModelFile(
        /** File name under the engine directory in internal storage. */
        val fileName: String,
        /** Full HTTPS URL (HuggingFace `resolve` — follows the CDN redirect). */
        val url: String,
        /** Expected byte size (HuggingFace `X-Linked-Size` / repo API). */
        val expectedSizeBytes: Long,
        /** Expected SHA-256 hex (HuggingFace LFS oid), or null when the file
         *  is a plain git blob (size check only). */
        val expectedSha256: String?,
    )

    /** Piper Chinese model id (spec §8.4). */
    const val PIPER_MODEL_ID: String = "zh_CN-huayan-medium"

    /** Piper Chinese files: the ONNX model + its `.onnx.json` config. */
    val PIPER_FILES: List<ModelFile> = listOf(
        ModelFile(
            fileName = "zh_CN-huayan-medium.onnx",
            url = "https://huggingface.co/rhasspy/piper-voices/resolve/main/zh/zh_CN/huayan/medium/zh_CN-huayan-medium.onnx",
            expectedSizeBytes = 63_201_294L,
            expectedSha256 = "9929917bf8cabb26fd528ea44d3a6699c11e87317a14765312420be230be0f3d",
        ),
        ModelFile(
            fileName = "zh_CN-huayan-medium.onnx.json",
            url = "https://huggingface.co/rhasspy/piper-voices/resolve/main/zh/zh_CN/huayan/medium/zh_CN-huayan-medium.onnx.json",
            expectedSizeBytes = 4_822L,
            expectedSha256 = null,
        ),
    )

    /** Voice ids the phase-2 implementation offers (Kokoro). */
    val KOKORO_VOICE_IDS: List<String> = listOf("af_heart", "af_bella", "am_michael", "bf_emma")

    /** Default Kokoro voice id (spec §8.4). */
    const val DEFAULT_KOKORO_VOICE_ID: String = "af_heart"

    /** Kokoro English model file (quantised ONNX, ~92 MB). */
    val KOKORO_MODEL_FILE: ModelFile = ModelFile(
        fileName = "model_quantized.onnx",
        url = "https://huggingface.co/onnx-community/Kokoro-82M-v1.0-ONNX/resolve/main/onnx/model_quantized.onnx",
        expectedSizeBytes = 92_361_116L,
        expectedSha256 = "fbae9257e1e05ffc727e951ef9b9c98418e6d79f1c9b6b13bd59f5c9028a1478",
    )

    /** Kokoro voice-embedding files (one 522,240 B `.bin` per voice id). */
    val KOKORO_VOICE_FILES: Map<String, ModelFile> = mapOf(
        "af_heart" to ModelFile(
            "af_heart.bin",
            "https://huggingface.co/onnx-community/Kokoro-82M-v1.0-ONNX/resolve/main/voices/af_heart.bin",
            522_240L,
            "d583ccff3cdca2f7fae535cb998ac07e9fcb90f09737b9a41fa2734ec44a8f0b",
        ),
        "af_bella" to ModelFile(
            "af_bella.bin",
            "https://huggingface.co/onnx-community/Kokoro-82M-v1.0-ONNX/resolve/main/voices/af_bella.bin",
            522_240L,
            "f69d836209b78eb8c66e75e3cda491e26ea838a3674257e9d4e5703cbaf55c8b",
        ),
        "am_michael" to ModelFile(
            "am_michael.bin",
            "https://huggingface.co/onnx-community/Kokoro-82M-v1.0-ONNX/resolve/main/voices/am_michael.bin",
            522_240L,
            "1d1f21dd8da39c30705cd4c75d039d265e9bc4a2a93ed09bc9e1b1225eb95ba1",
        ),
        "bf_emma" to ModelFile(
            "bf_emma.bin",
            "https://huggingface.co/onnx-community/Kokoro-82M-v1.0-ONNX/resolve/main/voices/bf_emma.bin",
            522_240L,
            "669fe0647f9dd04fcab92f1439a40eeb4c8b4ab1f82e4996fe3d918ce4a63b73",
        ),
    )

    /** All files a Kokoro download needs: model + every offered voice embedding. */
    val KOKORO_FILES: List<ModelFile>
        get() = listOf(KOKORO_MODEL_FILE) + KOKORO_VOICE_IDS.mapNotNull { KOKORO_VOICE_FILES[it] }

    /** Kokoro output sample rate (Hz) — the model card / README. */
    const val KOKORO_SAMPLE_RATE: Int = 24_000

    /** Voice-embedding rows per `.bin` file (512) × style dim (256). */
    const val KOKORO_VOICE_ROWS: Int = 512
    const val KOKORO_STYLE_DIM: Int = 256

    /**
     * ONNX Runtime is now a build dependency (`onnxruntime-android`,
     * see `gradle/libs.versions.toml`): the inference half of neural
     * synthesis exists in this build ([KokoroSynthesizer],
     * [PiperSynthesizer]). It resolves on CI from Maven Central; it is
     * NOT in this VM's local Maven mirror, so a local offline build
     * cannot resolve it.
     */
    const val ONNX_RUNTIME_AVAILABLE: Boolean = true

    /**
     * espeak-ng phonemizer (the G2P frontend both models need) IS
     * bundled in this build — see [Phonemizer]: `libespeak-ng.so`
     * 1.52.0 per ABI + `espeak-ng-data` assets. The runtime gate is
     * still [EspeakNgPhonemizer.isAvailable] (library load + data
     * unpack + native init must all succeed on the device); this flag
     * only records that the pieces ship in the APK.
     */
    const val PHONEMIZER_AVAILABLE: Boolean = true

    /**
     * Honest capability flag: end-to-end in-app neural *speech* has NOT
     * been verified speaking on a real device yet — the ONNX runtime is
     * present, the espeak-ng phonemizer is bundled, and the
     * ReaderTts → NeuralTtsEngine → synthesizer wiring is complete, but
     * no downloaded model has actually produced audible speech on a
     * phone. Flip to true only after that real-device test passes. The
     * Voice panel must keep showing the live state (via
     * [NeuralTtsEngine.neuralReady]) and never report a neural engine
     * as ready while that is false.
     */
    const val SYNTHESIS_RUNTIME_AVAILABLE: Boolean = false

    /** Total bytes a full download of [files] needs (progress denominator). */
    fun totalBytes(files: List<ModelFile>): Long = files.sumOf { it.expectedSizeBytes }
}
