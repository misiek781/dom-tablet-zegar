@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class PanoramaHour(val time: String, val kind: WeatherKind, val isDay: Boolean, val temp: String, val rain: String)

class PanoramaWeather(
    val kind: WeatherKind,
    val isDay: Boolean,
    val temp: String,
    val description: String,
    val hours: List<PanoramaHour>
)

/** Przycisk paska sekcji. */
class PanoramaSection(val icon: Drawable, val label: String, val action: () -> Unit)

/**
 * Styl „Panorama”: zegar i data po lewej, pogoda po prawej, pasek radia i pasek sekcji na dole.
 * Wymiary są podane dla ekranu 1340×800: położenie skaluje się osobno w poziomie i w pionie,
 * a pismo i ikony według mniejszej ze skal.
 */
class PanoramaView(context: Context) : ViewGroup(context) {
    var time = ""
    var ampm = ""
    var date = ""
    var location = ""
    var weather: PanoramaWeather? = null
    var iconAnimated = true
    /** Siła przyciemnienia u góry ekranu. */
    var scrim = 0.34f
        set(value) {
            if (field != value) { field = value; scrimShader = null; invalidate() }
        }

    var onRadioText: () -> Unit = {}
    var onRadioButton: () -> Unit = {}

    private var sx = 1f
    private var sy = 1f
    private var s = 0f
    private var shiftX = 0f
    private var shiftY = 0f

