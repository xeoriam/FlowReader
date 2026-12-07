/* JNI bridge: espeak-ng text -> IPA phonemes for the neural voices.
 *
 * Kotlin side: com.flowreader.app.tts.EspeakNgPhonemizer
 *   private external fun nativeInit(dataPath: String): Boolean
 *   private external fun nativePhonemize(text: String, voice: String): String?
 * JNI names must match those declarations exactly:
 *   Java_com_flowreader_app_tts_EspeakNgPhonemizer_nativeInit
 *   Java_com_flowreader_app_tts_EspeakNgPhonemizer_nativePhonemize
 *
 * Flags (verified against espeak-ng 1.52.0 speak_lib.h and the reference
 * frontends):
 * - textmode espeakCHARS_UTF8: Kotlin strings arrive as UTF-8 bytes.
 * - phonememode espeakPHONEMES_IPA | espeakPHONEMES_TIE | (0x0361 << 8):
 *   IPA output, with U+0361 (combining double inverted breve) as the tie
 *   bar inside multi-letter phonemes -- the same call the espeak-ng CLI
 *   makes for `--ipa=2`, and the same shape Piper's phonemizer and
 *   kokoroxide's espeak frontend produce. KokoroTokenizer turns the tie
 *   bar into `^`; Piper drops it (its phoneme map is per-character).
 * - There is NO espeakPHONEMES_SHOW_STRESS macro in 1.52.0 (the
 *   Phonemizer.kt header named it from an older API sketch): stress
 *   marks U+02C8 (primary) / U+02CC (secondary) are emitted by
 *   GetTranslatedPhonemeString() whenever IPA mode is on, so nothing
 *   extra is needed to get them.
 * - espeak_TextToPhonemes returns one clause per call (up to a sentence
 *   end, comma, semicolon or colon); loop until the text pointer is NULL
 *   or empty and join the clauses with a single space.
 *
 * Safety notes:
 * - espeak_Initialize is called with espeakINITIALIZE_DONT_EXIT: without
 *   it a failed init (missing/corrupt data) would call exit(1) and kill
 *   the app process. Here a failed init must only report false so the
 *   Kotlin side can fall back to the system voice.
 * - espeak-ng keeps global translator/phoneme state, so every call is
 *   serialised with a mutex; the Kotlin side only ever speaks one
 *   utterance at a time, but trials and narration must not interleave.
 * - The data path: espeak_ng_InitializePath() accepts either the
 *   directory CONTAINING espeak-ng-data or the espeak-ng-data directory
 *   itself (speech.c check_data_path, allow_directory=1). The Kotlin
 *   side passes the data directory itself; pass it straight through.
 */

#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <android/log.h>

#include <espeak-ng/speak_lib.h>

#define LOG_TAG "EspeakNgPhonemizer"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

/* IPA + tie bar U+0361 (see header comment). */
#define PHONEME_MODE \
    (espeakPHONEMES_IPA | espeakPHONEMES_TIE | (0x0361 << 8))

static pthread_mutex_t g_espeak_lock = PTHREAD_MUTEX_INITIALIZER;
static int g_initialized = 0;

/* True when the directory looks like usable espeak-ng-data. Checked
 * before calling espeak_Initialize so a missing download/asset unpack
 * fails cleanly instead of exercising the library's fallback paths. */
static int data_dir_usable(const char *data_path)
{
    char buf[4096];
    if (data_path == NULL || data_path[0] == '\0')
        return 0;
    /* phontab is written by --compile-phonemes and read first by
     * LoadPhData(); if it is missing the data set is unusable. */
    if (snprintf(buf, sizeof(buf), "%s/phontab", data_path) < 0)
        return 0;
    if (access(buf, R_OK) == 0)
        return 1;
    /* Also accept the parent-of-espeak-ng-data form, for callers that
     * pass that instead. */
    if (snprintf(buf, sizeof(buf), "%s/espeak-ng-data/phontab", data_path) < 0)
        return 0;
    return access(buf, R_OK) == 0;
}

/*
 * Class:     com_flowreader_app_tts_EspeakNgPhonemizer
 * Method:    nativeInit
 * Signature: (Ljava/lang/String;)Z
 */
