package pl.msoltysiak.deskclock

import org.json.JSONArray
import org.json.JSONObject
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Wspólny model niezależny od dostawcy; później można dodać np. MeteoAlarm. */
data class WeatherWarning(
    val id: String,
    val eventName: String,
    val level: Int,
    val probability: String,
    val validFrom: Long,
    val validTo: Long,
    val body: String,
    val comment: String,
    val office: String,
    val territorialPrefixes: List<String>,
    val sourceName: String
) {
    fun displayLine(): String {
        val probabilityText = probability.trim().removeSuffix("%")
        return if (probabilityText.isBlank()) eventName else "$eventName; $probabilityText%"
    }

    fun appliesTo(municipalityCode: String): Boolean = territorialPrefixes.any { prefix ->
        prefix.isNotBlank() && municipalityCode.startsWith(prefix)
    }

    /**
     * Pokazujemy tylko ostrzeżenia niewygasłe, które już trwają albo rozpoczną się
     * najpóźniej do końca jutrzejszego dnia w strefie Europe/Warsaw.
     */
    fun isVisible(now: Long): Boolean = validTo > now && validFrom <= ImgwTime.endOfTomorrow(now)

    fun isOngoing(now: Long): Boolean = now >= validFrom && now <= validTo

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("eventName", eventName); put("level", level); put("probability", probability)
        put("validFrom", validFrom); put("validTo", validTo); put("body", body); put("comment", comment)
        put("office", office); put("sourceName", sourceName)
        put("territorialPrefixes", JSONArray(territorialPrefixes))
    }

    companion object {
        fun fromJson(json: JSONObject): WeatherWarning? = try {
            val prefixes = ArrayList<String>()
            val a = json.optJSONArray("territorialPrefixes") ?: JSONArray()
            for (i in 0 until a.length()) a.optString(i).digitsOnly().takeIf { it.isNotBlank() }?.let(prefixes::add)
            WeatherWarning(
                json.optString("id"), json.optString("eventName"), json.optInt("level", 1),
                json.optString("probability"), json.getLong("validFrom"), json.getLong("validTo"),
                json.optString("body"), json.optString("comment"), json.optString("office"),
                prefixes, json.optString("sourceName", ImgwWarningSource.SOURCE_NAME)
            )
        } catch (_: Exception) { null }
    }
}

interface WarningSource {
    val sourceName: String
    fun fetch(url: String, countyCode: String, allowHttp: Boolean): List<WeatherWarning>
}

/** Parser publicznego endpointu warningsmeteo IMGW-PIB. */
class ImgwWarningSource : WarningSource {
    override val sourceName: String = SOURCE_NAME

    override fun fetch(url: String, countyCode: String, allowHttp: Boolean): List<WeatherWarning> {
        require(url.startsWith("https://") || (allowHttp && url.startsWith("http://"))) { "Nieprawidłowy adres API" }
        val response = Net.get(url, allowHttp)
        val array = JSONArray(response.body)
        val result = ArrayList<WeatherWarning>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val prefixes = ArrayList<String>()
            val teryt = o.optJSONArray("teryt") ?: JSONArray()
            for (j in 0 until teryt.length()) {
                teryt.optString(j).digitsOnly().takeIf { it.isNotBlank() }?.let(prefixes::add)
            }
            val warning = try {
                WeatherWarning(
                    id = o.optString("id", "imgw-$i"),
                    eventName = o.optString("nazwa_zdarzenia"),
                    level = o.optString("stopien", "1").toIntOrNull()?.coerceAtLeast(1) ?: 1,
                    probability = o.optString("prawdopodobienstwo"),
                    validFrom = ImgwTime.parse(o.optString("obowiazuje_od")),
                    validTo = ImgwTime.parse(o.optString("obowiazuje_do")),
                    body = o.optString("tresc"),
                    comment = o.optString("komentarz"),
                    office = o.optString("biuro"),
                    territorialPrefixes = prefixes.distinct(),
                    sourceName = sourceName
                )
            } catch (_: Exception) { null }
            val concernsCounty = warning?.territorialPrefixes?.any { prefix ->
                countyCode.startsWith(prefix) || prefix.startsWith(countyCode)
            } == true
            if (warning != null && warning.eventName.isNotBlank() && concernsCounty) result += warning
        }
        return result.sortedWith(compareByDescending<WeatherWarning> { it.level }.thenBy { it.validFrom }.thenBy { it.eventName })
    }

    companion object { const val SOURCE_NAME = "IMGW-PIB" }
}

