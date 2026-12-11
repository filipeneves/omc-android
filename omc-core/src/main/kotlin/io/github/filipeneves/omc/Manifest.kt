package io.github.filipeneves.omc

import java.util.Locale

/* Manifest helpers: normalising, validating, tracks, spreads, fonts and geometry. */

/**
 * Fills defaults and applies the forward compatibility rules of spec §7.2: unknown shape →
 * ellipse (also a polygon with fewer than three points), maskMode → fill, writingMode → auto,
 * role → dialogue, align → center, credit role → other. Unknown members are kept.
 */
public fun normalizeManifest(input: OmcManifest): OmcManifest = input.copy(
    pages = input.pages.map { p ->
        p.copy(
            bubbles = p.bubbles.map { b ->
                var out = b
                if (out.shape !in listOf(BubbleShape.ELLIPSE, BubbleShape.RECT, BubbleShape.POLYGON)) out = out.copy(shape = BubbleShape.ELLIPSE)
                if (out.shape == BubbleShape.POLYGON && !(out.points != null && out.points!!.size >= 3)) out = out.copy(shape = BubbleShape.ELLIPSE)
                if (out.maskMode != null && out.maskMode !in listOf(MaskMode.FILL, MaskMode.PATCH, MaskMode.NONE)) out = out.copy(maskMode = MaskMode.FILL)
                if (out.writingMode != null && out.writingMode !in listOf(WritingMode.AUTO, WritingMode.HORIZONTAL, WritingMode.VERTICAL)) {
                    out = out.copy(writingMode = WritingMode.AUTO)
                }
                if (out.role !in BUBBLE_ROLES) out = out.copy(role = BubbleRole.DIALOGUE)
                if (out.align !in listOf(TextAlign.LEFT, TextAlign.CENTER, TextAlign.RIGHT)) out = out.copy(align = TextAlign.CENTER)
                out
            },
        )
    },
    credits = input.credits?.map { c -> if (c.role in CREDIT_ROLES) c else c.copy(role = "other") },
)

/** A finding of [validateManifest]. */
public data class Issue(
    /** [ERROR] breaks a rule writers must follow; [WARNING] breaks a recommendation. */
    val level: String,
    /** Where in the manifest, as a JSON pointer (`/pages/0/bubbles/2/fontSize`). */
    val path: String,
    /** What is wrong, as a sentence fragment that follows the path. */
    val message: String,
) {
    /** Issue levels. */
    public companion object {
        /** A rule writers must follow. */
        public const val ERROR: String = "error"

        /** A recommendation. */
        public const val WARNING: String = "warning"
    }
}

private val HEX = Regex("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
private val HEX6 = Regex("^#[0-9a-fA-F]{6}$")
private val TAG = Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{1,8})*$")
private val VERSION_1 = Regex("^1\\.\\d+\\.\\d+$")
private val SERIES_ID = Regex("^[A-Za-z0-9._-]+$")
private val DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
private fun num(v: Double?) = v != null && v.isFinite()
private fun lower(s: String) = s.lowercase(Locale.ROOT)

/**
 * Checks a manifest against the writer rules of the spec. Errors are what a conforming
 * writer must not produce; warnings are SHOULDs and things readers tolerate. Does not look at
 * archive contents (see [readOmc], which does).
 */
