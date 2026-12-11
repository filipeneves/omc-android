package io.github.filipeneves.omc.android

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.util.LruCache
import io.github.filipeneves.omc.MaskGeometry
import io.github.filipeneves.omc.OmcBubble
import io.github.filipeneves.omc.OmcFile
import io.github.filipeneves.omc.PagePlan
import io.github.filipeneves.omc.RenderOptions
import io.github.filipeneves.omc.RenderResult
import io.github.filipeneves.omc.TextLayout
import io.github.filipeneves.omc.einkGrey
import io.github.filipeneves.omc.maskGeometry
import io.github.filipeneves.omc.planPage
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** A rendered page: the bitmap and what [OmcRenderer.renderPage] returned. */
public class RenderedPage(
    /** `page.width × scale` by `page.height × scale` pixels. */
    public val bitmap: Bitmap,
    /** Bubbles, notes, layouts and overflow. */
    public val result: RenderResult,
)

/** Options of [OmcRenderer.drawTextLayout], as `DrawTextOptions` in JavaScript. */
public data class DrawTextOptions(
    /** Outline colour; defaults to `bubble.stroke.color`. */
    val strokeColor: String? = null,
    /** Soft glow in this colour behind the glyphs (used for SFX without a stroke). */
    val halo: String? = null,
)

/**
 * Draws chapter pages onto a [Canvas], following the rendering model (spec §4) exactly as the
 * JavaScript renderer and the desktop reader do: the page image, then masks (fill, patch or
 * none, with feather) and lettering for every bubble that has text in the track, in reading
 * order. Bubbles without text in the track are left as the image shows them.
 *
 * Thread-safe: render several pages at once from background threads. Decoded images are kept
 * in an LRU cache of [cacheBytes]. Rendering does file I/O and decoding; never call it on the
 * main thread ([OmcPageView] renders in the background for you).
 */
