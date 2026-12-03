package pl.msoltysiak.deskclock

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale

/**
 * Lekki, działający offline słownik TERC. Dane pochodzą z oficjalnego rejestru e-TERYT GUS.
 * W assetach zachowujemy kolumny oficjalnego pliku: WOJ;POW;GMI;RODZ;NAZWA;NAZWA_DOD;STAN_NA.
 */
data class TerytUnit(
    val code: String,
    val name: String,
    val kind: String,
    val provinceCode: String,
    val countyCode: String
)

class TerytRepository private constructor(private val units: List<TerytUnit>) {
    val provinces: List<TerytUnit> = units.filter { it.code.length == 2 }.sortedBy { sortKey(it.name) }

    fun counties(provinceCode: String): List<TerytUnit> = units
        .filter { it.code.length == 4 && it.provinceCode == provinceCode }
        .sortedBy { sortKey(it.name) }

    fun municipalities(countyCode: String): List<TerytUnit> = units
        .filter { it.code.length == 7 && it.countyCode == countyCode }
        .sortedWith(compareBy<TerytUnit> { sortKey(it.name) }.thenBy { it.kind }.thenBy { it.code })

    fun unit(code: String): TerytUnit? = units.firstOrNull { it.code == code }

    private fun sortKey(value: String): String = value.lowercase(Locale("pl", "PL"))

    companion object {
        @Volatile private var cached: TerytRepository? = null

        fun get(context: Context): TerytRepository = cached ?: synchronized(this) {
            cached ?: TerytRepository(load(context)).also { cached = it }
        }

        private fun load(context: Context): List<TerytUnit> {
            val result = ArrayList<TerytUnit>()
            context.assets.open("teryt/TERC_Urzedowy_2026-07-17.csv").use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).useLines { lines ->
                    lines.drop(1).forEach { raw ->
                        val row = raw.removePrefix("\uFEFF").split(';')
                        if (row.size < 6) return@forEach
                        val woj = row[0].trim().padStart(2, '0').takeIf { it.length == 2 } ?: return@forEach
                        val pow = row[1].trim()
                        val gmi = row[2].trim()
                        val rodz = row[3].trim()
                        val name = row[4].trim()
                        val kind = row[5].trim()
                        if (name.isBlank()) return@forEach
                        val code = when {
                            pow.isBlank() -> woj
                            gmi.isBlank() -> woj + pow.padStart(2, '0')
                            rodz.isNotBlank() -> woj + pow.padStart(2, '0') + gmi.padStart(2, '0') + rodz
                            else -> return@forEach
                        }
                        result += TerytUnit(code, name, kind, woj, if (pow.isBlank()) "" else woj + pow.padStart(2, '0'))
                    }
                }
            }
            return result.distinctBy { it.code }
        }
    }
}
