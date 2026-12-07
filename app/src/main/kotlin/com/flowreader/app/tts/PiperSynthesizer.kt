package com.flowreader.app.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.util.Log
import java.io.File
import org.json.JSONObject

/**
 * Piper zh_CN-huayan-medium Chinese neural synthesis via ONNX Runtime.
 *
 * Model contract (from the downloaded `.onnx.json` config — parsed at
 * runtime, so the numbers below are read from the file, not hardcoded):
 * - `phoneme_type: "espeak"`, espeak voice `cmn`, `sample_rate` 22050,
 *   `inference`: `noise_scale` 0.667, `length_scale` 1.0, `noise_w` 0.8.
 * - `phoneme_id_map`: one id per phoneme character (`_` pad = 0,
 *   `^` BOS = 1, `$` EOS = 2, ` ` = 3, …), `num_symbols` 256.
 * - ONNX inputs (Piper/VITS convention): `input` int64 `[1, N]`
 *   (phoneme ids wrapped `^ … $`), `input_lengths` int64 `[1]` = N,
 *   `scales` float32 `[3]` = `[noise_scale, length_scale, noise_w]`
 *   (speaking rate via `length_scale = 1 / speed`).
 * - Output: `output` float32 `[1, 1, samples]` at 22,050 Hz.
 *
 * Pipeline: sentence-split → espeak-ng IPA (`cmn`) → ids from the
 * config's phoneme map → accumulate into bounded chunks → one ONNX run
 * per chunk → sequential streaming playback.
 *
 * ## Status (2026-12-07): BLOCKED on the phonemizer, same as Kokoro
 * The ONNX half is complete and the phoneme map comes from the already
 * downloaded config file — no extra download is needed. But Piper's
 * G2P *is* espeak-ng (`phoneme_type: "espeak"`): there is no workable
 * alternative frontend for Mandarin phonemes in pure Kotlin, and the
 * config's `phoneme_map` is empty, so nothing can substitute for it.
 * While [Phonemizer.isAvailable] is false, [speak] throws
 * [NeuralSynthesisException] and [NeuralTtsEngine] falls back to the
 * system voice with an honest diagnostic. See [Phonemizer] for exactly
 * what the native espeak-ng workstream must deliver (one library
 * unblocks both Piper and Kokoro).
 */
