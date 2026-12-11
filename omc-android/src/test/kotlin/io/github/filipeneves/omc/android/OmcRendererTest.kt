package io.github.filipeneves.omc.android

import android.graphics.Color
import io.github.filipeneves.omc.OmcBubble
import io.github.filipeneves.omc.OmcChapter
import io.github.filipeneves.omc.OmcFile
import io.github.filipeneves.omc.OmcManifest
import io.github.filipeneves.omc.OmcPage
import io.github.filipeneves.omc.OmcSeries
import io.github.filipeneves.omc.RenderOptions
import io.github.filipeneves.omc.readOmc
import io.github.filipeneves.omc.writeOmc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/** Renders real pages with Robolectric's native graphics and checks pixels. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class OmcRendererTest {
    private fun greyPng(w: Int, h: Int, grey: Int): ByteArray {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val rgb = (grey shl 16) or (grey shl 8) or grey
        for (y in 0 until h) for (x in 0 until w) img.setRGB(x, y, rgb)
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    private fun chapter(grey: Int = 128): OmcFile {
        val bubble = OmcBubble(
            id = "b1", order = 1, x = 50.0, y = 50.0, w = 100.0, h = 100.0, fillColor = "#FFFFFF", fontSize = 20.0,
            translations = mapOf("en" to "Hi"), notes = mapOf("en" to "A note."),
        )
        val sfx = OmcBubble(id = "s", order = 2, role = "sfx", maskMode = "none", x = 20.0, y = 200.0, w = 160.0, h = 80.0, fontSize = 30.0, translations = mapOf("en" to "BAM"))
        val m = OmcManifest(
            series = OmcSeries(id = "t", title = "T"),
            chapter = OmcChapter(defaultLanguage = "en", availableLanguages = listOf("en")),
            pages = listOf(OmcPage(1, "pages/001.png", 200.0, 300.0, bubbles = listOf(bubble, sfx))),
        )
        // The stored image is half the size of image space: geometry must scale (spec §3).
        return readOmc(writeOmc(m, mapOf("pages/001.png" to greyPng(100, 150, grey))).bytes)
    }

    private fun near(want: Int, got: Int) = assertTrue("want $want, got $got", Math.abs(want - got) <= 2)

    private fun lum(c: Int) = (Color.red(c) + Color.green(c) + Color.blue(c)) / 3

    @Test
    fun rendersMasksTextAndResult() {
        val file = chapter()
        val r = OmcRenderer(file)
        val page = r.renderPageToBitmap(0, RenderOptions(track = "en"))
        assertEquals(200, page.bitmap.width)
        assertEquals(300, page.bitmap.height)
        near(128, lum(page.bitmap.getPixel(10, 10)))
        assertEquals(255, lum(page.bitmap.getPixel(100, 58))) // inside the mask, above the text
        var dark = 0
        for (y in 80 until 120) for (x in 70 until 130) if (lum(page.bitmap.getPixel(x, y)) < 100) dark++
        assertTrue("text is drawn", dark > 10)
        assertEquals("A note.", page.result.bubbles[0].note)
        assertEquals(listOf("b1", "s"), page.result.bubbles.map { it.id })
        assertTrue(page.result.overflow.isEmpty())
    }

    @Test
    fun rawLeavesThePageAloneAndScales() {
        val r = OmcRenderer(chapter())
        val page = r.renderPageToBitmap(0, RenderOptions(track = "raw", scale = 0.5))
        assertEquals(100, page.bitmap.width)
        near(128, lum(page.bitmap.getPixel(50, 29)))
        assertNull(page.result.bubbles[0].note)
    }

    @Test
    fun einkAppliesTheToneCurve() {
        val r = OmcRenderer(chapter(grey = 200))
        val page = r.renderPageToBitmap(0, RenderOptions(track = "en", eink = true))
        near(213, lum(page.bitmap.getPixel(10, 10))) // (200 − 128) × 1.18 + 128
        assertEquals(255, lum(page.bitmap.getPixel(100, 58)))
    }

    @Test
    fun measurerAndColours() {
        assertEquals(Color.argb(0x80, 0x11, 0x22, 0x33), parseOmcColor("#11223380"))
        assertEquals(Color.WHITE, parseOmcColor("#12"))
        assertEquals(Color.rgb(0xff, 0, 0), parseOmcColor("red"))
        assertEquals(4, OmcBitmaps.sampleSize(4000, 4000, 1000, 900))
        val layout = OmcRenderer(chapter()).plan(0, RenderOptions(track = "en")).texts[0].layout
        assertTrue(layout.pieces.isNotEmpty() && layout.fits)
    }
}
