package io.github.filipeneves.omc

import java.util.Locale

/*
 * The text layout profile (spec §5): fitting, line breaking, vertical layout and ruby, so that
 * every reader produces the same lines, sizes and positions given the same advance widths.
 * A line-for-line port of `layoutBubbleText` in the JavaScript library.
 */

/** Shrink-to-fit stops at this em size, in image pixels (spec §5.5). */
public const val MIN_FONT_SIZE: Double = 6.0

/** Ruby is set at this fraction of the em size (spec §5.6). */
public const val RUBY_SCALE: Double = 0.5
private const val RUBY_PITCH = 0.5

/**
 * The font of a glyph run: what a [TextMeasurer] measures with and a renderer draws with.
 * [css] is the CSS font shorthand the JavaScript library uses, character for character.
 */
public data class FontSpec(
    /** CSS `font-family` list: the embedded family first, when loaded, then a system stack. */
    val family: String,
    /** The resolved embedded font's id, when one applies and was loaded; null for system fonts. */
    val fontId: String?,
    /** The loaded family name of that font (from `LayoutOptions.families`), or null. */
    val embeddedFamily: String?,
    /** The language the text is in, for picking system fonts (CJK glyph variants). */
    val lang: String,
    /** CSS weight: 600, or 800 for shout, sfx and bold. */
    val weight: Int,
    /** Italic. */
    val italic: Boolean,
    /** Em size in pixels, rounded to two decimals as in the CSS shorthand. */
    val size: Double,
) {
    /** The CSS font shorthand, such as `italic 600 20.00px "Comic Neue", sans-serif`. */
    val css: String get() = "${if (italic) "italic " else ""}$weight ${jsToFixed(size, 2)}px $family"
}

/** Measures advance widths. */
public fun interface TextMeasurer {
    /** The advance width of [text] in [font], in pixels, without letter spacing. */
    public fun measure(text: String, font: FontSpec): Double
}

/** One glyph run placed by the layout, in image space. [y] is the vertical centre of the em box. */
public data class Piece(
    /** The text. */
    val text: String,
    /** Left edge of the run (or, for sideways runs, the rotation centre). */
    val x: Double,
    /** Vertical centre of the em box. */
    val y: Double,
    /** The font. */
    val font: FontSpec,
    /** Drawn rotated 90° clockwise about (x, y) (sideways Latin and rotated punctuation in vertical text). */
    val sideways: Boolean,
    /** Tate-chu-yoko: squeeze the glyphs to this width. */
    val maxWidth: Double? = null,
    /** A ruby reading. */
    val ruby: Boolean = false,
)

/** A bubble's fitted text: everything needed to draw it, in image space. */
public data class TextLayout(
    /** Em size after fitting (spec §5.5). */
    val size: Double,
    /** Glyph runs with their positions, in drawing order. */
    val pieces: List<Piece>,
    /** False when the text overflows even at 6 px (it is still drawn in full). */
    val fits: Boolean,
    /** Laid out in columns, top to bottom, right to left (spec §5.4). */
    val vertical: Boolean,
    /** The text box the layout fits in (spec §5.1). */
    val box: Rect,
    /** Letter spacing in pixels (sfx). */
    val letterSpacing: Double,
)

/** Options of [layoutBubbleText]. */
public data class LayoutOptions(
    /** Embedded fonts of the chapter (for font resolution, spec §5.2). */
    val fonts: List<OmcFont> = emptyList(),
    /** Loaded family name per font id. Fonts without one use the system fallback. */
    val families: Map<String, String> = emptyMap(),
    /** Text measurer. Required: core has no platform fonts (Android has `PaintMeasurer`). */
    val measurer: TextMeasurer? = null,
    /** Lay out ruby readings (default true). False lays out as if there were none (spec §5.6 rule 6). */
    val ruby: Boolean = true,
)

/** Vertical layout (spec §5.4): forced by `writingMode`, or automatic for tall ja/zh bubbles. */
public fun isVertical(b: OmcBubble, lang: String): Boolean {
    if (b.writingMode == WritingMode.VERTICAL) return true
    if (b.writingMode == WritingMode.HORIZONTAL) return false
    val base = lang.split("-")[0].lowercase(Locale.ROOT)
    return (base == "ja" || base == "zh") && b.h > b.w * 1.15
}

private fun codePointSet(s: String): Set<String> {
    val out = LinkedHashSet<String>()
    var i = 0
    while (i < s.length) {
        val cp = s.codePointAt(i)
        out.add(String(Character.toChars(cp)))
        i += Character.charCount(cp)
    }
    return out
}

