package com.flowreader.app.tts

/**
 * Kokoro-82M tokenizer (text → phoneme token ids).
 *
 * The model does not read text. Its input is a sequence of phoneme ids
 * from the vocab in `tokenizer.json` of `onnx-community/Kokoro-82M-v1.0-ONNX`
 * (fetched 2026-12-07; the vocab is reproduced here verbatim because the
 * downloader does not fetch `tokenizer.json` — it is 3.5 KB of static
 * data, and embedding it avoids a second download). The post-processor
 * wraps the sequence with the `$` pad token (id 0) at both ends, exactly
 * as the reference Python does (`tokens = [[0, *tokens, 0]]`).
 *
 * Pipeline (reference: hexgrad/Kokoro-82M README + kokoroxide):
 * 1. espeak-ng IPA (`en-us`, with stress + tie markers) — [Phonemizer].
 * 2. [espeakIpaToMisaki]: espeak IPA → Misaki phonemes (the exact
 *    replacement table from kokoroxide `src/espeak/ipa_tokenizer.rs`,
 *    longest match first).
 * 3. [encode]: one vocab id per phoneme character; characters with no
 *    vocab entry are dropped (the same effect as the tokenizer's
 *    `Replace` normalizer, which strips anything outside the vocab).
 *
 * Limits (from the model card / Python example): at most 510 content
 * tokens; with the two pads the input is at most 512 long.
 */
object KokoroTokenizer {
    /** Maximum content tokens per inference (512 context − 2 pads). */
    const val MAX_CONTENT_TOKENS: Int = 510

    /** Pad / BOS / EOS token id (`$`). */
    const val PAD_ID: Long = 0L

    /**
     * Phoneme → token id, verbatim from `tokenizer.json`
     * (`onnx-community/Kokoro-82M-v1.0-ONNX`, commit 1939ad2).
     * Non-ASCII entries are written as `\u` escapes so the mapping is
     * exact regardless of editor encoding.
     */
    private val VOCAB: Map<Char, Long> = mapOf(
        '$' to 0L, ';' to 1L, ':' to 2L, ',' to 3L, '.' to 4L, '!' to 5L,
        '?' to 6L, '—' to 9L, '…' to 10L, '"' to 11L, '(' to 12L,
        ')' to 13L, '“' to 14L, '”' to 15L, ' ' to 16L,
        '\u0303' to 17L, '\u02a3' to 18L, '\u02a5' to 19L,
        '\u02a6' to 20L, '\u02a8' to 21L, '\u1d5d' to 22L,
        '\uab67' to 23L, 'A' to 24L, 'I' to 25L, 'O' to 31L, 'Q' to 33L,
        'S' to 35L, 'T' to 36L, 'W' to 39L, 'Y' to 41L, '\u1d4a' to 42L,
        'a' to 43L, 'b' to 44L, 'c' to 45L, 'd' to 46L, 'e' to 47L,
        'f' to 48L, 'h' to 50L, 'i' to 51L, 'j' to 52L, 'k' to 53L,
        'l' to 54L, 'm' to 55L, 'n' to 56L, 'o' to 57L, 'p' to 58L,
        'q' to 59L, 'r' to 60L, 's' to 61L, 't' to 62L, 'u' to 63L,
        'v' to 64L, 'w' to 65L, 'x' to 66L, 'y' to 67L, 'z' to 68L,
        '\u0251' to 69L, '\u0250' to 70L, '\u0252' to 71L,
        '\u00e6' to 72L, '\u03b2' to 75L, '\u0254' to 76L,
        '\u0255' to 77L, '\u00e7' to 78L, '\u0256' to 80L,
        '\u00f0' to 81L, '\u02a4' to 82L, '\u0259' to 83L,
        '\u025a' to 85L, '\u025b' to 86L, '\u025c' to 87L,
        '\u025f' to 90L, '\u0261' to 92L, '\u0265' to 99L,
        '\u0268' to 101L, '\u026a' to 102L, '\u029d' to 103L,
        '\u026f' to 110L, '\u0270' to 111L, '\u014b' to 112L,
        '\u0273' to 113L, '\u0272' to 114L, '\u0274' to 115L,
        '\u00f8' to 116L, '\u0278' to 118L, '\u03b8' to 119L,
        '\u0153' to 120L, '\u0279' to 123L, '\u027e' to 125L,
        '\u027b' to 126L, '\u0281' to 128L, '\u027d' to 129L,
        '\u0282' to 130L, '\u0283' to 131L, '\u0288' to 132L,
        '\u02a7' to 133L, '\u028a' to 135L, '\u028b' to 136L,
        '\u028c' to 138L, '\u0263' to 139L, '\u0264' to 140L,
        '\u03c7' to 142L, '\u028e' to 143L, '\u0292' to 147L,
        '\u0294' to 148L, '\u02c8' to 156L, '\u02cc' to 157L,
        '\u02d0' to 158L, '\u02b0' to 162L, '\u02b2' to 164L,
        '\u2193' to 169L, '\u2192' to 171L, '\u2197' to 172L,
        '\u2198' to 173L, '\u1d7b' to 177L,
    )

