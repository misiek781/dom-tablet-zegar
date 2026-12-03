package pl.msoltysiak.deskclock

import android.app.Activity
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Jasność ekranu: Auto (czujnik światła), Harmonogram, Stała.
 * Zmiany są płynne (krokami), czujnik wygładzany – bez migotania.
 * onDim(alphaNakładki, czyCiemno)
 */
class BrightnessController(
    private val activity: Activity,
    private val prefs: Prefs,
    private val onDim: (Float, Boolean) -> Unit
) : SensorEventListener {

    private val sm = activity.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val light: Sensor? = sm.getDefaultSensor(Sensor.TYPE_LIGHT)
    private var smoothLux = -1f
    private var applied = -1f
    private var overlay = 0f
    private var registered = false
    var isDark = false
        private set

    init {
        Status.hasLightSensor = light != null
    }

    fun start() {
        if (light != null && prefs.brightMode == "auto" && !registered) {
            sm.registerListener(this, light, SensorManager.SENSOR_DELAY_NORMAL)
            registered = true
        }
        update(true)
    }

    fun stop() {
        if (registered) sm.unregisterListener(this)
        registered = false
    }

    override fun onSensorChanged(e: SensorEvent) {
        val lux = e.values[0]
        Status.lastLux = lux
        smoothLux = if (smoothLux < 0f) lux else smoothLux + (lux - smoothLux) * 0.15f
    }

    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}

    fun inNightWindow(): Boolean {
        val cal = Calendar.getInstance().apply { timeInMillis = TimeSource.now() }
        val m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val f = prefs.nightFrom
        val to = prefs.nightTo
        return when {
            f == to -> false
            f < to -> m in f until to
            else -> m >= f || m < to
        }
    }

    /** Wywoływane co ~0,5 s. */
    fun update(immediate: Boolean = false) {
        val minL = prefs.brightMin / 100f
        val maxL = max(prefs.brightMax / 100f, minL)
        val night = inNightWindow()
        var mode = prefs.brightMode
        if (mode == "auto" && light == null) mode = "schedule"

        var level: Float
        var dark: Boolean
        when (mode) {
            "fixed" -> { level = prefs.brightFixed / 100f; dark = false }
            "schedule" -> { level = if (night) prefs.nightLevel / 100f else maxL; dark = night }
            else -> {
                val ld = max(prefs.luxDark.toFloat(), 0.5f)
                val lb = max(prefs.luxBright.toFloat(), ld * 2f)
                val lux = if (smoothLux < 0f) lb else smoothLux
                val k = when {
                    lux <= ld -> 0f
                    lux >= lb -> 1f
                    else -> ((ln(lux) - ln(ld)) / (ln(lb) - ln(ld)))
                }
                level = minL + (maxL - minL) * k
                dark = lux <= ld
                if (prefs.nightCap && night) {
                    level = min(level, prefs.nightLevel / 100f)
                    dark = true
                }
            }
        }
        level = level.coerceIn(0.01f, 1f)
        isDark = dark
        val targetOverlay = if (dark) prefs.extraDim / 100f else 0f

        // płynne przejścia
        val step = if (immediate) 1f else 0.04f
        val newApplied = if (applied < 0f) level else applied + (level - applied).coerceIn(-step, step)
        val newOverlay = overlay + (targetOverlay - overlay).coerceIn(-step, step)

        if (applied < 0f || abs(newApplied - applied) > 0.001f) {
            applied = newApplied
            val lp = activity.window.attributes
            lp.screenBrightness = applied
            activity.window.attributes = lp
            Status.brightness = applied
        }
        if (abs(newOverlay - overlay) > 0.001f || immediate) {
            overlay = newOverlay
        }
        onDim(overlay, dark)
    }
}
