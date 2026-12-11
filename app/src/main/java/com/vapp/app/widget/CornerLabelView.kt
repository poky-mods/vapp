package com.vapp.app.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.Gravity
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.ContextCompat

/**
 * Small corner ribbon used on grid cells and installer rows to flag a clone or
 * a system app. Replaces the third-party CornerLabelView with a self-contained
 * triangle + rotated text.
 */
class CornerLabelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : AppCompatTextView(context, attrs, defStyleAttr) {

    private val triangle = Path()
    private val trianglePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, com.vapp.app.R.color.primary)
    }

    init {
        gravity = Gravity.TOP or Gravity.START
        includeFontPadding = false
        setPadding(2, 2, 0, 0)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        triangle.reset()
        // Top-left triangle: (0,0) -> (w,0) -> (0,h)
        triangle.moveTo(0f, 0f)
        triangle.lineTo(w.toFloat(), 0f)
        triangle.lineTo(0f, h.toFloat())
        triangle.close()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.clipPath(triangle)
        trianglePaint.color = currentTextColor
        canvas.drawPath(triangle, trianglePaint)
        canvas.restore()
        super.onDraw(canvas)
    }
}