class PiperSynthesizer(
    /** `filesDir/neural-voices/piper-zh/` (see [EngineDownloader]). */
    private val modelDir: File,
    private val phonemizer: Phonemizer,
    private val player: NeuralAudioPlayer = NeuralAudioPlayer(),
) {
    private val modelFile = File(modelDir, NeuralVoices.PIPER_FILES[0].fileName)
    private val configFile = File(modelDir, NeuralVoices.PIPER_FILES[1].fileName)

    @Volatile
    private var session: OrtSession? = null

    @Volatile
    private var config: PiperConfig? = null
    private val sessionLock = Any()

    @Volatile
    var isSpeaking: Boolean = false
        private set

    /** Model + config files present on disk (downloader verifies sizes). */
    fun isModelPresent(): Boolean = modelFile.exists() &&
        modelFile.length() == NeuralVoices.PIPER_FILES[0].expectedSizeBytes &&
        configFile.exists()

    /** Parsed `.onnx.json` config (cached after first read). */
    private fun config(): PiperConfig {
        config?.let { return it }
        synchronized(sessionLock) {
            config?.let { return it }
            val parsed = parseConfig()
            config = parsed
            return parsed
        }
    }

    private fun parseConfig(): PiperConfig {
        if (!configFile.exists()) {
            throw NeuralSynthesisException("Piper 配置文件缺失 · 请重新下载中文语音")
        }
        try {
            val json = JSONObject(configFile.readText())
            val audio = json.getJSONObject("audio")
            val inference = json.getJSONObject("inference")
            val mapJson = json.getJSONObject("phoneme_id_map")
            val phonemeIds = HashMap<Char, Long>(mapJson.length())
            val keys = mapJson.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key.length == 1) {
                    phonemeIds[key[0]] = mapJson.getJSONArray(key).getLong(0)
                }
            }
            val bos = phonemeIds['^']
                ?: throw NeuralSynthesisException("Piper 配置缺少 BOS（^）音素")
            val eos = phonemeIds['$']
                ?: throw NeuralSynthesisException("Piper 配置缺少 EOS（$）音素")
            return PiperConfig(
                sampleRate = audio.getInt("sample_rate"),
                noiseScale = inference.getDouble("noise_scale").toFloat(),
                lengthScale = inference.getDouble("length_scale").toFloat(),
                noiseW = inference.getDouble("noise_w").toFloat(),
                phonemeIds = phonemeIds,
                bosId = bos,
                eosId = eos,
            )
        } catch (e: NeuralSynthesisException) {
            throw e
        } catch (e: Exception) {
            throw NeuralSynthesisException("Piper 配置解析失败（${e.message ?: "JSON 错误"}）", e)
        }
    }

    /** Create (once) and return the ONNX session. Throws on failure. */
    private fun session(): OrtSession {
        session?.let { return it }
        synchronized(sessionLock) {
            session?.let { return it }
            if (!isModelPresent()) {
                throw NeuralSynthesisException("Piper 模型文件缺失 · 请先下载中文语音")
            }
            try {
                val env = OrtEnvironment.getEnvironment()
                val options = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
                // Options may be closed once the session exists.
                val created = try {
                    env.createSession(modelFile.absolutePath, options)
                } finally {
                    options.close()
                }
                session = created
                Log.i(TAG, "Piper ONNX session loaded (${modelFile.length()} B)")
                return created
            } catch (e: Exception) {
                throw NeuralSynthesisException("Piper 模型加载失败（${e.message ?: "ONNX 错误"}）", e)
            }
        }
    }

    /**
     * Synthesize + play [text] at [speed] (0.5–2.2, 1.0 = normal).
     * [onFocusChar] receives estimated char indices (proportional to
     * audio time inside each chunk). Suspends until playback finishes;
     * throws [NeuralSynthesisException] on any failure; returns early
     * (without throwing) when [isStopped] becomes true.
     */
    @Throws(NeuralSynthesisException::class)
    suspend fun speak(
        text: String,
        speed: Float,
        onFocusChar: (Int) -> Unit,
        isStopped: () -> Boolean,
    ) {
        if (!phonemizer.isAvailable) {
            throw NeuralSynthesisException(
                phonemizer.unavailableReason ?: "神经语音发音前端不可用",
            )
        }
        val cfg = config()
        val sess = session()
        val chunks = chunkText(text, cfg)
        if (chunks.isEmpty()) return
        isSpeaking = true
        try {
            for (chunk in chunks) {
                if (isStopped()) return
                val audio = runInference(sess, chunk, cfg, speed)
                if (isStopped()) return
                player.playAndAwait(
                    audio,
                    cfg.sampleRate,
                    onFocusFraction = { frac ->
                        val charIndex = chunk.startChar +
                            ((chunk.endChar - chunk.startChar) * frac).toInt()
                        onFocusChar(charIndex.coerceIn(chunk.startChar, chunk.endChar))
                    },
                    isStopped = isStopped,
                )
            }
        } finally {
            isSpeaking = false
        }
    }

    /** One ONNX run for a chunk; returns the waveform (float32). */
    private fun runInference(
        sess: OrtSession,
        chunk: TextChunk,
        cfg: PiperConfig,
        speed: Float,
    ): FloatArray {
        val ids = chunk.phonemeIds
        val input = LongArray(ids.size)
        for (i in ids.indices) input[i] = ids[i]
        val lengthScale = (cfg.lengthScale / speed.coerceIn(0.5f, 2.2f))
        val env = OrtEnvironment.getEnvironment()
        val inputTensor = OnnxTensor.createTensor(env, arrayOf(input))
        val lengthsTensor = OnnxTensor.createTensor(env, longArrayOf(ids.size.toLong()))
        val scalesTensor = OnnxTensor.createTensor(
            env,
            // Shape [3] (Piper's C++ passes a 1-D scales tensor).
            floatArrayOf(cfg.noiseScale, lengthScale, cfg.noiseW),
        )
        try {
            sess.run(
                mapOf(
                    "input" to inputTensor,
                    "input_lengths" to lengthsTensor,
                    "scales" to scalesTensor,
                ),
            ).use { result ->
                return KokoroSynthesizer.flattenFloat(result.get(0).value)
            }
        } catch (e: Exception) {
            throw NeuralSynthesisException("Piper 推理失败（${e.message ?: "ONNX 错误"}）", e)
        } finally {
            inputTensor.close()
            lengthsTensor.close()
            scalesTensor.close()
        }
    }

    /**
     * Split [text] into inference-sized chunks. Sentences are phonemized
     * one at a time and accumulated while the id total stays ≤
     * [CHUNK_ID_BUDGET]; the ids are wrapped `^ … $` per chunk (Piper's
     * BOS/EOS convention). Unknown phoneme characters are dropped.
     */
    private fun chunkText(text: String, cfg: PiperConfig): List<TextChunk> {
        val sentences = splitSentencesTop(text)
        val chunks = ArrayList<TextChunk>()
        var pendingIds = ArrayList<Long>()
        var pendingStart = -1
        var pendingEnd = -1
        fun flush() {
            if (pendingIds.isNotEmpty() && pendingStart >= 0) {
                val wrapped = ArrayList<Long>(pendingIds.size + 2)
                wrapped += cfg.bosId
                wrapped += pendingIds
                wrapped += cfg.eosId
                chunks += TextChunk(wrapped, pendingStart, pendingEnd)
                pendingIds = ArrayList()
                pendingStart = -1
            }
        }
        for ((sentence, start, end) in sentences) {
            val ipa = phonemizer.phonemize(sentence, ESPEAK_VOICE_ZH)
                ?: throw NeuralSynthesisException("中文发音转换失败 · 请重试")
            val ids = ArrayList<Long>(ipa.length)
            for (ch in ipa) {
                cfg.phonemeIds[ch]?.let { ids += it }
            }
            if (ids.isEmpty()) continue
            if (pendingIds.size + ids.size > CHUNK_ID_BUDGET) flush()
            if (pendingStart < 0) pendingStart = start
            pendingIds += ids
            pendingEnd = end
        }
        flush()
        return chunks
    }

    /** Stop playback (does not unload the session). */
    fun stop() {
        player.stop()
    }

    /** Release the session and player. */
    fun release() {
        player.release()
        synchronized(sessionLock) {
            runCatching { session?.close() }
            session = null
            config = null
        }
    }

    /** One inference unit: phoneme ids (already `^ … $` wrapped) + char span. */
    private data class TextChunk(
        val phonemeIds: List<Long>,
        val startChar: Int,
        val endChar: Int,
    )

    /** The parsed `.onnx.json` config (sample rate, scales, phoneme map). */
    private data class PiperConfig(
        val sampleRate: Int,
        val noiseScale: Float,
        val lengthScale: Float,
        val noiseW: Float,
        val phonemeIds: Map<Char, Long>,
        val bosId: Long,
        val eosId: Long,
    )

    companion object {
        private const val TAG = "PiperSynthesizer"
        private const val ESPEAK_VOICE_ZH = "cmn"

        /** Phoneme-id budget per ONNX run (bounds latency/memory; Piper has no hard cap). */
        private const val CHUNK_ID_BUDGET = 1500
    }
}
