package com.flowreader.app.tts

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream

/**
 * Grapheme-to-phoneme (G2P) frontend for the neural voices.
 *
 * Both neural models read *phonemes*, not text:
 * - Kokoro (English): text → espeak-ng IPA (`en-us`) → Misaki phonemes
 *   (see [KokoroTokenizer]) → token ids.
 * - Piper (Chinese): text → espeak-ng IPA (`cmn`) → token ids from the
 *   model's `.onnx.json` phoneme map (see [PiperSynthesizer]).
 *
 * There is no pure-Kotlin/JVM G2P that produces espeak-ng IPA: the
 * reference implementations (misaki, kokoro-js, Piper itself) all call
 * the espeak-ng C library. So this interface is a thin JNI boundary over
 * that library, and [EspeakNgPhonemizer] is the only implementation.
 *
 * ## Status (2026-12-07): bundled, espeak-ng 1.52.0
 * `libespeak-ng.so` is built per ABI (arm64-v8a, armeabi-v7a, x86,
 * x86_64) from the vendored sources in `app/src/main/cpp/` and shipped
 * in `app/src/main/jniLibs/`; the language data (`espeak-ng-data`:
 * phoneme tables + `en`/`cmn` dictionaries and voices, ~2.4 MB) is
 * shipped as assets and unpacked to [EspeakNgPhonemizer]'s data dir on
 * first use. When the library loads and init succeeds,
 * [EspeakNgPhonemizer.isAvailable] is true and the neural engines can
 * use it; if any piece is missing it reports unavailable and the caller
 * falls back to the system voice with an honest diagnostic (see
 * [NeuralTtsEngine]). Nothing here fakes phonemes: feeding raw letters
 * as "phonemes" would produce gibberish, not speech.
 *
 * ## Native contract (what the JNI side in app/src/main/cpp/ does)
 * 1. `nativeInit(dataPath)` — `espeak_Initialize(AUDIO_OUTPUT_SYNCHRONOUS,
 *    0, dataPath, espeakINITIALIZE_DONT_EXIT)` once. `DONT_EXIT` is
 *    essential: without it a failed init calls `exit(1)` and kills the
 *    app process; here a failure must only report false. The `path`
 *    argument accepts either the directory *containing* `espeak-ng-data`
 *    or the `espeak-ng-data` directory itself (espeak-ng checks both),
 *    so the data dir is passed straight through. Init is verified with
 *    `espeak_SetVoiceByName("en-us")` before reporting success.
 * 2. `nativePhonemize(text, voice)` — sets the voice, then calls
 *    `espeak_TextToPhonemes` in a loop (it returns one clause per call)
 *    with `espeakCHARS_UTF8` and phoneme mode
 *    `espeakPHONEMES_IPA | espeakPHONEMES_TIE | (0x0361 << 8)` — IPA
 *    with U+0361 (combining double inverted breve) as the tie bar, the
 *    same call the espeak-ng CLI makes for `--ipa=2` and the same shape
 *    Piper's phonemizer and kokoroxide's espeak frontend produce.
 *    Two corrections to the earlier sketch of this contract: there is
 *    no `espeakPHONEMES_SHOW_STRESS` macro in espeak-ng 1.52.0 — stress
 *    marks (U+02C8 primary, U+02CC secondary) are emitted automatically
 *    whenever IPA mode is on — and the tie character must be carried in
 *    bits 8-23 of the mode, it is not implied by the TIE flag alone.
 *    (Note for future debugging: the CLI's `--ipa` goes through the
 *    full synthesis path and can render tone sandhi differently from
 *    the library call — e.g. `niɜ` vs `ni2` for 你好 — but the library
 *    call is what Piper and Kokoro were trained on, so it is the
 *    reference here, not the CLI.)
 */
interface Phonemizer {
    /** True when the native G2P library loaded and initialised. */
    val isAvailable: Boolean

    /** Why [isAvailable] is false (user-facing, Chinese-first), or null when available. */
    val unavailableReason: String?

    /**
     * Convert [text] to an IPA phoneme string using the espeak-ng voice
     * [espeakVoice] (`"en-us"` for Kokoro, `"cmn"` for Piper).
     * Returns null on failure (and logs the reason).
     */
    fun phonemize(text: String, espeakVoice: String): String?
}

/**
 * espeak-ng via JNI. Loads `libespeak-ng.so` lazily; when the library is
 * absent or the data is missing, every call reports unavailable instead
 * of crashing — the neural engine treats that as "fall back to system
 * voice".
 *
 * The language data is shipped as `assets/espeak-ng-data/` (see
 * `app/src/main/cpp/README.md`) and unpacked to [dataDir] on first use,
 * because espeak-ng can only read its data from a real directory, not
 * from the APK's asset store. The unpack needs a [Context] for the
 * assets; this class is constructed with only a [File], so the
 * Application is obtained reflectively
 * (`ActivityThread.currentApplication()`). That is best-effort: if the
 * lookup fails, unpacking is skipped and init fails cleanly, exactly as
 * before the data was bundled — the fix then is to pass a Context in
 * from [NeuralTtsEngine] instead of relying on the lookup.
 */
