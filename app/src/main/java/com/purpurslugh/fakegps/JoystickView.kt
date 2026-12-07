package com.purpurslugh.fakegps

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

/** Joystick circolare: restituisce x,y nel range -1..1 (y positivo = giù). */
class JoystickView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var onMove: ((Float, Float) -> Unit)? = null

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(140, 20, 20, 30) }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 4f
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 124, 77, 255) }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(160, 255, 255, 255); textAlign = Paint.Align.CENTER
    }

    private var knobX = 0f
    private var knobY = 0f

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(cx, cy) - 6f
        canvas.drawCircle(cx, cy, r, basePaint)
        canvas.drawCircle(cx, cy, r, ringPaint)
        arrowPaint.textSize = r * 0.25f
        canvas.drawText("▲", cx, cy - r * 0.62f, arrowPaint)
        canvas.drawText("▼", cx, cy + r * 0.78f, arrowPaint)
        canvas.drawText("◀", cx - r * 0.7f, cy + r * 0.08f, arrowPaint)
        canvas.drawText("▶", cx + r * 0.7f, cy + r * 0.08f, arrowPaint)
        canvas.drawCircle(cx + knobX, cy + knobY, r * 0.38f, knobPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val cx = width / 2f
        val cy = height / 2f
        val maxR = min(cx, cy) - 6f - min(cx, cy) * 0.3f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                var dx = e.x - cx
                var dy = e.y - cy
                val d = hypot(dx, dy)
                if (d > maxR) { dx = dx / d * maxR; dy = dy / d * maxR }
                knobX = dx; knobY = dy
                onMove?.invoke(dx / maxR, dy / maxR)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                knobX = 0f; knobY = 0f
                onMove?.invoke(0f, 0f)
            }
        }
        invalidate()
        return true
    }
}