public fun validateManifest(m: OmcManifest): List<Issue> {
    val issues = ArrayList<Issue>()
    fun err(path: String, message: String) = issues.add(Issue(Issue.ERROR, path, message))
    fun warn(path: String, message: String) = issues.add(Issue(Issue.WARNING, path, message))
    fun path(p: String, v: String?, required: Boolean) {
        if (v == null) {
            if (required) err(p, "is required")
            return
        }
        if (!isValidEntryName(v)) err(p, "\"$v\" is not a valid archive path")
    }

    if (!VERSION_1.matches(m.specVersion)) err("/specVersion", "must be a 1.x.y version")
    val s = m.series
    if (jsTrim(s.title).isEmpty()) warn("/series/title", "is empty")
    if (s.id.isEmpty() || !SERIES_ID.matches(s.id)) warn("/series/id", "should be a stable, URL-safe id")
    if (s.readingDirection != ReadingDirection.RTL && s.readingDirection != ReadingDirection.LTR) err("/series/readingDirection", "must be \"rtl\" or \"ltr\"")
    path("/series/coverPath", s.coverPath, false)

    val ch = m.chapter
    if (!num(ch.number)) err("/chapter/number", "must be a number")
    if (ch.releaseDate.isNotEmpty() && !DATE.matches(ch.releaseDate)) err("/chapter/releaseDate", "must be an ISO-8601 date or \"\"")
    path("/chapter/coverPath", ch.coverPath, false)
    val langs = ch.availableLanguages
    langs.forEachIndexed { i, l -> if (!TAG.matches(l)) err("/chapter/availableLanguages/$i", "\"$l\" is not a BCP 47 tag") }
    val lowerLangs = langs.map(::lower)
    if (lowerLangs.toSet().size != lowerLangs.size) err("/chapter/availableLanguages", "lists a language twice")
    if (langs.isNotEmpty() && lower(ch.defaultLanguage) !in lowerLangs) err("/chapter/defaultLanguage", "must appear in availableLanguages")
    if (!ch.sourceLanguage.isNullOrEmpty() && !TAG.matches(ch.sourceLanguage)) err("/chapter/sourceLanguage", "is not a BCP 47 tag")
    if (ch.spreadStart != null && ch.spreadStart != SpreadStart.ALONE && ch.spreadStart != SpreadStart.PAIRED) {
        warn("/chapter/spreadStart", "should be \"alone\" or \"paired\"")
    }

    val fontIds = HashSet<String>()
    m.fonts.forEachIndexed { i, f ->
        val p = "/fonts/$i"
        if (f.id.isEmpty()) err("$p/id", "is required")
        else if (f.id in fontIds) err("$p/id", "duplicate font id \"${f.id}\"")
        fontIds.add(f.id)
        if (f.format !in listOf(FontFormat.TTF, FontFormat.OTF, FontFormat.WOFF2)) err("$p/format", "must be \"ttf\", \"otf\" or \"woff2\"")
        path("$p/filePath", f.filePath, true)
    }

    if (m.pages.isEmpty()) err("/pages", "needs at least one page")
    if (m.pages.size > OmcLimits.PAGES) err("/pages", "has more than ${OmcLimits.PAGES} pages")
    val known = ch.availableLanguages.map(::lower).toSet()
    val images = HashSet<String>()
    m.pages.forEachIndexed { i, pg ->
        val p = "/pages/$i"
        path("$p/imagePath", pg.imagePath, true)
        if (pg.imagePath in images) warn("$p/imagePath", "reuses the image of an earlier page")
        images.add(pg.imagePath)
        val orders = HashSet<Int>()
        if (pg.index != i + 1) warn("$p/index", "should be ${i + 1}, its position in pages")
        if (!(num(pg.width) && pg.width > 0 && num(pg.height) && pg.height > 0)) err(p, "width and height must be positive numbers")
        if (pg.bubbles.size > OmcLimits.BUBBLES_PER_PAGE) err("$p/bubbles", "has more than ${OmcLimits.BUBBLES_PER_PAGE} bubbles")
        val ids = HashSet<String>()
        pg.bubbles.forEachIndexed { j, b ->
            val q = "$p/bubbles/$j"
            if (b.id in ids) warn("$q/id", "duplicate bubble id \"${b.id}\"")
            ids.add(b.id)
            if (b.order in orders) warn("$q/order", "repeats the reading order ${b.order}")
            orders.add(b.order)
            if (!listOf(b.x, b.y, b.w, b.h).all(::num)) err(q, "x, y, w and h must be numbers")
            else if (b.w <= 0 || b.h <= 0) warn(q, "has a non-positive size")
            else if (b.x < -1 || b.y < -1 || b.x + b.w > pg.width + 1 || b.y + b.h > pg.height + 1) warn(q, "extends past the page edge")
            if (!num(b.fontSize) || b.fontSize <= 0) err("$q/fontSize", "must be a positive number")
            if (!HEX.matches(b.fillColor)) err("$q/fillColor", "must be #RRGGBB or #RRGGBBAA")
            if (b.textColor != null && !HEX6.matches(b.textColor)) err("$q/textColor", "must be #RRGGBB")
            val stroke = b.stroke
            if (stroke != null && (!HEX.matches(stroke.color) || !num(stroke.width))) err("$q/stroke", "needs a colour and a numeric width")
            if (!b.fontId.isNullOrEmpty() && b.fontId !in fontIds) warn("$q/fontId", "names no font \"${b.fontId}\"")
            for ((l, id) in b.fontIds.orEmpty()) if (id !in fontIds) warn("$q/fontIds/$l", "names no font \"$id\"")
            if (b.shape == BubbleShape.POLYGON) {
                val pts = b.points
                if (pts == null || pts.size < 3) {
                    err("$q/points", "a polygon needs at least three points")
                } else {
                    val xs = pts.map { it.x }
                    val ys = pts.map { it.y }
                    fun near(a: Double, z: Double) = Math.abs(a - z) <= 0.5
                    if (!(near(b.x, xs.min()) && near(b.y, ys.min()) && near(b.x + b.w, xs.max()) && near(b.y + b.h, ys.max()))) {
                        err(q, "x/y/w/h must be the bounding box of points")
                    }
                    if (b.textBox == null) warn("$q/textBox", "polygon bubbles should set textBox (spec §5.1)")
                }
            }
            if (b.maskMode == MaskMode.PATCH) path("$q/patchPath", b.patchPath, true)
            else if (!b.patchPath.isNullOrEmpty()) path("$q/patchPath", b.patchPath, false)
            val tb = b.textBox
            if (tb != null && !(listOf(tb.x, tb.y, tb.w, tb.h).all(::num) && tb.w > 0 && tb.h > 0)) err("$q/textBox", "needs finite x, y and positive w, h")
            for ((l, t) in b.translations) {
                if (!TAG.matches(l)) err("$q/translations/$l", "key is not a BCP 47 tag")
                else if (hasText(t) && lower(l) !in known) warn("$q/translations/$l", "language is not in availableLanguages")
                if (t.contains('\r')) err("$q/translations/$l", "must not contain U+000D")
            }
            if (b.sourceText?.contains('\r') == true) err("$q/sourceText", "must not contain U+000D")
        }
    }

    val used = requiredFeatures(m)
    for (f in m.requires.orEmpty()) {
        if (f !in OMC_FEATURES) warn("/requires", "needs \"$f\", a feature this library does not know; the chapter may not display as intended")
        else if (f !in used) err("/requires", "lists \"$f\", which the file does not use")
    }
    for (f in used) if (f !in m.requires.orEmpty()) warn("/requires", "should list \"$f\"")
    m.credits.orEmpty().forEachIndexed { i, c ->
        if (c.name.isEmpty()) err("/credits/$i/name", "is required")
        if (c.role !in CREDIT_ROLES) warn("/credits/$i/role", "unknown role \"${c.role}\" is read as \"other\"")
    }
    return issues
}

