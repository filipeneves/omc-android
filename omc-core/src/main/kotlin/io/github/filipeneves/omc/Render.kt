package io.github.filipeneves.omc

/*
 * The platform-independent half of rendering (spec §4): which bubbles are masked and lettered
 * in a track, with what colours and layouts, and what the caller gets back. `omc-android`
 * draws a [PagePlan] onto a Canvas; any other renderer can draw it the same way.
 */

/** Replaces a bubble's lettering before layout; see [RenderOptions.transformText]. */
public fun interface TextTransform {
    /** The text to lay out for [bubble] in [track]; return [text] to keep it. */
    public fun transform(text: String, bubble: OmcBubble, track: String): String
}

/** Options for rendering a page; the same as the JavaScript library's `RenderOptions`. */
public data class RenderOptions(
    /** A language from `availableLanguages`, [RAW_TRACK], or [LEARNER_VIEW]. */
    val track: String,
    /** Output pixels per image-space pixel (default 1). */
    val scale: Double = 1.0,
    /** Lay out ruby readings (default true). */
    val ruby: Boolean = true,
    /** Black-and-white text colours (spec §5.2), without the rest of [eink]. */
    val blackAndWhite: Boolean = false,
    /**
     * E-Ink mode, as in the desktop reader: the page goes to grey with a contrast curve that
     * sends paper to white and ink to black, masks and text become black or white, feathering
     * and the SFX halo are left out, and patches are drawn in grey.
     */
    val eink: Boolean = false,
    /**
     * Hides the ruby readings a reader at this level doesn't need ([rubyForLevel]); 0 shows
     * them all. Applies to every track, the learner view included.
     */
    val furiganaLevel: Int = 0,
    /**
     * Replaces the lettering of a bubble before layout, for example with readings from
     * [addReadings] in the learner view. Runs before [furiganaLevel].
     */
    val transformText: TextTransform? = null,
    /**
     * A soft halo in the opposite colour behind SFX lettering that has no stroke, so it stays
     * legible over art (default true; never in E-Ink mode). A reader choice, not the spec.
     */
    val sfxHalo: Boolean = true,
    /** Text measurer; the Android renderer defaults to a `PaintMeasurer`. */
    val measurer: TextMeasurer? = null,
)

/** One bubble of a rendered page, in reading order, for hit-testing, notes and overlays. */
public data class RenderedBubble(
    /** Bubble id. */
    val id: String,
    /** Reading order. */
    val order: Int,
    /** Mask outline as SVG path data, in image space. */
    val path: String,
    /** Whether the bubble was masked and lettered in this track. */
    val lettered: Boolean,
    /** The text box and fitted size, when lettered. */
    val layout: TextLayout?,
    /** The translator note for this track, if any (never in `raw` or the learner view). */
    val note: String?,
    /** The text is marked draft in this track. */
    val draft: Boolean,
)

/** What rendering a page returns. */
public data class RenderResult(
    /** Output width: `page.width × scale`. */
    val width: Double,
    /** Output height: `page.height × scale`. */
    val height: Double,
    /** Every bubble of the page, in reading order. */
    val bubbles: List<RenderedBubble>,
    /** Lettered bubbles whose text overflowed even at 6 px. */
    val overflow: List<String>,
)

/** A mask to paint (spec §4 step 2), in drawing order. */
public data class MaskOp(
    /** The bubble. */
    val bubble: OmcBubble,
    /** The clip outline (for patches) and the fill outline when there is no feather. */
    val geometry: MaskGeometry,
    /** The patch image to draw clipped to [geometry], or null to fill. Fill when it fails to load. */
    val patchPath: String?,
    /** Fill colour (`#RRGGBB[AA]`), black or white in E-Ink mode. */
    val fillColor: String,
    /** Blur standard deviation in image pixels (`feather / 2`), 0 for a sharp edge. */
    val blur: Double,
    /** The outline to fill: grown by `feather / 2` when feathered. */
    val fillGeometry: MaskGeometry,
    /** Draw the patch in grey with the E-Ink contrast (`grayscale(1) contrast(1.18)`). */
    val einkPatch: Boolean,
)

/** Lettering to draw (spec §4 step 3). */
public data class TextOp(
    /** The bubble. */
    val bubble: OmcBubble,
    /** The fitted text. */
    val layout: TextLayout,
    /** Fill colour of the glyphs. */
    val color: String,
    /** Outline colour, when the bubble has a stroke. */
    val strokeColor: String?,
    /** Halo colour behind the glyphs (SFX legibility), or null. */
    val halo: String?,
)

/** Everything needed to draw one page in one track. */
public data class PagePlan(
    /** The page. */
    val page: OmcPage,
    /** Output pixels per image pixel. */
    val scale: Double,
    /** Apply the E-Ink tone curve to the page image. */
    val eink: Boolean,
    /** Masks, in reading order. */
    val masks: List<MaskOp>,
    /** Lettering, in reading order. */
    val texts: List<TextOp>,
    /** What the caller gets back. */
    val result: RenderResult,
)

/** Black behind white text, white behind anything else (outlines in E-Ink mode, SFX halos). */
public fun inverseOf(color: String): String = if (color.uppercase() == "#FFFFFF") "#000000" else "#FFFFFF"

