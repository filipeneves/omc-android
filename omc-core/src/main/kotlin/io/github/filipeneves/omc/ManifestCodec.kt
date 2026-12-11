package io.github.filipeneves.omc

import io.github.filipeneves.omc.json.Json
import io.github.filipeneves.omc.json.JsonArray
import io.github.filipeneves.omc.json.JsonBool
import io.github.filipeneves.omc.json.JsonNull
import io.github.filipeneves.omc.json.JsonNumber
import io.github.filipeneves.omc.json.JsonObject
import io.github.filipeneves.omc.json.JsonString
import io.github.filipeneves.omc.json.JsonValue

/**
 * Converts between `manifest.json` and [OmcManifest].
 *
 * Reading is lenient, as a reader must be (spec §7.1): a member of the wrong type reads as its
 * default (a string as "", a required number as NaN, an optional one as null), so that
 * [validateManifest] reports it instead of the read failing. Unknown members go to `extra`.
 *
 * Writing puts members in the order of the specification's example, then the `extra` members.
 * Optional members that are null are left out, except `credits[].language`, written as null
 * (the whole chapter) as in the specification's example.
 */
public object ManifestCodec {
    /** Parses `manifest.json` text. Throws [io.github.filipeneves.omc.json.JsonParseException]. */
    public fun parse(text: String): OmcManifest {
        val v = Json.parse(text.removePrefix("﻿"), OmcLimits.JSON_DEPTH)
        require(v is JsonObject) { "manifest.json is not an object" }
        return fromJson(v)
    }

    /** Serialises a manifest as `JSON.stringify(manifest, null, indent)` would. */
    public fun stringify(m: OmcManifest, indent: Int = 2): String = Json.stringify(toJson(m), indent)

    /** Reads a manifest from a parsed JSON object. */
    public fun fromJson(o: JsonObject): OmcManifest = OmcManifest(
        specVersion = when (val v = o["specVersion"]) {
            is JsonString -> v.value
            is JsonNumber -> jsNum(v.value)
            else -> ""
        },
        series = (o["series"] as? JsonObject)?.let(::series) ?: OmcSeries(readingDirection = ""),
        chapter = (o["chapter"] as? JsonObject)?.let(::chapter) ?: OmcChapter(number = Double.NaN),
        fonts = (o["fonts"] as? JsonArray)?.items?.mapNotNull { (it as? JsonObject)?.let(::font) } ?: emptyList(),
        pages = (o["pages"] as? JsonArray)?.items?.map { (it as? JsonObject)?.let(::page) ?: page(JsonObject(emptyMap())) } ?: emptyList(),
        styles = (o["styles"] as? JsonArray)?.items?.mapNotNull { (it as? JsonObject)?.let(::style) },
        requires = (o["requires"] as? JsonArray)?.items?.mapNotNull { (it as? JsonString)?.value },
        credits = (o["credits"] as? JsonArray)?.items?.mapNotNull { (it as? JsonObject)?.let(::credit) },
        rights = (o["rights"] as? JsonObject)?.let(::rights),
        extra = extra(o, MANIFEST_KEYS),
    )

    /** Writes a manifest as a JSON object. */
    public fun toJson(m: OmcManifest): JsonObject = obj(m.extra) {
        put("specVersion", JsonString(m.specVersion))
        put("series", series(m.series))
        put("chapter", chapter(m.chapter))
        put("fonts", JsonArray(m.fonts.map(::font)))
        put("pages", JsonArray(m.pages.map(::page)))
        m.styles?.let { put("styles", JsonArray(it.map(::style))) }
        m.requires?.let { put("requires", JsonArray(it.map(::JsonString))) }
        m.credits?.let { put("credits", JsonArray(it.map(::credit))) }
        m.rights?.let { put("rights", rights(it)) }
    }

    /** Reads one bubble from JSON (for tests and tools). */
    internal fun bubbleFromJson(o: JsonObject): OmcBubble = bubble(o)

    /** Reads one font from JSON (for tests and tools). */
    internal fun fontFromJson(o: JsonObject): OmcFont = font(o)

    // ---------------------------------------------------------------- reading