    /**
     * espeak-ng IPA → Misaki phonemes. Verbatim port of kokoroxide
     * `espeak_ipa_to_misaki` (MIT/Apache, `dhruv304c2/kokoroxide`,
     * `src/espeak/ipa_tokenizer.rs`): tie bar → `^`, then the replacement
     * table longest-first, then syllabic-consonant handling
     * (`X` + U+0329 → `ᵊX`), then the American-English fixes
     * (`o^ʊ` → `O`, `ɜː` → `ɜɹ`, `ɪə` → `iə`, length marks dropped)
     * and tie markers removed. Order matters — do not reorder the table.
     */
    fun espeakIpaToMisaki(ipa: String): String {
        var result = ipa.replace('\u0361', '^')
        // Longest first (the 5-char entry must run before its prefixes).
        val replacements = listOf(
            "ʔˌn\u0329" to "tᵊn",
            "a^\u026a" to "I",
            "a^\u028a" to "W",
            "d^\u0292" to "\u02a4",
            "e^\u026a" to "A",
            "t^\u0283" to "\u02a7",
            "\u0254^\u026a" to "Y",
            "\u0259^l" to "\u1d4al",
            "ʔn" to "tᵊn",
            "\u025a" to "\u0259\u0279",
            "\u02b2O" to "jO",
            "\u02b2Q" to "jQ",
            "\u0303" to "",
            "e" to "A",
            "r" to "\u0279",
            "x" to "k",
            "\u00e7" to "k",
            "\u0250" to "\u0259",
            "\u026c" to "l",
            "\u0294" to "t",
            "\u02b2" to "",
        )
        for ((old, new) in replacements) {
            result = result.replace(old, new)
        }
        // Syllabic consonants: (non-space char) + U+0329 → "ᵊ" + char.
        val chars = result.toCharArray()
        val rebuilt = StringBuilder(result.length)
        var i = 0
        while (i < chars.size) {
            if (i + 1 < chars.size && chars[i + 1] == '\u0329') {
                rebuilt.append('\u1d4a').append(chars[i])
                i += 2
            } else {
                rebuilt.append(chars[i])
                i += 1
            }
        }
        result = rebuilt.toString().replace("\u0329", "")
        // American English (british = false).
        result = result.replace("o^\u028a", "O")
        result = result.replace("\u025c\u02d0\u0279", "\u025c\u0279")
        result = result.replace("\u025c\u02d0", "\u025c\u0279")
        result = result.replace("\u026a\u0259", "i\u0259")
        result = result.replace("\u02d0", "")
        result = result.replace("^", "")
        return result
    }

    /**
     * Misaki phoneme string → content token ids (no pads). Characters
     * with no vocab entry are dropped, matching the tokenizer's
     * normalizer. Never returns more than [MAX_CONTENT_TOKENS] ids —
     * callers must chunk longer text first (see [chunkTokens]).
     */
    fun encode(phonemes: String): List<Long> {
        val ids = ArrayList<Long>(phonemes.length)
        for (ch in phonemes) {
            VOCAB[ch]?.let { ids += it }
            if (ids.size >= MAX_CONTENT_TOKENS) break
        }
        return ids
    }

    /** Content ids wrapped with the `$` pad at both ends: `[0, *ids, 0]`. */
    fun withPads(contentIds: List<Long>): LongArray {
        val out = LongArray(contentIds.size + 2)
        out[0] = PAD_ID
        for (i in contentIds.indices) out[i + 1] = contentIds[i]
        out[out.lastIndex] = PAD_ID
        return out
    }

    /**
     * Split a token list into inference-sized pieces (≤ [MAX_CONTENT_TOKENS]
     * each). Used when one sentence alone exceeds the context — splits
     * mid-sentence rather than truncating silently (truncation would cut
     * the audio short with no error, the kokoro-js failure mode).
     */
    fun chunkTokens(ids: List<Long>): List<List<Long>> {
        if (ids.size <= MAX_CONTENT_TOKENS) return listOf(ids)
        val chunks = ArrayList<List<Long>>()
        var start = 0
        while (start < ids.size) {
            val end = minOf(start + MAX_CONTENT_TOKENS, ids.size)
            chunks += ids.subList(start, end)
            start = end
        }
        return chunks
    }
}
