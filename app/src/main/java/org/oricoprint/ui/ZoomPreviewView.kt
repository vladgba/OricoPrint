package org.oricoprint.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max

/** Print preview: pinch to zoom and drag to pan; preview changes preserve the zoom. */
class ZoomPreviewView(context: Context) : View(context) {
    private var bitmap: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var multi = false
    private val detector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val next = (zoom * d.scaleFactor).coerceIn(1f, 5f)
            val ratio = next / zoom
            panX = d.focusX - width / 2f - (d.focusX - width / 2f - panX) * ratio
            panY = d.focusY - height / 2f - (d.focusY - height / 2f - panY) * ratio
            zoom = next
            clamp(); invalidate(); return true
        }
    })
    fun setImageBitmap(value: Bitmap) { bitmap = value; clamp(); invalidate() }
    private fun clamp() {
        val image = bitmap ?: return
        if (width <= 0 || height <= 0) return
        val fit = minOf(width.toFloat() / image.width, height.toFloat() / image.height)
        val x = max(0f, (image.width * fit * zoom - width) / 2f)
        val y = max(0f, (image.height * fit * zoom - height) / 2f)
        panX = panX.coerceIn(-x, x); panY = panY.coerceIn(-y, y)
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); clamp() }
    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0xFFE0E0E0.toInt())
        val image = bitmap ?: return
        val fit = minOf(width.toFloat() / image.width, height.toFloat() / image.height) * zoom
        val w = image.width * fit; val h = image.height * fit
        val left = (width - w) / 2f + panX; val top = (height - h) / 2f + panY
        canvas.drawRect(left, top, left + w, top + h, Paint().apply { color = Color.WHITE })
        canvas.drawBitmap(image, null, RectF(left, top, left + w, top + h), paint)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        detector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = event.x; lastY = event.y; multi = false; if (zoom > 1f) parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_POINTER_DOWN -> { multi = true; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> if (zoom > 1f && !multi && !detector.isInProgress) {
                panX += event.x - lastX; panY += event.y - lastY; clamp(); invalidate()
                lastX = event.x; lastY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { multi = false; parent?.requestDisallowInterceptTouchEvent(false) }
        }
        return true
    }
}
