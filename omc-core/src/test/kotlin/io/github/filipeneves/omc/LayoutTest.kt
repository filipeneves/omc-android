package io.github.filipeneves.omc

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Port of omc-js test/layout.test.mjs. */
class LayoutTest {
    private fun lines(layout: TextLayout): List<String> {
        val byY = LinkedHashMap<Double, String>()
        for (p in layout.pieces.filter { !it.ruby }) byY[p.y] = (byY[p.y] ?: "") + p.text
        return byY.values.toList()
    }

    private fun lay(b: OmcBubble, text: String, lang: String, ruby: Boolean = true) =
        layoutBubbleText(b, text, lang, LayoutOptions(measurer = measurer, ruby = ruby))

    private fun box(x: Double = 0.0, y: Double = 0.0, w: Double, h: Double) = bubble().copy(x = x, y = y, w = w, h = h)

    @Test
    fun `rich text - emphasis, ruby and escapes`() {
        assertEquals(
            listOf(TextRun("a ", false, false), TextRun("b", true, false), TextRun(" ", false, false), TextRun("c", false, true)),
            parseRich("a **b** *c*"),
        )
        assertEquals(listOf("かん", "じ"), parseRich("{漢字|かん|じ}")[0].ruby)
        assertEquals(listOf("かんじ"), parseRich("{漢字|かんじ}")[0].ruby)
        assertEquals("*not* {a|} b", plainText("\\*not\\* {a|} {b|c}"))
        val runs = parseRich("x **y** {z|w} \\{")
        assertEquals(runs, parseRich(serializeRich(runs)))
    }

    @Test
    fun `a character is a code point with its combining marks`() {
        assertEquals(listOf("𠮟", "葛󠄀", "é"), textChars("𠮟葛󠄀é"))
    }

    @Test
    fun `text box insets ellipses by 14_6 percent and rects by up to 24 px`() {
        assertEquals(Rect(14.6, 29.2, 70.8, 141.6), textBoxOf(OmcBubble(x = 0.0, y = 0.0, w = 100.0, h = 200.0, shape = "ellipse")))
        assertEquals(Rect(24.0, 6.0, 952.0, 88.0), textBoxOf(OmcBubble(x = 0.0, y = 0.0, w = 1000.0, h = 100.0, shape = "rect")))
        val tb = Rect(5.0, 6.0, 7.0, 8.0)
        assertEquals(tb, textBoxOf(OmcBubble(x = 0.0, y = 0.0, w = 1000.0, h = 100.0, shape = "polygon", textBox = tb)))
    }

    @Test
    fun `horizontal text breaks only at spaces and shrinks before splitting a word`() {
        val b = box(w = 141.24, h = 400.0).copy(fontSize = 20.0) // text box 100 px wide
        val layout = lay(b, "aaaa bbbb cccc", "en")
        assertEquals(listOf("aaaabbbb", "cccc"), lines(layout)) // spaces are not drawn as pieces
        assertEquals(20.0, layout.size)
        // A 12-letter word is 120 px at 20 px; it must shrink (7% steps) until it fits, not split.
        val long = lay(b, "abcdefghijkl", "en")
        assertEquals(1, lines(long).size)
        assertTrue(long.size < 20 && long.size * 6 <= 100.5)
        val k = (ln(long.size / 20) / ln(0.93)).roundToInt()
        assertTrue(abs(long.size - 20 * Math.pow(0.93, k.toDouble())) < 1e-9)
    }

    @Test
    fun `text never goes below 6 px and is never truncated`() {
        val layout = lay(box(w = 20.0, h = 20.0), "this text is far too long to ever fit here", "en")
        assertEquals(6.0, layout.size)
        assertEquals(false, layout.fits)
        assertEquals("thistextisfartoolongtoeverfithere", layout.pieces.joinToString("") { it.text })
    }

    @Test
    fun `CJK breaks anywhere and hangs line-start punctuation`() {
        val b = box(w = 141.24, h = 600.0).copy(writingMode = "horizontal") // 5 CJK cells per line
        assertEquals(listOf("あいうえお。", "かきく"), lines(lay(b, "あいうえお。かきく", "ja")))
    }

    @Test
    fun `vertical layout - automatic for tall ja bubbles, never for Korean`() {
        assertEquals(true, isVertical(OmcBubble(w = 100.0, h = 200.0), "ja"))
        assertEquals(false, isVertical(OmcBubble(w = 100.0, h = 110.0), "ja"))
        assertEquals(false, isVertical(OmcBubble(w = 100.0, h = 200.0), "ko"))
        assertEquals(false, isVertical(OmcBubble(w = 100.0, h = 200.0, writingMode = "horizontal"), "zh-Hant"))
        val layout = lay(box(w = 100.0, h = 300.0), "先輩…本当", "ja")
        assertEquals(true, layout.vertical)
        assertTrue(layout.pieces.map { it.x.roundToInt() }.toSet().isNotEmpty())
        assertEquals(true, layout.pieces.first { it.text == "…" }.sideways)
    }

