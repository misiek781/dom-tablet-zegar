package pl.msoltysiak.deskclock

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/** Pora krajobrazu: kolory warstw, krycie gwiazd i siła przyciemnienia pod napisami Panoramy. */
enum class SkyPhase(
    val skyTop: Int, val skyMiddle: Int, val skyBottom: Int,
    val farMountains: Int, val nearMountains: Int, val forest: Int,
    val lakeTop: Int, val lakeBottom: Int,
    val stars: Float, val scrim: Float
) {
    NIGHT(0xFF06101F.toInt(), 0xFF0F2447.toInt(), 0xFF23426D.toInt(), 0xFF1C3359.toInt(), 0xFF13274B.toInt(),
        0xFF0A1731.toInt(), 0xFF132B52.toInt(), 0xFF040B19.toInt(), 1f, 0.06f),
    DUSK(0xFF16204C.toInt(), 0xFF584878.toInt(), 0xFFE08763.toInt(), 0xFF4A4570.toInt(), 0xFF2E2D55.toInt(),
        0xFF151935.toInt(), 0xFF3B3A69.toInt(), 0xFF0B1026.toInt(), 0.35f, 0.18f),
    DAY(0xFF3A72AD.toInt(), 0xFF79ABD4.toInt(), 0xFFCFE5F1.toInt(), 0xFF7C9BB7.toInt(), 0xFF55769A.toInt(),
        0xFF203650.toInt(), 0xFF6A94BA.toInt(), 0xFF1A3150.toInt(), 0f, 0.34f),
    DAWN(0xFF2E4A82.toInt(), 0xFFA387A3.toInt(), 0xFFF2B178.toInt(), 0xFF7B7D9C.toInt(), 0xFF53587E.toInt(),
        0xFF22253E.toInt(), 0xFF88849F.toInt(), 0xFF1D2240.toInt(), 0f, 0.24f)
}

/** Położenie słońca lub księżyca w układzie projektu 1340×800 oraz pora dnia. */
class SkyState(val phase: SkyPhase, val isSun: Boolean, val lowSun: Boolean, val x: Float, val y: Float)

object SkyModel {
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
    /** Poniżej tej wysokości słońca trwa świt albo zmierzch. */
    private const val LOW_SUN = 0.35

    /**
     * [sunrise] i [sunset] pochodzą z ostatniej prognozy, być może sprzed kilku dni, więc są przesuwane
     * o pełne doby do dnia z [now]. Bez danych: wschód 6:00 i zachód 18:00 czasu tabletu.
     */
    fun at(now: Long, sunrise: Long, sunset: Long): SkyState {
        var rise = sunrise
        var set = sunset
        if (rise <= 0L || set <= rise || set - rise >= DAY) {
            rise = java.util.Calendar.getInstance().run {
                timeInMillis = now
                set(java.util.Calendar.HOUR_OF_DAY, 6); set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
                timeInMillis
            }
            set = rise + 12 * HOUR
        }
        // Najbliższe południe słoneczne wyznacza dobę, więc strefa czasowa nie ma znaczenia.
        val noon = rise + (set - rise) / 2
        val shift = floor((now - noon).toDouble() / DAY + 0.5).toLong() * DAY
        rise += shift
        set += shift

        if (now in rise..set) {
            val t = (now - rise).toDouble() / (set - rise)
            val elevation = sin(PI * t)
            val phase = when {
                elevation > LOW_SUN -> SkyPhase.DAY
                t < 0.5 -> SkyPhase.DAWN
                else -> SkyPhase.DUSK
            }
            return SkyState(phase, true, elevation < LOW_SUN, x(t), (400 - elevation * 210).toFloat())
        }
        val nightStart = if (now > set) set else set - DAY
        val nightEnd = if (now > set) rise + DAY else rise
        val t = (now - nightStart).toDouble() / (nightEnd - nightStart)
        val phase = if (now - nightStart <= HOUR || nightEnd - now <= HOUR) SkyPhase.DUSK else SkyPhase.NIGHT
        return SkyState(phase, false, false, x(t), (400 - sin(PI * t) * 300).toFloat())
    }

    private fun x(t: Double) = (140 + t * 1060).toFloat()
}
