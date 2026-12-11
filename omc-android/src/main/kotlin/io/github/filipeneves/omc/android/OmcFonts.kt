package io.github.filipeneves.omc.android

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import io.github.filipeneves.omc.FontFormat
import io.github.filipeneves.omc.FontSpec
import io.github.filipeneves.omc.OmcFile
import io.github.filipeneves.omc.sfntProblem
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * A chapter's embedded fonts, loaded as [Typeface]s for this file only (spec §8.4): nothing is
 * installed system-wide, and family names are unique to the load, as `loadFonts` does in
 * JavaScript. Create it with [load] off the main thread; close it when the chapter closes.
 *
 * - Fonts must pass [sfntProblem] first, since Android has no font sanitiser of its own.
 * - TTF and OTF are loaded from memory on API 29+ (`Font.Builder`), and from a private cache
 *   file before that (`Typeface.createFromFile`); the file is deleted on [close].
 * - WOFF2 needs a decoder Android does not have, so WOFF2 fonts fall back to a system font with
 *   a warning. Embed TTF or OTF for Android readers.
 *
 * A font that cannot be loaded adds `Font "id" could not be loaded; a system font is used.`
 * to [OmcFile.warnings].
 */
public class OmcFonts private constructor(
    private val file: OmcFile?,
    private val byFamily: Map<String, Typeface>,
    private val familyOf: Map<String, String>,
    private val tempFiles: List<File>,
) : Closeable {
    private val styled = ConcurrentHashMap<String, Typeface>()

    /** The loaded typeface of the font [fontId], or null when it was not loaded. */
    public fun typeface(fontId: String): Typeface? = familyOf[fontId]?.let(byFamily::get)

    /**
     * The typeface to draw [font] with: the embedded font when it was loaded, else the system
     * sans serif; with the requested weight and slant (synthesised when the font has one face).
     */
    public fun typefaceFor(font: FontSpec): Typeface {
        val base = font.embeddedFamily?.let(byFamily::get)
        val key = "${if (base != null) font.embeddedFamily else ""}|${font.weight}|${font.italic}"
        return styled.getOrPut(key) { style(base ?: Typeface.SANS_SERIF, font.weight, font.italic) }
    }

    /** Deletes cache files and removes this load's families from [OmcFile.families]. */
    override fun close() {
        for (f in tempFiles) f.delete()
        val fam = file?.families ?: return
        for ((id, family) in familyOf) fam.remove(id, family)
    }

    /** Loading fonts, and system typefaces for layouts without embedded fonts. */
    public companion object {
        private val seq = AtomicInteger()
        private val systemStyled = ConcurrentHashMap<String, Typeface>()

        /** An instance with no embedded fonts: every [FontSpec] gets a system typeface. */
        @JvmField
        public val SYSTEM: OmcFonts = OmcFonts(null, emptyMap(), emptyMap(), emptyList())

        /**
         * Loads every embedded font of [file]. Does file I/O: call it off the main thread.
         * Sets [OmcFile.families] for the fonts it loads, so layouts pick them up.
         */
        @JvmStatic
        public fun load(context: Context, file: OmcFile): OmcFonts {
            val n = seq.incrementAndGet()
            val byFamily = HashMap<String, Typeface>()
            val familyOf = HashMap<String, String>()
            val temps = ArrayList<File>()
            for (f in file.manifest.fonts) {
                val family = "omc$n-" + f.id.replace(Regex("[^A-Za-z0-9_-]"), "_")
                try {
                    if (f.format == FontFormat.WOFF2) throw IllegalStateException("WOFF2 is not supported on Android")
                    val data = file.read(f.filePath)
                    sfntProblem(data)?.let { throw IllegalStateException(it) }
                    val tf = if (Build.VERSION.SDK_INT >= 29) {
                        fromMemory(data)
                    } else {
                        val dir = File(context.cacheDir, "omc-fonts").apply { mkdirs() }
                        val tmp = File(dir, "$family-${UUID.randomUUID()}.${f.format.lowercase(Locale.ROOT)}")
                        tmp.writeBytes(data)
                        temps.add(tmp)
                        Typeface.createFromFile(tmp)
                    }
                    if (tf == null || tf == Typeface.DEFAULT) throw IllegalStateException("the font engine refused it")
                    byFamily[family] = tf
                    familyOf[f.id] = family
                    file.families[f.id] = family
                } catch (_: Exception) {
                    file.warnings.add("Font \"${f.id}\" could not be loaded; a system font is used.")
                }
            }
            return OmcFonts(file, byFamily, familyOf, temps)
        }

        private fun fromMemory(data: ByteArray): Typeface {
            if (Build.VERSION.SDK_INT < 29) throw IllegalStateException()
            val buf = ByteBuffer.allocateDirect(data.size).put(data)
            buf.flip()
            val font = android.graphics.fonts.Font.Builder(buf).build()
            val family = android.graphics.fonts.FontFamily.Builder(font).build()
            return Typeface.CustomFallbackBuilder(family).setSystemFallback("sans-serif").build()
        }

        private fun style(base: Typeface, weight: Int, italic: Boolean): Typeface =
            if (Build.VERSION.SDK_INT >= 28) {
                Typeface.create(base, weight, italic)
            } else {
                val bold = weight >= 600
                Typeface.create(
                    base,
                    when {
                        bold && italic -> Typeface.BOLD_ITALIC
                        bold -> Typeface.BOLD
                        italic -> Typeface.ITALIC
                        else -> Typeface.NORMAL
                    },
                )
            }

        /** A system typeface for [font] (no embedded fonts). */
        @JvmStatic
        public fun systemTypeface(font: FontSpec): Typeface =
            systemStyled.getOrPut("${font.weight}|${font.italic}") { style(Typeface.SANS_SERIF, font.weight, font.italic) }
    }
}