    private val MANIFEST_KEYS = setOf("specVersion", "series", "chapter", "fonts", "pages", "styles", "requires", "credits", "rights")
    private val SERIES_KEYS = setOf("id", "title", "originalTitle", "author", "artist", "publisher", "genres", "synopsis", "readingDirection", "coverPath")
    private val CHAPTER_KEYS = setOf("number", "volume", "title", "releaseDate", "coverPath", "defaultLanguage", "availableLanguages", "sourceLanguage", "spreadStart")
    private val FONT_KEYS = setOf("id", "name", "role", "langCodes", "filePath", "format")
    private val PAGE_KEYS = setOf("index", "imagePath", "width", "height", "isSpread", "grayscale", "bubbles")
    private val BUBBLE_KEYS = setOf(
        "id", "order", "role", "shape", "x", "y", "w", "h", "fillColor", "fontId", "fontSize", "align", "translations", "notes",
        "sourceText", "feather", "points", "maskMode", "patchPath", "rotation", "stroke", "fontIds", "review", "writingMode",
        "textColor", "textBox",
    )
    private val STYLE_KEYS = setOf("id", "name", "role", "fontId", "fontSize", "align", "fillColor", "maskMode", "feather", "stroke")
    private val STROKE_KEYS = setOf("color", "width")
    private val CREDIT_KEYS = setOf("role", "name", "language")
    private val RIGHTS_KEYS = setOf("artwork", "translations")
    private val ENTRY_KEYS = setOf("holder", "license")

    private fun extra(o: JsonObject, known: Set<String>): Map<String, JsonValue> =
        o.members.filterKeys { it !in known }

    private fun str(o: JsonObject, k: String, default: String = ""): String = (o[k] as? JsonString)?.value ?: default
    private fun strOrNull(o: JsonObject, k: String): String? = (o[k] as? JsonString)?.value
    private fun num(o: JsonObject, k: String): Double = (o[k] as? JsonNumber)?.value ?: Double.NaN
    private fun numOrNull(o: JsonObject, k: String): Double? = (o[k] as? JsonNumber)?.value
    private fun int(o: JsonObject, k: String): Int = (o[k] as? JsonNumber)?.value?.let { if (it.isFinite()) it.toInt() else 0 } ?: 0
    private fun strings(o: JsonObject, k: String): List<String>? = (o[k] as? JsonArray)?.items?.mapNotNull { (it as? JsonString)?.value }
    private fun stringMap(o: JsonObject, k: String): Map<String, String>? =
        (o[k] as? JsonObject)?.members?.entries?.mapNotNull { (key, v) -> (v as? JsonString)?.let { key to it.value } }?.toMap(LinkedHashMap())

    /** JavaScript truthiness, for `!!value`. */
    private fun truthy(v: JsonValue?): Boolean = when (v) {
        null, JsonNull -> false
        is JsonBool -> v.value
        is JsonNumber -> v.value != 0.0 && !v.value.isNaN()
        is JsonString -> v.value.isNotEmpty()
        else -> true
    }

    private fun series(o: JsonObject) = OmcSeries(
        id = str(o, "id"),
        title = str(o, "title"),
        originalTitle = str(o, "originalTitle"),
        author = str(o, "author"),
        artist = str(o, "artist"),
        publisher = str(o, "publisher"),
        genres = strings(o, "genres") ?: emptyList(),
        synopsis = str(o, "synopsis"),
        readingDirection = str(o, "readingDirection"),
        coverPath = strOrNull(o, "coverPath"),
        extra = extra(o, SERIES_KEYS),
    )

    private fun chapter(o: JsonObject) = OmcChapter(
        number = num(o, "number"),
        volume = numOrNull(o, "volume"),
        title = str(o, "title"),
        releaseDate = str(o, "releaseDate"),
        coverPath = strOrNull(o, "coverPath"),
        defaultLanguage = str(o, "defaultLanguage"),
        availableLanguages = strings(o, "availableLanguages") ?: emptyList(),
        sourceLanguage = strOrNull(o, "sourceLanguage"),
        spreadStart = strOrNull(o, "spreadStart"),
        extra = extra(o, CHAPTER_KEYS),
    )

    private fun font(o: JsonObject) = OmcFont(
        id = str(o, "id"),
        name = str(o, "name"),
        role = str(o, "role"),
        langCodes = strings(o, "langCodes") ?: emptyList(),
        filePath = str(o, "filePath"),
        format = str(o, "format"),
        extra = extra(o, FONT_KEYS),
    )

