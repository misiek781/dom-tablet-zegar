package pl.msoltysiak.deskclock

import org.json.JSONArray
import org.json.JSONObject

/** Identyfikatory elementów są częścią trwałego formatu JSON — nie zmieniać ich nazw. */
object LayoutElementId {
    const val CLOCK = "clock"
    const val DATE = "date"
    const val CALENDAR = "calendar"
    const val WARNING = "warning"
    const val MIN_MAX = "min_max"
    const val FORECAST = "forecast"
    const val TEMPERATURE = "temperature"
    const val STATUS = "status"
    const val PRESSURE = "pressure"
    const val WEATHER_ICON = "weather_icon"
    const val RADIO = "radio"
    const val NOW_PLAYING = "now_playing"

    val ALL = listOf(CLOCK, DATE, CALENDAR, WARNING, MIN_MAX, FORECAST, TEMPERATURE, STATUS, PRESSURE, WEATHER_ICON, RADIO, NOW_PLAYING)
}

object HorizontalAlignment {
    const val LEFT = "left"
    const val CENTER = "center"
    const val RIGHT = "right"

    val ALL = listOf(LEFT, CENTER, RIGHT)

    fun defaultFor(id: String): String = when (id) {
        LayoutElementId.DATE, LayoutElementId.CALENDAR -> LEFT
        else -> CENTER
    }

    fun validOrDefault(value: String?, id: String): String = value?.takeIf { it in ALL } ?: defaultFor(id)
}

object VerticalAlignment {
    const val TOP = "top"
    const val CENTER = "center"
    const val BOTTOM = "bottom"

    val ALL = listOf(TOP, CENTER, BOTTOM)

    fun validOrDefault(value: String?): String = value?.takeIf { it in ALL } ?: CENTER
}

data class LayoutItem(
    val id: String,
    var x: Float,
    var y: Float,
    var width: Float,
    var height: Float,
    var visible: Boolean,
    var z: Int,
    var horizontalAlign: String,
    var verticalAlign: String
) {
    fun copyMutable() = copy()

    fun sanitize() {
        width = width.coerceIn(MIN_SIZE, 1f)
        height = height.coerceIn(MIN_SIZE, 1f)
        x = x.coerceIn(0f, 1f - width)
        y = y.coerceIn(0f, 1f - height)
        horizontalAlign = HorizontalAlignment.validOrDefault(horizontalAlign, id)
        verticalAlign = VerticalAlignment.validOrDefault(verticalAlign)
    }

    companion object {
        const val MIN_SIZE = 0.035f
    }
}

class ClockLayout(val items: MutableList<LayoutItem>) {
    fun item(id: String): LayoutItem? = items.firstOrNull { it.id == id }

    fun deepCopy(): ClockLayout = ClockLayout(items.map { it.copyMutable() }.toMutableList())

    fun normalizeLayers() {
        items.sortedWith(compareBy<LayoutItem> { it.z }.thenBy { LayoutElementId.ALL.indexOf(it.id) })
            .forEachIndexed { index, item -> item.z = index }
    }