/** Features the language tracks use (spec §7.3), in spec order. `sourceText` does not count. */
public fun requiredFeatures(m: OmcManifest): List<String> {
    val used = HashSet<String>()
    for (p in m.pages) {
        for (b in p.bubbles) {
            if (b.shape == BubbleShape.POLYGON) used.add("polygon")
            if (b.maskMode == MaskMode.PATCH) used.add("patch")
            if (b.rotation.let { it != null && it != 0.0 && !it.isNaN() }) used.add("rotation")
            if (b.stroke != null && b.stroke.width > 0) used.add("stroke")
            if (!b.fontIds.isNullOrEmpty()) used.add("fontIds")
            if (!b.textColor.isNullOrEmpty()) used.add("textColor")
            if (b.textBox != null) used.add("textBox")
            if (!b.writingMode.isNullOrEmpty() && b.writingMode != WritingMode.AUTO) used.add("writingMode")
            val texts = b.translations.values
            if (texts.any(::hasMarkup)) used.add("richText")
            if (texts.any(::hasRuby)) used.add("ruby")
        }
    }
    return OMC_FEATURES.filter { it in used }
}

/** Every archive path the manifest references, in the order the writer stores them. */
public fun referencedPaths(m: OmcManifest): List<String> {
    val out = LinkedHashSet<String>()
    m.series.coverPath?.takeIf { it.isNotEmpty() }?.let(out::add)
    m.chapter.coverPath?.takeIf { it.isNotEmpty() }?.let(out::add)
    for (f in m.fonts) out.add(f.filePath)
    for (p in m.pages) {
        out.add(p.imagePath)
        for (b in p.bubbles) b.patchPath?.takeIf { it.isNotEmpty() }?.let(out::add)
    }
    return out.toList()
}

