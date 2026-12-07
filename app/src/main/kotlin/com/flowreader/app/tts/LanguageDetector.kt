package com.flowreader.app.tts

import java.util.Locale

/** Language of a paragraph, for voice selection (ARCHITECTURE.md §4.1). */
enum class DetectedLanguage { CHINESE, ENGLISH }

/**
 * Per-paragraph language detection (preview `detectLang`, spec §4.1):
 * count Latin letters vs CJK characters; English if
 * `latinCount > chineseCount × 0.6`, else Chinese.
 * `en-note` paragraphs are always English.
 */
object LanguageDetector {
    fun detect(text: String, isEnglishPassage: Boolean = false): DetectedLanguage {
        if (isEnglishPassage) return DetectedLanguage.ENGLISH
        var latin = 0
        var chinese = 0
        for (ch in text) {
            when {
                ch in 'a'..'z' || ch in 'A'..'Z' -> latin++
                ch in '一'..'\u9fff' -> chinese++
            }
        }
        return if (latin > chinese * 0.6) DetectedLanguage.ENGLISH else DetectedLanguage.CHINESE
    }

    fun localeFor(language: DetectedLanguage): Locale = when (language) {
        DetectedLanguage.CHINESE -> Locale.CHINESE
        DetectedLanguage.ENGLISH -> Locale.US
    }
}