class EspeakNgPhonemizer(
    /** Directory holding `espeak-ng-data` (voices, dicts). */
    private val dataDir: java.io.File,
) : Phonemizer {

    override val isAvailable: Boolean
        get() = nativeReady

    override val unavailableReason: String?
        get() = if (nativeReady) {
            null
        } else {
            "神经语音发音前端不可用（espeak-ng 初始化失败）· 试听与朗读暂用系统语音"
        }

    @Volatile
    private var nativeReady: Boolean = false

    init {
        nativeReady = runCatching {
            ensureDataUnpacked()
            System.loadLibrary("espeak-ng")
            nativeInit(dataDir.absolutePath)
        }.onFailure {
            Log.w(TAG, "libespeak-ng.so not available: ${it.message}")
        }.getOrDefault(false)
        if (!nativeReady) {
            Log.i(TAG, "espeak-ng phonemizer unavailable — neural speech falls back to system voice")
        }
    }

    override fun phonemize(text: String, espeakVoice: String): String? {
        if (!nativeReady) return null
        return runCatching { nativePhonemize(text, espeakVoice) }
            .onFailure { Log.e(TAG, "espeak phonemize failed", it) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    private external fun nativeInit(dataPath: String): Boolean
    private external fun nativePhonemize(text: String, voice: String): String?

    companion object {
        private const val TAG = "EspeakNgPhonemizer"

        /**
         * The files shipped under `assets/espeak-ng-data/` (relative
         * paths). Keep in sync with `app/src/main/assets/espeak-ng-data/`
         * — the unpacker copies exactly this set. Base phoneme data
         * (compiled from espeak-ng 1.52.0) + English + Mandarin only;
         * every other language was left out to keep the APK small.
         */
        private val ASSET_FILES: List<String> = listOf(
            "phontab",
            "phonindex",
            "phondata",
            "phondata-manifest",
            "intonations",
            "en_dict",
            "cmn_dict",
            "lang/gmw/en",
            "lang/gmw/en-US",
            "lang/sit/cmn",
        )
    }

    /**
     * Copy `assets/espeak-ng-data/` to [dataDir] unless it is already
     * there. Returns true when the data is usable afterwards. Best
     * effort: any failure is logged and false is returned, so the
     * caller still gets a clean "unavailable" instead of a crash.
     * Each file is written to a `.tmp` sibling and renamed, so a
     * killed copy can never leave a half-written file under its final
     * name; a later launch retries the missing files.
     */
    private fun ensureDataUnpacked(): Boolean {
        if (isDataPresent()) return true
        val context = applicationContext() ?: run {
            Log.w(TAG, "no Application context — cannot unpack espeak-ng-data assets")
            return false
        }
        return runCatching {
            dataDir.mkdirs()
            val assets = context.assets
            for (relative in ASSET_FILES) {
                val target = File(dataDir, relative)
                if (target.exists() && target.length() > 0) continue
                target.parentFile?.mkdirs()
                val tmp = File(dataDir, "$relative.tmp")
                assets.open("espeak-ng-data/$relative").use { input ->
                    FileOutputStream(tmp).use { output ->
                        input.copyTo(output)
                    }
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
            val ok = isDataPresent()
            if (ok) {
                Log.i(TAG, "espeak-ng-data unpacked to ${dataDir.absolutePath}")
            } else {
                Log.w(TAG, "espeak-ng-data unpack incomplete in ${dataDir.absolutePath}")
            }
            ok
        }.onFailure {
            Log.w(TAG, "unpacking espeak-ng-data assets failed: ${it.message}")
        }.getOrDefault(false)
    }

    /** True when the files the native init needs are on disk. */
    private fun isDataPresent(): Boolean {
        return File(dataDir, "phontab").let { it.exists() && it.length() > 0 } &&
            File(dataDir, "en_dict").let { it.exists() && it.length() > 0 } &&
            File(dataDir, "cmn_dict").let { it.exists() && it.length() > 0 }
    }

    /** The Application, without a Context being passed in. See class doc. */
    private fun applicationContext(): Context? = runCatching {
        val activityThread = Class.forName("android.app.ActivityThread")
        val app = activityThread.getMethod("currentApplication").invoke(null) as? Context
        app?.applicationContext
    }.onFailure {
        Log.w(TAG, "ActivityThread.currentApplication() unavailable: ${it.message}")
    }.getOrNull()
}
