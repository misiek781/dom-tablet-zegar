package pl.msoltysiak.deskclock

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.sin

/** Ikony pogody rysowane wektorowo – ostre w każdej rozdzielczości, bez plików graficznych. */
object WeatherIcons {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private val rect = RectF()
    private val layerRect = RectF()
    private val monoPaint = Paint()

    /** Płaska ikona w jednym kolorze (prognoza). */
    @Suppress("DEPRECATION")
    fun drawMono(c: Canvas, kind: WeatherKind, cx: Float, cy: Float, s: Float, color: Int) {
        if (s <= 2f) return
        monoPaint.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        monoPaint.alpha = (color ushr 24) and 0xFF
        layerRect.set(cx - s * 0.6f, cy - s * 0.6f, cx + s * 0.6f, cy + s * 0.6f)
        val save = c.saveLayer(layerRect, monoPaint, Canvas.ALL_SAVE_FLAG)
        draw(c, kind, true, cx, cy, s, 255)
        c.restoreToCount(save)
    }

    /** cx, cy – środek; s – bok kwadratu ikony; alpha 0..255 */
    @Suppress("DEPRECATION")
    fun draw(c: Canvas, kind: WeatherKind, isDay: Boolean, cx: Float, cy: Float, s: Float, alpha: Int) {
        if (s <= 2f) return
        val save = c.saveLayerAlpha(cx - s * 0.6f, cy - s * 0.6f, cx + s * 0.6f, cy + s * 0.6f, alpha, Canvas.ALL_SAVE_FLAG)
        when (kind) {
            WeatherKind.CLEAR -> if (isDay) sun(c, cx, cy, s) else moon(c, cx, cy, s)
            WeatherKind.PARTLY -> {
                if (isDay) sun(c, cx - s * 0.16f, cy - s * 0.14f, s * 0.72f)
                else moon(c, cx - s * 0.16f, cy - s * 0.14f, s * 0.72f)
                cloud(c, cx + s * 0.06f, cy + s * 0.08f, s * 0.86f, false)
            }
            WeatherKind.CLOUDY -> {
                cloud(c, cx + s * 0.14f, cy - s * 0.12f, s * 0.7f, true)
                cloud(c, cx - s * 0.04f, cy + s * 0.06f, s, false)
            }
            WeatherKind.FOG -> {
                cloud(c, cx, cy - s * 0.12f, s * 0.85f, false)
                stroke.color = 0xFFDDE3EA.toInt()
                stroke.strokeWidth = s * 0.045f
                for (i in 0..2) {
                    val y = cy + s * (0.2f + i * 0.1f)
                    val off = if (i % 2 == 0) 0f else s * 0.08f
                    c.drawLine(cx - s * 0.36f + off, y, cx + s * 0.36f + off, y, stroke)
                }
            }
            WeatherKind.DRIZZLE -> {
                cloud(c, cx, cy - s * 0.1f, s, false)
                stroke.color = 0xFF9CC8FF.toInt()
                stroke.strokeWidth = s * 0.04f
                for (i in 0..2) {
                    val x = cx - s * 0.2f + i * s * 0.2f
                    c.drawLine(x, cy + s * 0.22f, x - s * 0.02f, cy + s * 0.3f, stroke)
                }
            }
            WeatherKind.RAIN -> {
                cloud(c, cx, cy - s * 0.12f, s, false)
                stroke.color = 0xFF8CBEFF.toInt()
                stroke.strokeWidth = s * 0.045f
                for (i in 0..3) {
                    val x = cx - s * 0.24f + i * s * 0.16f
                    c.drawLine(x, cy + s * 0.2f, x - s * 0.07f, cy + s * 0.4f, stroke)
                }
            }
            WeatherKind.SLEET -> {
                cloud(c, cx, cy - s * 0.12f, s, false)
                for (i in 0..3) {
                    val x = cx - s * 0.24f + i * s * 0.16f
                    if (i % 2 == 0) {
                        stroke.color = 0xFF8CBEFF.toInt()
                        stroke.strokeWidth = s * 0.045f
                        c.drawLine(x, cy + s * 0.2f, x - s * 0.06f, cy + s * 0.36f, stroke)
                    } else {
                        stroke.color = 0xFFFFFFFF.toInt()
                        stroke.strokeWidth = s * 0.03f
                        flake(c, x - s * 0.03f, cy + s * 0.3f, s * 0.065f)
                    }
                }
            }
            WeatherKind.SNOW -> {
                cloud(c, cx, cy - s * 0.12f, s, false)
                stroke.color = 0xFFFFFFFF.toInt()
                stroke.strokeWidth = s * 0.03f
                for (i in 0..2) flake(c, cx - s * 0.22f + i * s * 0.22f, cy + s * (0.28f + (i % 2) * 0.08f), s * 0.07f)
            }
            WeatherKind.STORM -> {
                cloud(c, cx, cy - s * 0.12f, s, true)
                path.reset()
                path.moveTo(cx + s * 0.02f, cy + s * 0.08f)
                path.lineTo(cx - s * 0.12f, cy + s * 0.3f)
                path.lineTo(cx - s * 0.01f, cy + s * 0.3f)
                path.lineTo(cx - s * 0.08f, cy + s * 0.48f)
                path.lineTo(cx + s * 0.13f, cy + s * 0.22f)
                path.lineTo(cx + s * 0.02f, cy + s * 0.22f)
                path.lineTo(cx + s * 0.1f, cy + s * 0.08f)
                path.close()
                fill.shader = null
                fill.color = 0xFFFFD54A.toInt()
                c.drawPath(path, fill)
            }
        }
        c.restoreToCount(save)
    }

