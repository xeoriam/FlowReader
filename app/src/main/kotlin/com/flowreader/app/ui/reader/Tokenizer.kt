package com.flowreader.app.ui.reader

/**
 * Focus-unit tokenisation — ARCHITECTURE.md §3.1, copied from the preview.
 * English: one unit per word (trailing whitespace/punctuation attaches to the
 * preceding word, so words are never split mid-word).
 * Chinese: longest match against the preview's built-in 2-char dictionary,
 * falling back to one character per unit — units are always 1–2 chars.
 */
data class FocusUnit(val text: String, val offset: Int)

object Tokenizer {

    /** Preview's ZH_WORDS dictionary, verbatim. */
    private val zhWords: Set<String> = (
        "哲学,基本,问题,思维,存在,关系,包括,两个,方面,一是,二是,何者,第一,不同,回答,划分,唯物,主义,唯心,辩证,可知,物质,依赖,意识,反映,客观,实在,唯一,特性,运动,方式,时间,空间,形式,人脑,机能,属性,世界,主观,映象,能动,作用,能够,认识,尊重,规律,基础,改造,永恒,发展,实质,事物,前进,上升,产生,灭亡,必然,战胜,因为,符合,趋势,具有,强大,生命,对立,统一,核心,揭示,源泉,动力,在于,内部,矛盾,同一,斗争,共同,推动,变化,普遍,特殊,贯穿,始终,特点,坚持,具体,分析,量变,质变,状态,必要,准备,结果,开辟,道路,重视,积累,同时,抓住,时机,促成,否定,迂回,曲折,充满,信心,做好,克服,困难,联系,多样,条件,观点,反对,孤立,静止,整体,任何,不能,原因,前后,相继,彼此,制约,一对,范畴,相互,依存,转化,一定,可以,变为,可能,现实,潜在,尚未,实现,已经,立足,创造,内容,决定,适合,促进,阻碍,善于,根据,及时,调整,本质,现象,表现,根本,性质,表面,特征,透过,假象,迷惑,学习,本章,考试,高频,考点,解决,方法,我们,你们,他们,自己,什么,怎么,这样,那样,知道,需要,应该,通过,进行,现在,时候,一切,所有,之间,以后,以前,其中,其他,以及,或者,但是,而且,所以,如果,只是,不过,还是,就是,没有,有的,有些,一个,一种,不会,不要,也要,还要"
        ).split(",").toSet()

    private val tokenRegex =
        Regex("""[\u4e00-\u9fff]+|[A-Za-z0-9]+(?:[''’\-][A-Za-z0-9]+)*|\s+|[^\w\s]""")
    private val cjkRun = Regex("""^[\u4e00-\u9fff]+$""")
    private val whitespace = Regex("""^\s+$""")
    private val punct = Regex("""^[^\w\s]$""")

    private fun segmentZh(run: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < run.length) {
            if (i + 1 < run.length && zhWords.contains(run.substring(i, i + 2))) {
                out += run.substring(i, i + 2); i += 2
            } else {
                out += run[i].toString(); i += 1
            }
        }
        return out
    }

    /** Tokenise paragraph text into focus units, each with its char offset. */
    fun tokenize(text: String): List<FocusUnit> {
        val out = mutableListOf<String>()
        for (m in tokenRegex.findAll(text)) {
            val t = m.value
            when {
                cjkRun.matches(t) -> out += segmentZh(t)
                whitespace.matches(t) || punct.matches(t) -> {
                    if (out.isNotEmpty()) out[out.lastIndex] = out.last() + t else out += t
                }
                else -> out += t
            }
        }
        val units = mutableListOf<FocusUnit>()
        var off = 0
        for (u in out.filter { it.isNotEmpty() }) {
            units += FocusUnit(u, off)
            off += u.length
        }
        return units
    }

    /** Paragraph duration (no-TTS mode): max(2200, chars×95)/speed ms. */
    fun paraDurationMs(charCount: Int, speed: Float): Long =
        (maxOf(2200, charCount * 95) / speed).toLong()

    /** Per-unit time: max(28, paraDuration/units) ms. */
    fun unitMs(paraDurationMs: Long, unitCount: Int): Long =
        maxOf(28L, if (unitCount > 0) paraDurationMs / unitCount else paraDurationMs)

    /**
     * Index of the focus unit containing [charIndex] — the last unit whose
     * offset is at or before it. The single mapping from a spoken char
     * position (TTS onRangeStart) to a focus unit; the ViewModel's focus
     * clock uses this and nothing else, so the marker can only ever sit on
     * the unit the voice has reached.
     */
    fun unitIndexForChar(units: List<FocusUnit>, charIndex: Int): Int {
        if (units.isEmpty()) return 0
        return units.indexOfLast { it.offset <= charIndex }
            .coerceAtLeast(0)
            .coerceAtMost(units.size - 1)
    }
}