    private val display = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = PanoramaFonts.light(context) }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = PanoramaFonts.text(context) }
    private val line = Paint().apply { color = 0x52FFFFFF }
    private val scrimPaint = Paint(Paint.DITHER_FLAG)
    private var scrimShader: Shader? = null
    private val pin = context.resources.getDrawable(R.drawable.ic_panorama_pin)
    private val box = RectF()
    private val mainIcon = MeteoconsIcons(this)
    private val hourIcons = List(HOURS) { MeteoconsIcons(this, small = true) }
    private val nextIconFrame = Runnable { invalidate() }

    private val radioIcon = ImageView(context).apply {
        setImageDrawable(context.resources.getDrawable(R.drawable.ic_panorama_wave))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val radioText = TextView(context).apply {
        typeface = PanoramaFonts.text(context)
        setTextColor(WHITE)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
        background = pressed()
        setOnClickListener { onRadioText() }
    }
    private val radioButton = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener { onRadioButton() }
    }
    private val radioFrame = GradientDrawable().apply { setColor(0x8C050E20.toInt()) }
    private val radioBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = radioFrame
        addView(radioIcon)
        addView(radioText)
        addView(radioButton)
    }
    private val sectionRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

    init {
        setWillNotDraw(false)
        addView(radioBar)
        addView(sectionRow)
        setRadio(context.getString(R.string.panorama_radio), false)
    }

    fun setRadio(label: String, playing: Boolean) {
        if (radioText.text.toString() != label) radioText.text = label
        radioButton.setImageDrawable(resources.getDrawable(if (playing) R.drawable.ic_panorama_pause else R.drawable.ic_panorama_play))
        radioButton.contentDescription = context.getString(if (playing) R.string.panorama_pause else R.string.panorama_play)
    }

    fun setSections(sections: List<PanoramaSection>) {
        sectionRow.removeAllViews()
        for (section in sections) {
            sectionRow.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = pressed()
                contentDescription = section.label
                isClickable = true
                isFocusable = true
                setOnClickListener { section.action() }
                addView(ImageView(context).apply { setImageDrawable(section.icon) })
                addView(TextView(context).apply {
                    text = section.label
                    typeface = PanoramaFonts.text(context)
                    setTextColor(0xE6FFFFFF.toInt())
                    setSingleLine()
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                })
            }, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        s = 0f // wymusza ponowne nadanie rozmiarów
        requestLayout()
    }

    /** Ochrona przed wypalaniem: przesuwa treść, a tła i przyciemnienie zostają na miejscu. */
    fun setShift(x: Float, y: Float) {
        shiftX = x
        shiftY = y
        radioBar.translationX = x
        radioBar.translationY = y
        sectionRow.translationX = x
        invalidate()
    }

    /** Lewa część bloku informacji, czyli cyfry i data. */
    fun isClock(x: Float, y: Float) = x < width * SPLIT && y in BLOCK_TOP * sy..(BLOCK_TOP + BLOCK_HEIGHT) * sy

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = MeasureSpec.getSize(heightSpec)
        setMeasuredDimension(w, h)
        if (w == 0 || h == 0) return
        sx = w / DESIGN_W
        sy = h / DESIGN_H
        val scale = min(sx, sy)
        if (scale != s) { s = scale; applyScale() }
        radioBar.measure(exactly(700 * s), exactly(RADIO_HEIGHT * s))
        sectionRow.measure(exactly(w.toFloat()), exactly(sectionHeight()))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        val left = (w - radioBar.measuredWidth) / 2
        val top = (630 * sy).toInt()
        radioBar.layout(left, top, left + radioBar.measuredWidth, top + radioBar.measuredHeight)
        sectionRow.layout(0, h - sectionRow.measuredHeight, w, h)
        scrimShader = null
    }

    private fun exactly(size: Float) = MeasureSpec.makeMeasureSpec(size.roundToInt(), MeasureSpec.EXACTLY)

    private fun sectionHeight() = 84 * sy

    private fun applyScale() {
        radioFrame.cornerRadius = RADIO_HEIGHT * s / 2f
        radioFrame.setStroke(max(1, s.roundToInt()), 0x24FFFFFF)
        val icon = px(28)
        radioIcon.layoutParams = LinearLayout.LayoutParams(icon, icon).apply { leftMargin = px(22) }
        radioText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20 * s)
        radioText.layoutParams = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
            leftMargin = px(14); rightMargin = px(12)
        }
        val button = px(46)
        radioButton.layoutParams = LinearLayout.LayoutParams(button, button).apply { rightMargin = px(7) }
        radioButton.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), circle(0x66FFFFFF))
            addState(intArrayOf(), circle(0x2EFFFFFF))
        }
        for (i in 0 until sectionRow.childCount) {
            val item = sectionRow.getChildAt(i) as LinearLayout
            item.getChildAt(0).layoutParams = LinearLayout.LayoutParams(px(26), px(26))
            (item.getChildAt(1) as TextView).setTextSize(TypedValue.COMPLEX_UNIT_PX, 15 * s)
            item.getChildAt(1).layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                .apply { topMargin = px(7); leftMargin = px(4); rightMargin = px(4) }
        }
    }

    private fun px(value: Int) = (value * s).roundToInt()

    private fun circle(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    private fun pressed() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(0x33FFFFFF))
        addState(intArrayOf(), ColorDrawable(0))
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(nextIconFrame)
        super.onDetachedFromWindow()
    }

    // ================================================================ rysowanie
    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || s <= 0f) return
        drawScrim(c, w, h)
        line.color = 0xC7040B1A.toInt()
        c.drawRect(0f, h - sectionRow.height, w, h, line)

        c.save()
        c.translate(shiftX, shiftY)
        val centre = (BLOCK_TOP + BLOCK_HEIGHT / 2f) * sy
        drawClock(c, w * SPLIT / 2f, centre, w * SPLIT)
        line.color = 0x52FFFFFF
        val lineWidth = max(1f, s)
        c.drawRect(w * SPLIT - lineWidth / 2f, centre - 125 * sy, w * SPLIT + lineWidth / 2f, centre + 125 * sy, line)
        drawWeather(c, w * (1f + SPLIT) / 2f, centre, w * (1f - SPLIT))
        c.restore()
    }

    private fun drawScrim(c: Canvas, w: Float, h: Float) {
        val shader = scrimShader ?: LinearGradient(0f, 0f, 0f, h,
            intArrayOf(scrimColor(scrim), scrimColor(0f), scrimColor(0.35f)), floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP
        ).also { scrimShader = it }
        scrimPaint.shader = shader
        c.drawRect(0f, 0f, w, h, scrimPaint)
    }

    private fun scrimColor(alpha: Float) = ((alpha * 255).roundToInt() shl 24) or 0x040C1C

    /** Cyfry i data jako jedna grupa wyśrodkowana w pionie. */
    private fun drawClock(c: Canvas, cx: Float, cy: Float, width: Float) {
        style(display, 200f, WHITE)
        val limit = width * 0.92f
        val measured = display.measureText(time)
        if (measured > limit) display.textSize *= limit / measured
        val capHeight = display.textSize * CAP
        val gap = 52 * s
        val dateCap = 30 * s * CAP
        val top = cy - (capHeight + gap + dateCap) / 2f
        c.drawText(time, cx, top + capHeight, display)
        if (ampm.isNotEmpty()) {
            style(text, 30f, SOFT, Paint.Align.LEFT)
            c.drawText(ampm, cx + display.measureText(time) / 2f + 12 * s, top + capHeight, text)
        }
        style(text, 30f, WHITE)
        c.drawText(fit(date, text, limit), cx, top + capHeight + gap + dateCap, text)
    }

    private fun drawWeather(c: Canvas, cx: Float, cy: Float, width: Float) {
        val limit = width * 0.88f
        val data = weather
        val hours = data?.hours.orEmpty()
        // Wysokości wierszy: miejscowość, ikona z temperaturą, opis, godziny i odstępy między nimi.
        val total = 24f + 14f + 132f + 12f + 20f + if (hours.isEmpty()) 0f else 30f + HOURS_HEIGHT
        var y = cy - total * s / 2f

        style(text, 24f, WHITE)
        val pinSize = 24 * s
        val name = fit(location, text, limit - pinSize)
        val nameWidth = text.measureText(name)
        val left = cx - (pinSize + 8 * s + nameWidth) / 2f
        pin.setBounds(left.roundToInt(), y.roundToInt(), (left + pinSize).roundToInt(), (y + pinSize).roundToInt())
        pin.draw(c)
        text.textAlign = Paint.Align.LEFT
        c.drawText(name, left + pinSize + 8 * s, y + 12 * s + 24 * s * CAP / 2f, text)
        y += 38 * s

        if (data == null) {
            style(text, 19f, SOFT)
            c.drawText(fit(context.getString(R.string.panorama_no_weather), text, limit), cx, y + 76 * s, text)
            return
        }

        style(display, 112f, WHITE, Paint.Align.LEFT)
        val iconSize = 176 * s
        val tempWidth = display.measureText(data.temp)
        val rowLeft = cx - (iconSize + 4 * s + tempWidth) / 2f
        val rowCentre = y + 66 * s
        box.set(rowLeft, rowCentre - iconSize / 2f, rowLeft + iconSize, rowCentre + iconSize / 2f)
        removeCallbacks(nextIconFrame)
        if (mainIcon.draw(c, data.kind, data.isDay, box, 255, 0f, iconAnimated)) {
            postDelayed(nextIconFrame, MeteoconsIcons.FRAME_MS)
        }
        c.drawText(data.temp, rowLeft + iconSize + 4 * s, rowCentre + 112 * s * CAP / 2f, display)
        y += 144 * s

        style(text, 19f, WHITE)
        c.drawText(fit(data.description, text, limit), cx, y + 17 * s, text)
        y += 50 * s

        val column = limit / HOURS
        hours.take(HOURS).forEachIndexed { i, hour ->
            val x = cx + (i - (HOURS - 1) / 2f) * column
            style(text, 17f, SOFT)
            c.drawText(hour.time, x, y + 14 * s, text)
            val size = 68 * s
            box.set(x - size / 2f, y + 10 * s, x + size / 2f, y + 10 * s + size)
            hourIcons[i].draw(c, hour.kind, hour.isDay, box, 255, 0f, false)
            style(text, 20f, WHITE)
            c.drawText(hour.temp, x, y + 88 * s, text)
            style(text, 15f, RAIN)
            c.drawText(hour.rain, x, y + 111 * s, text)
        }
    }

    private fun style(paint: TextPaint, size: Float, color: Int, align: Paint.Align = Paint.Align.CENTER) {
        paint.textSize = size * s
        paint.color = color
        paint.textAlign = align
        paint.setShadowLayer(18 * s, 0f, 2 * s, 0x40000000)
    }

    private fun fit(value: String, paint: TextPaint, width: Float) =
        TextUtils.ellipsize(value, paint, width, TextUtils.TruncateAt.END).toString()

    companion object {
        const val HOURS = 4
        private const val DESIGN_W = 1340f
        private const val DESIGN_H = 800f
        private const val SPLIT = 0.56f
        private const val BLOCK_TOP = 96f
        private const val BLOCK_HEIGHT = 380f
        private const val RADIO_HEIGHT = 60f
        private const val HOURS_HEIGHT = 112f
        /** Wysokość wielkich liter i cyfr względem rozmiaru pisma; w obu czcionkach około 0,7. */
        private const val CAP = 0.7f
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val SOFT = 0xD9FFFFFF.toInt()
        private const val RAIN = 0xFFBFDDFF.toInt()
    }
}
