package io.github.filipeneves.omc

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileAndPlanTest {
    @Test
    fun `chapters open from a file and read entries in place`() {
        val f = File.createTempFile("omc", ".omc")
        try {
            val m = manifest()
            val big = png(600, 850) + ByteArray(200_000) { (it % 251).toByte() } // over the mmap threshold
            f.writeBytes(writeOmc(m, mapOf("pages/001.png" to big, "pages/002.png" to png(600, 850))).bytes)
            readOmc(f).use { file ->
                assertEquals("lanterns", file.manifest.series.id)
                assertContentEquals(big, file.read("pages/001.png"))
                val buf = file.buffer("pages/001.png")
                assertEquals(big.size, buf.remaining())
                assertEquals(big[150_000], buf.get(150_000))
                assertContentEquals(big, file.openStream("pages/001.png").readBytes())
                assertEquals("image/png", file.mediaType("pages/001.png"))
                assertEquals("invalid", assertFailsWith<OmcError> { file.read("nope") }.code)
            }
        } finally {
            f.delete()
        }
    }

    @Test
    fun `structural rejections`() {
        assertEquals("not-zip", assertFailsWith<OmcError> { readOmc(ByteArray(10)) }.code)
        assertEquals("not-zip", assertFailsWith<OmcError> { readOmc(ByteArray(100)) }.code)
        val ok = writeOmc(manifest(), files()).bytes
        // Data descriptor flag on the first local header.
        val dd = ok.copyOf().also { it[6] = 0x08 }
        assertEquals("data-descriptor", assertFailsWith<OmcError> { readOmc(dd) }.code)
        // Encryption flag in the central directory.
        val cd = ok.size - 22 - (46 * 4 + "mimetype".length + "manifest.json".length + "pages/001.png".length * 2)
        val enc = ok.copyOf().also { it[cd + 8] = 0x01 }
        assertEquals("encrypted", assertFailsWith<OmcError> { readOmc(enc) }.code)
        // Unix symlink.
        val sym = ok.copyOf().also {
            it[cd + 5] = 3
            it[cd + 40] = 0x00
            it[cd + 41] = 0xA0.toByte()
        }
        assertEquals("symlink", assertFailsWith<OmcError> { readOmc(sym) }.code)
        // ZIP64 marker.
        val z64 = ok.copyOf().also {
            it[it.size - 22 + 10] = 0xff.toByte()
            it[it.size - 22 + 11] = 0xff.toByte()
        }
        assertEquals("zip64", assertFailsWith<OmcError> { readOmc(z64) }.code)
        // A damaged central directory record.
        val cdStart = (ok[ok.size - 6].toInt() and 0xff) or ((ok[ok.size - 5].toInt() and 0xff) shl 8)
        val broken = ok.copyOf().also { it[cdStart] = 0 }
        assertEquals("corrupt", assertFailsWith<OmcError> { readOmc(broken) }.code)
        // A local header that names a different file.
        val renamed = ok.copyOf().also { it[30 + 3] = 'X'.code.toByte() }
        assertEquals("corrupt", assertFailsWith<OmcError> { readOmc(renamed) }.code)
    }

    @Test
    fun `manifest problems`() {
        fun arc(json: String) = writeZip(listOf(ZipInput("manifest.json", json.toByteArray())) + files().map { ZipInput(it.key, it.value) })
        assertEquals("manifest", assertFailsWith<OmcError> { readOmc(arc("{")) }.code)
        assertEquals("manifest", assertFailsWith<OmcError> { readOmc(arc("""{"specVersion":"1.0.0"}""")) }.code)
        assertEquals("limit", assertFailsWith<OmcError> { readOmc(arc("[".repeat(65) + "]".repeat(65))) }.code)
        assertEquals("version", assertFailsWith<OmcError> { readOmc(arc("""{"series":{},"chapter":{},"pages":[]}""")) }.code)
        val bad = writeZip(listOf(ZipInput("manifest.json", byteArrayOf(0xC3.toByte(), 0x28))))
        assertEquals("manifest", assertFailsWith<OmcError> { readOmc(bad) }.code)
        // A BOM and a duplicate key are warnings.
        val text = "\uFEFF" + manifest().toJson().toString().replaceFirst("{", "{\"specVersion\":\"1.0.0\",")
        val file = readOmc(arc(text))
        assertEquals("manifest.json starts with a byte-order mark.", file.warnings[0])
        assertEquals("manifest.json repeats the key \"specVersion\" in one object.", file.warnings[1])
    }

    @Test
    fun `image sniffing`() {
        assertEquals(ImageInfo("image/png", 600, 850, false), imageInfo(png(600, 850)))
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte(), 0, 4, 0, 0, 0xff.toByte(), 0xc0.toByte(), 0, 11, 8, 0x01, 0x2c, 0x00, 0xc8.toByte(), 3, 0, 0, 0)
        assertEquals(ImageInfo("image/jpeg", 200, 300, false), imageInfo(jpeg))
        val webp = "RIFF".toByteArray() + ByteArray(4) + "WEBPVP8X".toByteArray() + ByteArray(4) + byteArrayOf(0x02, 0, 0, 0, 99, 0, 0, 49, 0, 0)
        assertEquals(ImageInfo("image/webp", 100, 50, true), imageInfo(webp))
        assertNull(imageInfo("GIF89a".toByteArray()))
        assertTrue(fontMagicMatches("ttf", byteArrayOf(0, 1, 0, 0, 9)))
        assertTrue(fontMagicMatches("otf", "OTTO".toByteArray()))
        assertTrue(!fontMagicMatches("otf", "OTT".toByteArray()))
    }

    @Test
    fun `the page plan follows the rendering model`() {
        val sfx = bubble().copy(id = "s", order = 2, role = "sfx", translations = mapOf("en" to "BOOM"), notes = emptyMap(), feather = 4.0)
        val stroked = bubble().copy(id = "k", order = 3, stroke = TextStroke("#FFFFFF", 2.0), fillColor = "#101010", maskMode = "none", review = mapOf("en" to "draft"))
        val untranslated = bubble().copy(id = "u", order = 4, translations = mapOf("pt-BR" to "Oi"))
        val m = manifest().withBubbles(0, untranslated, stroked, sfx, bubble())
        val plan = planPage(m, emptyMap(), 0, RenderOptions(track = "en", scale = 0.5), measurer)
        assertEquals(300.0, plan.result.width)
        assertEquals(listOf("b1", "s", "k", "u"), plan.result.bubbles.map { it.id })
        assertEquals(listOf("b1", "s"), plan.masks.map { it.bubble.id }) // none: no mask; untranslated: nothing
        assertEquals(2.0, plan.masks[1].blur)
        assertEquals(listOf("b1", "s", "k"), plan.texts.map { it.bubble.id })
        assertEquals("#FFFFFF", plan.texts[1].halo) // sfx without stroke
        assertEquals("#FFFFFF", plan.texts[2].strokeColor)
        assertEquals("#FFFFFF", plan.texts[2].color)
        assertEquals("Senpai: an upperclassman.", plan.result.bubbles[0].note)
        assertTrue(plan.result.bubbles[2].draft)
        assertTrue(!plan.result.bubbles[3].lettered)

        val eink = planPage(m, emptyMap(), 0, RenderOptions(track = "en", eink = true), measurer)
        assertEquals(0.0, eink.masks[1].blur)
        assertNull(eink.texts[1].halo)
        assertEquals("#000000", eink.texts[2].strokeColor) // inverse of white text
        assertEquals("#000000", eink.masks[0].fillColor.let { if (luminance(it) > 0.4) "#000000" else "#FFFFFF" })

        val learner = planPage(m, emptyMap(), 0, RenderOptions(track = "learner", furiganaLevel = 7), measurer)
        assertTrue(learner.result.bubbles.all { it.note == null })
        assertEquals("ja", layoutLanguage(m, "learner"))
        assertTrue(learner.texts.none { t -> t.layout.pieces.any { it.ruby } }) // 先輩 is jōyō: reading hidden at 7

        val raw = planPage(m, emptyMap(), 0, RenderOptions(track = "raw"), measurer)
        assertTrue(raw.masks.isEmpty() && raw.texts.isEmpty() && raw.result.bubbles.none { it.lettered || it.note != null })

        val transformed = planPage(m, emptyMap(), 0, RenderOptions(track = "en", transformText = { t, _, _ -> t.uppercase() }), measurer)
        assertEquals("SENPAI...", transformed.texts[0].layout.pieces[0].text)

        assertFailsWith<IndexOutOfBoundsException> { planPage(m, emptyMap(), 9, RenderOptions(track = "en"), measurer) }
    }

    @Test
    fun `note markers and E-Ink pixels`() {
        val page = manifest().pages[0]
        assertEquals(Rect(279.0, 91.0, 30.0, 30.0), noteMarkerBounds(page, bubble()))
        assertEquals(255, einkGrey(250, 250, 250))
        assertEquals(0, einkGrey(5, 5, 5))
        assertEquals(128, einkGrey(128, 128, 128))
        assertEquals("#000000", inverseOf("#ffffff"))
        assertEquals(Point(20.0, 40.0), toImageSpace(10.0, 20.0, 0.5))
    }

    @Test
    fun `tracks, learner view and credits`() {
        val m = manifest().copy(credits = listOf(OmcCredit("translator", "T", "en"), OmcCredit("cleaner", "C", null), OmcCredit("translator", "P", "pt-BR")))
        assertEquals(listOf("raw", "en", "pt-BR"), tracksOf(m))
        assertTrue(hasLearnerView(m))
        assertEquals(listOf("T", "C"), creditsFor(m, "EN").map { it.name })
        val n = normalizeManifest(m.copy(credits = listOf(OmcCredit("wizard", "W"))))
        assertEquals("other", n.credits!![0].role)
    }
}
