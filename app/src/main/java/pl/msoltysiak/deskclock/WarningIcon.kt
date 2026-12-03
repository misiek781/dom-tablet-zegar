package pl.msoltysiak.deskclock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.ceil
import kotlin.math.max

/** Programowo rysowany znak ostrzegawczy, działający także bez obsługi emoji w Androidzie 4.4. */
object WarningTriangle {
    private const val REFERENCE_GLYPHS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val path = Path()

    /** Wysokość faktycznie rysowanych wielkich liter i cyfr, bez luzu ascent/descent. */
    fun textHeight(paint: Paint): Float {
        val bounds = Rect()
        paint.getTextBounds(REFERENCE_GLYPHS, 0, REFERENCE_GLYPHS.length, bounds)
        return max(1f, bounds.height().toFloat())
    }

    fun draw(canvas: Canvas, bounds: RectF, color: Int) {
        if (bounds.width() <= 0f || bounds.height() <= 0f) return
        fillPaint.color = color
        path.reset()
        path.moveTo(bounds.centerX(), bounds.top)
        path.lineTo(bounds.right, bounds.bottom)
        path.lineTo(bounds.left, bounds.bottom)
        path.close()
        canvas.drawPath(path, fillPaint)

        markPaint.textSize = bounds.height() * 0.68f
        val fm = markPaint.fontMetrics
        val baseline = bounds.centerY() - (fm.ascent + fm.descent) / 2f + bounds.height() * 0.08f
        canvas.drawText("!", bounds.centerX(), baseline, markPaint)
    }
}

/** Widok tej samej ikony używany w tytule okna szczegółów ostrzeżenia. */
class WarningTriangleView(context: Context) : View(context) {
    var warningColor: Int = 0xFFFFD54F.toInt()
        set(value) { field = value; invalidate() }

    private val referencePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 20f * resources.displayMetrics.scaledDensity
        typeface = Typeface.DEFAULT_BOLD
    }
    private var iconSize = WarningTriangle.textHeight(referencePaint)

    /** Dopasowuje ikonę do rzeczywistej wysokości znaków tekstu tytułu. */
    fun matchText(paint: Paint) {
        referencePaint.textSize = paint.textSize
        referencePaint.typeface = paint.typeface
        iconSize = WarningTriangle.textHeight(referencePaint)
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wanted = max(1, ceil(iconSize.toDouble()).toInt())
        val width = resolveSize(wanted, widthMeasureSpec)
        val height = resolveSize(wanted, heightMeasureSpec)
        setMeasuredDimension(width, height)
    }

    /** LinearLayout wyrównuje tę wartość z linią bazową TextView. */
    override fun getBaseline(): Int = measuredHeight

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val base = baseline.toFloat().coerceAtMost(height.toFloat())
        val size = minOf(iconSize, width.toFloat(), base)
        WarningTriangle.draw(canvas, RectF(0f, base - size, size, base), warningColor)
    }
}
