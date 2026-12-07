package com.flowreader.app.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Kokoro-82M English neural synthesis via ONNX Runtime.
 *
 * Model contract (from the `onnx-community/Kokoro-82M-v1.0-ONNX` README,
 * Python example — the only authoritative input spec for this export):
 * - Inputs: `input_ids` int64 `[1, N]` (phoneme ids wrapped with pad id 0
 *   at both ends, `N ≤ 512`), `style` float32 `[1, 256]` (the voice
 *   embedding row for this token count), `speed` float32 `[1]`
 *   (1.0 = normal rate).
 * - Voice embeddings: `voices/<id>.bin` is 512 rows × 256 float32
 *   (522,240 B); the row is indexed by the *content* token count
 *   (`ref_s = voices[len(tokens)]`, pads not counted), clamped to 511.
 * - Output: waveform float32 `[1, samples]` at 24,000 Hz.
 *
 * Pipeline: sentence-split → espeak-ng IPA (`en-us`) → Misaki phonemes
 * → token ids → accumulate into ≤500-token chunks (never truncate: a
 * truncated chunk would silently cut the audio short) → one ONNX run
 * per chunk → sequential streaming playback.
 *
 * The ONNX half is complete. The G2P half depends on [Phonemizer]:
 * while espeak-ng is not bundled, [speak] throws
 * [NeuralSynthesisException] with a clear message and the caller
 * ([NeuralTtsEngine]) falls back to the system voice — never silent,
 * never faked.
 */