    private fun page(o: JsonObject) = OmcPage(
        index = int(o, "index"),
        imagePath = str(o, "imagePath"),
        width = num(o, "width"),
        height = num(o, "height"),
        isSpread = truthy(o["isSpread"]),
        grayscale = truthy(o["grayscale"]),
        bubbles = (o["bubbles"] as? JsonArray)?.items?.map { (it as? JsonObject)?.let(::bubble) ?: bubble(JsonObject(emptyMap())) } ?: emptyList(),
        extra = extra(o, PAGE_KEYS),
    )

    private fun stroke(o: JsonObject) = TextStroke(color = str(o, "color"), width = num(o, "width"), extra = extra(o, STROKE_KEYS))

    private fun rect(o: JsonObject) = Rect(num(o, "x"), num(o, "y"), num(o, "w"), num(o, "h"))

    private fun bubble(o: JsonObject) = OmcBubble(
        id = str(o, "id"),
        order = int(o, "order"),
        role = str(o, "role"),
        shape = str(o, "shape"),
        x = num(o, "x"),
        y = num(o, "y"),
        w = num(o, "w"),
        h = num(o, "h"),
        fillColor = str(o, "fillColor"),
        fontId = strOrNull(o, "fontId"),
        fontSize = num(o, "fontSize"),
        align = str(o, "align"),
        translations = stringMap(o, "translations") ?: emptyMap(),
        notes = stringMap(o, "notes") ?: emptyMap(),
        sourceText = strOrNull(o, "sourceText"),
        feather = numOrNull(o, "feather"),
        points = (o["points"] as? JsonArray)?.items?.map { p ->
            val xy = (p as? JsonArray)?.items
            Point((xy?.getOrNull(0) as? JsonNumber)?.value ?: Double.NaN, (xy?.getOrNull(1) as? JsonNumber)?.value ?: Double.NaN)
        },
        maskMode = strOrNull(o, "maskMode"),
        patchPath = strOrNull(o, "patchPath"),
        rotation = numOrNull(o, "rotation"),
        stroke = (o["stroke"] as? JsonObject)?.let(::stroke),
        fontIds = stringMap(o, "fontIds"),
        review = stringMap(o, "review"),
        writingMode = strOrNull(o, "writingMode"),
        textColor = strOrNull(o, "textColor"),
        textBox = (o["textBox"] as? JsonObject)?.let(::rect),
        extra = extra(o, BUBBLE_KEYS),
    )

    private fun style(o: JsonObject) = OmcStyle(
        id = str(o, "id"),
        name = str(o, "name"),
        role = str(o, "role"),
        fontId = strOrNull(o, "fontId"),
        fontSize = num(o, "fontSize"),
        align = str(o, "align"),
        fillColor = str(o, "fillColor"),
        maskMode = strOrNull(o, "maskMode"),
        feather = numOrNull(o, "feather"),
        stroke = (o["stroke"] as? JsonObject)?.let(::stroke),
        extra = extra(o, STYLE_KEYS),
    )

    private fun credit(o: JsonObject) = OmcCredit(
        role = str(o, "role"),
        name = str(o, "name"),
        language = strOrNull(o, "language"),
        extra = extra(o, CREDIT_KEYS),
    )

    private fun entry(o: JsonObject) = OmcRightsEntry(holder = str(o, "holder"), license = strOrNull(o, "license"), extra = extra(o, ENTRY_KEYS))

    private fun rights(o: JsonObject) = OmcRights(
        artwork = (o["artwork"] as? JsonObject)?.let(::entry),
        translations = (o["translations"] as? JsonObject)?.members?.entries
            ?.mapNotNull { (k, v) -> (v as? JsonObject)?.let { k to entry(it) } }?.toMap(LinkedHashMap()),
        extra = extra(o, RIGHTS_KEYS),
    )

    // ---------------------------------------------------------------- writing

    private class Builder {
        val map = LinkedHashMap<String, JsonValue>()
        fun put(k: String, v: JsonValue) {
            map[k] = v
        }
    }

    private inline fun obj(extra: Map<String, JsonValue>, block: Builder.() -> Unit): JsonObject {
        val b = Builder()
        b.block()
        for ((k, v) in extra) if (k !in b.map) b.map[k] = v
        return JsonObject(b.map)
    }

    private fun s(v: String?): JsonValue = v?.let(::JsonString) ?: JsonNull
    private fun n(v: Double?): JsonValue = v?.let(::JsonNumber) ?: JsonNull
    private fun strs(v: List<String>): JsonValue = JsonArray(v.map(::JsonString))
    private fun smap(v: Map<String, String>): JsonValue = JsonObject(v.mapValues { JsonString(it.value) })