    fun toJson(): String {
        normalizeLayers()
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject().apply {
                put("id", item.id)
                put("x", item.x.toDouble())
                put("y", item.y.toDouble())
                put("w", item.width.toDouble())
                put("h", item.height.toDouble())
                put("visible", item.visible)
                put("z", item.z)
                put("horizontalAlign", item.horizontalAlign)
                put("verticalAlign", item.verticalAlign)
            })
        }
        return JSONObject().put("version", 2).put("items", array).toString()
    }

    companion object {
        /** Domyślny układ odwzorowujący dostarczone zdjęcie. */
        fun default(): ClockLayout = ClockLayout(mutableListOf(
            LayoutItem(LayoutElementId.WEATHER_ICON, 0.30f, 0.025f, 0.40f, 0.42f, true, 0,
                HorizontalAlignment.CENTER, VerticalAlignment.CENTER),
            LayoutItem(LayoutElementId.CLOCK,        0.00f, 0.00f,  1.00f, 0.45f, true, 1,
                HorizontalAlignment.CENTER, VerticalAlignment.CENTER),
            LayoutItem(LayoutElementId.DATE,         0.00f, 0.46f,  0.73f, 0.065f, true, 2,
                HorizontalAlignment.LEFT, VerticalAlignment.CENTER),
            LayoutItem(LayoutElementId.CALENDAR,     0.00f, 0.53f,  0.73f, 0.065f, true, 3,
                HorizontalAlignment.LEFT, VerticalAlignment.CENTER),
            LayoutItem(LayoutElementId.WARNING,      0.00f, 0.605f, 0.73f, 0.055f, true, 4,
                HorizontalAlignment.CENTER, VerticalAlignment.CENTER),
            LayoutItem(LayoutElementId.MIN_MAX,      0.00f, 0.68f,  0.20f, 0.30f, true, 5,
                HorizontalAlignment.CENTER, VerticalAlignment.CENTER),
            LayoutItem(LayoutElementId.FORECAST,     0.20f, 0.68f,  0.53f, 0.225f, true, 6,
                HorizontalAlignment.CENTER, VerticalAlignment.CENTER),
            LayoutItem(LayoutElementId.STATUS,       0.20f, 0.91f,  0.28f, 0.075f, true, 7,
                HorizontalAlignment.CENTER, VerticalAlignment.CENTER),
            LayoutItem(LayoutElementId.PRESSURE,     0.48f, 0.91f,  0.25f, 0.075f, true, 8,
                HorizontalAlignment.CENTER, VerticalAlignment.CENTER),
            LayoutItem(LayoutElementId.TEMPERATURE,  0.74f, 0.49f,  0.26f, 0.495f, true, 9,
                HorizontalAlignment.CENTER, VerticalAlignment.CENTER),
            // Środek: y=0,225, czyli połowa domyślnego pola zegara (0..0,45).
            // Wymiary dają prawie kwadratowy obszar na typowych ekranach poziomych.
            LayoutItem(LayoutElementId.RADIO,        0.00f, 0.1625f, 0.07f, 0.125f, true, 10,
                HorizontalAlignment.CENTER, VerticalAlignment.CENTER),
            // „Teraz gra” jest domyślnie ukryty, żeby nie zasłonił istniejących układów;
            // włącza się go w edytorze.
            LayoutItem(LayoutElementId.NOW_PLAYING,  0.50f, 0.46f,  0.24f, 0.20f, false, 11,
                HorizontalAlignment.LEFT, VerticalAlignment.CENTER)
        ))

        fun fromJson(json: String?): ClockLayout {
            if (json.isNullOrBlank()) return default()
            return try {
                val source = JSONObject(json).getJSONArray("items")
                val parsed = LinkedHashMap<String, LayoutItem>()
                for (i in 0 until source.length()) {
                    val o = source.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    if (id !in LayoutElementId.ALL || parsed.containsKey(id)) continue
                    val item = LayoutItem(
                        id = id,
                        x = o.optDouble("x", 0.0).toFloat(),
                        y = o.optDouble("y", 0.0).toFloat(),
                        width = o.optDouble("w", 0.2).toFloat(),
                        height = o.optDouble("h", 0.1).toFloat(),
                        visible = o.optBoolean("visible", true),
                        z = o.optInt("z", i),
                        horizontalAlign = HorizontalAlignment.validOrDefault(
                            if (o.has("horizontalAlign")) o.optString("horizontalAlign") else null,
                            id
                        ),
                        verticalAlign = VerticalAlignment.validOrDefault(
                            if (o.has("verticalAlign")) o.optString("verticalAlign") else null
                        )
                    )
                    item.sanitize()
                    parsed[id] = item
                }
                val fallback = default()
                LayoutElementId.ALL.forEach { id ->
                    if (!parsed.containsKey(id)) fallback.item(id)?.let { parsed[id] = it.copyMutable() }
                }
                ClockLayout(parsed.values.toMutableList()).also { it.normalizeLayers() }
            } catch (_: Exception) {
                default()
            }
        }
    }
}