// ---------------------------------------------------------------------------
// Tracks (spec §4)
// ---------------------------------------------------------------------------

/** The tracks a reader offers: `raw` first, then every typeset language. */
public fun tracksOf(m: OmcManifest): List<String> = listOf(RAW_TRACK) + m.chapter.availableLanguages

/** Whether the learner view (spec §4.1) has anything to show. */
public fun hasLearnerView(m: OmcManifest): Boolean = m.pages.any { p -> p.bubbles.any { hasText(it.sourceText) } }

/**
 * The text a bubble shows in a track, or null when it is left as the page image shows it.
 * Only that language: never a substitute (spec §4). `learner` gives `sourceText` (spec §4.1).
 */
public fun letteringFor(b: OmcBubble, track: String): String? {
    if (track == RAW_TRACK) return null
    if (track == LEARNER_VIEW) return if (hasText(b.sourceText)) b.sourceText else null
    val exact = b.translations[track]
    if (exact != null) return if (hasText(exact)) exact else null
    // Tags compare case-insensitively (spec §2.3).
    val key = b.translations.keys.firstOrNull { lower(it) == lower(track) } ?: return null
    return b.translations[key]?.takeIf(::hasText)
}

/** The language used to lay out a track's text (the source language, or `und`, for the learner view). */
public fun layoutLanguage(m: OmcManifest, track: String): String =
    if (track == LEARNER_VIEW) m.chapter.sourceLanguage?.takeIf { it.isNotEmpty() } ?: "und" else track

/** Bubbles in ascending reading order (stable for equal orders). */
public fun sortedBubbles(page: OmcPage): List<OmcBubble> = page.bubbles.sortedBy { it.order }

/** Credits that apply to a track: chapter-wide ones and those for that language (spec §6). */
public fun creditsFor(m: OmcManifest, track: String): List<OmcCredit> =
    m.credits.orEmpty().filter { it.language.isNullOrEmpty() || lower(it.language) == lower(track) }

// ---------------------------------------------------------------------------
// Spreads (spec §2.4)
// ---------------------------------------------------------------------------

/** One view of a two-page layout (spec §2.4); see [spreadsOf]. */
public data class Spread(
    /** Page indices (0-based) in reading order: one page, or two. */
    val pages: List<Int>,
    /** Page index shown on the left; null for a single page. */
    val left: Int?,
    /** Page index shown on the right; null for a single page. */
    val right: Int?,
)

/**
 * A stable key for a chapter, for saving reading progress or bookmarks: series id (or title),
 * volume and number. The same key the desktop reader uses, so they stay comparable.
 */
public fun chapterKey(m: OmcManifest): String {
    val series = m.series.id.ifEmpty { m.series.title.ifEmpty { "untitled" } }
    return "$series#${m.chapter.volume?.let(::jsNum) ?: ""}#${jsNum(m.chapter.number)}"
}

/**
 * Groups pages for a two-page view: spread pages stand alone, the first page stands alone
 * unless `spreadStart` is `paired`, the rest pair in order. `readingDirection` decides sides.
 */
public fun spreadsOf(m: OmcManifest): List<Spread> {
    val rtl = m.series.readingDirection == ReadingDirection.RTL
    val out = ArrayList<Spread>()
    var i = 0
    val n = m.pages.size
    if (n > 0 && m.chapter.spreadStart != SpreadStart.PAIRED) out.add(Spread(listOf(i++), null, null))
    while (i < n) {
        if (m.pages[i].isSpread || i + 1 >= n || m.pages[i + 1].isSpread) {
            out.add(Spread(listOf(i++), null, null))
            continue
        }
        out.add(Spread(listOf(i, i + 1), if (rtl) i + 1 else i, if (rtl) i else i + 1))
        i += 2
    }
    return out
}

// ---------------------------------------------------------------------------
// Fonts (spec §5.2)
// ---------------------------------------------------------------------------

private fun primary(lang: String) = lower(lang.split("-")[0])

/** Whether a language tag is Chinese, Japanese or Korean (spec §5.3 line breaking). */
public fun isCjk(lang: String): Boolean = primary(lang) in listOf("ja", "zh", "ko")

