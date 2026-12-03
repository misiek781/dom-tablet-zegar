package pl.msoltysiak.deskclock

import android.graphics.Color
import kotlin.math.roundToInt

/**
 * Sunrise/sunset-driven palette for the optional three-colour day-cycle background.
 * Transitions are deliberately broad, so the background never jumps at a phase boundary.
 */
object DayCycle {
    data class Colours(val top: Int, val middle: Int)
    private data class Stop(val minute: Double, val top: Int, val middle: Int)

    fun colours(now: Long, sunrise: Long, sunset: Long, intensityPercent: Int): Colours {
        if (sunrise <= 0L || sunset <= sunrise) return fallback(now, intensityPercent)
        val day = 24.0 * 60.0
        val nowMinute = ((now - startOfForecastDay(now, sunrise)) / 60_000.0).let {
            whilePositive(it, day)
        }
        val rise = (sunrise - startOfForecastDay(now, sunrise)) / 60_000.0
        val set = (sunset - startOfForecastDay(now, sunrise)) / 60_000.0

        val stops = listOf(
            Stop(0.0, nightTop, nightMid),
            Stop((rise - 100.0).coerceAtLeast(0.0), nightTop, nightMid),
            Stop((rise - 35.0).coerceAtLeast(0.0), Color.rgb(54, 45, 92), Color.rgb(88, 45, 74)),
            Stop(rise + 10.0, Color.rgb(244, 125, 73), Color.rgb(115, 76, 124)),
            Stop(rise + 75.0, Color.rgb(45, 122, 181), Color.rgb(30, 81, 133)),
            Stop((rise + 210.0).coerceAtMost(set - 150.0), Color.rgb(24, 111, 176), Color.rgb(15, 71, 124)),
            Stop((set - 110.0).coerceAtLeast(rise + 220.0), Color.rgb(31, 105, 165), Color.rgb(27, 69, 113)),
            Stop((set - 30.0).coerceAtLeast(rise + 240.0), Color.rgb(236, 115, 65), Color.rgb(122, 56, 86)),
            Stop(set + 20.0, Color.rgb(72, 48, 105), Color.rgb(51, 36, 77)),
            Stop(set + 95.0, nightTop, nightMid),
            Stop(day, nightTop, nightMid)
        ).sortedBy { it.minute }

        val pair = stops.zipWithNext().firstOrNull { nowMinute >= it.first.minute && nowMinute <= it.second.minute }
            ?: Pair(stops.last(), stops.first().copy(minute = day))
        val span = (pair.second.minute - pair.first.minute).coerceAtLeast(1.0)
        val t = ((nowMinute - pair.first.minute) / span).coerceIn(0.0, 1.0).toFloat()
        return applyIntensity(Colours(blend(pair.first.top, pair.second.top, t), blend(pair.first.middle, pair.second.middle, t)), intensityPercent)
    }

    private fun fallback(now: Long, intensityPercent: Int): Colours {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val m = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val q = when {
            m < 300 -> Colours(nightTop, nightMid)
            m < 450 -> Colours(Color.rgb(94, 61, 112), Color.rgb(92, 48, 80))
            m < 1080 -> Colours(Color.rgb(25, 105, 170), Color.rgb(16, 67, 118))
            m < 1200 -> Colours(Color.rgb(207, 97, 70), Color.rgb(105, 51, 83))
            else -> Colours(nightTop, nightMid)
        }
        return applyIntensity(q, intensityPercent)
    }

    private fun startOfForecastDay(now: Long, sunrise: Long): Long {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = sunrise }
        c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0)
        c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0)
        var start = c.timeInMillis
        if (now < start - 12L * 60L * 60L * 1000L) start -= 24L * 60L * 60L * 1000L
        return start
    }

    private fun whilePositive(v: Double, period: Double): Double {
        var x = v % period
        if (x < 0.0) x += period
        return x
    }

    private fun applyIntensity(c: Colours, intensityPercent: Int): Colours {
        val t = intensityPercent.coerceIn(0, 100) / 100f
        return Colours(blend(Color.BLACK, c.top, t), blend(Color.BLACK, c.middle, t))
    }

    private fun blend(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).roundToInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).roundToInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).roundToInt()
    )

    private val nightTop = Color.rgb(7, 21, 46)
    private val nightMid = Color.rgb(5, 11, 23)
}
