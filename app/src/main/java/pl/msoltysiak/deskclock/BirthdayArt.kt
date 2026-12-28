@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Rysowanie urodzin na płótnie: pigułka pod datą w Panoramie, wiersz w Ramce i ikona tortu.
 * Rozmiary podaje wywołujący w pikselach projektu razy skala [s].
 */
class BirthdayArt(context: Context) {
    private val cake: Drawable = context.resources.getDrawable(R.drawable.ic_birthday_cake).mutate()
    private val regular = PanoramaFonts.text(context)
    private val bold = Typeface.create(regular, Typeface.BOLD)
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = BORDER }

    fun drawCake(c: Canvas, left: Float, centreY: Float, size: Float, color: Int) {
        cake.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        cake.setBounds(left.roundToInt(), (centreY - size / 2f).roundToInt(),
            (left + size).roundToInt(), (centreY + size / 2f).roundToInt())
        cake.draw(c)
    }

    /**
     * Pigułka wyśrodkowana w [cx], górna krawędź w [top]: wysokość 46, odstęp 0 20, zaokrąglenie 23,
     * tekst 20. Zwraca jej obrys w [out] (do rozpoznania dotknięcia).
     */
    fun drawPill(c: Canvas, badge: BirthdayBadge, cx: Float, top: Float, maxWidth: Float, s: Float, out: RectF) {
        val height = PILL_H * s
        val icon = 24 * s
        val gap = 10 * s
        val pad = 20 * s
        setText(20f * s, badge.today)
        val text = TextUtils.ellipsize(badge.full, paint, max(1f, maxWidth - 2 * pad - icon - gap), TextUtils.TruncateAt.END).toString()
        val width = 2 * pad + icon + gap + paint.measureText(text)
        out.set(cx - width / 2f, top, cx + width / 2f, top + height)
        fill.color = if (badge.today) TODAY_FILL else FILL
        c.drawRoundRect(out, height / 2f, height / 2f, fill)
        stroke.strokeWidth = max(1f, s)
        c.drawRoundRect(out, height / 2f, height / 2f, stroke)
        val colour = if (badge.today) TODAY_TEXT else WHITE
        drawCake(c, out.left + pad, out.centerY(), icon, colour)
        paint.color = colour
        paint.textAlign = Paint.Align.LEFT
        c.drawText(text, out.left + pad + icon + gap, out.centerY() + 20f * s * CAP / 2f, paint)
    }

    /** Szerokość wiersza Ramki (ikona + tekst 17) bez przycinania. */
    fun rowWidth(badge: BirthdayBadge, s: Float): Float {
        setText(17f * s, badge.today)
        return 20 * s + 8 * s + paint.measureText(badge.full)
    }

    /** Wiersz 17 px w Ramce: [left] – lewa krawędź ikony, [baseline] – linia pisma. */
    fun drawRow(c: Canvas, badge: BirthdayBadge, left: Float, baseline: Float, maxWidth: Float, s: Float, soft: Int) {
        val icon = 20 * s
        setText(17f * s, badge.today)
        val text = TextUtils.ellipsize(badge.full, paint, max(1f, maxWidth - icon - 8 * s), TextUtils.TruncateAt.END).toString()
        val colour = if (badge.today) TODAY_TEXT else soft
        drawCake(c, left, baseline - 17f * s * CAP / 2f, icon, colour)
        paint.color = colour
        paint.textAlign = Paint.Align.LEFT
        c.drawText(text, left + icon + 8 * s, baseline, paint)
    }

    private fun setText(size: Float, today: Boolean) {
        paint.typeface = if (today) bold else regular
        paint.isFakeBoldText = today && (bold.style and Typeface.BOLD) == 0
        paint.textSize = size
        paint.setShadowLayer(14f * size / 20f, 0f, 2f * size / 20f, 0x40000000)
    }

    companion object {
        const val PILL_H = 46f
        private const val CAP = 0.7f
        private const val WHITE = 0xFFFFFFFF.toInt()
        /** rgba(5,14,32,0.55) */
        private const val FILL = 0x8C050E20.toInt()
        /** rgba(143,224,210,0.22) */
        private const val TODAY_FILL = 0x388FE0D2
        const val TODAY_TEXT = 0xFFE9FFFA.toInt()
        /** Biała 14%. */
        private const val BORDER = 0x24FFFFFF
    }
}

/**
 * Tort z krótkim tekstem w nagłówku sekcji Dom i Pogoda. Gdy tekst się nie mieści w danym miejscu,
 * zostaje sama ikona (pełny tekst jest wtedy opisem dla czytnika ekranu).
 */
class BirthdayChip(context: Context) : View(context) {
    private val art = BirthdayArt(context)
    private var badge: BirthdayBadge? = null
    private var s = 1f
    private var compact = false

    init {
        isClickable = true
        isFocusable = true
        visibility = GONE
    }

    fun set(value: BirthdayBadge?) {
        val changed = value?.short != badge?.short || value?.today != badge?.today
        badge = value
        visibility = if (value == null) GONE else VISIBLE
        contentDescription = value?.full
        if (changed) { requestLayout(); invalidate() }
    }

    fun setScale(scale: Float) {
        if (scale != s) { s = scale; requestLayout() }
    }

    val showsText get() = !compact && badge != null

    private fun textSize() = 17f * s

    private val bold = Typeface.create(PanoramaFonts.text(context), Typeface.BOLD)

    private fun typeface(b: BirthdayBadge) = if (b.today) bold else PanoramaFonts.text(context)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val b = badge
        val h = MeasureSpec.getSize(heightMeasureSpec)
        if (b == null) { setMeasuredDimension(0, h); return }
        art.paint.textSize = textSize()
        art.paint.typeface = typeface(b)
        val iconOnly = (48 * s).roundToInt()
        val full = (16 * s + 22 * s + 8 * s + art.paint.measureText(b.short) + 16 * s).roundToInt()
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val room = if (mode == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else MeasureSpec.getSize(widthMeasureSpec)
        compact = full > room
        setMeasuredDimension(if (compact) minOf(iconOnly, room) else full, h)
    }

    override fun onDraw(c: Canvas) {
        val b = badge ?: return
        val colour = if (b.today) BirthdayArt.TODAY_TEXT else 0xFFFFFFFF.toInt()
        if (isPressed) {
            art.paint.color = 0x33FFFFFF
            c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 12 * s, 12 * s, art.paint)
        }
        val icon = 22 * s
        val cy = height / 2f
        if (compact) {
            art.drawCake(c, (width - icon) / 2f, cy, icon, colour)
            return
        }
        art.drawCake(c, 16 * s, cy, icon, colour)
        art.paint.textSize = textSize()
        art.paint.typeface = typeface(b)
        art.paint.color = colour
        art.paint.textAlign = Paint.Align.LEFT
        art.paint.clearShadowLayer()
        c.drawText(b.short, 16 * s + icon + 8 * s, cy + textSize() * 0.7f / 2f, art.paint)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }
}
