package pl.msoltysiak.deskclock

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.SimpleTimeZone

enum class WeatherKind {
    CLEAR, PARTLY, CLOUDY, FOG, DRIZZLE, RAIN, SLEET, SNOW, STORM;

    companion object {
        /** Kody WMO zwracane przez Open-Meteo. */
        fun of(code: Int): WeatherKind = when (code) {
            0 -> CLEAR
            1, 2 -> PARTLY
            3 -> CLOUDY
            45, 48 -> FOG
            in 51..57 -> DRIZZLE
            in 61..67, in 80..82 -> RAIN
            in 71..77, 85, 86 -> SNOW
            in 95..99 -> STORM
            else -> CLOUDY
        }

        fun byName(s: String?): WeatherKind? = values().firstOrNull { it.name == s }

        /**
         * Rodzaj opadu na podstawie ilości: deszcz (mm) vs śnieg (cm, przeliczony na wodę: cm * 10 / 7).
         * Gdy opadu nie ma w danych, a kod mówi o deszczu przy temperaturze bliskiej zera – korekta wg temperatury.
         */
        fun classify(code: Int, rainMm: Double, snowCm: Double, temp: Double?): WeatherKind {
            val base = of(code)
            if (base == STORM) return STORM
            val snowW = snowCm * 10.0 / 7.0
            val total = rainMm + snowW
            if (total >= 0.05) {
                val share = snowW / total
                return when {
                    share >= 0.7 -> SNOW
                    share <= 0.3 -> if (base == DRIZZLE) DRIZZLE else RAIN
                    else -> SLEET
                }
            }
            if ((base == RAIN || base == DRIZZLE) && temp != null) {
                if (temp <= 0.0) return SNOW
                if (temp <= 1.5) return SLEET
            }
            return base
        }
    }
}

/** Prognoza dzienna; [rain] = suma deszczu i przelotnych opadów w mm, [snow] = suma śniegu w cm. */
data class DayForecast(
    val date: String,
    val kind: WeatherKind,
    val tMax: Double,
    val tMin: Double,
    val rain: Double = 0.0,
    val snow: Double = 0.0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("date", date); put("kind", kind.name); put("tMax", tMax); put("tMin", tMin)
        if (rain > 0.0) put("rain", rain)
        if (snow > 0.0) put("snow", snow)
    }

    companion object {
        fun fromJson(j: JSONObject): DayForecast? = try {
            DayForecast(
                j.getString("date"),
                WeatherKind.byName(j.optString("kind")) ?: WeatherKind.CLOUDY,
                j.getDouble("tMax"), j.getDouble("tMin"),
                j.optDouble("rain", 0.0).takeUnless { it.isNaN() } ?: 0.0,
                j.optDouble("snow", 0.0).takeUnless { it.isNaN() } ?: 0.0
            )
        } catch (e: Exception) { null }
    }
}

/** Prognoza na pełną godzinę; [rainChance] w procentach albo null, gdy model jej nie podaje. */
data class HourForecast(val time: Long, val temp: Double, val kind: WeatherKind, val isDay: Boolean, val rainChance: Int?) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("time", time); put("temp", temp); put("kind", kind.name); put("isDay", isDay)
        if (rainChance != null) put("rainChance", rainChance)
    }

    companion object {
        fun fromJson(j: JSONObject): HourForecast? = try {
            HourForecast(
                j.getLong("time"), j.getDouble("temp"),
                WeatherKind.byName(j.optString("kind")) ?: WeatherKind.CLOUDY, j.optBoolean("isDay", true),
                if (j.has("rainChance")) j.getInt("rainChance") else null
            )
        } catch (e: Exception) { null }
    }
}