JNIEXPORT jboolean JNICALL
Java_com_flowreader_app_tts_EspeakNgPhonemizer_nativeInit(
        JNIEnv *env, jobject thiz, jstring dataPath)
{
    (void)thiz;
    pthread_mutex_lock(&g_espeak_lock);
    jboolean ok = JNI_FALSE;

    if (g_initialized) {
        /* Already initialised (the phonemizer is a singleton per
         * process); re-init would reload the phoneme tables. */
        ok = JNI_TRUE;
        goto done;
    }

    const char *path = (*env)->GetStringUTFChars(env, dataPath, NULL);
    if (path == NULL) {
        LOGE("nativeInit: out of memory reading dataPath");
        goto done;
    }

    if (!data_dir_usable(path)) {
        LOGE("nativeInit: espeak-ng-data not usable at %s", path);
        (*env)->ReleaseStringUTFChars(env, dataPath, path);
        goto done;
    }

    /* DONT_EXIT: a failed init must return an error, never kill the
     * app process (stock espeak_Initialize calls exit(1) otherwise). */
    int sample_rate = espeak_Initialize(
            AUDIO_OUTPUT_SYNCHRONOUS, 0, path, espeakINITIALIZE_DONT_EXIT);
    if (sample_rate <= 0) {
        LOGE("nativeInit: espeak_Initialize failed for %s", path);
        (*env)->ReleaseStringUTFChars(env, dataPath, path);
        goto done;
    }

    /* Positive check that the data really loaded: setting a voice
     * requires the phoneme tables and dictionaries. Safe to call even
     * if init partially failed (LoadVoice returns NULL early when the
     * voice file cannot be opened). The per-call voice is (re-)set in
     * nativePhonemize, so this does not pin a voice. */
    if (espeak_SetVoiceByName("en-us") != EE_OK) {
        LOGE("nativeInit: espeak_SetVoiceByName(en-us) failed; "
             "espeak-ng-data at %s is incomplete", path);
        (*env)->ReleaseStringUTFChars(env, dataPath, path);
        goto done;
    }

    g_initialized = 1;
    ok = JNI_TRUE;
    LOGI("nativeInit: espeak-ng 1.52.0 ready (sample rate %d, data %s)",
         sample_rate, path);
    (*env)->ReleaseStringUTFChars(env, dataPath, path);

done:
    pthread_mutex_unlock(&g_espeak_lock);
    return ok;
}

/*
 * Class:     com_flowreader_app_tts_EspeakNgPhonemizer
 * Method:    nativePhonemize
 * Signature: (Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
 */
JNIEXPORT jstring JNICALL
Java_com_flowreader_app_tts_EspeakNgPhonemizer_nativePhonemize(
        JNIEnv *env, jobject thiz, jstring text, jstring voice)
{
    (void)thiz;
    pthread_mutex_lock(&g_espeak_lock);
    jstring result = NULL;

    if (!g_initialized) {
        LOGE("nativePhonemize: called before nativeInit succeeded");
        goto done;
    }

    const char *c_text = (*env)->GetStringUTFChars(env, text, NULL);
    const char *c_voice = (*env)->GetStringUTFChars(env, voice, NULL);
    if (c_text == NULL || c_voice == NULL) {
        LOGE("nativePhonemize: out of memory reading arguments");
        if (c_text != NULL)
            (*env)->ReleaseStringUTFChars(env, text, c_text);
        if (c_voice != NULL)
            (*env)->ReleaseStringUTFChars(env, voice, c_voice);
        goto done;
    }

    if (espeak_SetVoiceByName(c_voice) != EE_OK) {
        LOGE("nativePhonemize: unknown espeak voice '%s'", c_voice);
        (*env)->ReleaseStringUTFChars(env, text, c_text);
        (*env)->ReleaseStringUTFChars(env, voice, c_voice);
        goto done;
    }

    /* Growable output buffer. espeak_TextToPhonemes returns a pointer
     * to the library's internal (reused) buffer, so every clause is
     * copied out before the next call. */
    size_t cap = 256, len = 0;
    char *out = (char *)malloc(cap);
    if (out == NULL) {
        LOGE("nativePhonemize: out of memory");
        (*env)->ReleaseStringUTFChars(env, text, c_text);
        (*env)->ReleaseStringUTFChars(env, voice, c_voice);
        goto done;
    }
    out[0] = '\0';

    const char *p = c_text;
    while (p != NULL && *p != '\0') {
        const char *prev_p = p;
        const char *chunk = espeak_TextToPhonemes(
                (const void **)&p, espeakCHARS_UTF8, PHONEME_MODE);
        if (chunk == NULL) {
            LOGE("nativePhonemize: espeak_TextToPhonemes failed for voice '%s'",
                 c_voice);
            free(out);
            out = NULL;
            break;
        }
        size_t clen = strlen(chunk);
        if (clen == 0 && p == prev_p) {
            /* No progress: avoid looping forever on punctuation-only
             * input the decoder cannot advance past. */
            break;
        }
        /* Join consecutive clauses with one space when neither side
         * already has one, so words never merge across a clause
         * boundary ("Hello, world" -> "h@l'oU w'3:ld", not
         * "h@l'oUw'3:ld"). */
        int need_space = (len > 0 && clen > 0 &&
                          out[len - 1] != ' ' && chunk[0] != ' ');
        if (len + clen + (size_t)need_space + 1 > cap) {
            size_t ncap = (len + clen + (size_t)need_space + 1) * 2;
            char *n = (char *)realloc(out, ncap);
            if (n == NULL) {
                LOGE("nativePhonemize: out of memory growing output");
                free(out);
                out = NULL;
                break;
            }
            out = n;
            cap = ncap;
        }
        if (need_space)
            out[len++] = ' ';
        memcpy(out + len, chunk, clen + 1);
        len += clen;
    }

    (*env)->ReleaseStringUTFChars(env, text, c_text);
    (*env)->ReleaseStringUTFChars(env, voice, c_voice);

    if (out != NULL) {
        result = (*env)->NewStringUTF(env, out);
        if (result == NULL)
            LOGE("nativePhonemize: NewStringUTF failed");
        free(out);
    }

done:
    pthread_mutex_unlock(&g_espeak_lock);
    return result;
}
