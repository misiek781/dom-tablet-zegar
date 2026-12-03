package pl.msoltysiak.deskclock

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Lekka, wektorowa ikona radia. Nie zawiera logotypów rozgłośni. */
object RadioIcon {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val notePath = Path()

    /** Zwraca true, gdy trzeba zamówić następną klatkę animacji. */
    fun draw(canvas: Canvas, bounds: RectF, item: LayoutItem, color: Int, playing: Boolean): Boolean {
        val side = min(bounds.width(), bounds.height()) * 0.90f
        if (side < 2f) return false
        val left = when (item.horizontalAlign) {
            HorizontalAlignment.LEFT -> bounds.left
            HorizontalAlignment.RIGHT -> bounds.right - side
            else -> bounds.centerX() - side / 2f
        }
        val top = when (item.verticalAlign) {
            VerticalAlignment.TOP -> bounds.top
            VerticalAlignment.BOTTOM -> bounds.bottom - side
            else -> bounds.centerY() - side / 2f
        }
        val circle = RectF(left, top, left + side, top + side)
        val cx = circle.centerX()
        val cy = circle.centerY()
        val radius = side / 2f

        fill.color = 0xB8182233.toInt()
        canvas.drawCircle(cx, cy, radius, fill)
        stroke.color = color
        stroke.alpha = 235
        stroke.strokeWidth = max(1.5f, side * 0.045f)
        canvas.drawCircle(cx, cy, radius - stroke.strokeWidth / 2f, stroke)

        if (playing) drawEqualizer(canvas, circle, color) else drawNote(canvas, circle, color)
        stroke.alpha = 255
        return playing
    }

    private fun drawNote(canvas: Canvas, r: RectF, color: Int) {
        val s = r.width()
        val stemX = r.left + s * 0.61f
        val stemTop = r.top + s * 0.25f
        val stemBottom = r.top + s * 0.63f
        stroke.color = color
        stroke.strokeWidth = max(2f, s * 0.075f)
        stroke.strokeCap = Paint.Cap.ROUND
        notePath.reset()
        notePath.moveTo(stemX, stemBottom)
        notePath.lineTo(stemX, stemTop)
        notePath.lineTo(r.left + s * 0.76f, r.top + s * 0.31f)
        canvas.drawPath(notePath, stroke)
        fill.color = color
        canvas.drawOval(
            RectF(r.left + s * 0.30f, r.top + s * 0.57f, r.left + s * 0.61f, r.top + s * 0.79f),
            fill
        )
    }

    private fun drawEqualizer(canvas: Canvas, r: RectF, color: Int) {
        val s = r.width()
        val phase = SystemClock.uptimeMillis() / 170.0
        val centers = floatArrayOf(0.35f, 0.50f, 0.65f)
        fill.color = color
        centers.forEachIndexed { index, fraction ->
            val wave = (sin(phase + index * 1.8) + 1.0) / 2.0
            val height = s * (0.22f + 0.34f * wave.toFloat())
            val width = s * 0.095f
            val left = r.left + s * fraction - width / 2f
            val top = r.centerY() - height / 2f
            val bar = RectF(left, top, left + width, top + height)
            canvas.drawRoundRect(bar, width * 0.45f, width * 0.45f, fill)
        }
    }
}