class KokoroSynthesizer(
    /** `filesDir/neural-voices/kokoro-en/` (see [EngineDownloader]). */
    private val modelDir: File,
    private val phonemizer: Phonemizer,
    private val player: NeuralAudioPlayer = NeuralAudioPlayer(),
) {
    private val modelFile = File(modelDir, NeuralVoices.KOKORO_MODEL_FILE.fileName)

    @Volatile
    private var session: OrtSession? = null
    private val sessionLock = Any()

    @Volatile
    var isSpeaking: Boolean = false
        private set

    /** Model file present on disk (the downloader also verifies size/SHA-256). */
    fun isModelPresent(): Boolean = modelFile.exists() &&
        modelFile.length() == NeuralVoices.KOKORO_MODEL_FILE.expectedSizeBytes

    /** Load the voice embedding rows for [voiceId] (512 × 256 float32, little-endian). */
    private fun loadVoiceRows(voiceId: String): Array<FloatArray> {
        val file = NeuralVoices.KOKORO_VOICE_FILES[voiceId]
            ?: throw NeuralSynthesisException("未知 Kokoro 音色：$voiceId")
        val bin = File(modelDir, file.fileName)
        if (!bin.exists() || bin.length() != file.expectedSizeBytes) {
            throw NeuralSynthesisException("Kokoro 音色文件缺失或不完整：${file.fileName} · 请重新下载")
        }
        val bytes = bin.readBytes()
        val floats = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
        val rows = NeuralVoices.KOKORO_VOICE_ROWS
        val dim = NeuralVoices.KOKORO_STYLE_DIM
        require(floats.size == rows * dim) {
            "voice embedding size mismatch: ${floats.size} != ${rows * dim}"
        }
        return Array(rows) { r -> floats.copyOfRange(r * dim, (r + 1) * dim) }
    }

    /** Create (once) and return the ONNX session. Throws on failure. */
    private fun session(): OrtSession {
        session?.let { return it }
        synchronized(sessionLock) {
            session?.let { return it }
            if (!isModelPresent()) {
                throw NeuralSynthesisException("Kokoro 模型文件缺失 · 请先下载英文语音")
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
                Log.i(TAG, "Kokoro ONNX session loaded (${modelFile.length()} B)")
                return created
            } catch (e: Exception) {
                throw NeuralSynthesisException("Kokoro 模型加载失败（${e.message ?: "ONNX 错误"}）", e)
            }
        }
    }

    /**
     * Synthesize + play [text] with [voiceId] at [speed] (0.5–2.0,
     * 1.0 = normal). [onFocusChar] receives estimated char indices
     * (proportional to audio time inside each chunk — see
     * [NeuralAudioPlayer]). Suspends until playback finishes; throws
     * [NeuralSynthesisException] on any failure; returns early (without
     * throwing) when [isStopped] becomes true.
     */
    @Throws(NeuralSynthesisException::class)
    suspend fun speak(
        text: String,
        voiceId: String,
        speed: Float,
        onFocusChar: (Int) -> Unit,
        isStopped: () -> Boolean,
    ) {
        if (!phonemizer.isAvailable) {
            throw NeuralSynthesisException(
                phonemizer.unavailableReason ?: "神经语音发音前端不可用",
            )
        }
        val rows = loadVoiceRows(voiceId)
        val sess = session()
        val chunks = chunkText(text)
        if (chunks.isEmpty()) return
        isSpeaking = true
        try {
            for (chunk in chunks) {
                if (isStopped()) return
                val audio = runInference(sess, chunk, rows, speed)
                if (isStopped()) return
                playChunk(audio, chunk, onFocusChar, isStopped)
            }
        } finally {
            isSpeaking = false
        }
    }

    /** One ONNX run for a chunk; returns the waveform (float32, 24 kHz). */
    private fun runInference(
        sess: OrtSession,
        chunk: TextChunk,
        voiceRows: Array<FloatArray>,
        speed: Float,
    ): FloatArray {
        val contentIds = chunk.tokenIds
        val padded = KokoroTokenizer.withPads(contentIds)
        val styleRow = voiceRows[contentIds.size.coerceIn(0, NeuralVoices.KOKORO_VOICE_ROWS - 1)]
        val env = OrtEnvironment.getEnvironment()
        val inputIds = OnnxTensor.createTensor(env, arrayOf(padded))
        val style = OnnxTensor.createTensor(env, arrayOf(styleRow))
        val speedTensor = OnnxTensor.createTensor(env, floatArrayOf(speed.coerceIn(0.5f, 2.0f)))
        try {
            sess.run(mapOf("input_ids" to inputIds, "style" to style, "speed" to speedTensor))
                .use { result ->
                    return flattenFloat(result.get(0).value)
                }
        } catch (e: Exception) {
            throw NeuralSynthesisException("Kokoro 推理失败（${e.message ?: "ONNX 错误"}）", e)
        } finally {
            inputIds.close()
            style.close()
            speedTensor.close()
        }
    }

    /** Play one chunk's audio; maps playback time to char indices. */
    private suspend fun playChunk(
        audio: FloatArray,
        chunk: TextChunk,
        onFocusChar: (Int) -> Unit,
        isStopped: () -> Boolean,
    ) {
        player.playAndAwait(
            audio,
            NeuralVoices.KOKORO_SAMPLE_RATE,
            onFocusFraction = { frac ->
                val charIndex = chunk.startChar +
                    ((chunk.endChar - chunk.startChar) * frac).toInt()
                onFocusChar(charIndex.coerceIn(chunk.startChar, chunk.endChar))
            },
            isStopped = isStopped,
        )
    }

    /**
     * Split [text] into inference-sized chunks. Sentences are phonemized
     * one at a time and accumulated while the token total stays ≤
     * [CHUNK_TOKEN_BUDGET]; a single over-long sentence is split at the
     * token level ([KokoroTokenizer.chunkTokens]) instead of truncated.
     */
    private fun chunkText(text: String): List<TextChunk> {
        val sentences = splitSentences(text)
        val chunks = ArrayList<TextChunk>()
        var pendingIds = ArrayList<Long>()
        var pendingStart = -1
        var pendingEnd = -1
        fun flush() {
            if (pendingIds.isNotEmpty() && pendingStart >= 0) {
                chunks += TextChunk(pendingIds.toList(), pendingStart, pendingEnd)
                pendingIds = ArrayList()
                pendingStart = -1
            }
        }
        for ((sentence, start, end) in sentences) {
            val ipa = phonemizer.phonemize(sentence, ESPEAK_VOICE_EN)
                ?: throw NeuralSynthesisException("英文发音转换失败 · 请重试")
            val misaki = KokoroTokenizer.espeakIpaToMisaki(ipa)
            val ids = KokoroTokenizer.encode(misaki)
            if (ids.isEmpty()) continue
            for (piece in KokoroTokenizer.chunkTokens(ids)) {
                if (pendingIds.size + piece.size > CHUNK_TOKEN_BUDGET) flush()
                if (pendingStart < 0) pendingStart = start
                pendingIds += piece
                pendingEnd = end
            }
        }
        flush()
        return chunks
    }

    /** Split into (sentence, startChar, endChar), keeping punctuation. Shared with [PiperSynthesizer]. */
    private fun splitSentences(text: String): List<Triple<String, Int, Int>> =
        splitSentencesTop(text)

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
        }
    }

    /** One inference unit: token ids + the char span they cover in the source text. */
    private data class TextChunk(
        val tokenIds: List<Long>,
        val startChar: Int,
        val endChar: Int,
    )

    companion object {
        private const val TAG = "KokoroSynthesizer"
        private const val ESPEAK_VOICE_EN = "en-us"

        /** Token budget per ONNX run (510 hard limit; keep margin for safety). */
        private const val CHUNK_TOKEN_BUDGET = 500

        /** Recursively flatten an ONNX output value to a float array. */
        fun flattenFloat(value: Any?): FloatArray {
            return when (value) {
                is FloatArray -> value
                is Array<*> -> {
                    val parts = value.map { flattenFloat(it) }
                    val out = FloatArray(parts.sumOf { it.size })
                    var offset = 0
                    for (part in parts) {
                        part.copyInto(out, offset)
                        offset += part.size
                    }
                    out
                }
                else -> throw NeuralSynthesisException(
                    "Kokoro 输出格式异常（${value?.javaClass?.simpleName ?: "null"}）",
                )
            }
        }
    }
}

/** Failure of a neural synthesis step (load / phonemize / infer / play). */
class NeuralSynthesisException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

/**
 * Split [text] into (sentence, startChar, endChar), keeping the boundary
 * punctuation with its sentence. Shared by both synthesizers.
 */
internal fun splitSentencesTop(text: String): List<Triple<String, Int, Int>> {
    val out = ArrayList<Triple<String, Int, Int>>()
    var start = 0
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        val isBoundary = ch == '.' || ch == '!' || ch == '?' ||
            ch == '。' || ch == '！' || ch == '？' || ch == ';' ||
            ch == '；' || ch == '\n'
        if (isBoundary) {
            val end = i + 1
            val sentence = text.substring(start, end).trim()
            if (sentence.isNotEmpty()) {
                val sOff = text.indexOf(sentence, start)
                out += Triple(sentence, sOff, sOff + sentence.length)
            }
            start = end
            // Skip spaces after the boundary; they belong to no sentence.
            while (start < text.length && text[start].isWhitespace()) start++
            i = start
        } else {
            i++
        }
    }
    if (start < text.length) {
        val sentence = text.substring(start).trim()
        if (sentence.isNotEmpty()) {
            val sOff = text.indexOf(sentence, start)
            out += Triple(sentence, sOff, sOff + sentence.length)
        }
    }
    return out
}
