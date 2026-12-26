package org.oricoprint.render

import android.graphics.Bitmap
import android.graphics.Color

/** How a picture becomes black dots on the 1-bit thermal head. */
enum class ImageFilter { DITHER, ATKINSON, THRESHOLD, HALFTONE, NONE }

data class FilterSettings(val filter: ImageFilter = ImageFilter.DITHER, val brightness: Float = 0f, val contrast: Float = 0f,
                          val threshold: Int = 128, val invert: Boolean = false,
                          /** 0.2..3, 1 = neutral; >1 brightens mid-tones (faces), <1 darkens them. */ val gamma: Float = 1f,
                          /** 0..100 unsharp amount: crisper edges/text after dithering. */ val sharpen: Float = 0f,
                          /** 0..100 % of the error that is diffused: lower = less noise, more contrast. */ val strength: Float = 100f)

object ImageFilters {
    fun apply(src: Bitmap, s: FilterSettings): Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        val k = (100f + s.contrast.coerceIn(-100f, 100f)) / 100f
        val g = FloatArray(w * h) { i ->
            val c = px[i]
            var v = if (Color.alpha(c) < 128) 255f else 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
            v
        }
        if (s.sharpen > 0f) {   // unsharp mask with a 3x3 box blur
            val a = s.sharpen.coerceIn(0f, 100f) / 50f
            val src2 = g.copyOf()
            for (y in 1 until h - 1) for (x in 1 until w - 1) {
                val i = y * w + x
                var sum = 0f
                for (dy in -1..1) for (dx in -1..1) sum += src2[i + dy * w + dx]
                g[i] = src2[i] + a * (src2[i] - sum / 9f)
            }
        }
        val gam = 1f / s.gamma.coerceIn(0.2f, 3f)
        for (i in g.indices) {
            var v = (g[i] - 128f) * k * k + 128f + s.brightness.coerceIn(-100f, 100f) * 1.28f
            v = 255f * Math.pow((v.coerceIn(0f, 255f) / 255f).toDouble(), gam.toDouble()).toFloat()
            g[i] = if (s.invert) 255f - v else v
        }
        val t = s.threshold.coerceIn(1, 254).toFloat()
        val st = s.strength.coerceIn(0f, 100f) / 100f
        when (s.filter) {
            ImageFilter.NONE -> {}
            ImageFilter.THRESHOLD -> for (i in g.indices) g[i] = if (g[i] < t) 0f else 255f
            ImageFilter.DITHER -> for (y in 0 until h) for (x in 0 until w) {   // Floyd–Steinberg
                val i = y * w + x; val old = g[i]; val n = if (old < t) 0f else 255f; val e = (old - n) * st; g[i] = n
                if (x + 1 < w) g[i + 1] += e * 7 / 16
                if (y + 1 < h) { if (x > 0) g[i + w - 1] += e * 3 / 16; g[i + w] += e * 5 / 16; if (x + 1 < w) g[i + w + 1] += e / 16 }
            }
            ImageFilter.ATKINSON -> for (y in 0 until h) for (x in 0 until w) {   // lighter, crisper dither
                val i = y * w + x; val old = g[i]; val n = if (old < t) 0f else 255f; val e = (old - n) * st / 8; g[i] = n
                fun add(dx: Int, dy: Int) { val xx = x + dx; val yy = y + dy; if (xx in 0 until w && yy < h) g[yy * w + xx] += e }
                add(1, 0); add(2, 0); add(-1, 1); add(0, 1); add(1, 1); add(0, 2)
            }
            ImageFilter.HALFTONE -> {   // ordered 4x4 Bayer: newspaper-like pattern, stable for big areas
                val m = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
                for (y in 0 until h) for (x in 0 until w) {
                    val i = y * w + x; val lim = (m[(y and 3) * 4 + (x and 3)] + 0.5f) * 16f + (t - 128f)
                    g[i] = if (g[i] < lim) 0f else 255f
                }
            }
        }
        for (i in px.indices) { val v = g[i].toInt().coerceIn(0, 255); px[i] = Color.rgb(v, v, v) }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
}
