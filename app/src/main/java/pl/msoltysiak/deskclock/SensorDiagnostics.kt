@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.Locale

/** One short, non-persistent sensor sample used only by the diagnostics dialog. */
object SensorDiagnostics {
    fun collect(context: Context, callback: (String) -> Unit) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val wanted = linkedMapOf(
            Sensor.TYPE_AMBIENT_TEMPERATURE to "Ambient temperature",
            Sensor.TYPE_PRESSURE to "Pressure",
            Sensor.TYPE_RELATIVE_HUMIDITY to "Relative humidity",
            Sensor.TYPE_LIGHT to "Light"
        )
        val values = HashMap<Int, FloatArray>()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) { values[e.sensor.type] = e.values.clone() }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        wanted.keys.forEach { type -> sm.getDefaultSensor(type)?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL) } }
        Handler(Looper.getMainLooper()).postDelayed({
            sm.unregisterListener(listener)
            callback(build(context, sm, wanted, values))
        }, 900L)
    }

    private fun build(
        context: Context,
        sm: SensorManager,
        wanted: Map<Int, String>,
        values: Map<Int, FloatArray>
    ): String {
        val sb = StringBuilder("\n\nCzujniki / Sensors:\n")
        wanted.forEach { (type, label) ->
            val sensor = sm.getDefaultSensor(type)
            val v = values[type]?.firstOrNull()
            val unit = when (type) {
                Sensor.TYPE_AMBIENT_TEMPERATURE -> "°C"
                Sensor.TYPE_PRESSURE -> "hPa"
                Sensor.TYPE_RELATIVE_HUMIDITY -> "%"
                Sensor.TYPE_LIGHT -> "lx"
                else -> ""
            }
            sb.append(label).append(": ")
            if (sensor == null) sb.append("not available")
            else if (v == null) sb.append("available, no sample")
            else sb.append(String.format(Locale.US, "%.1f %s", v, unit))
            sb.append('\n')
        }

        val hasBle = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        sb.append("BLE: ").append(if (hasBle) "supported" else "not supported")
        if (hasBle) {
            val canRead = Build.VERSION.SDK_INT < 31 || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            val enabled = if (canRead) try { BluetoothAdapter.getDefaultAdapter()?.isEnabled } catch (_: Throwable) { null } else null
            sb.append(", ").append(when (enabled) { true -> "enabled"; false -> "disabled"; null -> "state unavailable (permission/system)" })
        }
        sb.append("\n\nPełna lista / Full list (type, name, vendor, range, resolution, power):\n")
        val all = sm.getSensorList(Sensor.TYPE_ALL).sortedWith(compareBy<Sensor> { it.type }.thenBy { it.name })
        if (all.isEmpty()) sb.append("(none)\n")
        all.forEach { s ->
            sb.append(String.format(Locale.US, "%d | %s | %s | max=%.3f res=%.6f power=%.2f mA\n",
                s.type, s.name, s.vendor, s.maximumRange, s.resolution, s.power))
        }
        return sb.toString()
    }
}