/** Characters that must not start a line or column (spec §5.3 step 4). */
public val LINE_START_FORBIDDEN: Set<String> = codePointSet(
    "、。，．・：；？！‼⁇⁈⁉）〕］｝〉》」』】〙〗〟’”｠»ゝゞーァィゥェォッャュョヮヵヶぁぃぅぇぉっゃゅょゎゕゖㇰㇱㇲㇳㇴㇵㇶㇷㇸㇹㇺㇻㇼㇽㇾㇿ々〻‐゠–〜～…‥,.!?:;)]}",
)
private val ROTATED = codePointSet("ー－～〜…‥—―（）「」『』【】〔〕〈〉《》［］｛｝〘〙〖〗")
private val RAISED = codePointSet("、。，．")
private val TCY_MARKS = setOf("!!", "!?", "?!", "??")

/** A role's lettering style (spec §5.2). */
public data class RoleStyle(
    /** CSS weight. */
    val weight: Int,
    /** Italic. */
    val italic: Boolean,
    /** Upper-cased with the language's rules. */
    val upper: Boolean,
    /** Letter spacing in em. */
    val letterSpacing: Double,
)

/** Role styles (spec §5.2). */
public fun roleStyle(role: String, lang: String): RoleStyle = RoleStyle(
    weight = if (role == BubbleRole.SHOUT || role == BubbleRole.SFX) 800 else 600,
    italic = role == BubbleRole.THOUGHT && !isCjk(lang),
    upper = role == BubbleRole.SHOUT || role == BubbleRole.SFX,
    letterSpacing = if (role == BubbleRole.SFX) 0.04 else 0.0,
)

private class Family(val css: String, val fontId: String?, val embedded: String?, val lang: String)

private fun fontOf(size: Double, run: TextRun, base: RoleStyle, family: Family): FontSpec {
    val weight = if (run.bold) maxOf(base.weight, 800) else base.weight
    val italic = run.italic != base.italic
    return FontSpec(family.css, family.fontId, family.embedded, family.lang, weight, italic, jsNumber(jsToFixed(size, 2)))
}

private fun isUpright(ch: String): Boolean = ch.isNotEmpty() && ch.codePointAt(0) >= 0x2e80

private class Seg(val text: String, val run: TextRun, val ruby: String? = null)
private class Token(val segs: List<Seg>, val space: Boolean, val newline: Boolean)

private fun firstChar(t: Token): String? = textChars(t.segs.firstOrNull()?.text ?: "").firstOrNull()

/** Splits on U+000A, keeping the separators, like `split(/(\n)/)`. */
private fun splitNewlines(s: String): List<String> {
    val out = ArrayList<String>()
    var start = 0
    for (i in s.indices) {
        if (s[i] == '\n') {
            out.add(s.substring(start, i))
            out.add("\n")
            start = i + 1
        }
    }
    out.add(s.substring(start))
    return out
}

/** Maximal runs of white space and of other text, like `split(/(\s+)/).filter(Boolean)`. */
private fun splitSpaces(s: String): List<String> {
    val out = ArrayList<String>()
    var start = 0
    while (start < s.length) {
        val sp = isJsSpace(s[start])
        var end = start + 1
        while (end < s.length && isJsSpace(s[end]) == sp) end++
        out.add(s.substring(start, end))
        start = end
    }
    return out
}

private fun tokenize(runs: List<TextRun>, breakAll: Boolean, showRuby: Boolean): List<Token> {
    val out = ArrayList<Token>()
    var word = ArrayList<Seg>()
    fun flushWord() {
        if (word.isNotEmpty()) out.add(Token(word, space = false, newline = false))
        word = ArrayList()
    }
    for (run in runs) {
        val ruby = run.ruby
        if (ruby != null && showRuby) {
            val chars = textChars(run.text)
            val units = if (ruby.size > 1 && ruby.size == chars.size) chars.mapIndexed { k, ch -> Seg(ch, run, ruby[k]) }
            else listOf(Seg(run.text, run, ruby.joinToString("")))
            if (breakAll) for (u in units) out.add(Token(listOf(u), space = false, newline = false)) else word.addAll(units)
            continue
        }
        for (part in splitNewlines(run.text)) {
            if (part == "\n") {
                flushWord()
                out.add(Token(emptyList(), space = false, newline = true))
                continue
            }
            if (breakAll) {
                for (ch in textChars(part)) {
                    if (hasJsSpace(ch)) flushWord()
                    out.add(Token(listOf(Seg(ch, run)), space = hasJsSpace(ch), newline = false))
                }
                continue
            }
            for (p in splitSpaces(part)) {
                if (isAllJsSpace(p)) {
                    flushWord()
                    out.add(Token(listOf(Seg(p, run)), space = true, newline = false))
                } else {
                    word.add(Seg(p, run))
                }
            }
        }
    }
    flushWord()
    return out
}

