@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Stały pasek sekcji stylu Panorama. Jedna instancja w MainActivity, nad Panoramą, Ramką, Dom i Pogodą,
 * a pod nocnym przyciemnieniem. Wysokość to 84 px projektu 1340×800, liczona od wysokości rodzica
 * (FrameLayout przekazuje ją jako AT_MOST przy WRAP_CONTENT).
 *
 * Do [MAX_VISIBLE] pozycji dzieli szerokość po równo. Gdy przycisk byłby węższy niż ok. 120 px projektu,
 * podpisy maleją do 13 px zamiast się ucinać; przy większej liczbie pozycji rząd przewija się poziomo.
 */
class SectionBar(context: Context) : FrameLayout(context) {
    private var s = 0f
    private var sx = 0f
    private var itemWidth = -1
    private val fill = Paint().apply { color = FILL }
    private val line = Paint().apply { color = LINE }
    private val measurePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private var sections: List<PanoramaSection> = emptyList()
    private var shift = 0f
    private val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private val scroller = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    /** Id podświetlonej sekcji (np. [FRAME], [HOME], [WEATHER]); null = główny widok Panoramy. */
    var activeId: String? = null
        private set

    /** Przyciski w kolejności (do testów). */
    val items: List<View> get() = (0 until row.childCount).map { row.getChildAt(it) }

    /** true = pozycji jest więcej niż [MAX_VISIBLE] i rząd się przewija. */
    val scrollable: Boolean get() = sections.size > MAX_VISIBLE

    init {
        setWillNotDraw(false)
        addView(scroller, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setSections(list: List<PanoramaSection>) {
        sections = list
        row.removeAllViews()
        for (section in list) {
            row.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                tag = section.id
                setOnClickListener { section.action() }
                addView(ImageView(context).apply {
                    setImageDrawable(section.icon)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
                addView(TextView(context).apply {
                    text = section.label
                    typeface = PanoramaFonts.text(context)
                    gravity = Gravity.CENTER
                    setSingleLine()
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
        s = 0f // wymusza ponowne nadanie rozmiarów
        itemWidth = -1
        applyActive()
        requestLayout()
    }

    fun setActive(id: String?) {
        if (activeId == id) return
        activeId = id
        applyActive()
    }

    /** Przycisk sekcji o podanym id albo null (do testów). */
    fun itemFor(id: String): View? = items.firstOrNull { it.tag == id }

    /** Ochrona przed wypalaniem: przesuwa przyciski, tło paska zostaje. */
    fun setShift(x: Float) {
        shift = x
        for (item in items) item.translationX = x
    }

    private fun applyActive() {
        items.forEachIndexed { i, view ->
            val item = view as LinearLayout
            val section = sections.getOrNull(i) ?: return@forEachIndexed
            val active = section.id != null && section.id == activeId
            item.background = states(if (active) ACTIVE_FILL else 0)
            item.contentDescription = if (active) context.getString(R.string.section_current, section.label) else section.label
            val label = item.getChildAt(1) as TextView
            label.setTextColor(if (active) ACTIVE_TEXT else TEXT)
            label.typeface = if (active) Typeface.create(PanoramaFonts.text(context), Typeface.BOLD) else PanoramaFonts.text(context)
            val icon = item.getChildAt(0) as ImageView
            if (active && section.tintable) icon.setColorFilter(ACTIVE_TEXT, PorterDuff.Mode.SRC_IN) else icon.clearColorFilter()
            item.translationX = shift
        }
        if (s > 0f) fitLabels()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val parent = MeasureSpec.getSize(heightSpec)
        val exact = MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY
        val h = if (exact) parent else heightFor(parent)
        if (w > 0 && parent > 0 && !exact) {
            val scale = min(w / DESIGN_W, parent.toFloat() / DESIGN_H)
            sx = w / DESIGN_W
            if (scale != s) { s = scale; itemWidth = -1; applyScale() }
            // Stałe szerokości: HorizontalScrollView mierzy rząd bez ograniczenia, więc wagi nie wystarczą.
            val count = max(1, items.size)
            val wanted = if (scrollable) (w / (MAX_VISIBLE + 0.5f)).roundToInt() else w / count
            if (wanted != itemWidth) {
                itemWidth = wanted
                items.forEachIndexed { i, item ->
                    // Bez przewijania ostatni przycisk dostaje resztę z dzielenia, żeby rząd wypełnił pasek.
                    val width = if (!scrollable && i == count - 1) w - wanted * (count - 1) else wanted
                    item.layoutParams = LinearLayout.LayoutParams(width, LayoutParams.MATCH_PARENT)
                }
                fitLabels(w)
            }
        }
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    private fun applyScale() {
        for (view in items) {
            val item = view as LinearLayout
            item.getChildAt(0).layoutParams = LinearLayout.LayoutParams(px(26), px(26))
            item.getChildAt(1).layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                .apply { topMargin = px(7); leftMargin = px(4); rightMargin = px(4) }
        }
    }

    /**
     * Podpis 15 px; gdy przycisk jest węższy niż [COMFORT_WIDTH] albo podpis się nie mieści, pismo maleje
     * do 13–14 px. Ucięcie (wielokropek) zostaje tylko dla bardzo długich nazw aplikacji.
     */
    private fun fitLabels(width: Int = this.width) {
        if (s <= 0f || width <= 0 || items.isEmpty()) return
        val itemW = if (itemWidth > 0) itemWidth.toFloat() else width.toFloat() / items.size
        val base = if (itemW < COMFORT_WIDTH * sx) SMALL_TEXT else TEXT_SIZE
        val available = itemW - 2 * px(4) - 2 * s
        for (view in items) {
            val label = (view as LinearLayout).getChildAt(1) as TextView
            measurePaint.typeface = label.typeface
            measurePaint.textSize = base * s
            val textWidth = measurePaint.measureText(label.text.toString())
            val size = if (textWidth > available && textWidth > 0f) max(MIN_TEXT, base * available / textWidth) else base
            label.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * s)
        }
    }

    private fun px(value: Int) = (value * s).roundToInt()

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        c.drawRect(0f, 0f, width.toFloat(), max(1f, s.roundToInt().toFloat()), line)
        super.onDraw(c)
    }

    private fun states(color: Int) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(PRESSED))
        addState(intArrayOf(), ColorDrawable(color))
    }

    companion object {
        const val FRAME = "frame"
        const val HOME = "home"
        const val WEATHER = "weather"
        /** Powyżej tej liczby pozycji pasek przewija się poziomo. */
        const val MAX_VISIBLE = 10
        private const val DESIGN_W = 1340f
        private const val DESIGN_H = 800f
        private const val HEIGHT = 84f
        /** Najmniejsza wygodna szerokość przycisku w pikselach projektu. */
        private const val COMFORT_WIDTH = 120f
        private const val TEXT_SIZE = 15f
        private const val SMALL_TEXT = 14f
        private const val MIN_TEXT = 13f
        private const val FILL = 0xD9040B1A.toInt()
        private const val LINE = 0x1AFFFFFF
        private const val TEXT = 0xE6FFFFFF.toInt()
        private const val PRESSED = 0x33FFFFFF
        private const val ACTIVE_FILL = 0x2E8FE0D2
        private const val ACTIVE_TEXT = 0xFFBFF1E8.toInt()

        /** Wysokość paska dla ekranu (okna) o wysokości [parentHeight]. */
        fun heightFor(parentHeight: Int): Int = max(1, (HEIGHT * parentHeight / DESIGN_H).roundToInt())
    }
}
