package io.github.filipeneves.omc.android

import android.graphics.Paint
import android.text.TextPaint
import io.github.filipeneves.omc.FontSpec
import io.github.filipeneves.omc.TextMeasurer
import java.util.Locale

/**
 * A [TextMeasurer] backed by an Android [Paint]: advance widths of the typefaces the renderer
 * draws with, so layout and drawing agree. Safe to share between threads.
 */
public class PaintMeasurer(
    /** Embedded fonts; [OmcFonts.SYSTEM] measures with system typefaces only. */
    private val fonts: OmcFonts = OmcFonts.SYSTEM,
) : TextMeasurer {
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)

    @Synchronized
    override fun measure(text: String, font: FontSpec): Double {
        applyFont(paint, font, fonts)
        paint.letterSpacing = 0f
        return paint.measureText(text).toDouble()
    }

    /** Helpers shared with the renderer. */
    public companion object {
        private val locales = java.util.concurrent.ConcurrentHashMap<String, Locale>()

        /** Sets the typeface, size and text locale of [paint] for [font]. */
        @JvmStatic
        public fun applyFont(paint: Paint, font: FontSpec, fonts: OmcFonts) {
            paint.typeface = fonts.typefaceFor(font)
            paint.textSize = font.size.toFloat()
            // The locale picks CJK glyph variants and fallback fonts for the language.
            paint.textLocale = locales.getOrPut(font.lang) { Locale.forLanguageTag(font.lang) }
        }
    }
}