private fun hasRubySegs(tokens: List<Token>) = tokens.any { t -> t.segs.any { it.ruby != null } }

private class LayoutPass(val pieces: List<Piece>, val fits: Boolean)

private class Item(val seg: Seg, val w: Double, val bw: Double, val rw: Double, val space: Boolean)

private fun layoutHorizontal(
    m: TextMeasurer, tokens: List<Token>, size: Double, b: OmcBubble, family: Family, style: RoleStyle, box: Rect, breakAll: Boolean,
): LayoutPass {
    val rubySize = size * RUBY_SCALE
    val spacing = style.letterSpacing * size
    fun measure(seg: Seg, space: Boolean): Item {
        val bw = m.measure(seg.text, fontOf(size, seg.run, style, family)) + textChars(seg.text).size * spacing
        val ruby = seg.ruby ?: return Item(seg, bw, bw, 0.0, space)
        val rw = m.measure(ruby, fontOf(rubySize, seg.run, style, family)) + textChars(ruby).size * spacing
        return Item(seg, maxOf(bw, rw), bw, rw, space)
    }
    val lines = ArrayList<ArrayList<Item>>()
    lines.add(ArrayList())
    var lineW = 0.0
    var splitWord = false
    fun cur() = lines[lines.size - 1]
    fun push(item: Item) {
        cur().add(item)
        lineW += item.w
    }
    fun breakLine() {
        val line = cur()
        while (line.isNotEmpty() && line[line.size - 1].space) line.removeAt(line.size - 1)
        lines.add(ArrayList())
        lineW = 0.0
    }
    for (t in tokens) {
        if (t.newline) {
            breakLine()
            continue
        }
        if (t.space && cur().isEmpty()) continue
        val items = t.segs.map { measure(it, t.space) }
        var w = 0.0
        for (i in items) w += i.w
        if (lineW + w > box.w + 0.5 && cur().isNotEmpty() && !t.space) {
            if (breakAll && firstChar(t) in LINE_START_FORBIDDEN) {
                items.forEach(::push) // hang at the end of the line
                continue
            }
            breakLine()
        }
        if (lineW + w <= box.w + 0.5 || cur().isEmpty()) {
            val atoms = if (w > box.w + 0.5 && !t.space) {
                items.flatMap { i -> if (i.seg.ruby != null) listOf(i) else textChars(i.seg.text).map { ch -> measure(Seg(ch, i.seg.run), false) } }
            } else {
                null
            }
            if (atoms != null && atoms.size > 1) {
                splitWord = true
                for (a in atoms) {
                    if (lineW + a.w > box.w + 0.5 && cur().isNotEmpty()) breakLine()
                    push(a)
                }
                continue
            }
            items.forEach(::push)
        } else {
            breakLine()
        }
    }
    val last = cur()
    while (last.isNotEmpty() && last[last.size - 1].space) last.removeAt(last.size - 1)
    if (last.isEmpty() && lines.size > 1) lines.removeAt(lines.size - 1)

    val ruby = hasRubySegs(tokens)
    val lh = size * (1.18 + (if (ruby) RUBY_PITCH else 0.0))
    val totalH = lines.size * lh
    val fits = totalH <= box.h + 1 && !splitWord
    val pieces = ArrayList<Piece>()
    var y = box.y + (box.h - totalH) / 2 + lh / 2 + (if (ruby) size * 0.25 else 0.0)
    for (line in lines) {
        var w = 0.0
        for (i in line) w += i.w
        var x = when (b.align) {
            TextAlign.LEFT -> box.x
            TextAlign.RIGHT -> box.x + box.w - w
            else -> box.x + (box.w - w) / 2
        }
        for (item in line) {
            if (!item.space) {
                val seg = item.seg
                pieces.add(Piece(seg.text, x + (item.w - item.bw) / 2, y, fontOf(size, seg.run, style, family), sideways = false))
                if (seg.ruby != null) {
                    pieces.add(Piece(seg.ruby, x + (item.w - item.rw) / 2, y - size * 0.75, fontOf(rubySize, seg.run, style, family), sideways = false, ruby = true))
                }
            }
            x += item.w
        }
        y += lh
    }
    return LayoutPass(pieces, fits)
}

private enum class CellKind { UPRIGHT, SIDEWAYS, ROTATED, RAISED, TCY }

