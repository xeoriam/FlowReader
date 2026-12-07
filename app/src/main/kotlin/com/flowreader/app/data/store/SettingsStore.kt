package com.flowreader.app.data.store

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import com.flowreader.app.data.local.PreferenceKeys
import com.flowreader.app.data.local.flowReaderDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Sleep-timer modes (ARCHITECTURE.md §4.5). */
enum class SleepMode(val minutes: Int?) {
    OFF(null),
    MIN_15(15),
    MIN_30(30),
    MIN_45(45),
    MIN_60(60),
    CHAPTER_END(null),
}

/** TTS engine selection (spec §4.2). "builtin" is the default selected engine; in v1 narration still uses the system voice (see tts/NeuralVoices.kt). */
enum class TtsEngine { BUILTIN, SYSTEM }

/** TTS language mode (spec §4.1). */
enum class TtsLangMode { AUTO, ZH, EN }

/**
 * Reader font family (spec §6.4; acceptance #9).
 * Mirrors ui.AppState.FontChoice; the stored string is the enum's
 * lowercase name ("system" | "sans" | "serif" | "mono" | "hand").
 * All five are device system faces — nothing is downloaded or bundled.
 * Legacy "rounded" (never persisted in practice — AppState did not write
 * the font before the #9 fix) reads back as SANS.
 */
enum class FontFamilyOption { SYSTEM, SANS, SERIF, MONO, HAND }

/** All user settings as one snapshot (for ViewModels that need several at once). */
data class Settings(
    val language: String = "zh",
    val fontFamily: FontFamilyOption = FontFamilyOption.SERIF,
    val fontSizeSp: Int = 18,
    val flowSpeed: Float = 1.0f,
    val ttsEngine: TtsEngine = TtsEngine.BUILTIN,
    val ttsLangMode: TtsLangMode = TtsLangMode.AUTO,
    val ttsVoiceName: String? = null,
    val kokoroVoiceId: String = "af_heart",
    /** Manual night override; null = no override (auto-switch decides). */
    val nightManual: Boolean? = null,
    val nightAuto: Boolean = false,
    val autoNext: Boolean = false,
    val ambienceVolume: Float = 0.8f,
    val ambienceActiveIds: Set<String> = emptySet(),
    val sleepMode: SleepMode = SleepMode.OFF,
    val sleepEndEpochMs: Long = 0L,
    val lastBookId: String? = null,
    val minimalBallEdge: String = "right",
    val ballHidden: Boolean = false,
    val minimalMode: Boolean = false,
)

/**
 * Typed DataStore repository for every setting in ARCHITECTURE.md §8.4.
 * All reads are [Flow]s with the spec defaults; all writes are suspending.
 */
class SettingsStore(context: Context) {
    private val dataStore = context.applicationContext.flowReaderDataStore

    /**
     * Crash hardening (v1.2): DataStore's `data` flow throws IOException
     * when the preferences file is unreadable/corrupt (e.g. the process
     * was killed mid-write). Every settings flow collected from it would
     * then throw on every collection — a crash loop on launch, with no
     * way for the user to recover. A corrupt file degrades to "all
     * defaults" instead; non-IO errors still propagate.
     */
    private val safeData: Flow<Preferences> =
        dataStore.data.catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    /**
     * A failed settings write (disk full, corrupt file) must never kill
     * the app: the setting is just lost for this session and the failure
     * is logged. Every setter below goes through here.
     */
    private suspend fun safeEdit(transform: (MutablePreferences) -> Unit) {
        runCatching { dataStore.edit(transform) }
            .onFailure { Log.w(TAG, "Settings write failed", it) }
    }

