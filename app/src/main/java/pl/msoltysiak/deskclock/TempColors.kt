package pl.msoltysiak.deskclock

import kotlin.math.roundToInt

/** Kolor temperatury – osobny odcień dla każdego pełnego stopnia od -25 do +40°C. */
object TempColors {
    private val stops = arrayOf(
        intArrayOf(-25, 123, 63, 224),  // fiolet
        intArrayOf(-15, 46, 76, 214),   // granat
        intArrayOf(-5, 74, 163, 255),   // błękit
        intArrayOf(0, 79, 224, 232),    // cyjan
        intArrayOf(10, 78, 212, 106),   // zieleń
        intArrayOf(20, 255, 222, 61),   // żółty
        intArrayOf(25, 255, 159, 45),   // pomarańcz
        intArrayOf(30, 255, 77, 46),    // czerwień
        intArrayOf(40, 176, 26, 58)     // bordo
    )

    private val table = IntArray(66) { i -> compute(i - 25) }

    private fun compute(t: Int): Int {
        for (i in 1 until stops.size) {
            val a = stops[i - 1]
            val b = stops[i]
            if (t <= b[0]) {
                val f = (t - a[0]).toFloat() / (b[0] - a[0])
                val r = (a[1] + (b[1] - a[1]) * f).roundToInt()
                val g = (a[2] + (b[2] - a[2]) * f).roundToInt()
                val bl = (a[3] + (b[3] - a[3]) * f).roundToInt()
                return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
            }
        }
        val l = stops.last()
        return (0xFF shl 24) or (l[1] shl 16) or (l[2] shl 8) or l[3]
    }

    fun of(temp: Double): Int {
        val t = temp.roundToInt().coerceIn(-25, 40)
        return table[t + 25]
    }
}