data class WeatherData(
    val temp: Double,
    val code: Int,
    val kind: WeatherKind,
    val isDay: Boolean,
    val cloudCover: Int,
    val precipitation: Double,
    val tMin: Double,
    val tMax: Double,
    val days: List<DayForecast>,
    val pressure: Double?,
    val pressureDelta3h: Double?,
    val sunrise: Long,
    val sunset: Long,
    val fetchedAt: Long,
    val transport: String,
    val locKey: String,
    val apparent: Double? = null,
    val hours: List<HourForecast> = emptyList(),
    /** Wiatr na 10 m w km/h; null = brak w danych (np. zapis ze starszej wersji). */
    val windSpeed: Double? = null,
    /** Skąd wieje wiatr, w stopniach (0 = z północy). */
    val windDirection: Int? = null
) {
    fun toJson(): String = JSONObject().apply {
        put("temp", temp); put("code", code); put("kind", kind.name); put("isDay", isDay); put("cover", cloudCover)
        put("precip", precipitation); put("tMin", tMin); put("tMax", tMax)
        put("days", JSONArray().apply { days.forEach { put(it.toJson()) } })
        if (pressure != null) put("pressure", pressure)
        if (pressureDelta3h != null) put("pressureDelta3h", pressureDelta3h)
        put("sunrise", sunrise); put("sunset", sunset)
        put("fetchedAt", fetchedAt); put("transport", transport); put("locKey", locKey)
        if (apparent != null) put("apparent", apparent)
        put("hours", JSONArray().apply { hours.forEach { put(it.toJson()) } })
        if (windSpeed != null) put("windSpeed", windSpeed)
        if (windDirection != null) put("windDirection", windDirection)
    }.toString()

    /** Kolejne dni po dacie [today] (yyyy-MM-dd). */
    fun nextDays(today: String, n: Int): List<DayForecast> = days.filter { it.date > today }.take(n)

    /** Najbliższe pełne godziny po chwili [now]. */
    fun nextHours(now: Long, n: Int): List<HourForecast> = hours.filter { it.time > now }.take(n)

    companion object {
        fun fromJson(s: String?): WeatherData? = try {
            if (s == null) null else {
                val j = JSONObject(s)
                val code = j.getInt("code")
                val days = ArrayList<DayForecast>()
                j.optJSONArray("days")?.let { a ->
                    for (i in 0 until a.length()) DayForecast.fromJson(a.getJSONObject(i))?.let { days.add(it) }
                }
                val hours = ArrayList<HourForecast>()
                j.optJSONArray("hours")?.let { a ->
                    for (i in 0 until a.length()) HourForecast.fromJson(a.getJSONObject(i))?.let { hours.add(it) }
                }
                WeatherData(
                    j.getDouble("temp"), code,
                    WeatherKind.byName(j.optString("kind")) ?: WeatherKind.of(code),
                    j.optBoolean("isDay", true),
                    j.optInt("cover", 0), j.optDouble("precip", 0.0), j.getDouble("tMin"),
                    j.getDouble("tMax"), days,
                    if (j.has("pressure") && !j.isNull("pressure")) j.optDouble("pressure") else null,
                    if (j.has("pressureDelta3h") && !j.isNull("pressureDelta3h")) j.optDouble("pressureDelta3h") else null,
                    j.optLong("sunrise", 0L), j.optLong("sunset", 0L),
                    j.optLong("fetchedAt", 0L), j.optString("transport", "-"),
                    j.optString("locKey", ""),
                    if (j.has("apparent")) j.optDouble("apparent") else null,
                    hours,
                    if (j.has("windSpeed") && !j.isNull("windSpeed")) j.optDouble("windSpeed").takeUnless { it.isNaN() } else null,
                    if (j.has("windDirection") && !j.isNull("windDirection")) j.optInt("windDirection") else null
                )
            }
        } catch (e: Exception) { null }
    }
}

data class City(val name: String, val detail: String, val lat: Double, val lon: Double, val countryCode: String)

object WeatherApi {

    fun locKey(lat: Double, lon: Double, model: String = "") =
        String.format(Locale.US, "%.3f,%.3f,%s", lat, lon, model)