    val language: Flow<String> = safeData.map { it[PreferenceKeys.UI_LANGUAGE] ?: "zh" }
    val fontFamily: Flow<FontFamilyOption> = safeData.map {
        when (it[PreferenceKeys.FONT_FAMILY]) {
            "system" -> FontFamilyOption.SYSTEM
            "sans", "rounded" -> FontFamilyOption.SANS
            "serif" -> FontFamilyOption.SERIF
            "mono" -> FontFamilyOption.MONO
            "hand" -> FontFamilyOption.HAND
            else -> FontFamilyOption.SERIF
        }
    }
    val fontSizeSp: Flow<Int> = safeData.map {
        (it[PreferenceKeys.FONT_SIZE_SP] ?: 18).coerceIn(16, 24)
    }
    val flowSpeed: Flow<Float> = safeData.map {
        (it[PreferenceKeys.FLOW_SPEED] ?: 1.0f).coerceIn(0.5f, 3.0f)
    }
    val ttsEngine: Flow<TtsEngine> = safeData.map {
        if (it[PreferenceKeys.TTS_ENGINE] == "system") TtsEngine.SYSTEM else TtsEngine.BUILTIN
    }
    val ttsLangMode: Flow<TtsLangMode> = safeData.map {
        when (it[PreferenceKeys.TTS_LANG_MODE]) {
            "zh" -> TtsLangMode.ZH
            "en" -> TtsLangMode.EN
            else -> TtsLangMode.AUTO
        }
    }
    val ttsVoiceName: Flow<String?> = safeData.map { it[PreferenceKeys.TTS_VOICE_NAME] }
    val kokoroVoiceId: Flow<String> = safeData.map { it[PreferenceKeys.KOKORO_VOICE_ID] ?: "af_heart" }
    val nightManual: Flow<Boolean?> = safeData.map { it[PreferenceKeys.NIGHT_MANUAL] }
    val nightAuto: Flow<Boolean> = safeData.map { it[PreferenceKeys.NIGHT_AUTO] ?: false }
    val autoNext: Flow<Boolean> = safeData.map { it[PreferenceKeys.AUTO_NEXT] ?: false }
    val ambienceVolume: Flow<Float> = safeData.map {
        (it[PreferenceKeys.AMBIENCE_VOLUME] ?: 0.8f).coerceIn(0f, 1f)
    }
    val ambienceActiveIds: Flow<Set<String>> = safeData.map {
        it[PreferenceKeys.AMBIENCE_ACTIVE_IDS].orEmpty()
    }
    val sleepMode: Flow<SleepMode> = safeData.map {
        runCatching { SleepMode.valueOf(it[PreferenceKeys.SLEEP_MODE] ?: "OFF") }.getOrDefault(SleepMode.OFF)
    }
    val sleepEndEpochMs: Flow<Long> = safeData.map { it[PreferenceKeys.SLEEP_END_EPOCH_MS] ?: 0L }
    val lastBookId: Flow<String?> = safeData.map { it[PreferenceKeys.LAST_BOOK_ID] }
    val minimalBallEdge: Flow<String> = safeData.map { it[PreferenceKeys.MINIMAL_BALL_EDGE] ?: "right" }
    val ballHidden: Flow<Boolean> = safeData.map { it[PreferenceKeys.BALL_HIDDEN] ?: false }
    val minimalMode: Flow<Boolean> = safeData.map { it[PreferenceKeys.MINIMAL_MODE] ?: false }

    val settings: Flow<Settings> = combine(
        language, fontFamily, fontSizeSp, flowSpeed, ttsEngine, ttsLangMode,
        ttsVoiceName, kokoroVoiceId, nightManual, nightAuto, autoNext,
        ambienceVolume, ambienceActiveIds, sleepMode, sleepEndEpochMs,
        lastBookId, minimalBallEdge, ballHidden, minimalMode,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        Settings(
            language = values[0] as String,
            fontFamily = values[1] as FontFamilyOption,
            fontSizeSp = values[2] as Int,
            flowSpeed = values[3] as Float,
            ttsEngine = values[4] as TtsEngine,
            ttsLangMode = values[5] as TtsLangMode,
            ttsVoiceName = values[6] as String?,
            kokoroVoiceId = values[7] as String,
            nightManual = values[8] as Boolean?,
            nightAuto = values[9] as Boolean,
            autoNext = values[10] as Boolean,
            ambienceVolume = values[11] as Float,
            ambienceActiveIds = values[12] as Set<String>,
            sleepMode = values[13] as SleepMode,
            sleepEndEpochMs = values[14] as Long,
            lastBookId = values[15] as String?,
            minimalBallEdge = values[16] as String,
            ballHidden = values[17] as Boolean,
            minimalMode = values[18] as Boolean,
        )
    }

