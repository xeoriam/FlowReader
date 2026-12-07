package com.flowreader.app.tts

import java.util.Locale

/** Language of a paragraph, for voice selection (ARCHITECTURE.md §4.1). */
enum class DetectedLanguage { CHINESE, ENGLISH }

/**
 * Per-paragraph language detection (preview `detectLang`, spec §4.1):
 * count Latin letters vs CJK characters; English if
 * `latinCount > chineseCount × 0.6`, else Chinese.
 * `en-note` paragraphs are always English.
 *
 * Fix (acceptance #3): CJK punctuation (。 、 ， ； ： ？ ！ …) counts as
 * Chinese, so a Chinese paragraph full of Latin brand words / numbers
 * (e.g. "FlowReader") no longer flips to English. Digits and ASCII
 * punctuation stay neutral.
 */
object LanguageDetector {
    fun detect(text: String, isEnglishPassage: Boolean = false): DetectedLanguage {
        if (isEnglishPassage) return DetectedLanguage.ENGLISH
        var latin = 0
        var chinese = 0
        for (ch in text) {
            when {
                ch in 'a'..'z' || ch in 'A'..'Z' -> latin++
                ch in '一'..'\u9fff' || ch in '\u3000'..'\u303f' || ch in '\uff00'..'\uffef' -> chinese++
            }
        }
        return if (latin > chinese * 0.6) DetectedLanguage.ENGLISH else DetectedLanguage.CHINESE
    }

    /**
     * Exact locale tags for the TTS engine: zh-CN for Chinese, en-US for
     * English. `Locale.CHINESE` ("zh" with no country) is deliberately NOT
     * used — some engines resolve it to a voice with no data on the device
     * while zh-CN is available, which used to end in silent speech.
     */
    fun localeFor(language: DetectedLanguage): Locale = when (language) {
        DetectedLanguage.CHINESE -> Locale.forLanguageTag("zh-CN")
        DetectedLanguage.ENGLISH -> Locale.forLanguageTag("en-US")
    }
}