    private fun sun(c: Canvas, cx: Float, cy: Float, s: Float) {
        val r = s * 0.2f
        fill.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.3f, r * 1.4f,
            0xFFFFF1A6.toInt(), 0xFFFFB81F.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, fill)
        fill.shader = null
        stroke.color = 0xFFFFD45A.toInt()
        stroke.strokeWidth = s * 0.035f
        for (i in 0 until 10) {
            val a = Math.toRadians(i * 36.0).toFloat()
            c.drawLine(cx + cos(a) * s * 0.28f, cy + sin(a) * s * 0.28f,
                cx + cos(a) * s * 0.4f, cy + sin(a) * s * 0.4f, stroke)
        }
    }

    private fun moon(c: Canvas, cx: Float, cy: Float, s: Float) {
        val outer = Path().apply { addCircle(cx, cy, s * 0.24f, Path.Direction.CW) }
        val inner = Path().apply { addCircle(cx + s * 0.13f, cy - s * 0.09f, s * 0.2f, Path.Direction.CW) }
        outer.op(inner, Path.Op.DIFFERENCE)
        fill.shader = null
        fill.color = 0xFFE9ECF7.toInt()
        c.drawPath(outer, fill)
    }

    private fun cloud(c: Canvas, cx: Float, cy: Float, s: Float, dark: Boolean) {
        path.reset()
        path.addCircle(cx - s * 0.2f, cy + s * 0.04f, s * 0.17f, Path.Direction.CW)
        path.addCircle(cx + s * 0.02f, cy - s * 0.07f, s * 0.24f, Path.Direction.CW)
        path.addCircle(cx + s * 0.24f, cy + s * 0.05f, s * 0.16f, Path.Direction.CW)
        rect.set(cx - s * 0.38f, cy + s * 0.0f, cx + s * 0.4f, cy + s * 0.21f)
        path.addRoundRect(rect, s * 0.1f, s * 0.1f, Path.Direction.CW)
        path.fillType = Path.FillType.WINDING
        val top = if (dark) 0xFFB9C0CC.toInt() else 0xFFFFFFFF.toInt()
        val bottom = if (dark) 0xFF6E7787.toInt() else 0xFFBFC9D6.toInt()
        fill.shader = LinearGradient(0f, cy - s * 0.3f, 0f, cy + s * 0.22f, top, bottom, Shader.TileMode.CLAMP)
        c.drawPath(path, fill)
        fill.shader = null
    }

    private fun flake(c: Canvas, x: Float, y: Float, r: Float) {
        for (i in 0 until 3) {
            val a = Math.toRadians(i * 60.0).toFloat()
            c.drawLine(x - cos(a) * r, y - sin(a) * r, x + cos(a) * r, y + sin(a) * r, stroke)
        }
    }
}