    suspend fun setLanguage(language: String) {
        safeEdit { it[PreferenceKeys.UI_LANGUAGE] = if (language == "en") "en" else "zh" }
    }

    suspend fun setFontFamily(family: FontFamilyOption) {
        safeEdit { it[PreferenceKeys.FONT_FAMILY] = family.name.lowercase() }
    }

    suspend fun setFontSizeSp(sizeSp: Int) {
        safeEdit { it[PreferenceKeys.FONT_SIZE_SP] = sizeSp.coerceIn(16, 24) }
    }

    suspend fun setFlowSpeed(speed: Float) {
        safeEdit { it[PreferenceKeys.FLOW_SPEED] = speed.coerceIn(0.5f, 3.0f) }
    }

    suspend fun setTtsEngine(engine: TtsEngine) {
        safeEdit { it[PreferenceKeys.TTS_ENGINE] = engine.name.lowercase() }
    }

    suspend fun setTtsLangMode(mode: TtsLangMode) {
        safeEdit { it[PreferenceKeys.TTS_LANG_MODE] = mode.name.lowercase() }
    }

    suspend fun setTtsVoiceName(voiceName: String?) {
        safeEdit {
            if (voiceName == null) it.remove(PreferenceKeys.TTS_VOICE_NAME)
            else it[PreferenceKeys.TTS_VOICE_NAME] = voiceName
        }
    }

    suspend fun setKokoroVoiceId(voiceId: String) {
        safeEdit { it[PreferenceKeys.KOKORO_VOICE_ID] = voiceId }
    }

    /** Manual night override; null clears it (auto-switch decides, spec §6.3). */
    suspend fun setNightManual(manual: Boolean?) {
        safeEdit {
            if (manual == null) it.remove(PreferenceKeys.NIGHT_MANUAL)
            else it[PreferenceKeys.NIGHT_MANUAL] = manual
        }
    }

    suspend fun setNightAuto(auto: Boolean) {
        safeEdit { it[PreferenceKeys.NIGHT_AUTO] = auto }
    }

    suspend fun setAutoNext(autoNext: Boolean) {
        safeEdit { it[PreferenceKeys.AUTO_NEXT] = autoNext }
    }

    suspend fun setAmbienceVolume(volume: Float) {
        safeEdit { it[PreferenceKeys.AMBIENCE_VOLUME] = volume.coerceIn(0f, 1f) }
    }

    suspend fun setAmbienceActiveIds(ids: Set<String>) {
        safeEdit { it[PreferenceKeys.AMBIENCE_ACTIVE_IDS] = ids }
    }

    suspend fun setSleep(mode: SleepMode, endEpochMs: Long = 0L) {
        safeEdit {
            it[PreferenceKeys.SLEEP_MODE] = mode.name
            it[PreferenceKeys.SLEEP_END_EPOCH_MS] = endEpochMs
        }
    }

    suspend fun setLastBookId(bookId: String?) {
        safeEdit {
            if (bookId == null) it.remove(PreferenceKeys.LAST_BOOK_ID)
            else it[PreferenceKeys.LAST_BOOK_ID] = bookId
        }
    }

    suspend fun setMinimalBallEdge(edge: String) {
        safeEdit { it[PreferenceKeys.MINIMAL_BALL_EDGE] = if (edge == "left") "left" else "right" }
    }

    suspend fun setBallHidden(hidden: Boolean) {
        safeEdit { it[PreferenceKeys.BALL_HIDDEN] = hidden }
    }

    suspend fun setMinimalMode(minimal: Boolean) {
        safeEdit { it[PreferenceKeys.MINIMAL_MODE] = minimal }
    }

    companion object {
        private const val TAG = "SettingsStore"

        /**
         * Night-mode resolution (spec §6.3): manual override always wins;
         * with auto-switch on, night is active 22:00–07:00 local time;
         * otherwise day. Re-evaluate every 60 s while the app is open.
         */
        fun isNightActive(hourOfDay: Int, manual: Boolean?, auto: Boolean): Boolean {
            manual?.let { return it }
            if (!auto) return false
            return hourOfDay >= 22 || hourOfDay < 7
        }
    }
}
