@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Dzień karty „Kolejne dni”: nazwa, data, prognoza i tekst opadu (pusty = bez opadu). */
class WeatherSectionDay(val name: String, val date: String, val forecast: DayForecast, val precipitation: String)

/**
 * Sekcja „Pogoda” stylu Panorama: nagłówek z miejscowością, małym zegarem i godziną aktualizacji,
 * karta „Teraz”, przewijany pasek 24 godzin, pasek ostrzeżenia IMGW i karta pięciu dni.
 * Styl jak w sekcji Dom; wymiary podane dla obszaru 1340×716 nad stałym paskiem sekcji
 * (położenie skaluje się osobno w poziomie i w pionie, pismo według mniejszej skali).
 * Metody wywoływać w wątku UI.
 */
class WeatherSectionView(context: Context) : ViewGroup(context) {
    var time = ""
    var ampm = ""
    /** Urodziny z kontaktów: tort z krótkim tekstem obok zegara w nagłówku. */
    var birthday: BirthdayBadge? = null
        set(value) { field = value; birthdayChip.set(value) }
    /** Dotknięcie tortu w nagłówku: lista nadchodzących urodzin. */
    var onBirthdays: () -> Unit = {}
    var location = ""
        set(value) { field = value; locationText.text = value }
    /** Format godzin w pasku prognozy (24- albo 12-godzinny, jak w Panoramie). */
    var hourFormat = SimpleDateFormat("H:mm", Locale.getDefault())
    var iconAnimated = true

    var onExit: () -> Unit = {}
    var onOpenSettings: () -> Unit = {}
    var onWarning: () -> Unit = {}
    /** Każde dotknięcie ekranu (np. żeby ukryć paski systemowe). */
    var onTouched: () -> Unit = {}

    private val prefs = Prefs(context)
    private val main = Handler(Looper.getMainLooper())
    private var sx = 1f
    private var sy = 1f
    private var s = 0f
    private var active = false
    private var data: WeatherData? = null
    private var now = 0L
    private val autoReturn = Runnable { if (active) onExit() }