object ImgwTime {
    private const val PATTERN = "yyyy-MM-dd HH:mm:ss"
    private val warsaw: TimeZone = TimeZone.getTimeZone("Europe/Warsaw")

    /** API nie przekazuje offsetu; zgodnie z semantyką IMGW interpretujemy zapis jako czas polski. */
    fun parse(value: String): Long {
        val formatter = SimpleDateFormat(PATTERN, Locale.US).apply {
            isLenient = false
            timeZone = warsaw
        }
        return formatter.parse(value)?.time ?: throw ParseException(value, 0)
    }

    fun format(value: Long): String = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).apply {
        timeZone = warsaw
    }.format(Date(value))

    fun formatClock(value: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).apply {
        timeZone = warsaw
    }.format(Date(value))

    fun endOfToday(now: Long): Long = Calendar.getInstance(warsaw).apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 23)
        set(Calendar.MINUTE, 59)
        set(Calendar.SECOND, 59)
        set(Calendar.MILLISECOND, 999)
    }.timeInMillis

    fun endOfTomorrow(now: Long): Long = Calendar.getInstance(warsaw).apply {
        timeInMillis = now
        add(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 23)
        set(Calendar.MINUTE, 59)
        set(Calendar.SECOND, 59)
        set(Calendar.MILLISECOND, 999)
    }.timeInMillis

    fun isTomorrow(value: Long, now: Long): Boolean {
        val tomorrow = Calendar.getInstance(warsaw).apply {
            timeInMillis = now
            add(Calendar.DAY_OF_MONTH, 1)
        }
        val checked = Calendar.getInstance(warsaw).apply { timeInMillis = value }
        return checked.get(Calendar.ERA) == tomorrow.get(Calendar.ERA) &&
            checked.get(Calendar.YEAR) == tomorrow.get(Calendar.YEAR) &&
            checked.get(Calendar.DAY_OF_YEAR) == tomorrow.get(Calendar.DAY_OF_YEAR)
    }
}

object WeatherWarningOrder {
    /** Trwające: najwyższy stopień pierwszy. Przyszłe: najbliższy początek pierwszy. */
    fun at(now: Long): Comparator<WeatherWarning> = Comparator { first, second ->
        val firstFuture = first.validFrom > now
        val secondFuture = second.validFrom > now
        when {
            firstFuture != secondFuture -> if (firstFuture) 1 else -1
            !firstFuture -> {
                val byLevel = second.level.compareTo(first.level)
                if (byLevel != 0) byLevel else {
                    val byStart = first.validFrom.compareTo(second.validFrom)
                    if (byStart != 0) byStart else first.eventName.compareTo(second.eventName)
                }
            }
            else -> {
                val byStart = first.validFrom.compareTo(second.validFrom)
                if (byStart != 0) byStart else {
                    val byLevel = second.level.compareTo(first.level)
                    if (byLevel != 0) byLevel else first.eventName.compareTo(second.eventName)
                }
            }
        }
    }
}

object WeatherWarningCache {
    fun toJson(warnings: List<WeatherWarning>): String = JSONArray().apply {
        warnings.forEach { put(it.toJson()) }
    }.toString()

    fun fromJson(value: String?): List<WeatherWarning> = try {
        val array = JSONArray(value ?: "[]")
        (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(WeatherWarning::fromJson) }
    } catch (_: Exception) { emptyList() }
}

private fun String.digitsOnly(): String = filter { it in '0'..'9' }