/** The desktop reader's E-Ink tone curve for one luma value (0–255). */
public fun einkTone(y: Double): Double = if (y > 235) 255.0 else if (y < 24) 0.0 else maxOf(0.0, minOf(255.0, (y - 128) * 1.18 + 128))

/**
 * One RGB pixel through E-Ink: luma (BT.601), the tone curve, then rounding as a canvas
 * stores it (`Uint8ClampedArray`: ties to even). Returns the grey level, 0–255.
 */
public fun einkGrey(r: Int, g: Int, b: Int): Int {
    val v = einkTone(0.299 * r + 0.587 * g + 0.114 * b)
    return Math.rint(maxOf(0.0, minOf(255.0, v))).toInt()
}

/** Maps a point on a rendered page (in output pixels) back to image space. */
public fun toImageSpace(x: Double, y: Double, scale: Double = 1.0): Point = Point(x / scale, y / scale)

/**
 * Where the desktop reader puts a bubble's translator-note marker, in image space: a circle
 * of diameter `max(30, page.width × 0.03)` overlapping the bubble's top-right corner.
 */
public fun noteMarkerBounds(page: OmcPage, b: OmcBubble): Rect {
    val d = maxOf(30.0, page.width * 0.03)
    return Rect(b.x + b.w - d * 0.7, b.y - d * 0.3, d, d)
}

/** [planPage] for an opened file: its manifest and loaded font families. */
public fun planPage(file: OmcFile, pageIndex: Int, options: RenderOptions, measurer: TextMeasurer): PagePlan =
    planPage(file.manifest, file.families, pageIndex, options, measurer)

/**
 * Decides what to draw for one page (0-based [pageIndex]) in [RenderOptions.track], following
 * the rendering model (spec §4): masks and lettering for every bubble that has text in the
 * track, in reading order. Bubbles without text in the track are left exactly as the image
 * shows them. [measurer] is used when [RenderOptions.measurer] is null.
 */
public fun planPage(
    manifest: OmcManifest,
    families: Map<String, String>,
    pageIndex: Int,
    options: RenderOptions,
    measurer: TextMeasurer,
): PagePlan {
    val page = manifest.pages.getOrNull(pageIndex) ?: throw IndexOutOfBoundsException("No page $pageIndex.")
    val scale = options.scale
    val track = options.track
    val lang = layoutLanguage(manifest, track)
    val eink = options.eink
    val bubbles = sortedBubbles(page)
    val lettered = if (track == RAW_TRACK) emptyList() else bubbles.filter { letteringFor(it, track) != null }

    val masks = ArrayList<MaskOp>()
    for (b in lettered) {
        val mode = b.maskMode ?: MaskMode.FILL
        if (mode == MaskMode.NONE) continue
        val feather = if (eink) 0.0 else (b.feather ?: 0.0)
        val fill = if (eink) (if (luminance(b.fillColor) > 0.4) "#FFFFFF" else "#000000") else b.fillColor
        masks.add(
            MaskOp(
                bubble = b,
                geometry = maskGeometry(b),
                patchPath = if (mode == MaskMode.PATCH) b.patchPath?.takeIf { it.isNotEmpty() } else null,
                fillColor = fill,
                blur = if (feather > 0) feather / 2 else 0.0,
                fillGeometry = if (feather > 0) maskGeometry(b, feather / 2) else maskGeometry(b),
                einkPatch = eink,
            ),
        )
    }

    val m = options.measurer ?: measurer
    val texts = ArrayList<TextOp>()
    val out = ArrayList<RenderedBubble>()
    val overflow = ArrayList<String>()
    for (b in bubbles) {
        var text = letteringFor(b, track)
        val isLettered = text != null && track != RAW_TRACK
        var layout: TextLayout? = null
        if (isLettered) {
            options.transformText?.let { text = it.transform(text!!, b, track) }
            if (options.furiganaLevel != 0) text = rubyForLevel(text!!, options.furiganaLevel)
            val l = layoutBubbleText(b, text!!, lang, LayoutOptions(fonts = manifest.fonts, families = families, measurer = m, ruby = options.ruby))
            layout = l
            val color = textColorOf(b, eink || options.blackAndWhite)
            val stroke = b.stroke
            val hasStroke = stroke != null && stroke.width > 0
            texts.add(
                TextOp(
                    bubble = b,
                    layout = l,
                    color = color,
                    strokeColor = if (!hasStroke) null else if (eink) inverseOf(color) else stroke!!.color,
                    halo = if (!eink && !hasStroke && b.role == BubbleRole.SFX && options.sfxHalo) inverseOf(color) else null,
                ),
            )
            if (!l.fits) overflow.add(b.id)
        }
        val note = if (track != LEARNER_VIEW && track != RAW_TRACK) b.notes[track] else null
        out.add(
            RenderedBubble(
                id = b.id,
                order = b.order,
                path = maskPath(b),
                lettered = isLettered,
                layout = layout,
                note = note?.takeIf { jsTrim(it).isNotEmpty() },
                draft = b.review?.get(track) == ReviewState.DRAFT,
            ),
        )
    }
    return PagePlan(page, scale, eink, masks, texts, RenderResult(page.width * scale, page.height * scale, out, overflow))
}
