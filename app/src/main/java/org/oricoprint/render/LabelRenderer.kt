package org.oricoprint.render

import android.content.Context
import android.graphics.*
import android.net.Uri
import org.oricoprint.model.*

/**
 * Renders a template into a bitmap. Use the printer's native dpi (C80: assumed 203) for printing,
 * and a lower dpi for the on-screen editor so dragging stays smooth.
 */
class LabelRenderer(private val ctx: Context, val dpi: Int = 203) {
    private fun mm(v: Float) = (v / 25.4f * dpi)
    /** Small LRU: re-filtering while dragging sliders must not keep every variant in memory. */
    private val imageCache = object : LinkedHashMap<String, Bitmap?>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap?>) = size > 12
    }
    private val sourceCache = object : LinkedHashMap<String, Bitmap?>(8, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap?>) = size > 4
    }

    fun defaults(t: LabelTemplate) = t.fields.associate { it.key to it.default }

    /** One label (a grid cell, or the full page without a grid). Used by the editor. */
    fun renderLabel(t: LabelTemplate, values: Map<String, String>): Bitmap {
        val (w, h) = t.labelSizeMm()
        val bmp = Bitmap.createBitmap(mm(w).toInt().coerceAtLeast(1), mm(h).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp).apply { drawColor(Color.WHITE) }
        drawLabel(c, t, values)
        return bmp
    }

    /** Whole sheet; values[i] fills grid cell i. */
    fun renderPage(t: LabelTemplate, values: List<Map<String, String>>): Bitmap {
        val page = Bitmap.createBitmap(mm(t.pageWidthMm).toInt(), mm(t.pageHeightMm).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(page).apply { drawColor(Color.WHITE) }
        val margins = t.margins
        c.clipRect(mm(margins.left), mm(margins.top), mm(t.pageWidthMm - margins.right), mm(t.pageHeightMm - margins.bottom))
        c.translate(mm(margins.left), mm(margins.top))
        val g = t.grid
        if (g == null) {
            drawLabel(c, t, values.firstOrNull() ?: defaults(t))
        } else {
            var i = 0
            loop@ for (r in 0 until g.rows) for (col in 0 until g.cols) {
                val v = values.getOrNull(i++) ?: break@loop
                c.save()
                c.translate(mm(g.marginLeftMm + col * (g.labelWidthMm + g.gapXMm)),
                            mm(g.marginTopMm + r * (g.labelHeightMm + g.gapYMm)))
                c.clipRect(0f, 0f, mm(g.labelWidthMm), mm(g.labelHeightMm))
                drawLabel(c, t, v)
                c.restore()
            }
        }
        return page
    }

    private fun drawLabel(c: Canvas, t: LabelTemplate, v: Map<String, String>) {
        for (e in t.elements) {
            c.save()
            c.translate(mm(e.x), mm(e.y))
            if (e.rotation != 0f) c.rotate(e.rotation, mm(e.w) / 2, mm(e.h) / 2)
            when (e) {
                is Element.Text -> drawText(c, e, e.text.fill(v))
                is Element.Barcode -> drawBarcode(c, e, e.data.fill(v))
                is Element.Image -> loadImage(e, mm(e.w).toInt(), mm(e.h).toInt())?.let { c.drawBitmap(it, 0f, 0f, null) }
                    ?: if (e.fallbackText.isNotEmpty()) drawText(c, Element.Text(0f, 0f, e.w, e.h, e.fallbackText,
                        (e.h * 0.6f) / 25.4f * 72f, bold = true, align = Align.CENTER), e.fallbackText)
                    else drawError(c, mm(e.w), mm(e.h), "no image")
                is Element.Table -> drawTable(c, e, v)
                is Element.Rect -> c.drawRect(0f, 0f, mm(e.w), mm(e.h), Paint().apply {
                    color = Color.BLACK; style = if (e.fill) Paint.Style.FILL else Paint.Style.STROKE; strokeWidth = mm(e.strokeMm)
                })
            }
            c.restore()
        }
    }

    private fun drawBarcode(c: Canvas, e: Element.Barcode, data: String) {
        val bh = if (e.showText) e.h * 0.8f else e.h
        val bmp = runCatching { BarcodeRenderer.render(data, e.type, mm(e.w).toInt().coerceAtLeast(1), mm(bh).toInt().coerceAtLeast(1)) }.getOrNull()
        if (bmp == null) { drawError(c, mm(e.w), mm(e.h), "bad ${e.type} data"); return }
        c.drawBitmap(bmp, null, RectF(0f, 0f, mm(e.w), mm(bh)), null)
        if (e.showText) drawText(c, Element.Text(0f, 0f, e.w, e.h * 0.2f, "", (e.h * 0.15f) / 25.4f * 72f, align = Align.CENTER),
            BarcodeRenderer.fixCheckDigit(data, e.type), offsetY = mm(bh))
    }

    private fun drawTable(c: Canvas, e: Element.Table, v: Map<String, String>) {
        val w = mm(e.w); val h = mm(e.h); val rows = e.rows.coerceAtLeast(1); val cols = e.cols.coerceAtLeast(1)
        val cw = w / cols; val rh = h / rows
        val line = Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = mm(e.strokeMm).coerceAtLeast(1f) }
        if (e.header) c.drawRect(0f, 0f, w, rh, Paint().apply { color = Color.BLACK })
        c.drawRect(0f, 0f, w, h, line)
        for (i in 1 until cols) c.drawLine(i * cw, 0f, i * cw, h, line)
        for (j in 1 until rows) c.drawLine(0f, j * rh, w, j * rh, line)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = e.sizePt / 72f * dpi }
        e.cells.fill(v).split('\n').take(rows).forEachIndexed { r, rowText ->
            p.color = if (e.header && r == 0) Color.WHITE else Color.BLACK
            p.typeface = if (e.header && r == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            rowText.split('|').take(cols).forEachIndexed { col, cell ->
                c.save(); c.clipRect(col * cw, r * rh, (col + 1) * cw, (r + 1) * rh)
                c.drawText(cell.trim(), col * cw + mm(1f), r * rh + (rh - p.ascent() - p.descent()) / 2, p)
                c.restore()
            }
        }
    }

    private fun drawError(c: Canvas, w: Float, h: Float, msg: String) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED; style = Paint.Style.STROKE; strokeWidth = 2f; textSize = mm(3f) }
        c.drawRect(0f, 0f, w, h, p); c.drawLine(0f, 0f, w, h, p); c.drawLine(w, 0f, 0f, h, p)
        p.style = Paint.Style.FILL; c.drawText(msg, 4f, -p.ascent() + 4f, p)
    }

    private fun drawText(c: Canvas, e: Element.Text, s: String, offsetY: Float = 0f) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (e.inverse) Color.WHITE else Color.BLACK
            textSize = e.sizePt / 72f * dpi
            val family = when (e.font) {
                TextFont.SANS_SERIF -> "sans-serif"
                TextFont.SERIF -> "serif"
                TextFont.MONOSPACE -> "monospace"
            }
            typeface = Typeface.create(family, if (e.bold) Typeface.BOLD else Typeface.NORMAL)
            textAlign = when (e.align) { Align.LEFT -> Paint.Align.LEFT; Align.CENTER -> Paint.Align.CENTER; Align.RIGHT -> Paint.Align.RIGHT }
        }
        val x = when (e.align) { Align.LEFT -> 0f; Align.CENTER -> mm(e.w) / 2; Align.RIGHT -> mm(e.w) }
        var y = offsetY - p.ascent()
        for (line in s.split('\n')) { c.drawText(line, x, y, p); y += p.fontSpacing }
    }

    private fun loadImage(e: Element.Image, w: Int, h: Int): Bitmap? {
        if (w <= 0 || h <= 0) return null
        val key = "${e.copy(x = 0f, y = 0f, rotation = 0f)}|$w|$h"   // every setting except position: dragging stays fast
        return imageCache.getOrPut(key) {
            runCatching {
                // decoded source is cached separately, so changing a filter only re-filters (fast)
                val src = sourceCache.getOrPut(e.uri) {
                    fun open() = if (e.uri.startsWith("asset:///")) ctx.assets.open(e.uri.removePrefix("asset:///"))
                        else ctx.contentResolver.openInputStream(Uri.parse(e.uri))
                    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    open()?.use { BitmapFactory.decodeStream(it, null, b) }
                    var sample = 1; while (maxOf(b.outWidth, b.outHeight) / sample > 2000) sample *= 2   // 12 MP photo -> ~2 MP
                    open()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
                } ?: return@runCatching null
                val scaled = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(scaled).apply {
                    drawColor(Color.WHITE)
                    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                    when (e.fit) {
                        "STRETCH" -> drawBitmap(src, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
                        "FILL" -> { val k = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
                            val sw = w / k; val sh = h / k; val sx = (src.width - sw) / 2; val sy = (src.height - sh) / 2
                            drawBitmap(src, Rect(sx.toInt(), sy.toInt(), (sx + sw).toInt(), (sy + sh).toInt()), RectF(0f, 0f, w.toFloat(), h.toFloat()), paint) }
                        else -> { val k = minOf(w.toFloat() / src.width, h.toFloat() / src.height)
                            val sw = src.width * k; val sh = src.height * k
                            drawBitmap(src, null, RectF((w - sw) / 2, (h - sh) / 2, (w + sw) / 2, (h + sh) / 2), paint) }
                    }
                }
                val f = if (!e.dither) ImageFilter.NONE else runCatching { ImageFilter.valueOf(e.filter) }.getOrDefault(ImageFilter.DITHER)
                ImageFilters.apply(scaled, FilterSettings(f, e.brightness, e.contrast, e.threshold, e.invert, e.gamma, e.sharpen, e.strength))
            }.getOrNull()
        }
    }
}
