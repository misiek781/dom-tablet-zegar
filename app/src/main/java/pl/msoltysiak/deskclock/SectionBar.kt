@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Stały pasek sekcji stylu Panorama. Jedna instancja w MainActivity, nad Panoramą, Ramką i Dom,
 * a pod nocnym przyciemnieniem. Wysokość to 84 px projektu 1340×800, liczona od wysokości rodzica
 * (FrameLayout przekazuje ją jako AT_MOST przy WRAP_CONTENT).
 */
class SectionBar(context: Context) : LinearLayout(context) {
    private var s = 0f
    private val fill = Paint().apply { color = FILL }
    private val line = Paint().apply { color = LINE }
    private var sections: List<PanoramaSection> = emptyList()
    private var shift = 0f

    /** Id podświetlonej sekcji (np. [FRAME], [HOME]); null = główny widok Panoramy. */
    var activeId: String? = null
        private set

    init {
        orientation = HORIZONTAL
        setWillNotDraw(false)
    }

    fun setSections(list: List<PanoramaSection>) {
        sections = list
        removeAllViews()
        for (section in list) {
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                tag = section.id
                setOnClickListener { section.action() }
                addView(ImageView(context).apply { setImageDrawable(section.icon) })
                addView(TextView(context).apply {
                    text = section.label
                    typeface = PanoramaFonts.text(context)
                    setSingleLine()
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                })
            }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        s = 0f // wymusza ponowne nadanie rozmiarów
        applyActive()
        requestLayout()
    }

    fun setActive(id: String?) {
        if (activeId == id) return
        activeId = id
        applyActive()
    }

    /** Przycisk sekcji o podanym id albo null (do testów). */
    fun itemFor(id: String): View? = (0 until childCount).map { getChildAt(it) }.firstOrNull { it.tag == id }

    /** Ochrona przed wypalaniem: przesuwa przyciski, tło paska zostaje. */
    fun setShift(x: Float) {
        shift = x
        for (i in 0 until childCount) getChildAt(i).translationX = x
    }

    private fun applyActive() {
        for (i in 0 until childCount) {
            val item = getChildAt(i) as LinearLayout
            val section = sections.getOrNull(i) ?: continue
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
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val parent = MeasureSpec.getSize(heightSpec)
        val h = if (MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY) parent else heightFor(parent)
        if (w > 0 && parent > 0) {
            val scale = min(w / DESIGN_W, parent.toFloat() / DESIGN_H)
            if (MeasureSpec.getMode(heightSpec) != MeasureSpec.EXACTLY && scale != s) { s = scale; applyScale() }
        }
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    private fun applyScale() {
        for (i in 0 until childCount) {
            val item = getChildAt(i) as LinearLayout
            item.getChildAt(0).layoutParams = LayoutParams(px(26), px(26))
            (item.getChildAt(1) as TextView).setTextSize(TypedValue.COMPLEX_UNIT_PX, 15 * s)
            item.getChildAt(1).layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                .apply { topMargin = px(7); leftMargin = px(4); rightMargin = px(4) }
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
        private const val DESIGN_W = 1340f
        private const val DESIGN_H = 800f
        private const val HEIGHT = 84f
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
