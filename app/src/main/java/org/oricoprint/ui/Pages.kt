package org.oricoprint.ui

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.exifinterface.media.ExifInterface
import org.oricoprint.render.Dither

/**
 * Whole-page print modes (document, photo, scan, notes, ID, website) produce a [Source]:
 * pages are rendered on demand at any width, so a 50-page PDF never sits in memory at once.
 */
object Pages {
    class Source(val title: String, val count: Int, val photo: Boolean = false, val render: (index: Int, widthPx: Int) -> Bitmap)

    fun pageHeight(widthPx: Int, rollMm: Int) = if (rollMm >= 200) widthPx * 297 / 210 else widthPx * 3 / 2

    /** Decode a picture with sane memory use and correct EXIF orientation. */
    fun load(ctx: Context, uri: Uri, maxDim: Int = 2400): Bitmap? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1; while (maxOf(o.outWidth, o.outHeight) / s > maxDim) s *= 2
        val b = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
            ?: return null
        val rot = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { ExifInterface(it).rotationDegrees } }.getOrDefault(0)
        if (rot == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
    }.getOrNull()

    /** Fit a picture into a page (width x height), centred on white; photos are dithered for the 1-bit head. */
    var photoFilter = org.oricoprint.render.FilterSettings()   // set from Print settings

    /** Turn a landscape photo on a portrait page (and vice versa) so it uses the whole label. */
    var photoAutoRotate = true
    enum class PhotoFit { FIT, CROP, STRETCH }
    var photoFit = PhotoFit.FIT

    fun fitPage(src0: Bitmap, widthPx: Int, heightPx: Int, dither: Boolean): Bitmap {
        val src = if (photoAutoRotate && (src0.width > src0.height) != (widthPx > heightPx))
            Bitmap.createBitmap(src0, 0, 0, src0.width, src0.height, Matrix().apply { postRotate(90f) }, true) else src0
        val sx = widthPx.toFloat() / src.width
        val sy = heightPx.toFloat() / src.height
        val (w, h) = when (photoFit) {
            PhotoFit.FIT -> minOf(sx, sy).let { src.width * it to src.height * it }
            PhotoFit.CROP -> maxOf(sx, sy).let { src.width * it to src.height * it }
            PhotoFit.STRETCH -> widthPx.toFloat() to heightPx.toFloat()
        }
        val page = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        Canvas(page).apply {
            drawColor(Color.WHITE)
            drawBitmap(src, null, RectF((widthPx - w) / 2f, (heightPx - h) / 2f,
                (widthPx + w) / 2f, (heightPx + h) / 2f), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return if (dither) org.oricoprint.render.ImageFilters.apply(page, photoFilter) else page
    }

    /** "Scan print": removes shadows / uneven light so a phone photo of paper prints like a copy. */
    fun enhanceDocument(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        val bg = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(src, maxOf(1, w / 24), maxOf(1, h / 24), true), w, h, true)
        val a = IntArray(w * h); val b = IntArray(w * h)
        src.getPixels(a, 0, w, 0, 0, w, h); bg.getPixels(b, 0, w, 0, 0, w, h)
        fun lum(c: Int) = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
        for (i in a.indices) {
            val v = (lum(a[i]) * 255f / lum(b[i]).coerceAtLeast(1)).coerceIn(0f, 255f)
            val c = ((v - 70f) * 1.5f).toInt().coerceIn(0, 255)
            a[i] = Color.rgb(c, c, c)
        }
        return Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
    }

    fun pdf(ctx: Context, uri: Uri, title: String, rollMm: Int): Source {
        val count = ctx.contentResolver.openFileDescriptor(uri, "r")!!.use { PdfRenderer(it).use { r -> r.pageCount } }
        return Source(title, count) { i, wPx ->
            ctx.contentResolver.openFileDescriptor(uri, "r")!!.use { fd ->
                PdfRenderer(fd).use { r ->
                    r.openPage(i).use { p ->
                        val hPx = (wPx.toFloat() * p.height / p.width).toInt()
                        val bmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        bmp
                    }
                }
            }
        }
    }

    fun images(ctx: Context, uris: List<Uri>, title: String, rollMm: Int, transform: (Bitmap) -> Bitmap = { it }, dither: Boolean = true,
               photo: Boolean = false, photoLengthMm: () -> Float = { rollMm * 1.5f }, photoMarginsMm: () -> List<Float> = { listOf(0f, 0f, 0f, 0f) }) =
        Source(title, uris.size, photo) { i, wPx ->
            val src = load(ctx, uris[i]) ?: Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            if (!photo) fitPage(transform(src), wPx, pageHeight(wPx, rollMm), dither)
            else {
                val hPx = (wPx * photoLengthMm().coerceIn(1f, 2000f) / rollMm).toInt().coerceAtLeast(1)
                val margins = photoMarginsMm().map { (it.coerceAtLeast(0f) * wPx / rollMm).toInt() }
                val l = margins[0].coerceAtMost(wPx - 1); val t = margins[1].coerceAtMost(hPx - 1)
                val r = margins[2].coerceAtMost(wPx - l - 1); val b = margins[3].coerceAtMost(hPx - t - 1)
                val img = fitPage(transform(src), wPx - l - r, hPx - t - b, dither)
                Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888).also { page ->
                    Canvas(page).apply { drawColor(Color.WHITE); drawBitmap(img, l.toFloat(), t.toFloat(), null) }
                }
            }
        }

    /** Plain text / notes / OCR result, word-wrapped and split into pages. */
    fun text(text: String, sizePt: Float, title: String, rollMm: Int, dpi: Int = 203): Source {
        fun layout(wPx: Int, scale: Float): StaticLayout {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = sizePt / 72f * dpi * scale }
            val margin = (wPx * 0.06f).toInt()
            return StaticLayout.Builder.obtain(text, 0, text.length, p, wPx - 2 * margin).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        }
        val fullW = (rollMm / 25.4f * dpi).toInt()
        val l0 = layout(fullW, 1f); val pageH0 = pageHeight(fullW, rollMm); val margin0 = (fullW * 0.06f).toInt()
        // page breaks computed once at print size, reused (scaled) for previews
        val breaks = mutableListOf(0)
        for (line in 0 until l0.lineCount) if (l0.getLineBottom(line) - l0.getLineTop(breaks.last()) > pageH0 - 2 * margin0) breaks += line
        return Source(title, breaks.size) { i, wPx ->
            val scale = wPx.toFloat() / fullW
            val l = layout(wPx, scale); val hPx = pageHeight(wPx, rollMm); val m = (wPx * 0.06f).toInt()
            val first = breaks[i]; val last = if (i + 1 < breaks.size) breaks[i + 1] else l.lineCount
            val top = l.getLineTop(first.coerceAtMost(l.lineCount - 1).coerceAtLeast(0))
            val bottom = l.getLineTop(last.coerceAtMost(l.lineCount))
            Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888).also { b ->
                Canvas(b).apply { drawColor(Color.WHITE); save(); translate(m.toFloat(), (m - top).toFloat())
                    clipRect(0, top, wPx, bottom); l.draw(this); restore() }
            }
        }
    }

    /** ID / bank card / passport copy: front and back at real size on one page. */
    fun idCopy(ctx: Context, front: Uri?, back: Uri?, wMm: Float, hMm: Float, title: String, rollMm: Int, dpi: Int = 203) =
        Source(title, 1) { _, wPx ->
            val k = wPx / (rollMm / 25.4f * dpi)                 // preview scale
            fun mm(v: Float) = v / 25.4f * dpi * k
            val hPx = pageHeight(wPx, rollMm)
            Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888).also { b ->
                val c = Canvas(b); c.drawColor(Color.WHITE)
                val cw = mm(wMm); val ch = mm(hMm); val x = (wPx - cw) / 2
                listOf(front, back).forEachIndexed { n, u ->
                    val y = mm(20f) + n * (ch + mm(15f))
                    val img = u?.let { load(ctx, it, 1600) }
                    if (img != null) {
                        val s = Bitmap.createScaledBitmap(img, cw.toInt().coerceAtLeast(1), ch.toInt().coerceAtLeast(1), true)
                        c.drawBitmap(org.oricoprint.render.ImageFilters.apply(s, photoFilter), x, y, null)
                    }
                    c.drawRect(x, y, x + cw, y + ch, Paint().apply { style = Paint.Style.STROKE; strokeWidth = 1f })
                }
            }
        }

    /** A tall capture (web page) cut into printer pages. */
    fun split(long: Bitmap, title: String, rollMm: Int): Source {
        val ratio = pageHeight(1000, rollMm) / 1000f
        val pageH = (long.width * ratio).toInt().coerceAtLeast(1)
        val count = (long.height + pageH - 1) / pageH
        return Source(title, count) { i, wPx ->
            val h = minOf(pageH, long.height - i * pageH)
            val part = Bitmap.createBitmap(long, 0, i * pageH, long.width, h)
            val out = Bitmap.createBitmap(wPx, (wPx * ratio).toInt(), Bitmap.Config.ARGB_8888)
            Canvas(out).apply { drawColor(Color.WHITE)
                drawBitmap(part, null, RectF(0f, 0f, wPx.toFloat(), h * wPx.toFloat() / long.width), Paint(Paint.FILTER_BITMAP_FLAG)) }
            out
        }
    }
}
