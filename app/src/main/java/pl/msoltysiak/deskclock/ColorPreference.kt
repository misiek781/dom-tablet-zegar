@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.content.Context
import android.content.res.TypedArray
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.preference.DialogPreference
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale

/** Próbnik kolorów działający od Androida 4.4: paleta + suwaki HSV + pole HEX. */
class ColorPreference(context: Context, attrs: AttributeSet) : DialogPreference(context, attrs) {

    private var color = Color.WHITE
    private var work = Color.WHITE
    private var updating = false

    private var preview: View? = null
    private var hex: EditText? = null
    private var sH: SeekBar? = null
    private var sS: SeekBar? = null
    private var sV: SeekBar? = null

    private val palette = intArrayOf(
        0xFFFFFFFF.toInt(), 0xFFEAF0FF.toInt(), 0xFFBDBDBD.toInt(), 0xFF757575.toInt(),
        0xFF212121.toInt(), 0xFF000000.toInt(), 0xFF13284A.toInt(), 0xFF070D1C.toInt(),
        0xFF1E88E5.toInt(), 0xFF4FC3F7.toInt(), 0xFF26A69A.toInt(), 0xFF66BB6A.toInt(),
        0xFFFFEE58.toInt(), 0xFFFFA726.toInt(), 0xFFEF5350.toInt(), 0xFFAB47BC.toInt()
    )

    private fun dp(v: Float) = (v * context.resources.displayMetrics.density).toInt()

    override fun onCreateDialogView(): View {
        work = color
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(12f), dp(20f), dp(8f))
        }
        val pv = View(context)
        root.addView(pv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48f)))
        preview = pv

        // paleta: 2 rzędy po 8
        for (row in 0 until 2) {
            val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for (col in 0 until 8) {
                val c = palette[row * 8 + col]
                val sw = View(context)
                sw.background = GradientDrawable().apply {
                    setColor(c); cornerRadius = dp(4f).toFloat(); setStroke(dp(1f), 0xFF888888.toInt())
                }
                sw.setOnClickListener { setWork(c, true) }
                val lp = LinearLayout.LayoutParams(0, dp(34f), 1f)
                lp.setMargins(dp(2f), dp(4f), dp(2f), 0)
                line.addView(sw, lp)
            }
            root.addView(line)
        }

        sH = slider(root, R.string.color_hue, 360)
        sS = slider(root, R.string.color_sat, 100)
        sV = slider(root, R.string.color_val, 100)

        val hexLabel = TextView(context).apply { setText(R.string.color_hex); setPadding(0, dp(10f), 0, 0) }
        root.addView(hexLabel)
        val et = EditText(context).apply {
            setSingleLine()
            filters = arrayOf<InputFilter>(InputFilter.LengthFilter(9))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (updating) return
                    val t = s?.toString()?.trim() ?: return
                    val p = parse(t) ?: return
                    setWork(p, false)
                }
            })
        }
        root.addView(et)
        hex = et

        setWork(color, true)
        return ScrollView(context).apply { addView(root) }
    }

    private fun slider(root: LinearLayout, label: Int, max: Int): SeekBar {
        val tv = TextView(context).apply { setText(label); setPadding(0, dp(10f), 0, 0) }
        root.addView(tv)
        val sb = SeekBar(context).apply {
            this.max = max
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser || updating) return
                    val hsv = floatArrayOf(
                        (sH?.progress ?: 0).toFloat(),
                        (sS?.progress ?: 0) / 100f,
                        (sV?.progress ?: 0) / 100f
                    )
                    setWork(Color.HSVToColor(hsv), false, fromSliders = true)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        root.addView(sb, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return sb
    }

    private fun setWork(c: Int, updateHex: Boolean, fromSliders: Boolean = false) {
        work = c or 0xFF000000.toInt()
        updating = true
        preview?.background = GradientDrawable().apply {
            setColor(work); cornerRadius = dp(6f).toFloat(); setStroke(dp(1f), 0xFF888888.toInt())
        }
        if (!fromSliders) {
            val hsv = FloatArray(3)
            Color.colorToHSV(work, hsv)
            sH?.progress = hsv[0].toInt()
            sS?.progress = (hsv[1] * 100).toInt()
            sV?.progress = (hsv[2] * 100).toInt()
        }
        if (updateHex || fromSliders) {
            hex?.setText(toHex(work))
            hex?.setSelection(hex?.text?.length ?: 0)
        }
        updating = false
    }

    private fun parse(t: String): Int? {
        val s = if (t.startsWith("#")) t else "#$t"
        if (s.length != 7 && s.length != 9) return null
        return try { Color.parseColor(s) } catch (e: Exception) { null }
    }

    private fun toHex(c: Int) = String.format(Locale.US, "#%06X", c and 0xFFFFFF)

    override fun onDialogClosed(positiveResult: Boolean) {
        super.onDialogClosed(positiveResult)
        if (positiveResult && callChangeListener(work)) {
            color = work
            persistInt(work)
            notifyChanged()
        }
        preview = null; hex = null; sH = null; sS = null; sV = null
    }

    override fun onGetDefaultValue(a: TypedArray, index: Int): Any {
        val s = a.getString(index)
        if (s != null) {
            try { return Color.parseColor(s) } catch (e: Exception) { }
        }
        return a.getInt(index, Color.WHITE)
    }

    override fun onSetInitialValue(restorePersistedValue: Boolean, defaultValue: Any?) {
        color = if (restorePersistedValue) getPersistedInt(color) else {
            val d = (defaultValue as? Int) ?: Color.WHITE
            persistInt(d)
            d
        }
    }

    override fun getSummary(): CharSequence = toHex(color)
}
