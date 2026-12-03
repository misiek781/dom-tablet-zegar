package pl.msoltysiak.deskclock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Trwały format przenoszenia layoutu oraz lokalna historia bezpieczeństwa. */
data class LayoutBackup(val savedAt: Long, val layoutJson: String)

data class ImportedLayout(val bucket: String, val layout: ClockLayout)

object LayoutBuckets {
    const val TABLET_4_3 = "4:3"
    const val PHONE_20_9 = "20:9"
    const val OTHER = "other"

    fun forContext(context: Context): String {
        val metrics = context.resources.displayMetrics
        return forSize(metrics.widthPixels, metrics.heightPixels)
    }

    fun forSize(width: Int, height: Int): String {
        val short = minOf(width, height).coerceAtLeast(1).toFloat()
        val long = maxOf(width, height).coerceAtLeast(1).toFloat()
        val ratio = long / short
        return when {
            ratio in 1.20f..1.55f -> TABLET_4_3
            ratio in 2.05f..2.35f -> PHONE_20_9
            else -> OTHER
        }
    }

    fun displayName(bucket: String): String = when (bucket) {
        TABLET_4_3 -> "4:3"
        PHONE_20_9 -> "20:9"
        else -> "inne"
    }
}

object LayoutPersistence {
    private const val EXPORT_VERSION = 1
    private const val HISTORY_KEY = "layout_history_json_v1"
    private const val MAX_HISTORY = 30
    private const val MAX_FILE_CHARS = 512 * 1024
    private const val DEFAULT_PHONE_ASSET = "default_layout.json"
    private const val DEFAULT_TABLET_ASSET = "DeskClock-layout-4-3.json"
    private const val DEFAULT_OTHER_ASSET = "DeskClock-layout-inne.json"

    fun saveWithBackup(context: Context, newLayout: ClockLayout) {
        val prefs = Prefs(context)
        val previous = prefs.loadLayout().toJson()
        val history = loadHistory(context).toMutableList()
        history.add(0, LayoutBackup(System.currentTimeMillis(), previous))
        while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
        writeHistory(prefs, history)
        prefs.saveLayout(newLayout)
    }

    fun loadHistory(context: Context): List<LayoutBackup> {
        val prefs = Prefs(context)
        return try {
            val source = JSONArray(prefs.sp.getString(HISTORY_KEY, "[]") ?: "[]")
            val result = ArrayList<LayoutBackup>()
            for (index in 0 until minOf(source.length(), MAX_HISTORY)) {
                val item = source.optJSONObject(index) ?: continue
                val timestamp = item.optLong("savedAt", 0L)
                val json = item.optString("layout")
                if (timestamp > 0L && isLayoutJson(json)) result += LayoutBackup(timestamp, json)
            }
            result
        } catch (e: Exception) {
            Diag.log("Historia layoutu jest uszkodzona: ${e.message}")
            emptyList()
        }
    }

    private fun writeHistory(prefs: Prefs, history: List<LayoutBackup>) {
        val array = JSONArray()
        history.take(MAX_HISTORY).forEach { backup ->
            array.put(JSONObject().put("savedAt", backup.savedAt).put("layout", backup.layoutJson))
        }
        prefs.sp.edit().putString(HISTORY_KEY, array.toString()).apply()
    }

    fun exportJson(context: Context, layout: ClockLayout): String = JSONObject().apply {
        put("format", "DeskClockLayout")
        put("version", EXPORT_VERSION)
        put("bucket", LayoutBuckets.forContext(context))
        put("createdAt", System.currentTimeMillis())
        put("layout", JSONObject(layout.toJson()))
    }.toString(2)

    fun importJson(text: String): ImportedLayout {
        if (text.length > MAX_FILE_CHARS) throw IOException("Plik layoutu jest zbyt duży")
        val root = try { JSONObject(text) } catch (_: Exception) { throw IOException("Plik nie jest prawidłowym JSON-em") }
        if (root.optString("format") != "DeskClockLayout" || root.optInt("version") != EXPORT_VERSION) {
            throw IOException("Nieobsługiwany format layoutu")
        }
        val bucket = root.optString("bucket")
        if (bucket !in setOf(LayoutBuckets.TABLET_4_3, LayoutBuckets.PHONE_20_9, LayoutBuckets.OTHER)) {
            throw IOException("Brak prawidłowej kategorii proporcji ekranu")
        }
        val layoutObject = root.optJSONObject("layout") ?: throw IOException("Brak danych layoutu")
        if (!isLayoutJson(layoutObject.toString())) throw IOException("Layout nie zawiera prawidłowych pól")
        return ImportedLayout(bucket, ClockLayout.fromJson(layoutObject.toString()))
    }

    fun bundledDefault(context: Context): ClockLayout? = try {
        val bucket = LayoutBuckets.forContext(context)
        val asset = when (bucket) {
            LayoutBuckets.TABLET_4_3 -> DEFAULT_TABLET_ASSET
            LayoutBuckets.PHONE_20_9 -> DEFAULT_PHONE_ASSET
            else -> DEFAULT_OTHER_ASSET
        }
        val text = context.assets.open(asset).bufferedReader(Charsets.UTF_8).use { it.readText() }
        val imported = importJson(text)
        if (imported.bucket == bucket) imported.layout else null
    } catch (e: Exception) {
        Diag.log("Domyślny layout z eksportu: ${e.message}")
        null
    }

    private fun isLayoutJson(json: String): Boolean {
        return try {
            val items = JSONObject(json).optJSONArray("items") ?: return false
            if (items.length() == 0) return false
            var valid = 0
            for (index in 0 until items.length()) {
                val id = items.optJSONObject(index)?.optString("id") ?: continue
                if (id in LayoutElementId.ALL) valid++
            }
            valid > 0
        } catch (_: Exception) {
            false
        }
    }
}