    private fun arrD(o: JSONObject, k: String, i: Int): Double {
        val a = o.optJSONArray(k) ?: return 0.0
        return if (i < a.length() && !a.isNull(i)) a.optDouble(i, 0.0) else 0.0
    }

    /** Zwraca dane + czas serwera (nagłówek Date). Wywoływać poza wątkiem UI. */
    fun fetch(lat: Double, lon: Double, model: String, allowHttp: Boolean): Pair<WeatherData, Long> {
        val sb = StringBuilder()
        sb.append(String.format(Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f", lat, lon))
        sb.append("&current=temperature_2m,apparent_temperature,weather_code,is_day,cloud_cover,precipitation,rain,showers,snowfall,pressure_msl,wind_speed_10m,wind_direction_10m")
        sb.append("&hourly=pressure_msl,temperature_2m,weather_code,precipitation_probability,is_day")
        sb.append("&daily=weather_code,temperature_2m_max,temperature_2m_min,rain_sum,showers_sum,snowfall_sum,sunrise,sunset")
        sb.append("&timezone=auto&past_days=1&forecast_days=5")
        if (model.isNotBlank() && model != "best_match") sb.append("&models=").append(model)

        val r = Net.get(sb.toString(), allowHttp)
        val j = JSONObject(r.body)
        val cur = j.getJSONObject("current")
        val d = j.getJSONObject("daily")
        val hourly = j.optJSONObject("hourly")

        val temp = cur.getDouble("temperature_2m")
        val code = cur.optInt("weather_code", 3)
        val rain = cur.optDouble("rain", 0.0).let { if (it.isNaN()) 0.0 else it } +
            cur.optDouble("showers", 0.0).let { if (it.isNaN()) 0.0 else it }
        val snow = cur.optDouble("snowfall", 0.0).let { if (it.isNaN()) 0.0 else it }
        val kind = WeatherKind.classify(code, rain, snow, temp)
        val currentTime = cur.optString("time", "")

        val dates = d.getJSONArray("time")
        val today = currentTime.take(10)
        var todayIndex = 0
        val days = ArrayList<DayForecast>()
        for (i in 0 until dates.length()) {
            if (dates.optString(i) == today) todayIndex = i
            val dc = d.optJSONArray("weather_code")?.optInt(i, 3) ?: 3
            val dayRain = arrD(d, "rain_sum", i) + arrD(d, "showers_sum", i)
            val daySnow = arrD(d, "snowfall_sum", i)
            val dk = WeatherKind.classify(dc, dayRain, daySnow, null)
            days.add(DayForecast(dates.getString(i), dk,
                arrD(d, "temperature_2m_max", i), arrD(d, "temperature_2m_min", i), dayRain, daySnow))
        }

        val pressure = if (cur.has("pressure_msl") && !cur.isNull("pressure_msl")) cur.optDouble("pressure_msl") else Double.NaN
        var pressureDelta: Double? = null
        if (!pressure.isNaN() && hourly != null && currentTime.isNotBlank()) {
            val ht = hourly.optJSONArray("time")
            val hp = hourly.optJSONArray("pressure_msl")
            if (ht != null && hp != null) {
                val key = currentTime.take(13)
                var idx = -1
                for (i in 0 until ht.length()) if (ht.optString(i).take(13) <= key) idx = i
                val old = idx - 3
                if (old >= 0 && !hp.isNull(old)) pressureDelta = pressure - hp.optDouble(old)
            }
        }
        val offsetMs = j.optInt("utc_offset_seconds", 0) * 1000
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply {
            timeZone = SimpleTimeZone(offsetMs, "forecast")
        }
        val sunrise = try { iso.parse(d.optJSONArray("sunrise")?.optString(todayIndex) ?: "")?.time ?: 0L } catch (_: Exception) { 0L }
        val sunset = try { iso.parse(d.optJSONArray("sunset")?.optString(todayIndex) ?: "")?.time ?: 0L } catch (_: Exception) { 0L }

        val apparent = cur.optDouble("apparent_temperature").takeUnless { it.isNaN() }
        val windSpeed = if (cur.isNull("wind_speed_10m")) null else cur.optDouble("wind_speed_10m").takeUnless { it.isNaN() }
        val windDirection = if (cur.isNull("wind_direction_10m")) null
            else cur.optDouble("wind_direction_10m").takeUnless { it.isNaN() }?.let { Math.round(it).toInt() }
        val hours = if (hourly == null) emptyList() else parseHours(hourly, iso, currentTime)

        val data = WeatherData(
            temp = temp,
            code = code,
            kind = kind,
            isDay = cur.optInt("is_day", 1) == 1,
            cloudCover = cur.optInt("cloud_cover", 0),
            precipitation = cur.optDouble("precipitation", 0.0).let { if (it.isNaN()) 0.0 else it },
            tMin = arrD(d, "temperature_2m_min", todayIndex),
            tMax = arrD(d, "temperature_2m_max", todayIndex),
            days = days,
            pressure = if (pressure.isNaN()) null else pressure,
            pressureDelta3h = pressureDelta,
            sunrise = sunrise,
            sunset = sunset,
            fetchedAt = System.currentTimeMillis(),
            transport = r.transport,
            locKey = locKey(lat, lon, model),
            apparent = apparent,
            hours = hours,
            windSpeed = windSpeed,
            windDirection = windDirection
        )
        Diag.log(String.format(Locale.US, "Pogoda: kod %d, deszcz %.1f mm, śnieg %.1f cm → %s", code, rain, snow, kind.name))
        return Pair(data, r.date)
    }

    /** Godziny od bieżącej do [MAX_HOURS] naprzód: zapas na przerwę w internecie bez rozdmuchiwania zapisu. */
    private fun parseHours(hourly: JSONObject, iso: SimpleDateFormat, currentTime: String): List<HourForecast> {
        val times = hourly.optJSONArray("time") ?: return emptyList()
        val temps = hourly.optJSONArray("temperature_2m") ?: return emptyList()
        val codes = hourly.optJSONArray("weather_code")
        val chances = hourly.optJSONArray("precipitation_probability")
        val day = hourly.optJSONArray("is_day")
        // Czas z odpowiedzi, bo zegar tabletu po zimnym starcie może być błędny.
        val from = (try { iso.parse(currentTime)?.time } catch (_: Exception) { null } ?: TimeSource.now()) - 3_600_000L
        val out = ArrayList<HourForecast>()
        for (i in 0 until times.length()) {
            if (out.size >= MAX_HOURS) break
            val time = try { iso.parse(times.optString(i))?.time } catch (_: Exception) { null } ?: continue
            if (time < from || i >= temps.length() || temps.isNull(i)) continue
            val temp = temps.optDouble(i)
            val chance = if (chances != null && i < chances.length() && !chances.isNull(i)) chances.optInt(i) else null
            out += HourForecast(time, temp, WeatherKind.classify(codes?.optInt(i, 3) ?: 3, 0.0, 0.0, temp), day?.optInt(i, 1) != 0, chance)
        }
        return out
    }

    /** 48 h: sekcja Pogoda pokazuje 24 godziny, reszta to zapas na przerwę w internecie. */
    private const val MAX_HOURS = 48

    fun searchCity(query: String, allowHttp: Boolean): List<City> {
        val lang = if (Locale.getDefault().language == "pl") "pl" else "en"
        val url = "https://geocoding-api.open-meteo.com/v1/search?count=10&format=json&language=" +
            lang + "&name=" + URLEncoder.encode(query.trim(), "UTF-8")
        val j = JSONObject(Net.get(url, allowHttp).body)
        val arr = j.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<City>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val detail = listOf(o.optString("admin1", ""), o.optString("country", ""))
                .filter { it.isNotBlank() }.joinToString(", ")
            out.add(City(o.optString("name", "?"), detail, o.getDouble("latitude"), o.getDouble("longitude"),
                o.optString("country_code", "").uppercase(Locale.US)))
        }
        return out
    }
}
