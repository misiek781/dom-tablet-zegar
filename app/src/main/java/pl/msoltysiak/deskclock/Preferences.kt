@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.content.Context
import android.content.res.TypedArray
import android.os.Build
import android.preference.DialogPreference
import android.preference.ListPreference
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.TimePicker
import java.util.Locale

/** Lista interwałów, która od razu przeprogramowuje alarm po zmianie wartości. */
class CalendarSyncPreference(context: Context, attrs: AttributeSet) : ListPreference(context, attrs) {
    override fun persistString(value: String?): Boolean {
        val previous = getPersistedString(null)
        val saved = super.persistString(value)
        if (saved && value != previous) CalendarSyncScheduler.schedule(context)
        return saved
    }
}

/** Suwak w oknie dialogowym (framework Androida nie ma publicznego SeekBarPreference). */
class SeekBarPreference(context: Context, attrs: AttributeSet) : DialogPreference(context, attrs) {
    private val minV: Int
    private val maxV: Int
    private val unit: String
    private var value = 0
    private var seek: SeekBar? = null

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.SeekBarPreference)
        minV = a.getInt(R.styleable.SeekBarPreference_minValue, 0)
        maxV = a.getInt(R.styleable.SeekBarPreference_maxValue, 100)
        unit = a.getString(R.styleable.SeekBarPreference_unitSuffix) ?: ""
        a.recycle()
    }

    override fun onCreateDialogView(): View {
        val pad = (20 * context.resources.displayMetrics.density).toInt()
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val label = TextView(context).apply {
            textSize = 24f
            gravity = Gravity.CENTER
            text = "$value$unit"
        }
        val sb = SeekBar(context).apply {
            max = maxV - minV
            progress = (value - minV).coerceIn(0, maxV - minV)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { label.text = "${p + minV}$unit" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        seek = sb
        box.addView(label)
        box.addView(sb, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return box
    }

    override fun onDialogClosed(positiveResult: Boolean) {
        super.onDialogClosed(positiveResult)
        val sb = seek ?: return
        if (positiveResult) {
            val v = sb.progress + minV
            if (callChangeListener(v)) {
                value = v
                persistInt(v)
                notifyChanged()
            }
        }
    }

    override fun onGetDefaultValue(a: TypedArray, index: Int): Any = a.getInt(index, 0)

    override fun onSetInitialValue(restorePersistedValue: Boolean, defaultValue: Any?) {
        value = if (restorePersistedValue) getPersistedInt(value) else {
            val d = (defaultValue as? Int) ?: minV
            persistInt(d)
            d
        }
    }

    override fun getSummary(): CharSequence = "$value$unit"
}

/** Wybór godziny; wartość = minuty od północy. */
class TimePreference(context: Context, attrs: AttributeSet) : DialogPreference(context, attrs) {
    private var minutes = 0
    private var picker: TimePicker? = null


    override fun onCreateDialogView(): View {
        val v = LayoutInflater.from(context).inflate(R.layout.pref_time, null)
        val tp = v.findViewById<TimePicker>(R.id.time_picker)
        tp.setIs24HourView(true)
        if (Build.VERSION.SDK_INT >= 23) {
            tp.hour = minutes / 60
            tp.minute = minutes % 60
        } else {
            tp.currentHour = minutes / 60
            tp.currentMinute = minutes % 60
        }
        picker = tp
        return v
    }

    override fun onDialogClosed(positiveResult: Boolean) {
        super.onDialogClosed(positiveResult)
        val tp = picker ?: return
        if (positiveResult) {
            tp.clearFocus()
            val h = if (Build.VERSION.SDK_INT >= 23) tp.hour else tp.currentHour
            val m = if (Build.VERSION.SDK_INT >= 23) tp.minute else tp.currentMinute
            val v = h * 60 + m
            if (callChangeListener(v)) {
                minutes = v
                persistInt(v)
                notifyChanged()
            }
        }
    }

    override fun onGetDefaultValue(a: TypedArray, index: Int): Any = a.getInt(index, 0)

    override fun onSetInitialValue(restorePersistedValue: Boolean, defaultValue: Any?) {
        minutes = if (restorePersistedValue) getPersistedInt(minutes) else {
            val d = (defaultValue as? Int) ?: 0
            persistInt(d)
            d
        }
    }

    override fun getSummary(): CharSequence = String.format(Locale.US, "%02d:%02d", minutes / 60, minutes % 60)
}