/** True when the font declares no languages, the exact tag, or the tag's primary subtag. */
public fun fontCovers(f: OmcFont, lang: String): Boolean {
    if (f.langCodes.isEmpty()) return true
    val want = lower(lang)
    val base = want.split("-")[0]
    return f.langCodes.any { val have = lower(it); have == want || have == base }
}

/** `fontIds[L]` → `fontId` → a font of the bubble's role covering L → a `general` font covering L → null. */
public fun resolveFontId(b: OmcBubble, lang: String, fonts: List<OmcFont>): String? {
    fun known(id: String?) = if (!id.isNullOrEmpty() && fonts.any { it.id == id }) id else null
    val exactKey = b.fontIds?.keys?.firstOrNull { lower(it) == lower(lang) }
    return known(exactKey?.let { b.fontIds!![it] })
        ?: known(b.fontId)
        ?: fonts.firstOrNull { it.role == b.role && fontCovers(it, lang) }?.id
        ?: fonts.firstOrNull { it.role == BubbleRole.GENERAL && fontCovers(it, lang) }?.id
}

private val FALLBACK = mapOf(
    "ja" to "\"Hiragino Sans\", \"Yu Gothic\", \"Noto Sans JP\", \"Noto Sans CJK JP\", Meiryo, sans-serif",
    "zh" to "\"PingFang SC\", \"Microsoft YaHei\", \"Noto Sans SC\", \"Noto Sans CJK SC\", sans-serif",
    "ko" to "\"Apple SD Gothic Neo\", \"Malgun Gothic\", \"Noto Sans KR\", \"Noto Sans CJK KR\", sans-serif",
    "latin" to "\"Comic Neue\", \"Comic Sans MS\", \"Segoe UI\", Roboto, \"Helvetica Neue\", sans-serif",
)

/**
 * A system font stack for a language, as a CSS `font-family` list (the same strings as the
 * JavaScript library). On Android, [io.github.filipeneves.omc.FontSpec] carries it for
 * measurers that want it; the Android renderer uses the system default with the language's
 * locale instead.
 */
public fun fallbackFonts(lang: String): String = FALLBACK[primary(lang)] ?: FALLBACK.getValue("latin")

// ---------------------------------------------------------------------------
// Colour and geometry
// ---------------------------------------------------------------------------

private val HEX_PREFIX = Regex("^#?([0-9a-fA-F]{6})")

