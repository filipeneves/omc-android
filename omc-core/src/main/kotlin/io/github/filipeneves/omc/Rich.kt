package io.github.filipeneves.omc

/* Lettering markup (spec §2.1) and character counting (spec §5). */

/** A run of lettering with one style. */
public data class TextRun(
    /** The text. */
    val text: String,
    /** Bold. */
    val bold: Boolean,
    /** Italic. */
    val italic: Boolean,
    /** Ruby readings: one for the whole base (group ruby) or one per base character (mono ruby). */
    val ruby: List<String>? = null,
)

private fun isMark(cp: Int): Boolean = when (Character.getType(cp)) {
    Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt() -> true
    else -> false
}

/**
 * Characters as the spec counts them: a code point with the combining marks after it, so 𠮟
 * (outside the BMP) or 葛 + U+E0100 is one character.
 */
public fun textChars(s: String): List<String> {
    val out = ArrayList<String>()
    var i = 0
    while (i < s.length) {
        val start = i
        val first = s.codePointAt(i)
        i += Character.charCount(first)
        // A base followed by its marks, or (at the start) a run of marks on their own.
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (!isMark(cp)) break
            i += Character.charCount(cp)
        }
        out.add(s.substring(start, i))
    }
    return out
}

private fun isEscapable(c: Char?) = c == '*' || c == '\\' || c == '{' || c == '}' || c == '|'

private class RubyGroup(val base: String, val ruby: List<String>, val end: Int)

private fun readRubyGroup(input: String, start: Int): RubyGroup? {
    val parts = mutableListOf(StringBuilder())
    var i = start + 1
    while (i < input.length) {
        val c = input[i]
        if (c == '\\' && isEscapable(input.getOrNull(i + 1))) {
            parts.last().append(input[++i])
        } else if (c == '|') {
            parts.add(StringBuilder())
        } else if (c == '}') {
            val base = parts[0].toString()
            val readings = parts.drop(1).map { it.toString() }
            if (base.isEmpty() || readings.isEmpty() || readings.any { it.isEmpty() }) return null
            val mono = readings.size > 1 && readings.size == textChars(base).size
            return RubyGroup(base, if (mono) readings else listOf(readings.joinToString("")), i)
        } else if (c == '{' || c == '\n' || c == '\r') {
            return null
        } else {
            parts.last().append(c)
        }
        i++
    }
    return null
}

/**
 * Parses `**bold**`, `*italic*`, `***both***`, ruby `{漢字|かんじ}` / `{漢字|かん|じ}` and the
 * escapes `\* \\ \{ \} \|`. Everything else is plain text; U+000A is a hard break.
 */
public fun parseRich(input: String): List<TextRun> {
    val runs = ArrayList<TextRun>()
    var bold = false
    var italic = false
    val buf = StringBuilder()
    fun flush() {
        if (buf.isNotEmpty()) runs.add(TextRun(buf.toString(), bold, italic))
        buf.setLength(0)
    }
    var i = 0
    while (i < input.length) {
        val c = input[i]
        if (c == '\\' && isEscapable(input.getOrNull(i + 1))) {
            buf.append(input[++i])
            i++
            continue
        }
        if (c == '{') {
            val group = readRubyGroup(input, i)
            if (group != null) {
                flush()
                runs.add(TextRun(group.base, bold, italic, group.ruby))
                i = group.end + 1
                continue
            }
        }
        if (c == '*') {
            var n = 1
            while (input.getOrNull(i + n) == '*' && n < 3) n++
            flush()
            if (n >= 2) bold = !bold
            if (n != 2) italic = !italic
            i += n
            continue
        }
        buf.append(c)
        i++
    }
    flush()
    return runs
}

private fun escapeRich(s: String): String {
    val sb = StringBuilder()
    for (c in s) {
        if (isEscapable(c)) sb.append('\\')
        sb.append(c)
    }
    return sb.toString()
}

/** The inverse of [parseRich]: markup for runs, escaping what needs it. */
public fun serializeRich(runs: List<TextRun>): String {
    val out = StringBuilder()
    var bold = false
    var italic = false
    fun style(b: Boolean, i: Boolean) {
        val tb = b != bold
        val ti = i != italic
        out.append(if (tb && ti) "***" else if (tb) "**" else if (ti) "*" else "")
        bold = b
        italic = i
    }
    for (r in runs) {
        if (r.text.isEmpty()) continue
        style(r.bold, r.italic)
        val ruby = r.ruby
        if (ruby != null) out.append('{').append(escapeRich(r.text)).append('|').append(ruby.joinToString("|", transform = ::escapeRich)).append('}')
        else out.append(escapeRich(r.text))
    }
    style(false, false)
    return out.toString()
}

/** The text without markup: what a reader without markup support draws (ruby keeps its base). */
public fun plainText(input: String): String = parseRich(input).joinToString("") { it.text }

/** Whether the text uses ruby (feature `ruby`). */
public fun hasRuby(input: String): Boolean = input.contains('{') && parseRich(input).any { it.ruby != null }

/** Whether the text uses bold or italic markup (feature `richText`). */
public fun hasMarkup(input: String): Boolean = input.contains('*') && parseRich(input).any { it.bold || it.italic }

/** True when the text has at least one character that is not white space (spec §4). */
public fun hasText(input: String?): Boolean = input != null && input.any { !isJsSpace(it) }
