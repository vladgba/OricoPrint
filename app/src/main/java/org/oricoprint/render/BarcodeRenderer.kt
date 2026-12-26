package org.oricoprint.render

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import org.oricoprint.model.BarcodeType

object BarcodeRenderer {
    /** Maps a format read by the ZXing scanner to our type (null = format ZXing can read but not write). */
    fun fromScanned(name: String?): BarcodeType? = when (name) {
        "QR_CODE" -> BarcodeType.QR; "AZTEC" -> BarcodeType.AZTEC; "DATA_MATRIX" -> BarcodeType.DATA_MATRIX
        "PDF_417" -> BarcodeType.PDF417; "CODE_128" -> BarcodeType.CODE128; "CODE_39" -> BarcodeType.CODE39
        "CODE_93" -> BarcodeType.CODE93; "EAN_13" -> BarcodeType.EAN13; "EAN_8" -> BarcodeType.EAN8
        "UPC_A" -> BarcodeType.UPC_A; "UPC_E" -> BarcodeType.UPC_E; "ITF" -> BarcodeType.ITF; "CODABAR" -> BarcodeType.CODABAR
        else -> null
    }

    private fun BarcodeType.zx() = when (this) {
        BarcodeType.QR -> BarcodeFormat.QR_CODE
        BarcodeType.AZTEC -> BarcodeFormat.AZTEC
        BarcodeType.DATA_MATRIX -> BarcodeFormat.DATA_MATRIX
        BarcodeType.PDF417 -> BarcodeFormat.PDF_417
        BarcodeType.CODE128 -> BarcodeFormat.CODE_128
        BarcodeType.CODE39 -> BarcodeFormat.CODE_39
        BarcodeType.CODE93 -> BarcodeFormat.CODE_93
        BarcodeType.EAN13 -> BarcodeFormat.EAN_13
        BarcodeType.EAN8 -> BarcodeFormat.EAN_8
        BarcodeType.UPC_A -> BarcodeFormat.UPC_A
        BarcodeType.UPC_E -> BarcodeFormat.UPC_E
        BarcodeType.ITF -> BarcodeFormat.ITF
        BarcodeType.CODABAR -> BarcodeFormat.CODABAR
    }

    /** Renders at exact printer-dot size so bars stay crisp (no scaling blur on thermal heads). */
    /**
     * EAN/UPC: a typed number with a wrong last (check) digit is corrected instead of failing,
     * and a number without the check digit gets it appended (ZXing does that itself).
     */
    fun fixCheckDigit(data: String, type: BarcodeType): String {
        val full = when (type) { BarcodeType.EAN13 -> 13; BarcodeType.EAN8 -> 8; BarcodeType.UPC_A -> 12; else -> return data }
        val d = data.filter { it.isDigit() }
        if (d.length != full) return d
        val body = d.dropLast(1)
        // weights 3,1,3,1… counted from the right of the body
        val sum = body.reversed().mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) 3 else 1 }.sum()
        return body + ((10 - sum % 10) % 10)
    }

    fun render(data: String, type: BarcodeType, widthPx: Int, heightPx: Int): Bitmap {
        val hints = mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.CHARACTER_SET to "UTF-8")
        // ZXing expands linear modules only in whole multiples when given a target width.
        // Request the native module width instead; the renderer fits it to the item's width.
        // Two-dimensional codes retain ZXing's square, integer-sized modules.
        val linear = type in setOf(BarcodeType.CODE128, BarcodeType.CODE39, BarcodeType.CODE93,
            BarcodeType.EAN13, BarcodeType.EAN8, BarcodeType.UPC_A, BarcodeType.UPC_E,
            BarcodeType.ITF, BarcodeType.CODABAR)
        val m = MultiFormatWriter().encode(fixCheckDigit(data, type), type.zx(), if (linear) 1 else widthPx, heightPx, hints)
        val px = IntArray(m.width * m.height)
        for (y in 0 until m.height) for (x in 0 until m.width)
            px[y * m.width + x] = if (m[x, y]) Color.BLACK else Color.WHITE
        return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
    }
}
