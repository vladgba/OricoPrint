package org.oricoprint.render

import android.graphics.Bitmap
import android.graphics.Matrix
import org.oricoprint.model.PrintSide

/**
 * Print-side handling.
 * The stock firmware assumes the sheet goes in one way, but the paper sensor sits on the
 * opposite edge. If you feed the sheet the other way round (so the sensor sees it / you print
 * on the other face of pre-cut label sheets), the page must be rotated 180° (sheet turned
 * end-for-end) or mirrored (sheet flipped over) before it is sent, so the label still lands upright.
 */
object PageTransform {
    /** Landscape templates (e.g. ACS 150 x 100) are turned 90 degrees to run along a 100 mm roll. */
    fun rotate90(page: Bitmap): Bitmap =
        Bitmap.createBitmap(page, 0, 0, page.width, page.height, Matrix().apply { postRotate(90f) }, false)

    fun apply(page: Bitmap, side: PrintSide): Bitmap {
        val m = Matrix()
        when (side) {
            PrintSide.NORMAL -> return page
            PrintSide.ROTATE_180 -> m.postRotate(180f)
            PrintSide.MIRROR_H -> m.postScale(-1f, 1f)
            PrintSide.MIRROR_V -> m.postScale(1f, -1f)
            PrintSide.ROTATE_LEFT -> m.postRotate(-90f)    // turn a landscape design to run along the roll
            PrintSide.ROTATE_RIGHT -> m.postRotate(90f)
        }
        return Bitmap.createBitmap(page, 0, 0, page.width, page.height, m, false)
    }
}

/** Where the (narrower) paper physically sits in the printer's paper slot. */
enum class PaperPosition { LEFT, CENTER, RIGHT }

object HeadPlacement {
    /**
     * Puts the page into a bitmap as wide as the print head (C80: 1728 dots, about 216 mm at 203 dpi),
     * shifted to where the paper really lies. Without this a 100 mm label prints on the head's left part
     * even when the paper is pushed to the right guide. [offsetMm] fine-tunes it (positive moves right).
     */
    fun apply(page: Bitmap, position: PaperPosition, offsetMm: Float, dpi: Int = 203, headDots: Int = 1728): Bitmap {
        val free = (headDots - page.width).coerceAtLeast(0)
        val base = when (position) { PaperPosition.LEFT -> 0; PaperPosition.CENTER -> free / 2; PaperPosition.RIGHT -> free }
        val x = (base + offsetMm / 25.4f * dpi).toInt().coerceIn(-page.width, headDots)
        val out = Bitmap.createBitmap(headDots, page.height, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawColor(android.graphics.Color.WHITE)
        c.drawBitmap(page, x.toFloat(), 0f, null)
        return out
    }

    /** Preview only: grey out the parts of the head that are not covered by paper. */
    fun preview(placed: Bitmap, pageWidth: Int, position: PaperPosition, offsetMm: Float, dpi: Int = 203): Bitmap {
        val free = (placed.width - pageWidth).coerceAtLeast(0)
        val base = when (position) { PaperPosition.LEFT -> 0; PaperPosition.CENTER -> free / 2; PaperPosition.RIGHT -> free }
        val x = base + offsetMm / 25.4f * dpi
        val out = placed.copy(Bitmap.Config.ARGB_8888, true)
        val c = android.graphics.Canvas(out)
        val p = android.graphics.Paint().apply { color = 0x66000000 }
        c.drawRect(0f, 0f, x, out.height.toFloat(), p)
        c.drawRect(x + pageWidth, 0f, out.width.toFloat(), out.height.toFloat(), p)
        return out
    }
}

object VerticalShift {
    /**
     * Positive mm adds blank rows on top (moves print down). Negative mm removes rows from the top
     * (moves print up) — use it when the printer starts printing a few mm into the label, as the
     * C80 does on 100 x 150 gap labels (about 9.5 mm), so content lines up with the label again.
     */
    fun apply(page: Bitmap, shiftMm: Float, dpi: Int): Bitmap {
        val dy = (shiftMm / 25.4f * dpi).toInt()
        if (dy == 0) return page
        val h = (page.height + dy).coerceAtLeast(1)
        val out = Bitmap.createBitmap(page.width, h, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawColor(android.graphics.Color.WHITE)
        c.drawBitmap(page, 0f, dy.toFloat(), null)
        return out
    }
}

/** White padding around every printed page (mm). Bottom/top padding = gap between labels printed one after another. */
object PagePadding {
    fun apply(page: Bitmap, l: Float, t: Float, r: Float, b: Float, dpi: Int): Bitmap {
        fun px(v: Float) = (v.coerceAtLeast(0f) / 25.4f * dpi).toInt()
        if (l <= 0f && t <= 0f && r <= 0f && b <= 0f) return page
        val out = Bitmap.createBitmap(page.width + px(l) + px(r), page.height + px(t) + px(b), Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(out).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(page, px(l).toFloat(), px(t).toFloat(), null) }
        return out
    }
}