    private fun series(v: OmcSeries) = obj(v.extra) {
        put("id", s(v.id))
        put("title", s(v.title))
        put("originalTitle", s(v.originalTitle))
        put("author", s(v.author))
        put("artist", s(v.artist))
        put("publisher", s(v.publisher))
        put("genres", strs(v.genres))
        put("synopsis", s(v.synopsis))
        put("readingDirection", s(v.readingDirection))
        put("coverPath", s(v.coverPath))
    }

    private fun chapter(v: OmcChapter) = obj(v.extra) {
        put("number", n(v.number))
        put("volume", n(v.volume))
        put("title", s(v.title))
        put("releaseDate", s(v.releaseDate))
        put("coverPath", s(v.coverPath))
        put("defaultLanguage", s(v.defaultLanguage))
        put("availableLanguages", strs(v.availableLanguages))
        v.sourceLanguage?.let { put("sourceLanguage", s(it)) }
        v.spreadStart?.let { put("spreadStart", s(it)) }
    }

    private fun font(v: OmcFont) = obj(v.extra) {
        put("id", s(v.id))
        put("name", s(v.name))
        put("role", s(v.role))
        put("langCodes", strs(v.langCodes))
        put("filePath", s(v.filePath))
        put("format", s(v.format))
    }

    private fun stroke(v: TextStroke) = obj(v.extra) {
        put("color", s(v.color))
        put("width", n(v.width))
    }

    private fun rect(v: Rect) = JsonObject(linkedMapOf("x" to n(v.x), "y" to n(v.y), "w" to n(v.w), "h" to n(v.h)))

    private fun bubble(v: OmcBubble) = obj(v.extra) {
        put("id", s(v.id))
        put("order", JsonNumber(v.order.toDouble()))
        put("role", s(v.role))
        put("shape", s(v.shape))
        put("x", n(v.x))
        put("y", n(v.y))
        put("w", n(v.w))
        put("h", n(v.h))
        put("fillColor", s(v.fillColor))
        put("fontId", s(v.fontId))
        put("fontSize", n(v.fontSize))
        put("align", s(v.align))
        put("translations", smap(v.translations))
        put("notes", smap(v.notes))
        v.sourceText?.let { put("sourceText", s(it)) }
        v.feather?.let { put("feather", n(it)) }
        v.points?.let { pts -> put("points", JsonArray(pts.map { JsonArray(listOf(JsonNumber(it.x), JsonNumber(it.y))) })) }
        v.maskMode?.let { put("maskMode", s(it)) }
        v.patchPath?.let { put("patchPath", s(it)) }
        v.rotation?.let { put("rotation", n(it)) }
        v.stroke?.let { put("stroke", stroke(it)) }
        v.fontIds?.let { put("fontIds", smap(it)) }
        v.review?.let { put("review", smap(it)) }
        v.writingMode?.let { put("writingMode", s(it)) }
        v.textColor?.let { put("textColor", s(it)) }
        v.textBox?.let { put("textBox", rect(it)) }
    }

    private fun page(v: OmcPage) = obj(v.extra) {
        put("index", JsonNumber(v.index.toDouble()))
        put("imagePath", s(v.imagePath))
        put("width", n(v.width))
        put("height", n(v.height))
        put("isSpread", JsonBool(v.isSpread))
        put("grayscale", JsonBool(v.grayscale))
        put("bubbles", JsonArray(v.bubbles.map(::bubble)))
    }

    private fun style(v: OmcStyle) = obj(v.extra) {
        put("id", s(v.id))
        put("name", s(v.name))
        put("role", s(v.role))
        put("fontId", s(v.fontId))
        put("fontSize", n(v.fontSize))
        put("align", s(v.align))
        put("fillColor", s(v.fillColor))
        v.maskMode?.let { put("maskMode", s(it)) }
        v.feather?.let { put("feather", n(it)) }
        v.stroke?.let { put("stroke", stroke(it)) }
    }

    private fun credit(v: OmcCredit) = obj(v.extra) {
        put("role", s(v.role))
        put("name", s(v.name))
        put("language", s(v.language))
    }

    private fun entry(v: OmcRightsEntry) = obj(v.extra) {
        put("holder", s(v.holder))
        put("license", s(v.license))
    }

    private fun rights(v: OmcRights) = obj(v.extra) {
        v.artwork?.let { put("artwork", entry(it)) }
        v.translations?.let { t -> put("translations", JsonObject(t.mapValues { entry(it.value) })) }
    }
}