    @Test
    fun `ruby readings are laid out at half size and can be hidden`() {
        val b = box(w = 400.0, h = 200.0).copy(writingMode = "horizontal", fontSize = 20.0)
        val reading = assertNotNull(lay(b, "{漢字|かんじ}", "ja").pieces.firstOrNull { it.ruby })
        assertEquals("かんじ", reading.text)
        assertTrue(Regex("10\\.00px").containsMatchIn(reading.font.css))
        assertFalse(lay(b, "{漢字|かんじ}", "ja", ruby = false).pieces.any { it.ruby })
    }

    @Test
    fun `no substitution between languages - the learner view uses sourceText`() {
        val b = bubble().copy(translations = linkedMapOf("en" to "Hi", "fr" to "   "))
        assertEquals("Hi", letteringFor(b, "en"))
        assertEquals("Hi", letteringFor(b, "EN"))
        assertNull(letteringFor(b, "fr"))
        assertNull(letteringFor(b, "pt-PT"))
        assertNull(letteringFor(b, "raw"))
        assertEquals(b.sourceText, letteringFor(b, "learner"))
    }

    @Test
    fun `font resolution order and language coverage`() {
        val fonts = listOf(
            OmcFont(id = "gen", role = "general", langCodes = emptyList()),
            OmcFont(id = "pt", role = "dialogue", langCodes = listOf("pt")),
            OmcFont(id = "ja", role = "general", langCodes = listOf("ja")),
        )
        assertEquals("pt", resolveFontId(OmcBubble(role = "dialogue", fontId = null), "pt-BR", fonts))
        assertEquals("gen", resolveFontId(OmcBubble(role = "dialogue", fontId = null), "en", fonts))
        assertEquals("ja", resolveFontId(OmcBubble(role = "dialogue", fontId = "missing", fontIds = mapOf("ja" to "ja")), "ja", fonts))
    }

    @Test
    fun `text colour follows fill luminance unless textColor is set`() {
        assertEquals("#000000", textColorOf(OmcBubble(fillColor = "#FFFFFF")))
        assertEquals("#FFFFFF", textColorOf(OmcBubble(fillColor = "#202020")))
        assertEquals("#FF0000", textColorOf(OmcBubble(fillColor = "#FFFFFF", textColor = "#FF0000")))
    }

    @Test
    fun `spreads - first page alone, spreads alone, rtl puts the earlier page on the right`() {
        var m = manifest().copy(pages = (1..5).map { OmcPage(it, "p/$it.png", 1.0, 1.0, isSpread = it == 4, grayscale = false) })
        assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3), listOf(4)), spreadsOf(m).map { it.pages })
        assertEquals(Spread(listOf(1, 2), left = 2, right = 1), spreadsOf(m)[1])
        m = m.copy(chapter = m.chapter.copy(spreadStart = "paired"))
        assertEquals(listOf(listOf(0, 1), listOf(2), listOf(3), listOf(4)), spreadsOf(m).map { it.pages })
    }

    @Test
    fun `validation flags polygon boxes and unused requires`() {
        val poly = bubble().copy(shape = "polygon", points = listOf(Point(0.0, 0.0), Point(10.0, 0.0), Point(5.0, 9.0)), x = 0.0, y = 0.0, w = 99.0, h = 9.0)
        val m = manifest().withBubbles(0, poly).copy(requires = listOf("ruby"))
        val errs = validateManifest(m).filter { it.level == Issue.ERROR }.map { it.message }
        assertTrue(errs.any { it.contains("bounding box") })
        assertTrue(errs.any { it.contains("\"ruby\"") })
    }

    @Test
    fun `hit-testing follows the mask shape and picks the top bubble`() {
        val a = bubble().copy(id = "a", order = 1, x = 0.0, y = 0.0, w = 100.0, h = 100.0)
        val b = bubble().copy(id = "b", order = 2, shape = "rect", x = 50.0, y = 50.0, w = 100.0, h = 100.0)
        assertNull(bubbleAt(listOf(a, b), 5.0, 5.0)) // outside the ellipse, inside its box
        assertEquals("a", bubbleAt(listOf(a, b), 50.0, 20.0)?.id)
        assertEquals("b", bubbleAt(listOf(a, b), 70.0, 70.0)?.id)
    }
}