public class OmcRenderer @JvmOverloads constructor(
    /** The chapter. */
    public val file: OmcFile,
    /** Its embedded fonts, from [OmcFonts.load]; [OmcFonts.SYSTEM] uses system fonts only. */
    public val fonts: OmcFonts = OmcFonts.SYSTEM,
    cacheBytes: Int = defaultCacheBytes(),
) {
    /** The measurer layouts use unless [RenderOptions.measurer] is set. */
    public val measurer: PaintMeasurer = PaintMeasurer(fonts)

    private val cache = object : LruCache<String, Bitmap>(max(1, cacheBytes)) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    /** Drops every cached image. */
    public fun clearCache() {
        cache.evictAll()
    }

    private fun image(path: String, reqW: Int, reqH: Int): Bitmap? {
        val info = file.images[path]
        val sample = if (info != null) OmcBitmaps.sampleSize(info.width, info.height, reqW, reqH) else 1
        val key = "$path@$sample"
        cache.get(key)?.let { return it }
        val bmp = OmcBitmaps.decode(file, path, reqW, reqH) ?: return null
        cache.put(key, bmp)
        return bmp
    }

    /** What [renderPage] would draw, without drawing: masks, layouts, colours and the result. */
    public fun plan(pageIndex: Int, options: RenderOptions): PagePlan = planPage(file, pageIndex, options, measurer)

    /**
     * Renders one page (0-based [pageIndex]) into [canvas], whose drawing area must be
     * `page.width × scale` by `page.height × scale` from its current origin. Throws
     * [IndexOutOfBoundsException] for a missing page and [IllegalStateException] when the page
     * image cannot be decoded.
     */
    public fun renderPage(canvas: Canvas, pageIndex: Int, options: RenderOptions): RenderResult {
        val plan = plan(pageIndex, options)
        val page = plan.page
        val s = plan.scale
        val outW = page.width * s
        val outH = page.height * s
        val reqW = ceil(outW).toInt()
        val reqH = ceil(outH).toInt()
        val img = image(page.imagePath, reqW, reqH) ?: throw IllegalStateException("The image of page ${pageIndex + 1} could not be decoded.")

        canvas.save()
        val white = Paint().apply { color = Color.WHITE }
        canvas.drawRect(0f, 0f, outW.toFloat(), outH.toFloat(), white)
        val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        // Spec §3: image space maps onto the stored image by scaling, whatever its pixel size.
        if (plan.eink) {
            canvas.drawBitmap(einkPage(img, max(1, outW.roundToInt()), max(1, outH.roundToInt())), null, RectF(0f, 0f, outW.toFloat(), outH.toFloat()), bitmapPaint)
        } else {
            canvas.drawBitmap(img, null, RectF(0f, 0f, outW.toFloat(), outH.toFloat()), bitmapPaint)
        }
        canvas.scale(s.toFloat(), s.toFloat())

        for (op in plan.masks) {
            val b = op.bubble
            val patch = op.patchPath?.let { image(it, ceil(b.w * s).toInt(), ceil(b.h * s).toInt()) }
            if (patch != null) {
                canvas.save()
                canvas.clipPath(pathOf(op.geometry))
                val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                if (op.einkPatch) p.colorFilter = EINK_PATCH_FILTER
                canvas.drawBitmap(patch, null, RectF(b.x.toFloat(), b.y.toFloat(), (b.x + b.w).toFloat(), (b.y + b.h).toFloat()), p)
                canvas.restore()
                continue
            }
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = parseOmcColor(op.fillColor) }
            blurRadius(op.blur)?.let { p.maskFilter = BlurMaskFilter(it, BlurMaskFilter.Blur.NORMAL) }
            canvas.drawPath(pathOf(op.fillGeometry), p)
        }
        for (t in plan.texts) drawTextLayout(canvas, t.bubble, t.layout, t.color, DrawTextOptions(t.strokeColor, t.halo), fonts)
        canvas.restore()
        return plan.result
    }

    /**
     * Sizes a bitmap for the page and renders into it: `round(page.width × scale)` by
     * `round(page.height × scale)` pixels, at least 1 × 1.
     */
    @JvmOverloads
    public fun renderPageToBitmap(pageIndex: Int, options: RenderOptions, config: Bitmap.Config = Bitmap.Config.ARGB_8888): RenderedPage {
        val page = file.manifest.pages.getOrNull(pageIndex) ?: throw IndexOutOfBoundsException("No page $pageIndex.")
        val w = max(1, (page.width * options.scale).roundToInt())
        val h = max(1, (page.height * options.scale).roundToInt())
        val bmp = Bitmap.createBitmap(w, h, config)
        val result = renderPage(Canvas(bmp), pageIndex, options)
        return RenderedPage(bmp, result)
    }

    /** Drawing helpers, usable without a renderer. */
    public companion object {
        /** Grey with contrast 1.18, as CSS `grayscale(1) contrast(1.18)` (E-Ink patches). */
        private val EINK_PATCH_FILTER = ColorMatrixColorFilter(
            ColorMatrix(
                floatArrayOf(
                    0.2126f * 1.18f, 0.7152f * 1.18f, 0.0722f * 1.18f, 0f, -0.09f * 255f,
                    0.2126f * 1.18f, 0.7152f * 1.18f, 0.0722f * 1.18f, 0f, -0.09f * 255f,
                    0.2126f * 1.18f, 0.7152f * 1.18f, 0.0722f * 1.18f, 0f, -0.09f * 255f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            ),
        )

        /** An eighth of the heap, as Android's caching guide suggests. */
        @JvmStatic
        public fun defaultCacheBytes(): Int = (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

        /** Skia turns a blur radius into a standard deviation as `0.57735 × r + 0.5`; this inverts it. */
        private fun blurRadius(sigma: Double): Float? = if (sigma <= 0.5) null else ((sigma - 0.5) / 0.57735).toFloat()

        /** The page image at the output size, through the E-Ink tone curve, as the desktop reader does. */
        private fun einkPage(img: Bitmap, w: Int, h: Int): Bitmap {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawColor(Color.WHITE)
            c.drawBitmap(img, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            val row = IntArray(w)
            for (y in 0 until h) {
                out.getPixels(row, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    val p = row[x]
                    val g = einkGrey((p shr 16) and 0xff, (p shr 8) and 0xff, p and 0xff)
                    row[x] = (p and -0x1000000) or (g shl 16) or (g shl 8) or g
                }
                out.setPixels(row, 0, w, 0, y, w, 1)
            }
            return out
        }

        /** The mask outline of a bubble as an Android [Path] in image space (see [maskGeometry]). */
        @JvmStatic
        @JvmOverloads
        public fun maskPathOf(b: OmcBubble, grow: Double = 0.0): Path = pathOf(maskGeometry(b, grow))

        /** A [MaskGeometry] as an Android [Path]. */
        @JvmStatic
        public fun pathOf(g: MaskGeometry): Path = Path().apply {
            when (g) {
                is MaskGeometry.Ellipse -> addOval(RectF(g.x.toFloat(), g.y.toFloat(), (g.x + g.w).toFloat(), (g.y + g.h).toFloat()), Path.Direction.CW)
                is MaskGeometry.Box -> addRect(RectF(g.x.toFloat(), g.y.toFloat(), (g.x + g.w).toFloat(), (g.y + g.h).toFloat()), Path.Direction.CW)
                is MaskGeometry.Polygon -> {
                    g.points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x.toFloat(), p.y.toFloat()) else lineTo(p.x.toFloat(), p.y.toFloat()) }
                    close()
                }
            }
        }

        /**
         * Draws laid-out text, rotated about the text box centre, with its outline behind the
         * glyphs. The canvas matrix must map image space (as [renderPage] sets it up). Pieces are
         * positioned by the centre of their em box; sideways pieces turn 90° clockwise about
         * their position; tate-chu-yoko pieces are squeezed to their `maxWidth`.
         */
        @JvmStatic
        @JvmOverloads
        public fun drawTextLayout(canvas: Canvas, b: OmcBubble, layout: TextLayout, color: String, options: DrawTextOptions = DrawTextOptions(), fonts: OmcFonts = OmcFonts.SYSTEM) {
            canvas.save()
            val box = layout.box
            val rotation = b.rotation
            if (rotation != null && rotation != 0.0 && !rotation.isNaN()) {
                canvas.rotate(rotation.toFloat(), (box.x + box.w / 2).toFloat(), (box.y + box.h / 2).toFloat())
            }
            val fill = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                style = Paint.Style.FILL
                this.color = parseOmcColor(color)
            }
            val stroke = b.stroke?.takeIf { it.width > 0 }
            val strokePaint = stroke?.let {
                TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeJoin = Paint.Join.ROUND
                    strokeMiter = 2f
                    strokeWidth = (it.width * 2).toFloat()
                    this.color = parseOmcColor(options.strokeColor ?: it.color)
                }
            }
            val haloColor = options.halo?.let { parseOmcColor(it) }
            for (p in layout.pieces) {
                PaintMeasurer.applyFont(fill, p.font, fonts)
                // Letter spacing is a pixel amount for the whole layout; Android wants em.
                val spacing = if (p.font.size > 0) (layout.letterSpacing / p.font.size).toFloat() else 0f
                fill.letterSpacing = spacing
                if (haloColor != null) {
                    // A canvas shadowBlur is twice the standard deviation of max(1, 0.04 em).
                    val sigma = max(1.0, layout.size * 0.04)
                    fill.setShadowLayer(((sigma - 0.5) / 0.57735).toFloat().coerceAtLeast(0.1f), 0f, 0f, haloColor)
                }
                val fm = fill.fontMetrics
                val baseline = (p.y - (fm.ascent + fm.descent) / 2.0).toFloat()
                val x = p.x.toFloat()
                canvas.save()
                if (p.sideways) canvas.rotate(90f, x, p.y.toFloat())
                p.maxWidth?.let { mw ->
                    val w = fill.measureText(p.text)
                    if (w > mw) canvas.scale((mw / w).toFloat(), 1f, x, p.y.toFloat())
                }
                if (strokePaint != null) {
                    PaintMeasurer.applyFont(strokePaint, p.font, fonts)
                    strokePaint.letterSpacing = spacing
                    canvas.drawText(p.text, x, baseline, strokePaint)
                }
                canvas.drawText(p.text, x, baseline, fill)
                canvas.restore()
            }
            canvas.restore()
        }
    }
}
