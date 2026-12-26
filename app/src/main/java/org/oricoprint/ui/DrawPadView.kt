package org.oricoprint.ui

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View

/** Simple finger drawing pad ("graffiti"): black ink on white, exported as a bitmap. */
class DrawPadView(ctx: Context) : View(ctx) {
    private val paths = mutableListOf<Pair<Path, Float>>()
    private var current: Path? = null
    var strokePx = 8f * resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.WHITE)
        paths.forEach { (p, w) -> paint.strokeWidth = w; c.drawPath(p, paint) }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { current = Path().apply { moveTo(e.x, e.y) }.also { paths += it to strokePx } }
            MotionEvent.ACTION_MOVE -> current?.lineTo(e.x, e.y)
            MotionEvent.ACTION_UP -> current = null
        }
        parent?.requestDisallowInterceptTouchEvent(true)
        invalidate(); return true
    }

    fun undo() { if (paths.isNotEmpty()) paths.removeAt(paths.lastIndex); invalidate() }
    fun clear() { paths.clear(); invalidate() }
    fun isEmpty() = paths.isEmpty()

    fun export(): Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
}
