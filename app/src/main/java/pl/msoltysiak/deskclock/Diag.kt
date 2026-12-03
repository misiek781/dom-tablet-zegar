package pl.msoltysiak.deskclock

import android.content.Context
import android.content.SharedPreferences
import android.preference.PreferenceManager
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Prosty dziennik zdarzeń widoczny w Ustawienia → Diagnostyka. */
object Diag {
    private var sp: SharedPreferences? = null
    private const val KEY = "diag_log"

    @Suppress("DEPRECATION")
    fun init(c: Context) {
        sp = PreferenceManager.getDefaultSharedPreferences(c.applicationContext)
    }

    @Synchronized
    fun log(msg: String, sync: Boolean = false) {
        Log.i("DeskClock", msg)
        val p = sp ?: return
        val ts = SimpleDateFormat("dd.MM HH:mm:ss", Locale.US).format(Date())
        val old = p.getString(KEY, "") ?: ""
        val lines = (listOf("$ts  $msg") + old.split("\n").filter { it.isNotBlank() }).take(60)
        val ed = p.edit().putString(KEY, lines.joinToString("\n"))
        if (sync) ed.commit() else ed.apply()
    }

    fun text(): String = sp?.getString(KEY, "") ?: ""

    fun clear() {
        sp?.edit()?.remove(KEY)?.apply()
    }
}

/** Bieżący stan – do ekranu diagnostyki. */
object Status {
    @Volatile var lastLux: Float = -1f
    @Volatile var hasLightSensor: Boolean = false
    @Volatile var effectsQuality: Float = 1f
    @Volatile var lastTransport: String = "-"
    @Volatile var lastError: String = "-"
    @Volatile var lastFetch: Long = 0L
    @Volatile var location: String = "-"
    @Volatile var brightness: Float = -1f
}