private fun cellKind(ch: String): CellKind = when {
    ch in RAISED -> CellKind.RAISED
    ch in ROTATED -> CellKind.ROTATED
    isUpright(ch) || hasJsSpace(ch) -> CellKind.UPRIGHT
    else -> CellKind.SIDEWAYS
}

private class VCell(val text: String, val run: TextRun, val kind: CellKind, val ruby: String? = null)

private sealed class VChar {
    class Ch(val ch: String, val run: TextRun) : VChar()
    class RubySeg(val seg: Seg) : VChar()
}

private val DIGIT = Regex("^[0-9]$")
private val MARK = Regex("^[!?]$")

private fun verticalCells(tokens: List<Token>): List<VCell?> {
    val chars = ArrayList<VChar?>()
    for (t in tokens) {
        if (t.newline) {
            chars.add(null)
        } else {
            for (s in t.segs) {
                if (s.ruby != null) chars.add(VChar.RubySeg(s)) else for (ch in textChars(s.text)) chars.add(VChar.Ch(ch, s.run))
            }
        }
    }
    fun chAt(i: Int): String = (chars.getOrNull(i) as? VChar.Ch)?.ch ?: ""
    fun digit(i: Int) = DIGIT.matches(chAt(i))
    fun mark(i: Int) = MARK.matches(chAt(i))
    val out = ArrayList<VCell?>()
    var i = 0
    while (i < chars.size) {
        val c = chars[i]
        if (c == null) {
            out.add(null)
            i++
            continue
        }
        if (c is VChar.RubySeg) {
            out.add(VCell(c.seg.text, c.seg.run, CellKind.UPRIGHT, c.seg.ruby))
            i++
            continue
        }
        c as VChar.Ch
        if (digit(i) && !digit(i - 1)) {
            var n = 1
            while (digit(i + n)) n++
            if (n <= 2) {
                out.add(VCell((0 until n).joinToString("") { chAt(i + it) }, c.run, CellKind.TCY))
                i += n
                continue
            }
        }
        if (mark(i) && mark(i + 1) && !mark(i - 1) && !mark(i + 2) && (c.ch + chAt(i + 1)) in TCY_MARKS) {
            out.add(VCell(c.ch + chAt(i + 1), c.run, CellKind.TCY))
            i += 2
            continue
        }
        out.add(VCell(c.ch, c.run, cellKind(c.ch)))
        i++
    }
    return out
}

private fun placeVertical(text: String, kind: CellKind, w: Double, font: FontSpec, cx: Double, y: Double, em: Double): Piece {
    val p = Piece(text, cx - w / 2, y + em / 2, font, sideways = false)
    return when {
        kind == CellKind.SIDEWAYS -> p.copy(x = cx, y = y, sideways = true)
        kind == CellKind.ROTATED -> p.copy(x = cx, y = y + (em - w) / 2, sideways = true)
        kind == CellKind.RAISED -> p.copy(x = p.x + em / 2, y = p.y - em / 2)
        kind == CellKind.TCY && w > em -> p.copy(x = cx - em / 2, maxWidth = em)
        else -> p
    }
}

private class Sub(val text: String, val kind: CellKind, val w: Double, val adv: Double)

private class Cell(
    val v: VCell, val w: Double, val adv: Double,
    val base: List<Sub>? = null, val reading: List<Sub>? = null, val baseLen: Double = 0.0, val rubyLen: Double = 0.0,
)

