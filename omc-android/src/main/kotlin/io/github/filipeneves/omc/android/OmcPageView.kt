package io.github.filipeneves.omc.android

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import io.github.filipeneves.omc.OmcBubble
import io.github.filipeneves.omc.OmcPage
import io.github.filipeneves.omc.RenderOptions
import io.github.filipeneves.omc.RenderResult
import io.github.filipeneves.omc.RenderedBubble
import io.github.filipeneves.omc.bubbleAt
import io.github.filipeneves.omc.noteMarkerBounds
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min

/**
 * A ready-made page view: renders one page of a chapter off the main thread, keeps the page's
 * aspect ratio, draws translator-note markers like the desktop reader (a small round marker at
 * each noted bubble's top-right corner), and reports taps on bubbles and markers.
 *
 * ```
 * view.listener = object : OmcPageView.Listener {
 *     override fun onBubbleTap(bubble: OmcBubble) { showOriginal(bubble.sourceText) }
 *     override fun onNoteTap(bubble: OmcBubble, note: String) { showNote(note) }
 * }
 * view.setPage(renderer, pageIndex = 0, options = RenderOptions(track = "en"))
 * ```
 *
 * With a width set (match_parent or fixed) and height `wrap_content`, the height follows the
 * page's aspect ratio, and the other way round. With both fixed, the page is fitted and centred.
 * It works in Jetpack Compose through `AndroidView` (see the README).
 */