    // ------------------------------------------------------------ tło
    private val bgPaint = Paint(Paint.DITHER_FLAG)
    private val mountainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MOUNTAINS }
    private val mountains = Path()

    // ------------------------------------------------------------ nagłówek
    private val titleIcon = ImageView(context).apply {
        setImageDrawable(context.resources.getDrawable(R.drawable.ic_panorama_weather).mutate())
        setColorFilter(ACCENT, PorterDuff.Mode.SRC_IN)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val title = label(30f, WHITE, bold = true).apply { text = context.getString(R.string.panorama_weather) }
    private val pin = ImageView(context).apply {
        setImageDrawable(context.resources.getDrawable(R.drawable.ic_panorama_pin).mutate())
        alpha = 0.85f
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val locationText = label(20f, WHITE).apply {
        alpha = 0.85f
        ellipsize = TextUtils.TruncateAt.END
    }
    private val titleRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(titleIcon)
        addView(title)
        addView(pin)
        addView(locationText)
    }
    val updatedText = label(15f, SOFT)
    private val separator = View(context).apply {
        setBackgroundColor(0x40FFFFFF)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val clockText = label(30f, WHITE, light = true).apply {
        gravity = Gravity.CENTER
        contentDescription = context.getString(R.string.frame_show_back_desc)
        isClickable = true
        isFocusable = true
        setOnClickListener { onExit() }
    }
    val settingsButton = ImageView(context).apply {
        setImageDrawable(context.resources.getDrawable(R.drawable.ic_weather_settings))
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.weather_settings)
        isClickable = true
        isFocusable = true
        setOnClickListener { onOpenSettings() }
    }
    val birthdayChip = BirthdayChip(context).apply { setOnClickListener { onBirthdays() } }
    private val infoRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(updatedText)
        addView(separator)
        addView(clockText)
        addView(settingsButton)
    }

    // ------------------------------------------------------------ treść
    val nowCard = NowCard(context)
    private val hoursTitle = label(16f, SOFT, bold = true).apply { text = context.getString(R.string.weather_hours) }
    val hoursStrip = HoursStrip(context)
    val hoursScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(hoursStrip, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }
    private val hoursFrame = card()
    private val hoursCard = FrameLayout(context).apply {
        background = hoursFrame
        addView(hoursTitle)
        addView(hoursScroll)
    }
    val daysCard = DaysCard(context)

    private val warningFrame = GradientDrawable()
    private val warningIcon = WarningTriangleView(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val warningText = label(17f, WHITE).apply { ellipsize = TextUtils.TruncateAt.END }
    val warningBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        visibility = View.GONE
        addView(warningIcon)
        addView(warningText)
        setOnClickListener { onWarning() }
    }
    private var warningColor = 0xFFFFD54F.toInt()

    private val emptyText = label(20f, SOFT).apply {
        text = context.getString(R.string.panorama_no_weather)
        gravity = Gravity.CENTER
        setSingleLine(false)
    }
    private val emptySettings = label(17f, WHITE).apply {
        text = context.getString(R.string.weather_settings)
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        setOnClickListener { onOpenSettings() }
    }
    val emptyPanel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(emptyText)
        addView(emptySettings)
    }

    private val content: List<View> get() = listOf(titleRow, infoRow, birthdayChip, nowCard, hoursCard, warningBar, daysCard, emptyPanel)

    init {
        setWillNotDraw(false)
        for (v in content) addView(v)
        showData()
    }

    // ================================================================ sterowanie
    fun start() {
        active = true
        nowCard.invalidate()
        scheduleAutoReturn()
    }

    fun pause() {
        active = false
        main.removeCallbacks(autoReturn)
        nowCard.stopAnimation()
    }

    fun release() = pause()

    /** Ochrona przed wypalaniem: przesuwa treść; tło zostaje. */
    fun setShift(x: Float, y: Float) {
        for (v in content) {
            v.translationX = x
            v.translationY = y
        }
    }

    fun refreshHeader() {
        val clock = if (ampm.isEmpty()) time else "$time $ampm"
        if (clockText.text.toString() != clock) clockText.text = clock
        val w = data
        if (w == null || w.fetchedAt <= 0L) {
            updatedText.visibility = View.GONE
            separator.visibility = View.GONE
        } else {
            updatedText.visibility = View.VISIBLE
            separator.visibility = View.VISIBLE
            updatedText.text = context.getString(R.string.weather_updated,
                SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(w.fetchedAt)))
            // Dane starsze niż dwa cykle pobierania: godzina aktualizacji na żółto, jak ostrzeżenie w zegarze.
            updatedText.setTextColor(if (now - w.fetchedAt > STALE_MS) STALE else SOFT)
        }
    }

    /** Nowe dane (albo null = brak danych). [now] = bieżący czas z [TimeSource]. */
    fun setWeather(value: WeatherData?, now: Long) {
        data = value
        this.now = now
        showData()
    }

    /** Ostrzeżenie do pokazania nad kartą dni; pusty tekst = brak aktywnych ostrzeżeń. */
    fun setWarning(text: String, color: Int) {
        warningColor = color
        warningText.text = text
        warningBar.contentDescription = if (text.isEmpty()) null else context.getString(R.string.weather_warning_desc, text)
        warningIcon.warningColor = color
        warningIcon.invalidate()
        updateWarningFrame()
        val visible = if (text.isNotEmpty() && data != null) View.VISIBLE else View.GONE
        if (warningBar.visibility != visible) {
            warningBar.visibility = visible
            requestLayout()
        }
    }

    private fun showData() {
        val w = data
        val has = w != null
        nowCard.visibility = if (has) View.VISIBLE else View.GONE
        hoursCard.visibility = if (has) View.VISIBLE else View.GONE
        daysCard.visibility = if (has) View.VISIBLE else View.GONE
        emptyPanel.visibility = if (has) View.GONE else View.VISIBLE
        if (!has) warningBar.visibility = View.GONE
        else if (warningText.text.isNotEmpty()) warningBar.visibility = View.VISIBLE
        if (w != null) {
            nowCard.bind(w)
            hoursStrip.bind(w.nextHours(now, HOURS))
            daysCard.bind(w)
        }
        refreshHeader()
        requestLayout()
        invalidate()
    }

    private fun scheduleAutoReturn() {
        main.removeCallbacks(autoReturn)
        val minutes = prefs.domAutoReturnMinutes
        if (active && minutes > 0) main.postDelayed(autoReturn, minutes * 60_000L)
    }

    // ================================================================ dotyk
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) scheduleAutoReturn()
        if (ev.actionMasked == MotionEvent.ACTION_UP) onTouched()
        return super.dispatchTouchEvent(ev)
    }

    /** Tło sekcji pochłania dotyk: przytrzymanie nie otwiera ustawień zegara jak w Panoramie. */
    override fun onTouchEvent(event: MotionEvent): Boolean = true

    // ================================================================ układ
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = MeasureSpec.getSize(heightSpec)
        setMeasuredDimension(w, h)
        if (w == 0 || h == 0) return
        sx = w / DESIGN_W
        sy = h / DESIGN_H
        val scale = min(sx, sy)
        if (scale != s) { s = scale; applyScale() }
        val side = x(SIDE)
        val inner = max(0, w - 2 * side)
        infoRow.measure(MeasureSpec.makeMeasureSpec(inner / 2, MeasureSpec.AT_MOST), exactly(48 * s))
        titleRow.measure(MeasureSpec.makeMeasureSpec(max(0, inner - infoRow.measuredWidth - px(24)), MeasureSpec.AT_MOST),
            exactly(48 * s))
        // Tort urodzin w miejscu, które zostaje między tytułem a godziną aktualizacji (bez tekstu, gdy brakuje miejsca).
        birthdayChip.setScale(s)
        birthdayChip.measure(MeasureSpec.makeMeasureSpec(max(0, inner - titleRow.measuredWidth - infoRow.measuredWidth - px(40)),
            MeasureSpec.AT_MOST), exactly(48 * s))
        val nowW = (inner * NOW_SHARE).roundToInt()
        val gap = x(GAP)
        val rowH = y(ROW1_HEIGHT)
        nowCard.measure(exactly(nowW), exactly(rowH))
        hoursCard.measure(exactly(max(0, inner - nowW - gap)), exactly(rowH))
        warningBar.measure(exactly(inner), exactly(y(WARNING_HEIGHT)))
        val daysTop = daysTop()
        daysCard.measure(exactly(inner), exactly(max(0, h - y(BOTTOM) - daysTop)))
        emptyPanel.measure(exactly(inner), exactly(max(0, h - y(ROW1_TOP) - y(BOTTOM))))
    }

    private fun daysTop(): Int {
        val below = y(ROW1_TOP) + y(ROW1_HEIGHT) + y(ROW_GAP)
        return if (warningBar.visibility == View.VISIBLE) below + y(WARNING_HEIGHT) + y(ROW_GAP) else below
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val side = x(SIDE)
        val headerTop = y(HEADER_TOP)
        titleRow.layout(side, headerTop, side + titleRow.measuredWidth, headerTop + titleRow.measuredHeight)
        infoRow.layout(w - side - infoRow.measuredWidth, headerTop, w - side, headerTop + infoRow.measuredHeight)
        val chipRight = w - side - infoRow.measuredWidth - px(8)
        birthdayChip.layout(chipRight - birthdayChip.measuredWidth, headerTop, chipRight, headerTop + birthdayChip.measuredHeight)
        val top = y(ROW1_TOP)
        nowCard.layout(side, top, side + nowCard.measuredWidth, top + nowCard.measuredHeight)
        val hoursLeft = side + nowCard.measuredWidth + x(GAP)
        hoursCard.layout(hoursLeft, top, hoursLeft + hoursCard.measuredWidth, top + hoursCard.measuredHeight)
        val warningTop = top + nowCard.measuredHeight + y(ROW_GAP)
        warningBar.layout(side, warningTop, side + warningBar.measuredWidth, warningTop + warningBar.measuredHeight)
        val daysTop = daysTop()
        daysCard.layout(side, daysTop, side + daysCard.measuredWidth, daysTop + daysCard.measuredHeight)
        emptyPanel.layout(side, top, side + emptyPanel.measuredWidth, top + emptyPanel.measuredHeight)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bgPaint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(BG_TOP, BG_MID, BG_BOTTOM),
            floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
        mountains.reset()
        val fx = w / DESIGN_W
        val fy = h / DESIGN_H
        mountains.moveTo(0f, h.toFloat())
        var i = 0
        while (i < MOUNTAIN_POINTS.size) {
            mountains.lineTo(MOUNTAIN_POINTS[i] * fx, MOUNTAIN_POINTS[i + 1] * fy)
            i += 2
        }
        mountains.lineTo(w.toFloat(), h.toFloat())
        mountains.close()
    }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        c.drawPath(mountains, mountainPaint)
    }

    private fun applyScale() {
        val icon = px(30)
        titleIcon.layoutParams = LinearLayout.LayoutParams(icon, icon)
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 30 * s)
        title.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = px(14) }
        pin.layoutParams = LinearLayout.LayoutParams(px(22), px(22)).apply { leftMargin = px(26) }
        locationText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20 * s)
        locationText.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = px(6) }
        updatedText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15 * s)
        separator.layoutParams = LinearLayout.LayoutParams(line(), px(28)).apply { leftMargin = px(16); rightMargin = px(6) }
        clockText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 30 * s)
        clockText.setPadding(px(10), 0, px(10), 0)
        clockText.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, px(48))
        clockText.background = pressedRound(12f)
        val gear = px(44)
        settingsButton.layoutParams = LinearLayout.LayoutParams(gear, gear).apply { leftMargin = px(10) }
        settingsButton.setPadding(px(10), px(10), px(10), px(10))
        settingsButton.background = circleStates()

        hoursFrame.cornerRadius = RADIUS * s
        hoursFrame.setStroke(line(), CARD_BORDER)
        hoursTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16 * s)
        hoursTitle.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
            .apply { leftMargin = px(CARD_PAD); rightMargin = px(CARD_PAD); topMargin = px(TITLE_TOP) }
        hoursScroll.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            .apply { leftMargin = px(10); rightMargin = px(10); topMargin = px(TITLE_AREA); bottomMargin = px(10) }

        warningFrame.cornerRadius = WARNING_HEIGHT * s / 2f
        updateWarningFrame()
        warningBar.setPadding(px(18), 0, px(18), 0)
        warningText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17 * s)
        warningIcon.matchText(warningText.paint)
        warningText.layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = px(12) }

        emptyText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20 * s)
        emptyText.setPadding(px(40), 0, px(40), 0)
        emptySettings.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17 * s)
        emptySettings.minWidth = px(44)
        emptySettings.setPadding(px(22), 0, px(22), 0)
        emptySettings.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), rounded(0x4DFFFFFF, 23f))
            addState(intArrayOf(), rounded(0x29FFFFFF, 23f))
        }
        emptySettings.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, px(46)).apply { topMargin = px(22) }

        nowCard.applyScale()
        hoursStrip.requestLayout()
        daysCard.applyScale()
    }

    private fun updateWarningFrame() {
        warningFrame.setColor((warningColor and 0x00FFFFFF) or 0x2E000000)
        warningFrame.setStroke(line(), (warningColor and 0x00FFFFFF) or 0x8C000000.toInt())
        warningBar.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply {
                cornerRadius = WARNING_HEIGHT * s / 2f
                setColor((warningColor and 0x00FFFFFF) or 0x59000000)
            })
            addState(intArrayOf(), warningFrame)
        }
    }

    override fun onDetachedFromWindow() {
        main.removeCallbacks(autoReturn)
        nowCard.stopAnimation()
        super.onDetachedFromWindow()
    }

    // ================================================================ pomocnicze
    private fun exactly(size: Float) = MeasureSpec.makeMeasureSpec(size.roundToInt(), MeasureSpec.EXACTLY)
    private fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)
    private fun px(value: Int) = (value * s).roundToInt()
    private fun px(value: Float) = (value * s).roundToInt()
    private fun x(value: Float) = (value * sx).roundToInt()
    private fun y(value: Float) = (value * sy).roundToInt()
    private fun line() = max(1, s.roundToInt())

    private fun label(size: Float, color: Int, bold: Boolean = false, light: Boolean = false) = TextView(context).apply {
        typeface = when {
            light -> PanoramaFonts.light(context)
            bold -> Typeface.create(PanoramaFonts.text(context), Typeface.BOLD)
            else -> PanoramaFonts.text(context)
        }
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        setSingleLine()
        includeFontPadding = false
    }

    private fun card() = GradientDrawable().apply { setColor(CARD_FILL) }

    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply { cornerRadius = radius * s; setColor(color) }

    private fun pressedRound(radius: Float) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), rounded(PRESSED, radius))
    }

    private fun circleStates() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x66FFFFFF) })
        addState(intArrayOf(), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x24FFFFFF) })
    }

    private fun temp(v: Double) = "${v.roundToInt()}°".replace('-', '\u2212')

    private fun TextPaint.styled(size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT): TextPaint {
        textSize = size * s
        this.color = color
        textAlign = align
        return this
    }

    private fun fit(value: String, paint: TextPaint, width: Float) =
        TextUtils.ellipsize(value, paint, max(0f, width), TextUtils.TruncateAt.END).toString()

    /** Drobna kropla przed szansą lub sumą opadów; [x], [baseline] = początek tekstu. */
    private fun drawDrop(c: Canvas, drop: android.graphics.drawable.Drawable, x: Float, baseline: Float, size: Float) {
        val top = baseline - size * 0.95f
        drop.setBounds(x.roundToInt(), top.roundToInt(), (x + size).roundToInt(), (top + size).roundToInt())
        drop.draw(c)
    }

    // ================================================================ karta „Teraz”
    inner class NowCard(context: Context) : View(context) {
        private val frame = card()
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = PanoramaFonts.text(context) }
        private val bold = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(PanoramaFonts.text(context), Typeface.BOLD) }
        private val display = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = PanoramaFonts.light(context) }
        private val linePaint = Paint().apply { color = DIVIDER }
        private val icon = MeteoconsIcons(this)
        private val box = RectF()
        private val nextFrame = Runnable { invalidate() }
        private val clock = SimpleDateFormat("H:mm", Locale.getDefault())

        var description = ""
            private set
        var details: List<Pair<String, String>> = emptyList()
            private set
        private var w: WeatherData? = null

        init { background = frame }

        fun applyScale() {
            frame.cornerRadius = RADIUS * s
            frame.setStroke(line(), CARD_BORDER)
            invalidate()
        }

        fun stopAnimation() = removeCallbacks(nextFrame)

        fun bind(data: WeatherData) {
            w = data
            val kinds = resources.getStringArray(R.array.weather_kinds)
            description = kinds[data.kind.ordinal] +
                (data.apparent?.let { " \u00B7 " + context.getString(R.string.panorama_feels_like, temp(it)) } ?: "")
            val list = ArrayList<Pair<String, String>>()
            data.pressure?.let { p ->
                val d = (data.pressureDelta3h ?: 0.0).roundToInt()
                val trend = if (abs(d) >= 2) "${if (d > 0) "↗" else "↘"} ${if (d > 0) "+$d" else "\u2212${abs(d)}"}" else "→"
                list += context.getString(R.string.weather_pressure) to "${p.roundToInt()} hPa $trend"
            }
            data.windSpeed?.let { speed ->
                val dirs = resources.getStringArray(R.array.wind_directions)
                val dir = data.windDirection?.let { dirs[(((it % 360 + 360) % 360 + 22) / 45) % 8] } ?: ""
                list += context.getString(R.string.weather_wind) to context.getString(R.string.weather_wind_value, speed.roundToInt(), dir).trim()
            }
            if (data.sunrise > 0L && data.sunset > 0L) {
                list += context.getString(R.string.weather_sun) to "↑ ${clock.format(Date(data.sunrise))}   ↓ ${clock.format(Date(data.sunset))}"
            }
            details = list
            contentDescription = context.getString(R.string.weather_now) + ": " + temp(data.temp) + ", " + description +
                list.joinToString("") { ", ${it.first} ${it.second}" }
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            val data = w ?: return
            if (s <= 0f) return
            val wd = width.toFloat()
            val pad = CARD_PAD * s
            c.drawText(context.getString(R.string.weather_now), pad, TITLE_BASELINE * s, bold.styled(16f, SOFT))

            val iconSize = 112 * s
            box.set(pad - 8 * s, 44 * s, pad - 8 * s + iconSize, 44 * s + iconSize)
            removeCallbacks(nextFrame)
            if (icon.draw(c, data.kind, data.isDay, box, 255, 0f, iconAnimated && active)) {
                postDelayed(nextFrame, MeteoconsIcons.FRAME_MS)
            }
            val tempLeft = box.right + 6 * s
            display.styled(96f, WHITE)
            val t = temp(data.temp)
            c.drawText(t, tempLeft, 100 * s + 96 * s * CAP / 2f, display)
            // Najwyższa i najniższa dziś: po prawej, jeśli się mieszczą.
            val right = wd - pad
            val minMaxLeft = tempLeft + display.measureText(t) + 14 * s
            text.styled(20f, WHITE, Paint.Align.RIGHT)
            if (right - minMaxLeft >= text.measureText("↑ −00°")) {
                c.drawText("↑ ${temp(data.tMax)}", right, 92 * s, text)
                text.color = SOFT
                c.drawText("↓ ${temp(data.tMin)}", right, 124 * s, text)
            }

            text.styled(18f, WHITE)
            c.drawText(fit(description, text, wd - 2 * pad), pad, 180 * s, text)

            if (details.isEmpty()) return
            c.drawRect(pad, 196 * s, wd - pad, 196 * s + max(1f, s), linePaint)
            val column = (wd - 2 * pad) / details.size
            details.forEachIndexed { i, (name, value) ->
                val x = pad + i * column
                c.drawText(fit(name, text.styled(13f, SOFT), column - 8 * s), x, 216 * s, text)
                c.drawText(fit(value, text.styled(16f, WHITE), column - 8 * s), x, 238 * s, text)
            }
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(nextFrame)
            super.onDetachedFromWindow()
        }
    }

    // ================================================================ pasek godzin
    inner class HoursStrip(context: Context) : View(context) {
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = PanoramaFonts.text(context) }
        private val bold = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(PanoramaFonts.text(context), Typeface.BOLD) }
        private val linePaint = Paint().apply { color = DIVIDER }
        private val drop = context.resources.getDrawable(R.drawable.ic_weather_drop).mutate()
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val box = RectF()
        private val dayName = SimpleDateFormat("EEE", Locale.getDefault())
        private val cal = Calendar.getInstance()

        var hours: List<HourForecast> = emptyList()
            private set

        init { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES }

        fun bind(list: List<HourForecast>) {
            hours = list
            contentDescription = list.take(6).joinToString(", ") { "${hourFormat.format(Date(it.time))} ${temp(it.temp)}" }
            requestLayout()
            invalidate()
        }

        private fun column() = HOUR_COLUMN * s

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val h = MeasureSpec.getSize(heightSpec)
            setMeasuredDimension(max(1, (hours.size * column()).roundToInt()), h)
        }

        override fun onDraw(c: Canvas) {
            if (s <= 0f || hours.isEmpty()) return
            val col = column()
            val top = max(0f, (height - 160 * s) / 2f)
            hours.forEachIndexed { i, hour ->
                val cx = i * col + col / 2f
                cal.timeInMillis = hour.time
                val midnight = cal.get(Calendar.HOUR_OF_DAY) == 0
                if (midnight && i > 0) c.drawRect(i * col, top, i * col + max(1f, s), top + 160 * s, linePaint)
                // O północy zamiast godziny nazwa nowego dnia.
                val label = if (midnight) dayName.format(Date(hour.time)) else hourFormat.format(Date(hour.time))
                val paint = if (midnight) bold.styled(16f, ACCENT_TEXT, Paint.Align.CENTER) else text.styled(16f, SOFT, Paint.Align.CENTER)
                c.drawText(label, cx, top + 20 * s, paint)
                val size = 56 * s
                box.set(cx - size / 2f, top + 30 * s, cx + size / 2f, top + 30 * s + size)
                MeteoconsIcons.smallImage(resources, hour.kind, hour.isDay, size.roundToInt())?.let { c.drawBitmap(it, null, box, iconPaint) }
                c.drawText(temp(hour.temp), cx, top + 120 * s, text.styled(22f, WHITE, Paint.Align.CENTER))
                val chance = hour.rainChance?.let { "$it%" } ?: "–"
                text.styled(15f, RAIN, Paint.Align.LEFT)
                val dropSize = 13 * s
                val total = dropSize + 4 * s + text.measureText(chance)
                val left = cx - total / 2f
                if (hour.rainChance != null) drawDrop(c, drop, left, top + 150 * s, dropSize)
                c.drawText(chance, if (hour.rainChance != null) left + dropSize + 4 * s else cx - text.measureText(chance) / 2f, top + 150 * s, text)
            }
        }
    }

    // ================================================================ karta „Kolejne dni”
    inner class DaysCard(context: Context) : View(context) {
        private val frame = card()
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = PanoramaFonts.text(context) }
        private val bold = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(PanoramaFonts.text(context), Typeface.BOLD) }
        private val linePaint = Paint().apply { color = DIVIDER }
        private val drop = context.resources.getDrawable(R.drawable.ic_weather_drop).mutate()
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val box = RectF()
        private val iso = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        private val dayName = SimpleDateFormat("EEE", Locale.getDefault())
        private val dayDate = SimpleDateFormat("d.MM", Locale.getDefault())
        private val lowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = PanoramaFonts.text(context) }

        var days: List<WeatherSectionDay> = emptyList()
            private set

        init { background = frame }

        fun applyScale() {
            frame.cornerRadius = RADIUS * s
            frame.setStroke(line(), CARD_BORDER)
            invalidate()
        }

        fun bind(data: WeatherData) {
            val today = iso.format(Date(now))
            val tomorrow = iso.format(Date(now + 86_400_000L))
            days = data.days.filter { it.date >= today }.take(DAYS).map { d ->
                val date = try { iso.parse(d.date) } catch (_: Exception) { null }
                val name = when (d.date) {
                    today -> context.getString(R.string.weather_today)
                    tomorrow -> context.getString(R.string.weather_tomorrow)
                    else -> date?.let { dayName.format(it) } ?: d.date
                }
                val parts = ArrayList<String>()
                if (d.rain >= 0.1) parts += context.getString(R.string.weather_rain_mm, amount(d.rain))
                if (d.snow >= 0.1) parts += context.getString(R.string.weather_snow_cm, amount(d.snow))
                WeatherSectionDay(name, date?.let { dayDate.format(it) } ?: "", d, parts.joinToString(" \u00B7 "))
            }
            contentDescription = context.getString(R.string.weather_days) + ": " + days.joinToString("; ") {
                "${it.name} ${temp(it.forecast.tMax)} / ${temp(it.forecast.tMin)}" + if (it.precipitation.isEmpty()) "" else ", ${it.precipitation}"
            }
            invalidate()
        }

        private fun amount(v: Double) = String.format(Locale.getDefault(), if (v >= 10) "%.0f" else "%.1f", v)

        override fun onDraw(c: Canvas) {
            if (s <= 0f) return
            val pad = CARD_PAD * s
            c.drawText(context.getString(R.string.weather_days), pad, TITLE_BASELINE * s, bold.styled(16f, SOFT))
            if (days.isEmpty()) return
            val inner = width - 2 * pad
            val column = inner / DAYS
            val areaTop = TITLE_AREA * s
            val areaH = height - areaTop - 12 * s
            val blockH = 196 * s
            val top = areaTop + max(0f, (areaH - blockH) / 2f)
            days.forEachIndexed { i, day ->
                val left = pad + i * column
                val cx = left + column / 2f
                if (i > 0) c.drawRect(left, areaTop + 6 * s, left + max(1f, s), height - 18 * s, linePaint)
                val isToday = i == 0 && day.name == context.getString(R.string.weather_today)
                bold.styled(19f, if (isToday) ACCENT_TEXT else WHITE, Paint.Align.CENTER)
                c.drawText(fit(day.name, bold, column - 12 * s), cx, top + 20 * s, bold)
                c.drawText(day.date, cx, top + 42 * s, text.styled(14f, SOFT, Paint.Align.CENTER))
                val size = 76 * s
                box.set(cx - size / 2f, top + 50 * s, cx + size / 2f, top + 50 * s + size)
                MeteoconsIcons.smallImage(resources, day.forecast.kind, true, size.roundToInt())?.let { c.drawBitmap(it, null, box, iconPaint) }
                // Najwyższa (biała) i najniższa (przygaszona) temperatura, razem wyśrodkowane.
                val high = temp(day.forecast.tMax)
                val low = " / " + temp(day.forecast.tMin)
                text.styled(26f, WHITE)
                val highW = text.measureText(high)
                lowPaint.styled(20f, SOFT)
                val start = cx - (highW + lowPaint.measureText(low)) / 2f
                c.drawText(high, start, top + 160 * s, text)
                c.drawText(low, start + highW, top + 160 * s, lowPaint)
                if (day.precipitation.isNotEmpty()) {
                    text.styled(15f, RAIN)
                    val dropSize = 13 * s
                    val value = fit(day.precipitation, text, column - dropSize - 20 * s)
                    val total = dropSize + 5 * s + text.measureText(value)
                    val x = cx - total / 2f
                    drawDrop(c, drop, x, top + 190 * s, dropSize)
                    c.drawText(value, x + dropSize + 5 * s, top + 190 * s, text)
                }
            }
        }
    }

    companion object {
        /** Liczba godzin w pasku prognozy. */
        const val HOURS = 24
        /** Liczba dni w karcie „Kolejne dni” (z dzisiejszym). */
        const val DAYS = 5
        private const val DESIGN_W = 1340f
        /** Wysokość obszaru nad paskiem sekcji na ekranie 1340×800. */
        private const val DESIGN_H = 716f
        private const val SIDE = 40f
        private const val HEADER_TOP = 26f
        private const val ROW1_TOP = 96f
        private const val ROW1_HEIGHT = 250f
        private const val ROW_GAP = 16f
        private const val WARNING_HEIGHT = 44f
        private const val BOTTOM = 18f
        private const val GAP = 18f
        private const val NOW_SHARE = 0.38f
        private const val RADIUS = 18f
        private const val CARD_PAD = 22
        private const val TITLE_TOP = 23
        private const val TITLE_BASELINE = 38f
        private const val TITLE_AREA = 52
        private const val HOUR_COLUMN = 84f
        private const val CAP = 0.7f
        private const val STALE_MS = 30L * 60_000L
        /** Sylwetka gór jak w sekcji Dom: pary x, y w pikselach projektu 1340×716. */
        private val MOUNTAIN_POINTS = floatArrayOf(
            0f, 600f, 90f, 560f, 170f, 585f, 300f, 470f, 380f, 520f, 470f, 452f, 560f, 530f, 640f, 500f,
            760f, 560f, 860f, 470f, 950f, 515f, 1040f, 440f, 1150f, 520f, 1240f, 490f, 1340f, 540f
        )

        private const val BG_TOP = 0xFF0A1631.toInt()
        private const val BG_MID = 0xFF13284C.toInt()
        private const val BG_BOTTOM = 0xFF1A3358.toInt()
        private const val MOUNTAINS = 0xCC0F2142.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val SOFT = 0xD9FFFFFF.toInt()
        private const val ACCENT = 0xFF8FE0D2.toInt()
        private const val ACCENT_TEXT = 0xFFBFF1E8.toInt()
        private const val RAIN = 0xFFBFDDFF.toInt()
        private const val STALE = 0xFFFFD54F.toInt()
        /** Karty: biel 7% i ramka biel 12%. */
        private const val CARD_FILL = 0x12FFFFFF
        private const val CARD_BORDER = 0x1FFFFFFF
        private const val DIVIDER = 0x1AFFFFFF
        private const val PRESSED = 0x33FFFFFF
    }
}
