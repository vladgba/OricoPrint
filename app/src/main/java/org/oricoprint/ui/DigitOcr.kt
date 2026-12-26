package org.oricoprint.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

/**
 * Reads printed numbers from a photo when a barcode is damaged (Tesseract, offline, open source).
 * Returns candidate number strings, longest first, so the user can pick the waybill/parcel number.
 */
object DigitOcr {
    private fun dataDir(ctx: Context): File {
        val dir = File(ctx.filesDir, "ocr")
        val f = File(dir, "tessdata/eng.traineddata")
        if (!f.exists()) { f.parentFile!!.mkdirs(); ctx.assets.open("tessdata/eng.traineddata").use { i -> f.outputStream().use { i.copyTo(it) } } }
        return dir
    }

    fun read(ctx: Context, uri: Uri, digitsOnly: Boolean): List<String> {
        val bmp = load(ctx, uri) ?: return emptyList()
        val api = TessBaseAPI()
        try {
            if (!api.init(dataDir(ctx).absolutePath, "eng")) return emptyList()
            if (digitsOnly) api.setVariable(TessBaseAPI.VAR_CHAR_WHITELIST, "0123456789 -")
            api.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            api.setImage(bmp)
            val text = api.utF8Text.orEmpty()
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val numbers = Regex("""\d[\d \-]{3,}\d""").findAll(text).map { it.value.filter(Char::isDigit) }.toList()
            val result = if (digitsOnly) numbers + lines.map { l -> l.filter(Char::isDigit) }.filter { it.length >= 4 }
                         else lines + numbers
            return result.distinct().sortedByDescending { it.length }
        } finally { api.recycle() }
    }

    /** Full text of a photo ("Text scanner"). Uses the bundled English model, so Latin script only. */
    fun readText(ctx: Context, uri: Uri): String {
        val bmp = load(ctx, uri) ?: return ""
        val api = TessBaseAPI()
        try {
            if (!api.init(dataDir(ctx).absolutePath, "eng")) return ""
            api.setImage(bmp)
            return api.utF8Text.orEmpty().trim()
        } finally { api.recycle() }
    }

    /** Decode a phone photo at a size Tesseract handles well, upright and greyscale-friendly. */
    private fun load(ctx: Context, uri: Uri): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1; while (maxOf(opts.outWidth, opts.outHeight) / sample > 2400) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val rot = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { ExifInterface(it).rotationDegrees } }.getOrDefault(0)
        return if (rot == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
    }
}
