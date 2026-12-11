package io.github.filipeneves.omc

/*
 * Furigana for the learner view (spec §4.1): readings added to Japanese text with a
 * morphological analyser you supply, and a filter that keeps only the readings a reader at a
 * given level needs. Works on lettering markup (spec §2.1); authored ruby is never replaced.
 */

private fun isKanjiCodePoint(cp: Int): Boolean =
    cp in 0x3400..0x4DBF || cp in 0x4E00..0x9FFF || cp in 0xF900..0xFAFF || cp in 0x20000..0x3134F ||
        cp == '々'.code || cp == '〆'.code || cp == '〇'.code || cp == 'ヶ'.code

private inline fun String.anyCodePoint(pred: (Int) -> Boolean): Boolean {
    var i = 0
    while (i < length) {
        val cp = codePointAt(i)
        if (pred(cp)) return true
        i += Character.charCount(cp)
    }
    return false
}

/** Whether a character is a kanji (CJK ideograph, or one of 々 〆 〇 ヶ). True when [ch] contains one. */
public fun isKanji(ch: String): Boolean = ch.anyCodePoint(::isKanjiCodePoint)

/** Maximal runs of kanji and of other characters. */
private fun kanjiRuns(s: String): List<String> {
    val out = ArrayList<String>()
    var i = 0
    while (i < s.length) {
        val start = i
        val k = isKanjiCodePoint(s.codePointAt(i))
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (isKanjiCodePoint(cp) != k) break
            i += Character.charCount(cp)
        }
        out.add(s.substring(start, i))
    }
    return out
}

/** Katakana to hiragana (ァ–ヶ); every other character is kept. */
public fun toHiragana(s: String): String {
    val sb = StringBuilder(s.length)
    for (c in s) sb.append(if (c in 'ァ'..'ヶ') (c.code - 0x60).toChar() else c)
    return sb.toString()
}

/** One token of a Japanese morphological analyser, shaped like kuromoji's output. */
public data class ReadingToken(
    /** The text as it appears. */
    val surfaceForm: String,
    /** Its reading in katakana or hiragana; null or `"*"` when unknown. */
    val reading: String? = null,
)

/** Anything that splits Japanese text into tokens with readings, such as a Kuromoji tokenizer. */
public fun interface ReadingTokenizer {
    /** Tokens covering [text] in order; their surface forms concatenate to [text]. */
    public fun tokenize(text: String): List<ReadingToken>
}

/** A part of a word with its share of the reading; see [alignReading]. */
public data class ReadingPart(
    /** The text. */
    val text: String,
    /** Its reading in hiragana, or null for kana. */
    val ruby: String? = null,
)

/**
 * Splits a word into kanji and kana parts and gives each kanji part its share of the reading:
 * 食べる + タベル gives 食(た)べる. Falls back to one reading over the whole word.
 */
public fun alignReading(surface: String, reading: String?): List<ReadingPart> {
    if (reading == null || reading == "*" || !isKanji(surface)) return listOf(ReadingPart(surface))
    val hira = toHiragana(reading)
    val parts = kanjiRuns(surface).ifEmpty { listOf(surface) }
    val pattern = parts.joinToString("") { p -> if (isKanji(p)) "(.+?)" else "(" + Regex.escape(toHiragana(p)) + ")" }
    val m = Regex("^$pattern$").find(hira)
        ?: return if (hira == toHiragana(surface)) listOf(ReadingPart(surface)) else listOf(ReadingPart(surface, hira))
    return parts.mapIndexed { i, p -> if (isKanji(p)) ReadingPart(p, m.groupValues[i + 1]) else ReadingPart(p) }
}

/**
 * Adds readings to every kanji word of lettering markup, using [tokenizer]. Runs that already
 * have ruby keep it; bold and italic are kept. Text without kanji is returned unchanged.
 */
