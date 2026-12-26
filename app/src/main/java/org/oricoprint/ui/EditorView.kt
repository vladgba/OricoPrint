package org.oricoprint.ui

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import org.oricoprint.model.*
import org.oricoprint.render.LabelRenderer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Visual label canvas: tap to select, drag to move, drag the corner handle to resize.
 * Positions snap to 0.5 mm.
 */
class EditorView(ctx: Context, private val renderer: LabelRenderer) : View(ctx) {
    var template: LabelTemplate? = null
    var values: Map<String, String> = emptyMap()
    var selected = -1
    var onSelect: (Int) -> Unit = {}
    var onMove: (Int, Element) -> Unit = { _, _ -> }
    var onMoveEnd: () -> Unit = {}

    private var bmp: Bitmap? = null
    private var scale = 1f; private var ox = 0f; private var oy = 0f
    private var zoom = 1f; private var panX = 0f; private var panY = 0f
    private var multiTouch = false
    private var lastFocusX = 0f; private var lastFocusY = 0f
    private val zoomDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val next = (zoom * detector.scaleFactor).coerceIn(1f, 5f)
            val ratio = next / zoom
            panX = detector.focusX - width / 2f - (detector.focusX - width / 2f - panX) * ratio
            panY = detector.focusY - height / 2f - (detector.focusY - height / 2f - panY) * ratio
            zoom = next
            clampPan(); invalidate()
            return true
        }
    })
    private fun clampPan() {
        val t = template ?: return
        val (w, h) = t.labelSizeMm()
        val pad = 16 * density
        val fit = minOf((width - 2 * pad) / w, (height - 2 * pad) / h).coerceAtLeast(0.01f)
        // Keep a small part visible while allowing every label edge to reach the opposite screen edge.
        val limitX = max(0f, (width + w * fit * zoom) / 2f - 32 * density)
        val limitY = max(0f, (height + h * fit * zoom) / 2f - 32 * density)
        panX = panX.coerceIn(-limitX, limitX)
        panY = panY.coerceIn(-limitY, limitY)
    }
    private val density = resources.displayMetrics.density
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val outline = Paint().apply { color = 0x553366FF; style = Paint.Style.STROKE; strokeWidth = density
        pathEffect = DashPathEffect(floatArrayOf(4 * density, 4 * density), 0f) }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2962FF.toInt(); style = Paint.Style.STROKE; strokeWidth = 2 * density }
    private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2962FF.toInt() }
    private val shadow = Paint().apply { color = 0x33000000 }

    fun refresh() { template?.let { bmp = renderer.renderLabel(it, values) }; invalidate() }

    override fun onDraw(c: Canvas) {
        c.drawColor(0xFFE0E0E0.toInt())
        val t = template ?: return
        val (wmm, hmm) = t.labelSizeMm()
        val pad = 16 * density
        scale = minOf((width - 2 * pad) / wmm, (height - 2 * pad) / hmm).coerceAtLeast(0.01f) * zoom
        ox = (width - wmm * scale) / 2 + panX; oy = (height - hmm * scale) / 2 + panY
        c.drawRect(ox + 3 * density, oy + 3 * density, ox + wmm * scale + 3 * density, oy + hmm * scale + 3 * density, shadow)
        bmp?.let { c.drawBitmap(it, null, RectF(ox, oy, ox + wmm * scale, oy + hmm * scale), bmpPaint) }
        t.elements.forEachIndexed { i, e ->
            val r = viewRect(e)
            if (i == selected) {
                c.drawRect(r, selPaint)
                if (!e.locked) c.drawCircle(r.right, r.bottom, 9 * density, handle)
            } else c.drawRect(r, outline)
        }
    }

    private fun viewRect(e: Element) = RectF(ox + e.x * scale, oy + e.y * scale, ox + (e.x + e.w) * scale, oy + (e.y + e.h) * scale)

    private enum class Mode { NONE, MOVE, RESIZE, PAN }
    private var mode = Mode.NONE
    private var downX = 0f; private var downY = 0f
    private var start: Element? = null
    private var startPanX = 0f; private var startPanY = 0f

    private fun snap(v: Float) = (v * 2).roundToInt() / 2f

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val t = template ?: return false
        zoomDetector.onTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            if (mode == Mode.MOVE || mode == Mode.RESIZE) onMoveEnd()
            mode = Mode.NONE; start = null; multiTouch = true
            lastFocusX = (ev.getX(0) + ev.getX(1)) / 2f
            lastFocusY = (ev.getY(0) + ev.getY(1)) / 2f
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        if (multiTouch) {
            if (ev.actionMasked == MotionEvent.ACTION_MOVE && ev.pointerCount >= 2) {
                val x = (ev.getX(0) + ev.getX(1)) / 2f
                val y = (ev.getY(0) + ev.getY(1)) / 2f
                panX += x - lastFocusX; panY += y - lastFocusY
                lastFocusX = x; lastFocusY = y
                clampPan(); invalidate()
            }
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) multiTouch = false
            return true
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y
                val cur = t.elements.getOrNull(selected)
                if (cur != null && !cur.locked && viewRect(cur).let { hypot(ev.x - it.right, ev.y - it.bottom) } < 24 * density) {
                    mode = Mode.RESIZE; start = cur
                } else {
                    val mx = (ev.x - ox) / scale; val my = (ev.y - oy) / scale
                    val hit = t.elements.indices.reversed().firstOrNull { i ->
                        val e = t.elements[i]; mx >= e.x && mx <= e.x + e.w && my >= e.y && my <= e.y + e.h
                    } ?: -1
                    if (hit != selected) { selected = hit; onSelect(hit) }
                    mode = if (hit < 0) Mode.PAN else if (t.elements[hit].locked) Mode.NONE else Mode.MOVE
                    start = t.elements.getOrNull(hit)
                    startPanX = panX; startPanY = panY
                    invalidate()
                }
                parent?.requestDisallowInterceptTouchEvent(mode != Mode.NONE)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == Mode.PAN) {
                    panX = startPanX + ev.x - downX; panY = startPanY + ev.y - downY
                    clampPan(); invalidate(); return true
                }
                val s = start ?: return true
                if (s.locked) return true
                val dx = (ev.x - downX) / scale; val dy = (ev.y - downY) / scale
                val fineBarcodeResize = mode == Mode.RESIZE && s is Element.Barcode
                if (!fineBarcodeResize && abs(dx) < 0.25f && abs(dy) < 0.25f) return true
                val e = when (mode) {
                    Mode.MOVE -> s.withBounds(x = snap(s.x + dx), y = snap(s.y + dy))
                    Mode.RESIZE -> if (fineBarcodeResize) {
                        s.withBounds(w = max(1f, s.w + dx), h = max(1f, s.h + dy))
                    } else s.withBounds(w = max(1f, snap(s.w + dx)), h = max(1f, snap(s.h + dy)))
                    Mode.NONE, Mode.PAN -> return true
                }
                onMove(selected, e)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.MOVE || mode == Mode.RESIZE) onMoveEnd()
                mode = Mode.NONE; start = null
            }
        }
        return true
    }
}