/** WCAG 2 relative luminance of `#RRGGBB[AA]` (alpha ignored). Anything else reads as white. */
public fun luminance(hex: String): Double {
    val v = HEX_PREFIX.find(jsTrim(hex))?.groupValues?.get(1) ?: "ffffff"
    fun lin(i: Int): Double {
        val c = v.substring(i, i + 2).toInt(16) / 255.0
        return if (c <= 0.03928) c / 12.92 else jsPow((c + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * lin(0) + 0.7152 * lin(2) + 0.0722 * lin(4)
}

/**
 * Text colour (spec §5.2): `textColor`, else black when the fill's luminance is above 0.4 and
 * white otherwise. [blackAndWhite] thresholds the result for E-Ink.
 */
public fun textColorOf(b: OmcBubble, blackAndWhite: Boolean = false): String {
    val c = b.textColor ?: if (luminance(b.fillColor) > 0.4) "#000000" else "#FFFFFF"
    return if (blackAndWhite) (if (luminance(c) > 0.4) "#FFFFFF" else "#000000") else c
}

/** The rectangle text is laid out in (spec §5.1). */
public fun textBoxOf(b: OmcBubble): Rect {
    val t = b.textBox
    if (t != null && t.x.isFinite() && t.y.isFinite() && t.w.isFinite() && t.h.isFinite() && t.w > 0 && t.h > 0) {
        return Rect(t.x, t.y, maxOf(4.0, t.w), maxOf(4.0, t.h))
    }
    val curved = b.shape != BubbleShape.RECT
    val ix = if (curved) b.w * 0.146 else minOf(b.w * 0.06, 24.0)
    val iy = if (curved) b.h * 0.146 else minOf(b.h * 0.06, 24.0)
    return Rect(b.x + ix, b.y + iy, maxOf(4.0, b.w - ix * 2), maxOf(4.0, b.h - iy * 2))
}

/** The outline of a mask, in image space: what [maskPath] writes as SVG path data. */
public sealed class MaskGeometry {
    /** The ellipse inscribed in a box. */
    public data class Ellipse(
        /** Left. */
        val x: Double,
        /** Top. */
        val y: Double,
        /** Width. */
        val w: Double,
        /** Height. */
        val h: Double,
    ) : MaskGeometry()

    /** A rectangle. */
    public data class Box(
        /** Left. */
        val x: Double,
        /** Top. */
        val y: Double,
        /** Width. */
        val w: Double,
        /** Height. */
        val h: Double,
    ) : MaskGeometry()

    /** A closed polygon. */
    public data class Polygon(
        /** The corners in order. */
        val points: List<Point>,
    ) : MaskGeometry()
}

/**
 * The mask outline of a bubble. [grow] offsets it outwards: boxes grow on every side, polygon
 * points move away from their centroid.
 */
public fun maskGeometry(b: OmcBubble, grow: Double = 0.0): MaskGeometry {
    val pts = b.points
    if (b.shape == BubbleShape.POLYGON && pts != null && pts.size >= 3) {
        if (grow == 0.0) return MaskGeometry.Polygon(pts)
        var sx = 0.0
        var sy = 0.0
        for (p in pts) sx += p.x
        for (p in pts) sy += p.y
        val cx = sx / pts.size
        val cy = sy / pts.size
        return MaskGeometry.Polygon(
            pts.map { (x, y) ->
                val d = StrictMath.hypot(x - cx, y - cy).let { if (it == 0.0 || it.isNaN()) 1.0 else it }
                Point(x + ((x - cx) / d) * grow, y + ((y - cy) / d) * grow)
            },
        )
    }
    val x = b.x - grow
    val y = b.y - grow
    val w = b.w + grow * 2
    val h = b.h + grow * 2
    return if (b.shape == BubbleShape.RECT) MaskGeometry.Box(x, y, w, h) else MaskGeometry.Ellipse(x, y, w, h)
}

private fun r2(n: Double): String = if (n.isNaN()) "NaN" else jsNum(Math.round(n * 100).toDouble() / 100)

/** SVG path data of the mask outline. [grow] offsets it outwards. */
public fun maskPath(b: OmcBubble, grow: Double = 0.0): String = when (val g = maskGeometry(b, grow)) {
    is MaskGeometry.Polygon -> "M" + g.points.joinToString("L") { "${r2(it.x)} ${r2(it.y)}" } + "Z"
    is MaskGeometry.Box -> "M${r2(g.x)} ${r2(g.y)}H${r2(g.x + g.w)}V${r2(g.y + g.h)}H${r2(g.x)}Z"
    is MaskGeometry.Ellipse -> {
        val rx = g.w / 2
        val ry = g.h / 2
        "M${r2(g.x)} ${r2(g.y + ry)}A${r2(rx)} ${r2(ry)} 0 1 0 ${r2(g.x + g.w)} ${r2(g.y + ry)}A${r2(rx)} ${r2(ry)} 0 1 0 ${r2(g.x)} ${r2(g.y + ry)}Z"
    }
}

/** Whether a point in image space lies inside a bubble's mask. */
public fun bubbleContains(b: OmcBubble, px: Double, py: Double): Boolean {
    if (px < b.x || py < b.y || px > b.x + b.w || py > b.y + b.h) return false
    if (b.shape == BubbleShape.RECT) return true
    val pts = b.points
    if (b.shape == BubbleShape.POLYGON && pts != null && pts.size >= 3) {
        var inside = false
        var j = pts.size - 1
        for (i in pts.indices) {
            val (xi, yi) = pts[i]
            val (xj, yj) = pts[j]
            if ((yi > py) != (yj > py) && px < ((xj - xi) * (py - yi)) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }
    val nx = (px - (b.x + b.w / 2)) / (b.w / 2)
    val ny = (py - (b.y + b.h / 2)) / (b.h / 2)
    return nx * nx + ny * ny <= 1
}

/** The bubble drawn on top at a point in image space (the highest reading order wins), or null. */
public fun bubbleAt(bubbles: List<OmcBubble>, x: Double, y: Double): OmcBubble? {
    var hit: OmcBubble? = null
    for (b in bubbles) if (bubbleContains(b, x, y) && (hit == null || b.order >= hit.order)) hit = b
    return hit
}