public fun addReadings(text: String, tokenizer: ReadingTokenizer): String {
    if (!isKanji(text)) return text
    val out = ArrayList<TextRun>()
    for (run in parseRich(text)) {
        if (run.ruby != null || !isKanji(run.text)) {
            out.add(run)
            continue
        }
        for (token in tokenizer.tokenize(run.text)) {
            for (part in alignReading(token.surfaceForm, token.reading)) {
                out.add(TextRun(part.text, run.bold, run.italic, part.ruby?.takeIf { it.isNotEmpty() }?.let { listOf(it) }))
            }
        }
    }
    return serializeRich(out)
}

/** Whether the text has kanji outside its ruby, which [addReadings] would cover. */
public fun needsReadings(text: String): Boolean = isKanji(text) && parseRich(text).any { it.ruby == null && isKanji(it.text) }

/** A reading level for [rubyForLevel] and a label for a menu. */
public data class FuriganaLevel(
    /** The level, 0 to 7. */
    val value: Int,
    /** An English label. */
    val label: String,
)

/**
 * Reading levels for [rubyForLevel]: 0 shows every reading; 1–6 hide the readings of
 * kanji taught up to that school grade; 7 hides them for every jōyō kanji.
 */
public val FURIGANA_LEVELS: List<FuriganaLevel> = listOf(
    FuriganaLevel(0, "Every kanji"),
    FuriganaLevel(1, "Kanji beyond grade 1 (80 known)"),
    FuriganaLevel(2, "Kanji beyond grade 2 (240 known)"),
    FuriganaLevel(3, "Kanji beyond grade 3 (440 known)"),
    FuriganaLevel(4, "Kanji beyond grade 4 (642 known)"),
    FuriganaLevel(5, "Kanji beyond grade 5 (835 known)"),
    FuriganaLevel(6, "Kanji beyond primary school (1,026 known)"),
    FuriganaLevel(7, "Kanji beyond the jōyō list (2,136 known)"),
)

private val gradeMap: Map<Int, Int> by lazy {
    val m = HashMap<Int, Int>()
    for ((grade, chars) in KANJI_BY_GRADE) {
        var i = 0
        while (i < chars.length) {
            val cp = chars.codePointAt(i)
            m[cp] = grade
            i += Character.charCount(cp)
        }
    }
    m
}

private val MARKS = Regex("\\p{M}")

/** The school grade a kanji is taught in (1–6), 8 for the rest of the jōyō kanji, or null. */
public fun kanjiGrade(ch: String): Int? {
    val s = ch.replace(MARKS, "") // 葛 + a variation selector is still 葛
    if (s.isEmpty() || s.codePointCount(0, s.length) != 1) return null
    return gradeMap[s.codePointAt(0)]
}

private fun unknownKanji(ch: String, level: Int): Boolean {
    // Iteration and abbreviation marks (人々, 一ヶ月) are read with their neighbours.
    if (!isKanji(ch) || "々〆〇ヶ".contains(ch)) return false
    val grade = kanjiGrade(ch)
    return grade == null || grade > (if (level >= 7) 8 else level)
}

/** A reading with anything but hiragana is a gloss (本気 read as マジ), not a pronunciation. */
private fun isGloss(reading: String): Boolean = reading.anyCodePoint { !(it in 0x3041..0x309F || it == 'ー'.code) }

/**
 * Drops the readings a reader at [level] (see [FURIGANA_LEVELS]) doesn't need. A word keeps
 * its reading while any of its kanji is above the level; mono ruby is decided per character.
 * Glosses, and ruby over kana or Latin text, are always kept. Level 0 returns the text as is.
 */
public fun rubyForLevel(text: String, level: Int): String {
    if (level <= 0 || !hasRuby(text)) return text
    val out = ArrayList<TextRun>()
    for (run in parseRich(text)) {
        val ruby = run.ruby
        if (ruby == null) {
            out.add(run)
            continue
        }
        val chars = textChars(run.text)
        if (ruby.size > 1) {
            chars.forEachIndexed { i, ch -> out.add(TextRun(ch, run.bold, run.italic, if (unknownKanji(ch, level)) listOf(ruby[i]) else null)) }
        } else if (!chars.any(::isKanji) || isGloss(ruby[0]) || chars.any { unknownKanji(it, level) }) {
            out.add(run)
        } else {
            out.add(TextRun(run.text, run.bold, run.italic))
        }
    }
    return serializeRich(out)
}
