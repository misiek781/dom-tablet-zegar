@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.app.AlertDialog
import android.appwidget.AppWidgetHostView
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
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Sekcja „Dom” stylu Panorama: nagłówek z małym zegarem i pogodą oraz plansza 3×2 z widżetami
 * innych aplikacji (np. SmartThings, Hue). Widok kończy się nad stałym paskiem sekcji, więc
 * wymiary są podane dla obszaru 1340×716 (ekran 1340×800 bez paska). Metody wywoływać w wątku UI.
 */
class HomeWidgetsView(context: Context, private val controller: HomeWidgetsController) : ViewGroup(context) {
    var time = ""
    var ampm = ""
    /** Urodziny z kontaktów: tort z krótkim tekstem obok zegara w nagłówku. */
    var birthday: BirthdayBadge? = null
        set(value) { field = value; birthdayChip.set(value) }
    /** Dotknięcie tortu w nagłówku: lista nadchodzących urodzin. */
    var onBirthdays: () -> Unit = {}
    var weather: PanoramaWeather? = null

    var onExit: () -> Unit = {}
    /** „Dodaj widżet”: rozmiar komórki w pikselach (do podpowiedzi rozmiaru kafelka). */
    var onAddWidget: (Int, Int) -> Unit = { _, _ -> }
    /** Każde dotknięcie ekranu (np. żeby ukryć paski systemowe). */
    var onTouched: () -> Unit = {}

    private val prefs = Prefs(context)
    private val main = Handler(Looper.getMainLooper())
    private var sx = 1f
    private var sy = 1f
    private var s = 0f
    private var active = false

    /** Kafelki w kolejności wyświetlania. */
    var slots: List<HomeWidgetSlot> = emptyList()
        private set
    var editing = false
        private set

    private val hostViews = HashMap<Int, AppWidgetHostView>()
    private val cards = HashMap<Int, WidgetCard>()
    private val reported = HashMap<Int, Long>()
    private val autoReturn = Runnable { if (active) onExit() }

