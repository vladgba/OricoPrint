package org.oricoprint.render

import android.graphics.Bitmap
import android.graphics.Color

/** Thermal heads are 1-bit: photos must be dithered or they come out as black blobs. */
object Dither {
    fun floydSteinberg(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        val g = FloatArray(w * h) { i -> val c = px[i]
            if (Color.alpha(c) < 128) 255f else 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c) }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x; val old = g[i]; val new = if (old < 128) 0f else 255f; val err = old - new
            g[i] = new
            if (x + 1 < w) g[i + 1] += err * 7 / 16
            if (y + 1 < h) { if (x > 0) g[i + w - 1] += err * 3 / 16; g[i + w] += err * 5 / 16; if (x + 1 < w) g[i + w + 1] += err / 16 }
        }
        for (i in px.indices) px[i] = if (g[i] < 128) Color.BLACK else Color.WHITE
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
}
