package io.github.filipeneves.omc

import io.github.filipeneves.omc.json.Json
import io.github.filipeneves.omc.json.JsonNumber
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Port of omc-js test/archive.test.mjs. */
class ArchiveTest {
    private fun rejects(bytes: ByteArray, code: String) {
        val e = assertFailsWith<OmcError> { readOmc(bytes) }
        assertEquals(code, e.code, e.message)
    }

    private fun json(m: OmcManifest) = ZipInput("manifest.json", Json.stringify(m.toJson()).toByteArray())
    private fun fileInputs() = files().map { (name, data) -> ZipInput(name, data) }

    @Test
    fun `write then read round-trips the manifest and entries`() {
        val r = writeOmc(manifest(), files())
        assertEquals(emptyList(), r.issues.filter { it.level == Issue.ERROR })
        val file = readOmc(r.bytes)
        assertEquals("Lanterns of the Night Ward", file.manifest.series.title)
        assertEquals(listOf("mimetype", "manifest.json", "pages/001.png", "pages/002.png"), file.entries.map { it.name })
        assertEquals(emptyList(), file.warnings.toList())
        assertEquals(600L, file.images.getValue("pages/001.png").width)
    }

    @Test
    fun `mimetype is the first entry and its data starts at byte 38`() {
        val bytes = writeOmc(manifest(), files()).bytes
        assertEquals(OMC_MIMETYPE, String(bytes, 38, OMC_MIMETYPE.length, Charsets.US_ASCII))
        assertEquals(listOf<Byte>(0x50, 0x4b, 0x03, 0x04), bytes.take(4))
    }

    @Test
    fun `the writer is deterministic`() {
        assertContentEquals(writeOmc(manifest(), files()).bytes, writeOmc(manifest(), files()).bytes)
    }

    @Test
    fun `the writer fills requires from the tracks`() {
        val b = bubble().copy(translations = bubble().translations + ("en" to "**Senpai!**"), stroke = TextStroke("#FFFFFF", 3.0))
        val file = readOmc(writeOmc(manifest().withBubbles(0, b), files()).bytes)
        assertEquals(listOf("stroke", "richText"), file.manifest.requires)
    }

    @Test
    fun `ruby in sourceText alone does not add the ruby feature`() {
        val file = readOmc(writeOmc(manifest(), files()).bytes)
        assertNull(file.manifest.requires)
    }

    @Test
    fun `the writer refuses missing files and invalid manifests`() {
        val e = assertFailsWith<OmcError> { writeOmc(manifest(), mapOf("pages/001.png" to png(600, 850))) }
        assertEquals("invalid", e.code)
        val m = manifest().let { it.copy(chapter = it.chapter.copy(defaultLanguage = "fr")) }
        val e2 = assertFailsWith<OmcError> { writeOmc(m, files()) }
        assertTrue(e2.message!!.contains("defaultLanguage"))
    }

    @Test
    fun `readers reject compressed entries`() {
        val bytes = writeOmc(manifest(), files()).bytes.copyOf()
        // Find the central directory record of manifest.json and mark it deflated.
        var i = bytes.size - 22
        while (i > 0) {
            if (bytes[i] == 0x50.toByte() && bytes[i + 1] == 0x4b.toByte() && bytes[i + 2] == 0x01.toByte() && bytes[i + 3] == 0x02.toByte() &&
                String(bytes, i + 46, 13, Charsets.US_ASCII) == "manifest.json"
            ) {
                bytes[i + 10] = 8
                break
            }
            i--
        }
        rejects(bytes, "compressed")
    }

    @Test
    fun `readers reject unsafe and duplicate names`() {
        val mime = ZipInput("mimetype", OMC_MIMETYPE.toByteArray())
        assertEquals("entry-name", assertFailsWith<OmcError> { writeZip(listOf(mime, ZipInput("../evil", ByteArray(1)))) }.code)
        assertEquals(
            "entry-name",
            assertFailsWith<OmcError> { writeZip(listOf(ZipInput("Pages/a.png", ByteArray(1)), ZipInput("pages/A.png", ByteArray(1)))) }.code,
        )
    }

    @Test
    fun `readers reject a wrong mimetype, a 2_x manifest and missing page images`() {
        val wrongMime = writeZip(listOf(json(manifest())) + fileInputs())
        "application/zip".toByteArray().copyInto(wrongMime, 38)
        rejects(wrongMime, "mimetype")
        rejects(writeZip(listOf(json(manifest().copy(specVersion = "2.0.0"))) + fileInputs()), "version")
        rejects(writeZip(listOf(json(manifest()), ZipInput("pages/001.png", png(600, 850)))), "missing-image")
    }

    @Test
    fun `readers enforce the image limit from the header`() {
        val big = writeZip(listOf(json(manifest()), ZipInput("pages/001.png", png(20000, 100)), ZipInput("pages/002.png", png(600, 850))))
        rejects(big, "limit")
    }

    @Test
    fun `missing fonts, covers and patches are warnings, not errors`() {
        val m = manifest().let {
            it.copy(
                series = it.series.copy(coverPath = "covers/series_cover.webp"),
                fonts = listOf(OmcFont("ace", "Ace", "dialogue", emptyList(), "fonts/ace.woff2", "woff2")),
            )
        }.withBubbles(0, bubble().copy(maskMode = "patch", patchPath = "patches/001_001.png"))
        val file = readOmc(writeZip(listOf(json(m)) + fileInputs()))
        assertEquals(3, file.warnings.size, file.warnings.toString())
        assertNull(file.manifest.series.coverPath)
        assertEquals(0, file.manifest.fonts.size)
        assertEquals("fill", file.manifest.pages[0].bubbles[0].maskMode)
    }

    @Test
    fun `a font whose bytes do not match its format is dropped`() {
        val m = manifest().copy(fonts = listOf(OmcFont("ace", "Ace", "dialogue", emptyList(), "fonts/ace.woff2", "woff2")))
        val bad = files() + ("fonts/ace.woff2" to byteArrayOf(1, 2, 3, 4))
        val e = assertFailsWith<OmcError> { writeOmc(m, bad) }
        assertTrue(e.message!!.contains("woff2 font"))
        val file = readOmc(writeOmc(m, bad, WriteOptions(force = true)).bytes)
        assertEquals(0, file.manifest.fonts.size)
        assertTrue(file.warnings[0].contains("does not match"))
    }

    @Test
    fun `unknown members are kept and unknown enum values fall back`() {
        val m = manifest().withBubbles(
            0,
            bubble().copy(shape = "star", maskMode = "glow", writingMode = "diagonal", extra = mapOf("futureThing" to JsonNumber(1.0))),
        )
        val b = readOmc(writeOmc(m, files(), WriteOptions(force = true)).bytes).manifest.pages[0].bubbles[0]
        assertEquals("ellipse", b.shape)
        assertEquals("fill", b.maskMode)
        assertEquals("auto", b.writingMode)
        assertEquals(JsonNumber(1.0), b.extra["futureThing"])
    }

    @Test
    fun `entries are views into the archive`() {
        val bytes = writeOmc(manifest(), files()).bytes
        val file = readOmc(bytes)
        val data = file.buffer("pages/001.png")
        assertEquals(listOf(0x89, 0x50, 0x4e, 0x47), (0 until 4).map { data.get(it).toInt() and 0xff })
        // A view, not a copy: changing the archive shows through.
        bytes[file.entry("pages/001.png")!!.offset.toInt()] = 0x11
        assertEquals(0x11, data.get(0).toInt())
    }
}
