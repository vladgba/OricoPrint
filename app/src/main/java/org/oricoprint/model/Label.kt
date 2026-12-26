package org.oricoprint.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** All coordinates and sizes are in millimetres, origin = top-left of the A4 sheet. */
@Serializable
data class LabelTemplate(
    val name: String,
    val pageWidthMm: Float = 210f,
    val pageHeightMm: Float = 297f,
    /** Optional grid: repeat the same label N times on a sheet (e.g. 3x8 sticker sheets). */
    val grid: Grid? = null,
    val elements: List<Element>,
    /** Fields the user must fill in; used as {{key}} placeholders in text/barcode data. */
    val fields: List<Field> = emptyList(),
    val margins: PageMargins = PageMargins(),
)

@Serializable
data class PageMargins(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f)

@Serializable
data class Grid(val cols: Int, val rows: Int, val labelWidthMm: Float, val labelHeightMm: Float,
                val marginLeftMm: Float = 0f, val marginTopMm: Float = 0f,
                val gapXMm: Float = 0f, val gapYMm: Float = 0f)

@Serializable
data class Field(val key: String, val label: String, val default: String = "", val numeric: Boolean = false)

@Serializable
sealed class Element {
    abstract val x: Float; abstract val y: Float; abstract val w: Float; abstract val h: Float
    abstract val rotation: Float
    abstract val locked: Boolean

    @Serializable @SerialName("text")
    data class Text(override val x: Float, override val y: Float, override val w: Float, override val h: Float,
                    val text: String, val sizePt: Float = 12f, val bold: Boolean = false,
                    val align: Align = Align.LEFT, override val rotation: Float = 0f,
                    /** White text (for black banners). */ val inverse: Boolean = false, override val locked: Boolean = false, val font: TextFont = TextFont.SANS_SERIF) : Element()

    @Serializable @SerialName("barcode")
    data class Barcode(override val x: Float, override val y: Float, override val w: Float, override val h: Float,
                       val data: String, val type: BarcodeType, val showText: Boolean = false,
                       override val rotation: Float = 0f, override val locked: Boolean = false) : Element()

    /** Image is referenced by URI (content:// or file path). */
    @Serializable @SerialName("image")
    data class Image(override val x: Float, override val y: Float, override val w: Float, override val h: Float,
                     val uri: String, val dither: Boolean = true, override val rotation: Float = 0f,
                     /** DITHER, ATKINSON, THRESHOLD, HALFTONE, NONE (see render/ImageFilters). */
                     val filter: String = "DITHER", val brightness: Float = 0f, val contrast: Float = 0f,
                     val threshold: Int = 128, val invert: Boolean = false,
                     val gamma: Float = 1f, val sharpen: Float = 0f, val strength: Float = 100f,
                     /** FIT (keep all), FILL (crop to box), STRETCH */ val fit: String = "FIT",
                     /** Drawn instead of the red "no image" cross when the picture is missing (e.g. courier logos kept on the phone only). */
                     val fallbackText: String = "", override val locked: Boolean = false) : Element()

    /** Grid table. [cells]: one line per row, cells separated by "|". */
    @Serializable @SerialName("table")
    data class Table(override val x: Float, override val y: Float, override val w: Float, override val h: Float,
                     val rows: Int = 3, val cols: Int = 3, val cells: String = "", val sizePt: Float = 8f,
                     val strokeMm: Float = 0.3f, val header: Boolean = false, override val rotation: Float = 0f, override val locked: Boolean = false) : Element()

    @Serializable @SerialName("rect")
    data class Rect(override val x: Float, override val y: Float, override val w: Float, override val h: Float,
                    val strokeMm: Float = 0.3f, val fill: Boolean = false, override val rotation: Float = 0f, override val locked: Boolean = false) : Element()
}

@Serializable enum class TextFont { SANS_SERIF, SERIF, MONOSPACE }

@Serializable enum class Align { LEFT, CENTER, RIGHT }

@Serializable
enum class BarcodeType { QR, AZTEC, DATA_MATRIX, PDF417, CODE128, CODE39, CODE93, EAN13, EAN8, UPC_A, UPC_E, ITF, CODABAR }

/** Which side of the sheet the image is laid out for. See render/PageTransform.kt. */
enum class PrintSide { NORMAL, ROTATE_180, MIRROR_H, MIRROR_V, ROTATE_LEFT, ROTATE_RIGHT }

/** Replace {{key}} placeholders. Supports {{key+1}} style auto-increment hint for serial numbers. */
fun String.fill(values: Map<String, String>): String =
    Regex("""\{\{(\w+)\}\}""").replace(this) { values[it.groupValues[1]] ?: it.value }

fun Element.withBounds(x: Float = this.x, y: Float = this.y, w: Float = this.w, h: Float = this.h): Element = when (this) {
    is Element.Text -> copy(x = x, y = y, w = w, h = h)
    is Element.Barcode -> copy(x = x, y = y, w = w, h = h)
    is Element.Image -> copy(x = x, y = y, w = w, h = h)
    is Element.Rect -> copy(x = x, y = y, w = w, h = h)
    is Element.Table -> copy(x = x, y = y, w = w, h = h)
}

fun Element.withLocked(value: Boolean): Element = when (this) {
    is Element.Text -> copy(locked = value)
    is Element.Barcode -> copy(locked = value)
    is Element.Image -> copy(locked = value)
    is Element.Rect -> copy(locked = value)
    is Element.Table -> copy(locked = value)
}

fun Element.withRotation(r: Float): Element = when (this) {
    is Element.Text -> copy(rotation = r)
    is Element.Barcode -> copy(rotation = r)
    is Element.Image -> copy(rotation = r)
    is Element.Rect -> copy(rotation = r)
    is Element.Table -> copy(rotation = r)
}

/** Size of one label: the grid cell, or the whole page when there is no grid. */
fun LabelTemplate.labelSizeMm(): Pair<Float, Float> =
    grid?.let { it.labelWidthMm to it.labelHeightMm } ?: (pageWidthMm to pageHeightMm)
