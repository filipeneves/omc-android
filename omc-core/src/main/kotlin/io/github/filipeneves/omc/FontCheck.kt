package io.github.filipeneves.omc

/**
 * A structural check of an sfnt font (TrueType or OpenType) before it is handed to a font
 * engine: the table directory, every table's bounds, the required tables and the `head`
 * magic number. Returns null when the font passes, or the reason it does not.
 *
 * Spec §8.4 asks readers to load fonts through a sanitiser. Browsers have the OpenType
 * Sanitizer; Android has none, so `omc-android` runs this check first and drops fonts that
 * fail it. It is a guard against malformed files, not a full sanitiser.
 */
public fun sfntProblem(data: ByteArray): String? {
    val r = CachedReader(ByteArraySource(data))
    val n = data.size.toLong()
    if (n < 12) return "the file is too short"
    val version = r.u32be(0)
    if (version != 0x00010000L && version != 0x74727565L && version != 0x4F54544FL) return "it is not a TrueType or OpenType font"
    val numTables = r.u16be(4)
    if (numTables < 1 || numTables > 1024 || 12L + 16L * numTables > n) return "its table directory is damaged"
    val tables = HashMap<String, Pair<Long, Long>>()
    for (i in 0 until numTables) {
        val p = 12L + 16L * i
        val tag = String(CharArray(4) { r.u8(p + it).toChar() })
        if (tag.any { it.code < 0x20 || it.code > 0x7e }) return "a table has an invalid tag"
        val offset = r.u32be(p + 8)
        val length = r.u32be(p + 12)
        if (offset + length > n) return "table $tag runs past the end of the file"
        tables[tag] = offset to length
    }
    for (t in listOf("cmap", "head", "hhea", "hmtx", "maxp")) if (t !in tables) return "the required table $t is missing"
    if (!(("glyf" in tables && "loca" in tables) || "CFF " in tables || "CFF2" in tables)) return "it has no glyph outlines"
    val (headOffset, headLength) = tables.getValue("head")
    if (headLength < 54 || r.u32be(headOffset + 12) != 0x5F0F3CF5L) return "its head table is damaged"
    return null
}
