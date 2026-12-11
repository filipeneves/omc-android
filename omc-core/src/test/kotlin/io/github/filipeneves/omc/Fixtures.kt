package io.github.filipeneves.omc

// Shared fixtures, as in the JavaScript tests' helpers.mjs: a tiny valid PNG header, a
// manifest, and a measurer with known widths.

/** A PNG with the given size (signature + IHDR + IEND; enough for header checks, not decodable). */
fun png(width: Long, height: Long): ByteArray {
    fun u32(v: Long) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    fun chunk(type: String, body: ByteArray): ByteArray {
        val typed = type.toByteArray(Charsets.US_ASCII) + body
        return u32(body.size.toLong()) + typed + u32(crc32(typed))
    }
    val ihdr = u32(width) + u32(height) + byteArrayOf(8, 0, 0, 0, 0)
    val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
    return sig + chunk("IHDR", ihdr) + chunk("IEND", ByteArray(0))
}

fun bubble(): OmcBubble = OmcBubble(
    id = "b1",
    order = 1,
    role = "dialogue",
    shape = "ellipse",
    x = 100.0,
    y = 100.0,
    w = 200.0,
    h = 300.0,
    fillColor = "#FFFFFF",
    fontId = null,
    fontSize = 20.0,
    align = "center",
    translations = linkedMapOf("en" to "Senpai... is it really here?", "pt-BR" to "Senpai... é mesmo aqui?"),
    notes = linkedMapOf("en" to "Senpai: an upperclassman."),
    sourceText = "{先輩|せんぱい}…本当にここですか？",
)

fun manifest(): OmcManifest = OmcManifest(
    specVersion = "1.0.0",
    series = OmcSeries(
        id = "lanterns",
        title = "Lanterns of the Night Ward",
        originalTitle = "夜回りの灯",
        readingDirection = "rtl",
        coverPath = null,
    ),
    chapter = OmcChapter(
        number = 1.0,
        volume = 1.0,
        title = "The Lanterns Light Themselves",
        releaseDate = "2026-12-02",
        coverPath = null,
        defaultLanguage = "en",
        availableLanguages = listOf("en", "pt-BR"),
        sourceLanguage = "ja",
    ),
    fonts = emptyList(),
    pages = listOf(
        OmcPage(1, "pages/001.png", 600.0, 850.0, isSpread = false, grayscale = true, bubbles = listOf(bubble())),
        OmcPage(2, "pages/002.png", 600.0, 850.0, isSpread = false, grayscale = true, bubbles = emptyList()),
    ),
)

fun files(): Map<String, ByteArray> = linkedMapOf("pages/001.png" to png(600, 850), "pages/002.png" to png(600, 850))

/** Replaces the bubbles of page [i]. */
fun OmcManifest.withBubbles(i: Int, vararg bubbles: OmcBubble): OmcManifest =
    copy(pages = pages.mapIndexed { k, p -> if (k == i) p.copy(bubbles = bubbles.toList()) else p })

private val PX = Regex("([\\d.]+)px")

/** Every character is 0.5 em wide; CJK characters (U+2E80 and up) are 1 em. Reads the size from the CSS shorthand, as the JS one does. */
val measurer = TextMeasurer { text, font ->
    val size = PX.find(font.css)!!.groupValues[1].toDouble()
    var s = 0.0
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        s += (if (cp >= 0x2e80) 1.0 else 0.5) * size
        i += Character.charCount(cp)
    }
    s
}
