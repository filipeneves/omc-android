package io.github.filipeneves.omc

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A stand-in for Kuromoji with a fixed dictionary. */
val tokenizer = object : ReadingTokenizer {
    val dict = linkedMapOf("先輩" to "センパイ", "本当" to "ホントウ", "食べる" to "タベル", "夜回り" to "ヨマワリ")
    override fun tokenize(text: String): List<ReadingToken> {
        val out = ArrayList<ReadingToken>()
        var i = 0
        while (i < text.length) {
            val word = dict.keys.firstOrNull { text.startsWith(it, i) }
            if (word != null) {
                out.add(ReadingToken(word, dict[word]))
                i += word.length
            } else {
                out.add(ReadingToken(text[i].toString(), "*"))
                i++
            }
        }
        return out
    }
}

/** Port of omc-js test/reader.test.mjs: the desktop reader's features. */
class ReaderTest {
    @Test
    fun `alignReading gives each kanji run its share of the reading`() {
        assertEquals(listOf(ReadingPart("食", "た"), ReadingPart("べる")), alignReading("食べる", "タベル"))
        assertEquals(listOf(ReadingPart("夜回", "よまわ"), ReadingPart("り")), alignReading("夜回り", "ヨマワリ"))
        assertEquals(listOf(ReadingPart("です")), alignReading("です", "デス"))
        assertEquals("せんぱい", toHiragana("センパイ"))
    }

    @Test
    fun `addReadings covers kanji and keeps authored ruby and markup`() {
        assertEquals("{先輩|せんぱい}…{本当|ほんとう}に？", addReadings("先輩…本当に？", tokenizer))
        assertEquals("{先輩|せんぱい}と**{本当|ほんとう}**", addReadings("{先輩|せんぱい}と**本当**", tokenizer))
        assertEquals("ひらがな", addReadings("ひらがな", tokenizer))
        assertEquals(true, needsReadings("{先輩|せんぱい}…本当"))
        assertEquals(false, needsReadings("{先輩|せんぱい}…"))
    }

    @Test
    fun `rubyForLevel hides readings of kanji the reader knows`() {
        assertEquals(1, kanjiGrade("一"))
        assertEquals(8, kanjiGrade("輩"))
        assertEquals(8, FURIGANA_LEVELS.size)
        val text = "{先輩|せんぱい}と{一|いち}"
        assertEquals(text, rubyForLevel(text, 0))
        // 一 is grade 1; 輩 is secondary school, so 先輩 keeps its reading until level 7.
        assertEquals("{先輩|せんぱい}と一", rubyForLevel(text, 1))
        assertEquals("先輩と一", rubyForLevel(text, 7))
        // Glosses are always kept.
        assertEquals("{本気|マジ}", rubyForLevel("{本気|マジ}", 7))
    }

    @Test
    fun `chapterKey matches the desktop reader's progress key`() {
        assertEquals("lanterns#1#1", chapterKey(manifest()))
        val m = manifest().let { it.copy(series = it.series.copy(id = ""), chapter = it.chapter.copy(volume = null, number = 10.5)) }
        assertEquals("Lanterns of the Night Ward##10.5", chapterKey(m))
    }

    @Test
    fun `einkTone sends paper to white and ink to black`() {
        assertEquals(255.0, einkTone(240.0))
        assertEquals(0.0, einkTone(10.0))
        assertEquals(128.0, einkTone(128.0))
    }

    @Test
    fun `the manifest warnings the desktop reader shows are reported`() {
        var m = manifest()
        m = m.copy(series = m.series.copy(title = ""), pages = m.pages.mapIndexed { i, p -> if (i == 1) p.copy(imagePath = "pages/001.png") else p })
        m = m.withBubbles(0, bubble(), bubble().copy(id = "b2", x = 500.0, w = 200.0), bubble().copy(id = "b3", order = 2, w = 0.0))
        val messages = validateManifest(m).map { "${it.level} ${it.path} ${it.message}" }
        assertTrue("warning /series/title is empty" in messages)
        assertTrue("warning /pages/1/imagePath reuses the image of an earlier page" in messages)
        assertTrue("warning /pages/0/bubbles/1/order repeats the reading order 1" in messages)
        assertTrue("warning /pages/0/bubbles/1 extends past the page edge" in messages)
        assertTrue("warning /pages/0/bubbles/2 has a non-positive size" in messages)
    }

    @Test
    fun `opening a file reports manifest warnings without rejecting it`() {
        val m = manifest().withBubbles(0, bubble(), bubble().copy(id = "b2"))
        val file = readOmc(writeOmc(m, files()).bytes)
        assertEquals(listOf("manifest/pages/0/bubbles/1/order: repeats the reading order 1"), file.warnings.toList())
    }
}