    // ------------------------------------------------------------ tło
    private val bgPaint = Paint(Paint.DITHER_FLAG)
    private val mountainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MOUNTAINS }
    private val mountains = Path()

    // ------------------------------------------------------------ nagłówek
    private val homeIcon = ImageView(context).apply {
        setImageDrawable(context.resources.getDrawable(R.drawable.ic_shortcut_home).mutate())
        setColorFilter(ACCENT, PorterDuff.Mode.SRC_IN)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val title = TextView(context).apply {
        text = context.getString(R.string.panorama_home)
        typeface = Typeface.create(PanoramaFonts.text(context), Typeface.BOLD)
        setTextColor(WHITE)
        setSingleLine()
        includeFontPadding = false
    }
    private val titleRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(homeIcon)
        addView(title)
    }
    private val clockText = TextView(context).apply {
        typeface = PanoramaFonts.light(context)
        setTextColor(WHITE)
        setSingleLine()
        includeFontPadding = false
        gravity = Gravity.CENTER
        contentDescription = context.getString(R.string.frame_show_back_desc)
        isClickable = true
        isFocusable = true
        background = pressedRound()
        setOnClickListener { onExit() }
    }
    private val separator = View(context).apply {
        setBackgroundColor(0x40FFFFFF)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val weatherIcon = WeatherIconView(context)
    private val tempText = TextView(context).apply {
        typeface = Typeface.create(PanoramaFonts.text(context), Typeface.BOLD)
        setTextColor(WHITE)
        setSingleLine()
        includeFontPadding = false
    }
    private val descText = TextView(context).apply {
        typeface = PanoramaFonts.text(context)
        setTextColor(SOFT)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }
    private val editFrame = GradientDrawable()
    val editButton = TextView(context).apply {
        typeface = PanoramaFonts.text(context)
        setTextColor(WHITE)
        gravity = Gravity.CENTER
        setSingleLine()
        includeFontPadding = false
        isClickable = true
        isFocusable = true
        setOnClickListener { setEditing(!editing) }
    }
    val birthdayChip = BirthdayChip(context).apply { setOnClickListener { onBirthdays() } }
    private val infoRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(clockText)
        addView(separator)
        addView(weatherIcon)
        addView(tempText)
        addView(descText)
        addView(editButton)
    }

    // ------------------------------------------------------------ plansza
    private val panelFrame = GradientDrawable().apply { setColor(PANEL_FILL) }
    private val panel = GridPanel(context).apply { background = panelFrame }

    init {
        setWillNotDraw(false)
        addView(titleRow)
        addView(infoRow)
        addView(birthdayChip)
        addView(panel)
        load()
        updateEditButton()
        refreshHeader()
    }

    // ================================================================ sterowanie
    /** Wejście w sekcję albo powrót do aplikacji. */
    fun start() {
        active = true
        refresh()
        scheduleAutoReturn()
    }

    fun pause() {
        active = false
        main.removeCallbacks(autoReturn)
    }

    fun release() {
        pause()
        panel.removeAllViews()
        for (card in cards.values) card.removeAllViews()
        cards.clear()
        hostViews.clear()
    }

    /** Ochrona przed wypalaniem: przesuwa nagłówek i planszę; tło zostaje. */
    fun setShift(x: Float, y: Float) {
        for (v in listOf(titleRow, infoRow, birthdayChip, panel)) {
            v.translationX = x
            v.translationY = y
        }
    }

    fun refreshHeader() {
        val clock = if (ampm.isEmpty()) time else "$time $ampm"
        if (clockText.text.toString() != clock) clockText.text = clock
        val data = weather
        val visible = if (data == null) View.GONE else View.VISIBLE
        separator.visibility = visible
        weatherIcon.visibility = visible
        tempText.visibility = visible
        descText.visibility = visible
        if (data != null) {
            weatherIcon.set(data.kind, data.isDay)
            tempText.text = data.temp
            descText.text = data.description.substringBefore(" \u00B7 ")
        }
    }

    fun setEditing(value: Boolean) {
        if (editing == value) return
        editing = value
        updateEditButton()
        rebuild()
    }

    /** Widżet dodany przez [HomeWidgetsController]. */
    fun addWidget(id: Int, cols: Int, rows: Int, label: String) {
        val size = HomeWidgetGrid.fitNew(slots, cols, rows)
        if (size == null) {
            controller.delete(id)
            android.widget.Toast.makeText(context, R.string.dom_no_space, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        slots = slots + HomeWidgetSlot(id, size.first, size.second, label)
        save()
        rebuild()
    }

    fun moveWidget(index: Int, direction: Int): Boolean {
        val moved = HomeWidgetGrid.move(slots, index, direction) ?: return false
        slots = moved
        save()
        rebuild()
        return true
    }

    fun cycleSize(index: Int) {
        val slot = slots.getOrNull(index) ?: return
        val (c, r) = HomeWidgetGrid.nextSize(slots, index)
        if (c == slot.cols && r == slot.rows) return
        slots = slots.toMutableList().apply { this[index] = slot.copy(cols = c, rows = r) }
        save()
        rebuild()
    }

    /** Usuwa bez pytania (pytanie zadaje [confirmRemove]). */
    fun removeWidget(id: Int) {
        controller.delete(id)
        slots = slots.filter { it.id != id }
        hostViews.remove(id)
        cards.remove(id)?.removeAllViews()
        reported.remove(id)
        save()
        rebuild()
    }

    fun confirmRemove(slot: HomeWidgetSlot) {
        val name = displayName(slot)
        AlertDialog.Builder(context)
            .setTitle(R.string.dom_remove_title)
            .setMessage(context.getString(R.string.dom_remove_message, name))
            .setPositiveButton(R.string.dom_remove) { _, _ -> removeWidget(slot.id) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Sprawdza, czy aplikacje widżetów nadal są (np. po powrocie do aplikacji). */
    fun refresh() {
        var changed = false
        for (slot in slots) {
            val card = cards[slot.id] ?: continue
            if (card.missing != (controller.info(slot.id) == null)) changed = true
        }
        if (changed || panel.childCount == 0) rebuild()
    }

    // Do testów na emulatorze.
    val widgetCards: List<View> get() = panelChildren().filter { it is WidgetCard }
    val addCards: List<View> get() = panelChildren().filter { it is AddCard }
    val missingCount: Int get() = panelChildren().count { it is WidgetCard && it.missing }
    fun editButtons(index: Int): List<View> {
        val card = cards[slots.getOrNull(index)?.id ?: return emptyList()] ?: return emptyList()
        return (0 until card.editBar.childCount).map { card.editBar.getChildAt(it) }.filter { it.visibility == View.VISIBLE }
    }
    fun cellOf(index: Int): HomeWidgetCell? = HomeWidgetGrid.place(slots)?.getOrNull(index)

    private fun panelChildren() = (0 until panel.childCount).map { panel.getChildAt(it) }

    private fun load() {
        val overflow = ArrayList<Int>()
        slots = HomeWidgetGrid.load(prefs, overflow)
        if (overflow.isNotEmpty()) {
            overflow.forEach { controller.delete(it) }
            save()
        }
        controller.cleanup(slots.map { it.id })
        rebuild()
    }

    private fun save() = HomeWidgetGrid.save(prefs, slots)

    private fun displayName(slot: HomeWidgetSlot): String =
        controller.info(slot.id)?.let { HomeWidgetsController.label(context, it) }
            ?: slot.label.ifBlank { context.getString(R.string.dom_widget_unnamed) }

    private fun rebuild() {
        panel.removeAllViews()
        val cells = HomeWidgetGrid.place(slots) ?: emptyList()
        slots.forEachIndexed { i, slot ->
            val cell = cells.getOrNull(i) ?: return@forEachIndexed
            val card = cards.getOrPut(slot.id) { WidgetCard(slot.id) }
            card.bind(i, slot)
            panel.addView(card, CellParams(cell, slot.cols, slot.rows))
        }
        val free = HomeWidgetGrid.freeCells(slots)
        val shown = if (editing || slots.isEmpty()) free else free.take(1)
        shown.forEachIndexed { k, cell ->
            panel.addView(AddCard(k == 0 && slots.isEmpty()), CellParams(cell, 1, 1))
        }
        if (s > 0f) applyScaleToPanel()
        panel.requestLayout()
    }

    private fun updateEditButton() {
        editButton.text = context.getString(if (editing) R.string.dom_done else R.string.dom_edit)
        editButton.setTextColor(if (editing) ACCENT_TEXT else WHITE)
        editFrame.setColor(if (editing) ACCENT_FILL else 0)
        editButton.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), rounded(PRESSED, 22f))
            addState(intArrayOf(), editFrame)
        }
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
        val side = (40 * sx).roundToInt()
        titleRow.measure(MeasureSpec.makeMeasureSpec(w / 2, MeasureSpec.AT_MOST), exactly(48 * s))
        infoRow.measure(MeasureSpec.makeMeasureSpec(max(0, w - 2 * side - titleRow.measuredWidth - px(24)), MeasureSpec.AT_MOST),
            exactly(48 * s))
        // Tort urodzin w miejscu, które zostaje między tytułem a zegarem (bez tekstu, gdy brakuje miejsca).
        birthdayChip.setScale(s)
        birthdayChip.measure(MeasureSpec.makeMeasureSpec(max(0, w - 2 * side - titleRow.measuredWidth - infoRow.measuredWidth - px(40)),
            MeasureSpec.AT_MOST), exactly(48 * s))
        val top = (96 * sy).roundToInt()
        val bottom = h - (16 * sy).roundToInt()
        panel.measure(MeasureSpec.makeMeasureSpec(max(0, w - 2 * side), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(max(0, bottom - top), MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val side = (40 * sx).roundToInt()
        val headerTop = (26 * sy).roundToInt()
        titleRow.layout(side, headerTop, side + titleRow.measuredWidth, headerTop + titleRow.measuredHeight)
        infoRow.layout(w - side - infoRow.measuredWidth, headerTop, w - side, headerTop + infoRow.measuredHeight)
        val chipRight = w - side - infoRow.measuredWidth - px(8)
        birthdayChip.layout(chipRight - birthdayChip.measuredWidth, headerTop, chipRight, headerTop + birthdayChip.measuredHeight)
        val top = (96 * sy).roundToInt()
        panel.layout(side, top, side + panel.measuredWidth, top + panel.measuredHeight)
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

    private fun exactly(size: Float) = MeasureSpec.makeMeasureSpec(size.roundToInt(), MeasureSpec.EXACTLY)

    private fun px(value: Int) = (value * s).roundToInt()

    private fun px(value: Float) = (value * s).roundToInt()

    private fun line() = max(1, s.roundToInt())

    private fun applyScale() {
        val icon = px(30)
        homeIcon.layoutParams = LinearLayout.LayoutParams(icon, icon)
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 30 * s)
        title.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = px(14) }
        clockText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 30 * s)
        clockText.setPadding(px(8), 0, px(8), 0)
        clockText.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, px(48))
        separator.layoutParams = LinearLayout.LayoutParams(line(), px(28)).apply { leftMargin = px(14); rightMargin = px(10) }
        val weather = px(26 / ICON_ART)
        weatherIcon.layoutParams = LinearLayout.LayoutParams(weather, weather)
        tempText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20 * s)
        tempText.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = px(4) }
        descText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20 * s)
        descText.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = px(8) }
        editButton.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17 * s)
        editButton.minWidth = px(44)
        editButton.setPadding(px(20), 0, px(20), 0)
        editButton.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, px(44)).apply { leftMargin = px(22) }
        editFrame.cornerRadius = 22 * s
        editFrame.setStroke(line(), EDIT_BORDER)
        updateEditButton()
        clockText.background = pressedRound()
        panelFrame.cornerRadius = 24 * s
        panelFrame.setStroke(line(), BORDER)
        applyScaleToPanel()
    }

    private fun applyScaleToPanel() {
        for (i in 0 until panel.childCount) {
            when (val child = panel.getChildAt(i)) {
                is WidgetCard -> child.applyScale()
                is AddCard -> child.applyScale()
            }
        }
    }

    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply { cornerRadius = radius * s; setColor(color) }

    private fun pressedRound() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), rounded(PRESSED, 12f))
    }

    private fun circleStates() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x66FFFFFF) })
        addState(intArrayOf(), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x24FFFFFF) })
    }

    override fun onDetachedFromWindow() {
        main.removeCallbacks(autoReturn)
        super.onDetachedFromWindow()
    }

    // ================================================================ plansza 3×2
    private class CellParams(val cell: HomeWidgetCell, val cols: Int, val rows: Int) :
        ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    private inner class GridPanel(context: Context) : ViewGroup(context) {
        private fun pad() = 20 * s
        private fun gap() = 18 * s
        private fun cellW(w: Int) = (w - 2 * pad() - (HomeWidgetGrid.COLS - 1) * gap()) / HomeWidgetGrid.COLS
        private fun cellH(h: Int) = (h - 2 * pad() - (HomeWidgetGrid.ROWS - 1) * gap()) / HomeWidgetGrid.ROWS

        val cellSize get() = Pair(max(1, cellW(width).roundToInt()), max(1, cellH(height).roundToInt()))

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val w = MeasureSpec.getSize(widthSpec)
            val h = MeasureSpec.getSize(heightSpec)
            setMeasuredDimension(w, h)
            val cw = cellW(w)
            val ch = cellH(h)
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                val p = child.layoutParams as? CellParams ?: continue
                val width = max(0f, p.cols * cw + (p.cols - 1) * gap()).roundToInt()
                val height = max(0f, p.rows * ch + (p.rows - 1) * gap()).roundToInt()
                child.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            }
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val cw = cellW(r - l)
            val ch = cellH(b - t)
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                val p = child.layoutParams as? CellParams ?: continue
                val left = (pad() + p.cell.col * (cw + gap())).roundToInt()
                val top = (pad() + p.cell.row * (ch + gap())).roundToInt()
                child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
                if (child is WidgetCard) child.reportSize()
            }
        }
    }

    // ================================================================ kafelek widżetu
    private inner class WidgetCard(val widgetId: Int) : FrameLayout(context) {
        var missing = false
            private set
        private var index = 0
        private var slot = HomeWidgetSlot(widgetId, 1, 1)
        private val frame = GradientDrawable().apply { setColor(CARD_FILL) }
        private val content = FrameLayout(context)
        private val missingText = TextView(context).apply {
            typeface = PanoramaFonts.text(context)
            setTextColor(SOFT)
            gravity = Gravity.CENTER
        }
        private val missingRemove = pill(context.getString(R.string.dom_remove)) { confirmRemove(slot) }
        private val missingPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(missingText)
            addView(missingRemove)
        }
        private val nameText = TextView(context).apply {
            typeface = PanoramaFonts.text(context)
            setTextColor(WHITE)
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private val editBarFrame = GradientDrawable().apply { setColor(OVERLAY_FILL) }
        private val moveLeft = iconButton(R.drawable.ic_frame_prev, R.string.dom_move_left) { moveWidget(index, -1) }
        private val moveRight = iconButton(R.drawable.ic_frame_next, R.string.dom_move_right) { moveWidget(index, 1) }
        private val resize = TextView(context).apply {
            typeface = PanoramaFonts.text(context)
            setTextColor(WHITE)
            gravity = Gravity.CENTER
            setSingleLine()
            includeFontPadding = false
            isClickable = true
            isFocusable = true
            setOnClickListener { cycleSize(index) }
        }
        private val remove = iconButton(R.drawable.ic_home_delete, R.string.dom_remove) { confirmRemove(slot) }
        val editBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = editBarFrame
            addView(moveLeft)
            addView(moveRight)
            addView(resize)
            addView(remove)
        }

        private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private var downX = 0f
        private var downY = 0f
        private var longPressed = false
        private val longPress = Runnable {
            longPressed = true
            setEditing(true)
        }

        init {
            background = frame
            if (Build.VERSION.SDK_INT >= 21) clipToOutline = true
            addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(nameText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
            addView(editBar, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }

        fun bind(position: Int, value: HomeWidgetSlot) {
            index = position
            slot = value
            val info = controller.info(widgetId)
            val host = if (info == null) null else hostViews[widgetId] ?: controller.createView(context, widgetId, info)?.also { hostViews[widgetId] = it }
            missing = host == null
            val wanted: View = host ?: missingPanel
            if (content.childCount != 1 || content.getChildAt(0) !== wanted) {
                content.removeAllViews()
                (wanted.parent as? ViewGroup)?.removeView(wanted)
                content.addView(wanted, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
            val name = displayName(value)
            missingText.text = if (value.label.isBlank()) context.getString(R.string.dom_missing)
                else context.getString(R.string.dom_missing_named, value.label)
            contentDescription = name
            nameText.text = name
            nameText.visibility = if (editing) View.VISIBLE else View.GONE
            editBar.visibility = if (editing) View.VISIBLE else View.GONE
            missingRemove.visibility = if (editing) View.GONE else View.VISIBLE
            moveLeft.visibility = if (position > 0) View.VISIBLE else View.GONE
            moveRight.visibility = if (position < slots.size - 1) View.VISIBLE else View.GONE
            moveLeft.isEnabled = HomeWidgetGrid.move(slots, position, -1) != null
            moveRight.isEnabled = HomeWidgetGrid.move(slots, position, 1) != null
            moveLeft.alpha = if (moveLeft.isEnabled) 1f else 0.35f
            moveRight.alpha = if (moveRight.isEnabled) 1f else 0.35f
            resize.text = context.getString(R.string.dom_size_label, value.cols, value.rows)
            resize.contentDescription = context.getString(R.string.dom_resize, value.cols, value.rows)
            if (s > 0f) applyScale()
        }

        fun applyScale() {
            frame.cornerRadius = 18 * s
            frame.setStroke(line(), if (editing) EDIT_CARD_BORDER else CARD_BORDER)
            val pad = px(8)
            content.setPadding(pad, pad, pad, pad)
            missingText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17 * s)
            missingText.setPadding(px(16), 0, px(16), px(14))
            styleText(missingRemove)
            missingRemove.background = roundStates(SETTINGS_FILL)
            nameText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15 * s)
            nameText.setPadding(px(14), px(10), px(14), 0)
            nameText.setShadowLayer(8 * s, 0f, s, 0xCC000000.toInt())
            editBarFrame.cornerRadius = 30 * s
            editBarFrame.setStroke(line(), BORDER)
            editBar.setPadding(px(6), px(6), px(6), px(6))
            (editBar.layoutParams as LayoutParams).bottomMargin = px(10)
            for (b in listOf(moveLeft, moveRight, remove)) {
                b.layoutParams = LinearLayout.LayoutParams(px(48), px(48)).apply { leftMargin = px(2); rightMargin = px(2) }
                b.setPadding(px(11), px(11), px(11), px(11))
                b.background = circleStates()
            }
            val icon = resources.getDrawable(R.drawable.ic_home_resize).mutate()
            icon.setBounds(0, 0, px(22), px(22))
            resize.setCompoundDrawables(icon, null, null, null)
            resize.compoundDrawablePadding = px(6)
            resize.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16 * s)
            resize.setPadding(px(14), 0, px(14), 0)
            resize.minWidth = px(48)
            resize.background = roundStates(0x24FFFFFF)
            resize.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, px(48)).apply { leftMargin = px(2); rightMargin = px(2) }
        }

        private fun styleText(b: TextView) {
            b.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17 * s)
            b.minWidth = px(44)
            b.setPadding(px(18), 0, px(18), 0)
            b.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, px(46))
        }

        /** Rozmiar widżetu w dp dla jego aplikacji (po każdej zmianie kafelka). */
        fun reportSize() {
            if (missing) return
            val density = resources.displayMetrics.density
            val w = ((width - content.paddingLeft - content.paddingRight) / density).roundToInt()
            val h = ((height - content.paddingTop - content.paddingBottom) / density).roundToInt()
            if (w <= 0 || h <= 0) return
            val key = (w.toLong() shl 32) or h.toLong()
            if (reported[widgetId] == key) return
            reported[widgetId] = key
            main.post { controller.updateSize(widgetId, w, h) }
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    longPressed = false
                    main.removeCallbacks(longPress)
                    if (!editing) main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> if (abs(ev.x - downX) > slop || abs(ev.y - downY) > slop) main.removeCallbacks(longPress)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> main.removeCallbacks(longPress)
            }
            return super.dispatchTouchEvent(ev)
        }

        /** W trybie edycji widżet nie dostaje dotyku (poza przyciskami edycji). */
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (longPressed) return true
            if (!editing) return false
            if (editBar.visibility == View.VISIBLE && ev.x >= editBar.left && ev.x <= editBar.right &&
                ev.y >= editBar.top && ev.y <= editBar.bottom) return false
            return true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean = true

        override fun onDetachedFromWindow() {
            main.removeCallbacks(longPress)
            super.onDetachedFromWindow()
        }
    }

    // ================================================================ „Dodaj widżet”
    private inner class AddCard(private val first: Boolean) : LinearLayout(context) {
        private val frame = GradientDrawable()
        private val plus = ImageView(context).apply {
            setImageDrawable(context.resources.getDrawable(R.drawable.ic_home_add))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private val label = TextView(context).apply {
            text = context.getString(R.string.dom_add_widget)
            typeface = PanoramaFonts.text(context)
            setTextColor(ACCENT_TEXT)
            gravity = Gravity.CENTER
            setSingleLine()
            includeFontPadding = false
        }
        private val detail = TextView(context).apply {
            text = context.getString(R.string.dom_empty)
            typeface = PanoramaFonts.text(context)
            setTextColor(SOFT)
            gravity = Gravity.CENTER
            visibility = if (first) View.VISIBLE else View.GONE
        }

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.dom_add_widget)
            addView(plus)
            addView(label)
            addView(detail)
            setOnClickListener {
                val (w, h) = panel.cellSize
                onAddWidget(w, h)
            }
            if (s > 0f) applyScale()
        }

        fun applyScale() {
            frame.cornerRadius = 18 * s
            frame.setColor(0x0A8FE0D2)
            frame.setStroke(max(1, (1.5f * s).roundToInt()), ADD_BORDER, 10 * s, 7 * s)
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply {
                    cornerRadius = 18 * s
                    setColor(0x268FE0D2)
                    setStroke(max(1, (1.5f * s).roundToInt()), ADD_BORDER, 10 * s, 7 * s)
                })
                addState(intArrayOf(), frame)
            }
            plus.layoutParams = LayoutParams(px(40), px(40))
            label.setTextSize(TypedValue.COMPLEX_UNIT_PX, 19 * s)
            label.layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = px(12) }
            detail.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15 * s)
            detail.setLineSpacing(4 * s, 1f)
            detail.setPadding(px(22), 0, px(22), 0)
            detail.layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) }
        }
    }

    private fun pill(label: String, action: () -> Unit) = TextView(context).apply {
        text = label
        typeface = PanoramaFonts.text(context)
        setTextColor(WHITE)
        gravity = Gravity.CENTER
        setSingleLine()
        includeFontPadding = false
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun iconButton(iconId: Int, label: Int, action: () -> Unit) = ImageView(context).apply {
        setImageDrawable(context.resources.getDrawable(iconId))
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(label)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun roundStates(color: Int) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), rounded(0x4DFFFFFF, 23f))
        addState(intArrayOf(), rounded(color, 23f))
    }

    /** Mała ikona pogody Meteocons (statyczna, żeby nie zajmować procesora). */
    private class WeatherIconView(context: Context) : View(context) {
        private val icons = MeteoconsIcons(this, small = true)
        private val box = RectF()
        private var kind = WeatherKind.CLEAR
        private var isDay = true

        init { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

        fun set(kind: WeatherKind, isDay: Boolean) {
            if (this.kind == kind && this.isDay == isDay) return
            this.kind = kind
            this.isDay = isDay
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            box.set(0f, 0f, width.toFloat(), height.toFloat())
            icons.draw(canvas, kind, isDay, box, 255, 0f, false)
        }
    }

    companion object {
        private const val DESIGN_W = 1340f
        /** Wysokość obszaru nad paskiem sekcji na ekranie 1340×800. */
        private const val DESIGN_H = 716f
        /** Rysunek Meteocons zajmuje około 3/4 pola ikony. */
        private const val ICON_ART = 0.75f
        /** Sylwetka gór: pary x, y w pikselach projektu 1340×716. */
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
        private const val ACCENT_FILL = 0x2E8FE0D2
        private const val PANEL_FILL = 0x73050E20
        private const val BORDER = 0x1AFFFFFF
        private const val EDIT_BORDER = 0x38FFFFFF
        private const val CARD_FILL = 0x12FFFFFF
        private const val CARD_BORDER = 0x1FFFFFFF
        private const val EDIT_CARD_BORDER = 0x808FE0D2.toInt()
        private const val ADD_BORDER = 0x8C8FE0D2.toInt()
        private const val OVERLAY_FILL = 0xD9050E20.toInt()
        private const val PRESSED = 0x33FFFFFF
        private const val SETTINGS_FILL = 0x29FFFFFF
    }
}