public class OmcPageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    /** Callbacks of [OmcPageView]. Every method has a default that does nothing. */
    public interface Listener {
        /** A tap on a bubble's mask (the top bubble at that point, via `bubbleAt`). */
        public fun onBubbleTap(bubble: OmcBubble) {}

        /** A tap on a translator-note marker. */
        public fun onNoteTap(bubble: OmcBubble, note: String) {}

        /** A tap outside every bubble and marker, in image space. */
        public fun onPageTap(x: Double, y: Double) {}

        /** The page finished rendering. */
        public fun onRendered(result: RenderResult) {}

        /** Rendering failed (for example, an image that does not decode). */
        public fun onError(error: Throwable) {}
    }

    /** Receives taps and render events. */
    public var listener: Listener? = null

    /** Draw note markers for bubbles with a note in the track (default true). Off in `raw` and `learner`, which have no notes. */
    public var showNoteMarkers: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    /** Draw dashed outlines of every bubble, like the desktop reader's text mode (default false). */
    public var showBubbleOutlines: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    /** Colour of note markers and outlines (the desktop reader's accent, indigo). */
    public var accentColor: Int = Color.rgb(0x63, 0x66, 0xf1)
        set(value) {
            field = value
            invalidate()
        }

    /**
     * The largest render scale (output pixels per image pixel). The view renders at its own
     * pixel size, up to this. Default 1: never more pixels than the page image has.
     */
    public var maxRenderScale: Double = 1.0
        set(value) {
            field = value
            requestRender()
        }

    private var renderer: OmcRenderer? = null
    private var pageIndex = 0
    private var options: RenderOptions = RenderOptions(track = "raw")
    private var page: OmcPage? = null

    private var bitmap: Bitmap? = null
    private var result: RenderResult? = null
    private var renderedFor: Any? = null
    private val generation = AtomicInteger()
    private var pending: Future<*>? = null
    private val main = Handler(Looper.getMainLooper())

    private val dest = RectF()
    private val imageToView = Matrix()
    private val tmp = RectF()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val markerFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markerStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val markerText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val outlineFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outlineStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        val d = context.resources.displayMetrics.density
        strokeWidth = 2 * d
        pathEffect = DashPathEffect(floatArrayOf(6 * d, 4 * d), 0f)
    }
    private var outlinePaths: List<Path> = emptyList()
    private val viewPath = Path()

    private val gestures = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = page != null

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                handleTap(e.x, e.y)
                return true
            }
        },
    )

    /**
     * Shows page [pageIndex] (0-based) of the renderer's chapter with [options]. Rendering
     * starts in the background; the previous page stays visible until the new one is ready.
     */
    public fun setPage(renderer: OmcRenderer, pageIndex: Int, options: RenderOptions) {
        val newPage = renderer.file.manifest.pages.getOrNull(pageIndex) ?: throw IndexOutOfBoundsException("No page $pageIndex.")
        val sameShape = page?.let { it.width == newPage.width && it.height == newPage.height } ?: false
        if (this.renderer === renderer && this.pageIndex == pageIndex && this.options == options) return
        this.renderer = renderer
        this.pageIndex = pageIndex
        this.options = options
        this.page = newPage
        outlinePaths = newPage.bubbles.map { OmcRenderer.maskPathOf(it) }
        if (!sameShape) requestLayout()
        requestRender()
    }

    /** The current render result (bubbles, notes, overflow), or null before the first render. */
    public fun currentResult(): RenderResult? = result

    /** Maps a point in view coordinates to image space, or null when nothing is shown. */
    public fun viewToImage(x: Float, y: Float): Pair<Double, Double>? {
        val p = page ?: return null
        if (dest.width() <= 0f) return null
        return Pair(((x - dest.left) / dest.width() * p.width), ((y - dest.top) / dest.height() * p.height))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val p = page
        if (p == null || p.width <= 0 || p.height <= 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val aspect = p.height / p.width
        val wMode = MeasureSpec.getMode(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val wSize = MeasureSpec.getSize(widthMeasureSpec)
        val hSize = MeasureSpec.getSize(heightMeasureSpec)
        val padW = paddingLeft + paddingRight
        val padH = paddingTop + paddingBottom
        var w: Int
        var h: Int
        when {
            wMode == MeasureSpec.EXACTLY && hMode == MeasureSpec.EXACTLY -> {
                w = wSize
                h = hSize
            }
            wMode != MeasureSpec.UNSPECIFIED && hMode != MeasureSpec.EXACTLY -> {
                w = wSize
                h = ((w - padW) * aspect).toInt() + padH
                if (hMode == MeasureSpec.AT_MOST && h > hSize) {
                    h = hSize
                    if (wMode != MeasureSpec.EXACTLY) w = ((h - padH) / aspect).toInt() + padW
                }
            }
            hMode != MeasureSpec.UNSPECIFIED -> {
                h = hSize
                w = ((h - padH) / aspect).toInt() + padW
                if (wMode == MeasureSpec.AT_MOST && w > wSize) {
                    w = wSize
                    h = ((w - padW) * aspect).toInt() + padH
                }
            }
            else -> {
                w = p.width.toInt() + padW
                h = p.height.toInt() + padH
            }
        }
        setMeasuredDimension(resolveSize(max(w, suggestedMinimumWidth), widthMeasureSpec), resolveSize(max(h, suggestedMinimumHeight), heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        requestRender()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        generation.incrementAndGet()
        pending?.cancel(false)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (bitmap == null || renderedFor != renderKey()) requestRender()
    }

    private fun updateDest() {
        val p = page ?: return
        val aw = (width - paddingLeft - paddingRight).toFloat()
        val ah = (height - paddingTop - paddingBottom).toFloat()
        if (aw <= 0f || ah <= 0f || p.width <= 0 || p.height <= 0) {
            dest.setEmpty()
            return
        }
        val s = min(aw / p.width, ah / p.height).toFloat()
        val dw = (p.width * s).toFloat()
        val dh = (p.height * s).toFloat()
        val left = paddingLeft + (aw - dw) / 2
        val top = paddingTop + (ah - dh) / 2
        dest.set(left, top, left + dw, top + dh)
        imageToView.setScale(s, s)
        imageToView.postTranslate(left, top)
    }

    private fun renderKey(): Any = listOf(renderer, pageIndex, options, width, height, maxRenderScale)

    private fun requestRender() {
        val r = renderer ?: return
        val p = page ?: return
        updateDest()
        if (dest.isEmpty) return
        val key = renderKey()
        if (key == renderedFor && bitmap != null) return
        val scale = min(maxRenderScale, dest.width() / p.width)
        val opts = options.copy(scale = scale)
        val gen = generation.incrementAndGet()
        val index = pageIndex
        pending?.cancel(false)
        pending = EXECUTOR.submit {
            if (gen != generation.get()) return@submit
            try {
                val rendered = r.renderPageToBitmap(index, opts)
                main.post {
                    if (gen != generation.get()) return@post
                    bitmap = rendered.bitmap
                    result = rendered.result
                    renderedFor = key
                    contentDescription = describe(rendered.result)
                    invalidate()
                    listener?.onRendered(rendered.result)
                }
            } catch (e: Exception) {
                main.post { if (gen == generation.get()) listener?.onError(e) }
            } catch (e: OutOfMemoryError) {
                main.post { if (gen == generation.get()) listener?.onError(e) }
            }
        }
    }

    private fun describe(r: RenderResult): String {
        val notes = r.bubbles.count { it.note != null }
        return "Page ${pageIndex + 1}" + if (notes > 0) ", $notes translator notes" else ""
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = page ?: return
        val bmp = bitmap ?: return
        canvas.drawBitmap(bmp, null, dest, bitmapPaint)
        val eink = options.eink
        if (showBubbleOutlines) {
            outlineFill.color = if (eink) Color.TRANSPARENT else Color.argb(26, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            outlineStroke.color = if (eink) Color.BLACK else accentColor
            for (path in outlinePaths) {
                path.transform(imageToView, viewPath)
                if (!eink) canvas.drawPath(viewPath, outlineFill)
                canvas.drawPath(viewPath, outlineStroke)
            }
        }
        if (showNoteMarkers) {
            val res = result ?: return
            for (rb in res.bubbles) {
                if (rb.note == null) continue
                val b = p.bubbles.firstOrNull { it.id == rb.id } ?: continue
                markerRect(p, b, tmp)
                val r = tmp.width() / 2
                val cx = tmp.centerX()
                val cy = tmp.centerY()
                if (eink) {
                    markerFill.clearShadowLayer()
                    markerFill.color = Color.WHITE
                    markerStroke.color = Color.BLACK
                    markerStroke.strokeWidth = 2 * resources.displayMetrics.density
                    markerText.color = Color.BLACK
                } else {
                    markerFill.color = accentColor
                    markerFill.setShadowLayer(r * 0.3f, 0f, r * 0.1f, Color.argb(90, 0, 0, 0))
                    markerText.color = Color.WHITE
                }
                canvas.drawCircle(cx, cy, r, markerFill)
                if (eink) canvas.drawCircle(cx, cy, r - markerStroke.strokeWidth / 2, markerStroke)
                markerText.textSize = tmp.width() * 0.6f
                val fm = markerText.fontMetrics
                canvas.drawText("*", cx, cy - (fm.ascent + fm.descent) / 2, markerText)
            }
        }
    }

    /** The marker's bounds in view coordinates: the desktop reader's size and place, scaled. */
    private fun markerRect(p: OmcPage, b: OmcBubble, out: RectF) {
        val m = noteMarkerBounds(p, b)
        out.set(m.x.toFloat(), m.y.toFloat(), (m.x + m.w).toFloat(), (m.y + m.h).toFloat())
        imageToView.mapRect(out)
    }

    private fun handleTap(vx: Float, vy: Float) {
        val p = page ?: return
        val res = result
        if (showNoteMarkers && res != null) {
            // Markers first: they sit on top. Touch targets are at least 48 dp across.
            val minR = 24 * resources.displayMetrics.density
            for (rb in res.bubbles.asReversed()) {
                val note = rb.note ?: continue
                val b = p.bubbles.firstOrNull { it.id == rb.id } ?: continue
                markerRect(p, b, tmp)
                val r = max(tmp.width() / 2, minR)
                val dx = vx - tmp.centerX()
                val dy = vy - tmp.centerY()
                if (dx * dx + dy * dy <= r * r) {
                    performClick()
                    listener?.onNoteTap(b, note)
                    return
                }
            }
        }
        val (x, y) = viewToImage(vx, vy) ?: return
        performClick()
        val hit = bubbleAt(p.bubbles, x, y)
        if (hit != null) listener?.onBubbleTap(hit) else listener?.onPageTap(x, y)
    }

    @SuppressLint("ClickableViewAccessibility") // performClick is called from handleTap
    override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event) || super.onTouchEvent(event)

    override fun performClick(): Boolean = super.performClick()

    /** The rendered bubble with [id], or null. */
    public fun renderedBubble(id: String): RenderedBubble? = result?.bubbles?.firstOrNull { it.id == id }

    private companion object {
        val EXECUTOR: ExecutorService = Executors.newFixedThreadPool(
            2,
            object : ThreadFactory {
                private val n = AtomicInteger()
                override fun newThread(r: Runnable): Thread = Thread(r, "omc-render-${n.incrementAndGet()}").apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY - 1
                }
            },
        )
    }
}
