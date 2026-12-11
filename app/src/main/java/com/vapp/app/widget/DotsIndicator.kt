package com.vapp.app.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.vapp.app.R

/**
 * Minimal replacement for the third-party worm dots indicator: a row of dots
 * where the selected one stretches into a rounded bar.
 */
class DotsIndicator @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var count: Int = 0
    private var selected: Int = 0

    private val density = resources.displayMetrics.density
    private val dotSize = 8f * density
    private val spacing = 4f * density
    private val widthFactor = 2.5f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.primary)
    }

    fun setDots(count: Int) {
        this.count = count.coerceAtLeast(0)
        selected = selected.coerceIn(0, (this.count - 1).coerceAtLeast(0))
        requestLayout()
        invalidate()
    }

    fun setSelected(index: Int) {
        if (index == selected) return
        selected = index
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = if (count <= 0) {
            0
        } else {
            // (count - 1) normal dots + one stretched dot + gaps.
            val stretched = dotSize * widthFactor
            val dots = dotSize * (count - 1) + stretched
            dots + spacing * (count - 1)
        }
        setMeasuredDimension(
            width.toInt() + paddingLeft + paddingRight,
            (dotSize + paddingTop + paddingBottom).toInt(),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (count <= 0) return

        var x = paddingLeft.toFloat()
        val cy = paddingTop + dotSize / 2f
        val radius = dotSize / 2f

        for (i in 0 until count) {
            val isSelected = i == selected
            val w = if (isSelected) dotSize * widthFactor else dotSize
            paint.alpha = if (isSelected) 255 else 89 // 35%
            canvas.drawRoundRect(
                x,
                cy - radius,
                x + w,
                cy + radius,
                radius,
                radius,
                paint,
            )
            x += w + spacing
        }
    }
}
