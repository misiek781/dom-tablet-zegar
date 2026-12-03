package pl.msoltysiak.deskclock

import android.content.Context
import android.preference.PreferenceManager
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** Lokalny, trwały opis stacji. */
data class RadioStation(
    val id: String,
    val name: String,
    val streamUrl: String,
    val faviconUrl: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("streamUrl", streamUrl)
        put("faviconUrl", faviconUrl)
    }

    companion object {
        fun fromJson(value: JSONObject): RadioStation? {
            val name = value.optString("name").trim()
            val stream = value.optString("streamUrl").trim()
            if (name.isBlank() || !RadioNetwork.isHttpUrl(stream)) return null
            return RadioStation(
                id = value.optString("id").trim().ifBlank { stableId(name, stream) },
                name = name.take(80),
                streamUrl = stream,
                faviconUrl = value.optString("faviconUrl").trim().takeIf { RadioNetwork.isHttpUrl(it) }.orEmpty()
            )
        }

        fun stableId(name: String, streamUrl: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest((name.trim() + "\n" + streamUrl.trim()).toByteArray(Charsets.UTF_8))
            return digest.take(12).joinToString("") { "%02x".format(it) }
        }
    }
}

/** Stacje użytkownika są zapisywane jako JSON w zwykłych ustawieniach aplikacji. */
@Suppress("DEPRECATION")
class RadioStationRepository(context: Context) {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)

    fun load(): MutableList<RadioStation> = synchronized(LOCK) { loadLocked() }

    fun save(stations: List<RadioStation>) {
        synchronized(LOCK) { writeLocked(stations) }
    }

    /** Atomowy zapis chroni panel i serwer WWW przed wzajemnym nadpisaniem listy. */
    fun addIfAbsent(station: RadioStation): AddResult = synchronized(LOCK) {
        val stations = loadLocked()
        if (stations.any { it.id == station.id || it.streamUrl == station.streamUrl }) return@synchronized AddResult.DUPLICATE
        stations += station
        if (writeLocked(stations)) AddResult.ADDED else AddResult.FAILED
    }

    fun removeById(id: String): Boolean = synchronized(LOCK) {
        val stations = loadLocked()
        if (!stations.removeAll { it.id == id }) return@synchronized false
        writeLocked(stations)
    }

    /** Przesuwa źródło przed stację docelową. Używane przez drag & drop w aplikacji. */
    fun moveBefore(sourceId: String, targetId: String): Boolean = synchronized(LOCK) {
        if (sourceId == targetId) return@synchronized true
        val stations = loadLocked()
        val sourceIndex = stations.indexOfFirst { it.id == sourceId }
        val targetIndex = stations.indexOfFirst { it.id == targetId }
        if (sourceIndex < 0 || targetIndex < 0) return@synchronized false
        val source = stations.removeAt(sourceIndex)
        val adjustedTarget = stations.indexOfFirst { it.id == targetId }.coerceAtLeast(0)
        stations.add(adjustedTarget, source)
        writeLocked(stations)
    }

    fun moveToEnd(sourceId: String): Boolean = synchronized(LOCK) {
        val stations = loadLocked()
        val index = stations.indexOfFirst { it.id == sourceId }
        if (index < 0) return@synchronized false
        stations += stations.removeAt(index)
        writeLocked(stations)
    }

    /** Przyjmuje wyłącznie pełną permutację bieżącej listy, bez dodawania i usuwania stacji. */
    fun reorder(ids: List<String>): Boolean = synchronized(LOCK) {
        val stations = loadLocked()
        if (ids.size != stations.size || ids.toSet().size != ids.size || ids.toSet() != stations.map { it.id }.toSet()) {
            return@synchronized false
        }
        val byId = stations.associateBy { it.id }
        writeLocked(ids.mapNotNull { byId[it] })
    }

    private fun loadLocked(): MutableList<RadioStation> {
        if (!prefs.contains(KEY)) return defaults().toMutableList()
        return try {
            val source = JSONArray(prefs.getString(KEY, "[]") ?: "[]")
            val result = ArrayList<RadioStation>()
            val ids = HashSet<String>()
            val urls = HashSet<String>()
            for (index in 0 until source.length()) {
                val station = source.optJSONObject(index)?.let { RadioStation.fromJson(it) } ?: continue
                if (ids.add(station.id) && urls.add(station.streamUrl)) result += station
            }
            result
        } catch (e: Exception) {
            Diag.log("Lista radia jest uszkodzona: ${e.message}")
            defaults().toMutableList()
        }
    }

    private fun writeLocked(stations: List<RadioStation>): Boolean {
        val array = JSONArray()
        stations.forEach { array.put(it.toJson()) }
        return prefs.edit().putString(KEY, array.toString()).commit()
    }

    enum class AddResult { ADDED, DUPLICATE, FAILED }

    companion object {
        private const val KEY = "radio_stations_json_v1"
        private val LOCK = Any()

        /**
         * Adresy sprawdzone 28.11.2026 na oficjalnych odtwarzaczach lub w bieżącym
         * wykazie Radio Browser. Logotypów nie dołączamy do aplikacji.
         */
        fun defaults(): List<RadioStation> = listOf(
            RadioStation("default-eska-rock", "ESKA Rock", "https://ic2.smcdn.pl/5380-1.mp3"),
            RadioStation("default-rmf-fm", "RMF FM", "https://rs101-krk-cyfronet.rmfstream.pl/rmf_fm"),
            RadioStation("default-radio-zet", "Radio ZET", "https://r.dcs.redcdn.pl/sc/o2/Eurozet/live/audio.livx?audio=5"),
            RadioStation("default-kampus", "Radio Kampus 97,1 FM", "http://193.0.98.66:8005/"),
            RadioStation("default-trojka", "Polskie Radio Program 3", "https://stream13.polskieradio.pl/pr3/pr3.sdp/playlist.m3u8"),
            RadioStation("default-plus-warszawa", "Radio Plus Warszawa", "https://pl02.cdn.eurozet.pl/plu-waw.mp3?redirected=02")
        )
    }
}
