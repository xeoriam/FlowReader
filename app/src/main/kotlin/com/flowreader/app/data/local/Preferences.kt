package com.flowreader.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore

/**
 * DataStore Preferences for user settings (ARCHITECTURE.md §8.4).
 *
 * Key names follow the spec §8.4 exactly. Two scaffold keys changed to match
 * the spec (the app is unreleased, so no shipped data exists to migrate):
 * - `language` → [PreferenceKeys.UI_LANGUAGE] ("ui_language")
 * - single-track `ambience` is superseded by [PreferenceKeys.AMBIENCE_ACTIVE_IDS]
 *   (multi-track mixing); the old [PreferenceKeys.AMBIENCE] constant is kept
 *   defined but unused so nothing that referenced it breaks at compile time.
 *
 * Night mode is two keys: [PreferenceKeys.NIGHT_MANUAL] is nullable
 * (absent = no manual override) and [PreferenceKeys.NIGHT_AUTO] is the
 * 22:00–07:00 auto-switch. Manual always wins (spec §6.3).
 * Sleep timer is [PreferenceKeys.SLEEP_MODE] + [PreferenceKeys.SLEEP_END_EPOCH_MS]
 * so a timed sleep can be resumed after rotation / process death (spec A7).
 */
private const val DATASTORE_NAME = "flowreader_preferences"

val Context.flowReaderDataStore: DataStore<Preferences> by preferencesDataStore(
    name = DATASTORE_NAME,
)

object PreferenceKeys {
    /** "zh" or "en"; default "zh". Spec key: "ui_language". */
    val UI_LANGUAGE = stringPreferencesKey("ui_language")

    /** Kept for source compatibility with the scaffold; use [UI_LANGUAGE]. */
    @Deprecated("Use UI_LANGUAGE (spec §8.4 key \"ui_language\")")
    val LANGUAGE = stringPreferencesKey("language")

    /** Night / eye-care mode (warm paper) — manual override, null = none. */
    val NIGHT_MANUAL = booleanPreferencesKey("night_manual")

    /** 22:00–07:00 auto-switch for night mode; default false. */
    val NIGHT_AUTO = booleanPreferencesKey("night_auto")

    /** Kept for source compatibility with the scaffold; night state is now [NIGHT_MANUAL]/[NIGHT_AUTO]. */
    @Deprecated("Use NIGHT_MANUAL / NIGHT_AUTO (spec §6.3)")
    val NIGHT_MODE = booleanPreferencesKey("night_mode")

    /** Ambience track ids currently playing, e.g. {"rain","forest"}; empty = off. */
    val AMBIENCE_ACTIVE_IDS = stringSetPreferencesKey("ambience_active_ids")

    /** Master ambience volume 0–1; default 0.8. */
    val AMBIENCE_VOLUME = floatPreferencesKey("ambience_volume")

    /** Ambience track name, e.g. "rain"; empty = off. Superseded by [AMBIENCE_ACTIVE_IDS]. */
    @Deprecated("Use AMBIENCE_ACTIVE_IDS (multi-track mixing, spec §5.1)")
    val AMBIENCE = stringPreferencesKey("ambience")

    /** Reader font: "serif" | "sans" | "hand" | "rounded"; default "serif". */
    val FONT_FAMILY = stringPreferencesKey("font_family")

    /** Reader font size in sp; default 18 (range 16–24). */
    val FONT_SIZE_SP = intPreferencesKey("font_size_sp")

    /** Flow speed 0.5–3.0 step 0.5; default 1.0. */
    val FLOW_SPEED = floatPreferencesKey("flow_speed")

    /** TTS engine: "builtin" | "system"; default "builtin" (spec §4.2). */
    val TTS_ENGINE = stringPreferencesKey("tts_engine")

    /** TTS language mode: "auto" | "zh" | "en"; default "auto". */
    val TTS_LANG_MODE = stringPreferencesKey("tts_lang_mode")

    /** Chosen system voice name; absent = auto (match by paragraph language). */
    val TTS_VOICE_NAME = stringPreferencesKey("tts_voice_name")

    /** Kokoro voice id (phase 2); default "af_heart". */
    val KOKORO_VOICE_ID = stringPreferencesKey("kokoro_voice_id")

    /** Auto-advance to the next chapter 3 s after chapter end; default false. */
    val AUTO_NEXT = booleanPreferencesKey("auto_next")

    /** Sleep mode name: OFF | MIN_15 | MIN_30 | MIN_45 | MIN_60 | CHAPTER_END. */
    val SLEEP_MODE = stringPreferencesKey("sleep_mode")

    /** Epoch millis when a timed sleep fires; 0 = none. */
    val SLEEP_END_EPOCH_MS = longPreferencesKey("sleep_end_epoch_ms")

    /** Id of the active book ("sample" or an imported book id); null = default. */
    val LAST_BOOK_ID = stringPreferencesKey("last_book_id")

    /** Minimal-mode floating-ball edge: "left" | "right"; default "right". */
    val MINIMAL_BALL_EDGE = stringPreferencesKey("minimal_ball_edge")

    /** Minimal-mode floating ball hidden (edge tab shown instead); default false. */
    val BALL_HIDDEN = booleanPreferencesKey("ball_hidden")

    /** Minimal mode preference (open the Reader in minimal mode); default false. */
    val MINIMAL_MODE = booleanPreferencesKey("minimal_mode")
}