private fun layoutVertical(m: TextMeasurer, tokens: List<Token>, size: Double, b: OmcBubble, family: Family, style: RoleStyle, box: Rect): LayoutPass {
    val rubySize = size * RUBY_SCALE
    val cols = ArrayList<ArrayList<Cell>>()
    cols.add(ArrayList())
    var colH = 0.0
    for (c in verticalCells(tokens)) {
        if (c == null) {
            cols.add(ArrayList())
            colH = 0.0
            continue
        }
        val font = fontOf(size, c.run, style, family)
        val cell: Cell
        if (c.ruby != null) {
            val base = textChars(c.text).map { ch ->
                val kind = cellKind(ch)
                val w = m.measure(ch, font)
                Sub(ch, kind, w, if (kind == CellKind.SIDEWAYS) w else size)
            }
            val rFont = fontOf(rubySize, c.run, style, family)
            val reading = textChars(c.ruby).map { ch -> Sub(ch, if (ch in ROTATED) CellKind.ROTATED else CellKind.UPRIGHT, m.measure(ch, rFont), rubySize) }
            var baseLen = 0.0
            for (x in base) baseLen += x.adv
            val rubyLen = reading.size * rubySize
            cell = Cell(c, 0.0, maxOf(baseLen, rubyLen), base, reading, baseLen, rubyLen)
        } else {
            val w = m.measure(c.text, font)
            cell = Cell(c, w, if (c.kind == CellKind.SIDEWAYS) w else size)
        }
        val col = cols[cols.size - 1]
        if (colH + cell.adv > box.h + 0.5 && col.isNotEmpty() && textChars(c.text).firstOrNull() !in LINE_START_FORBIDDEN) {
            cols.add(ArrayList())
            colH = 0.0
        }
        cols[cols.size - 1].add(cell)
        colH += cell.adv
    }
    val ruby = hasRubySegs(tokens)
    val colW = size * (1.35 + (if (ruby) RUBY_PITCH else 0.0))
    val totalW = cols.size * colW
    val fits = totalW <= box.w + 1
    val pieces = ArrayList<Piece>()
    var cx = box.x + (box.w + totalW) / 2 - colW / 2
    for (col in cols) {
        val bx = cx - (if (ruby) size * 0.25 else 0.0)
        var h = 0.0
        for (c in col) h += c.adv
        var y = when (b.align) {
            TextAlign.LEFT -> box.y
            TextAlign.RIGHT -> box.y + box.h - h
            else -> box.y + (box.h - h) / 2
        }
        for (cell in col) {
            val font = fontOf(size, cell.v.run, style, family)
            if (cell.base != null && cell.reading != null) {
                var by = y + (cell.adv - cell.baseLen) / 2
                for (s in cell.base) {
                    if (jsTrim(s.text).isNotEmpty()) pieces.add(placeVertical(s.text, s.kind, s.w, font, bx, by, size))
                    by += s.adv
                }
                val rubyFont = fontOf(rubySize, cell.v.run, style, family)
                var ry = y + (cell.adv - cell.rubyLen) / 2
                for (s in cell.reading) {
                    if (jsTrim(s.text).isNotEmpty()) pieces.add(placeVertical(s.text, s.kind, s.w, rubyFont, bx + size * 0.75, ry, rubySize).copy(ruby = true))
                    ry += s.adv
                }
            } else if (jsTrim(cell.v.text).isNotEmpty()) {
                pieces.add(placeVertical(cell.v.text, cell.v.kind, cell.w, font, bx, y, size))
            }
            y += cell.adv
        }
        cx -= colW
    }
    return LayoutPass(pieces, fits)
}

private fun localeOf(lang: String): Locale = try {
    Locale.forLanguageTag(lang)
} catch (_: Exception) {
    Locale.ROOT
}

/** The CSS font-family for a bubble in a language: the embedded font if loaded, then a system stack. */
public fun fontFamilyFor(b: OmcBubble, lang: String, options: LayoutOptions = LayoutOptions()): String {
    val id = resolveFontId(b, lang, options.fonts)
    val family = id?.let { options.families[it] }
    return if (family != null) "\"$family\", ${fallbackFonts(lang)}" else fallbackFonts(lang)
}

private val CRLF = Regex("\r\n?")

/**
 * Lays out one bubble's text in one language, shrinking it by 7% steps until it fits (spec §5.5).
 * [LayoutOptions.measurer] is required.
 */
public fun layoutBubbleText(b: OmcBubble, text: String, lang: String, options: LayoutOptions): TextLayout {
    val measurer = requireNotNull(options.measurer) { "layoutBubbleText needs a TextMeasurer in options.measurer" }
    val style = roleStyle(b.role, lang)
    val id = resolveFontId(b, lang, options.fonts)
    val embedded = id?.let { options.families[it] }
    val family = Family(fontFamilyFor(b, lang, options), if (embedded != null) id else null, embedded, lang)
    val locale = localeOf(lang)
    fun upper(s: String) = if (style.upper) s.uppercase(locale) else s
    val runs = parseRich(text.replace(CRLF, "\n")).map { r -> r.copy(text = upper(r.text), ruby = r.ruby?.map(::upper)) }
    val vertical = isVertical(b, lang)
    val box = textBoxOf(b)
    val breakAll = vertical || isCjk(lang)
    val tokens = tokenize(runs, breakAll, options.ruby)
    var k = 0
    while (true) {
        val size = maxOf(MIN_FONT_SIZE, b.fontSize * jsPow(0.93, k.toDouble()))
        val r = if (vertical) layoutVertical(measurer, tokens, size, b, family, style, box)
        else layoutHorizontal(measurer, tokens, size, b, family, style, box, breakAll)
        if (r.fits || size <= MIN_FONT_SIZE || k > 200) {
            return TextLayout(size, r.pieces, r.fits, vertical, box, style.letterSpacing * size)
        }
        k++
    }
}
