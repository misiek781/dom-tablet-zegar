package pl.msoltysiak.deskclock

import android.content.Context
import android.content.SharedPreferences
import android.preference.PreferenceManager

/** Typowany dostęp do ustawień. Domyślne wartości muszą być zgodne z res/xml/preferences.xml. */
@Suppress("DEPRECATION")
class Prefs(context: Context) {
    private val appContext = context.applicationContext
    val sp: SharedPreferences = PreferenceManager.getDefaultSharedPreferences(appContext)

    private fun str(k: String, d: String): String = try { sp.getString(k, d) ?: d } catch (e: ClassCastException) { d }
    private fun int(k: String, d: Int): Int = try { sp.getInt(k, d) } catch (e: ClassCastException) { d }
    private fun bool(k: String, d: Boolean): Boolean = try { sp.getBoolean(k, d) } catch (e: ClassCastException) { d }

    // Wygląd
    val dateFormat get() = str("date_format", "d MMM yyyy EEEE")
    val use24h get() = str("time_format", "24") != "12"
    val landscapeMode get() = str("landscape_mode", "sensor")
    /** Styl ekranu: „classic” albo „panorama”. */
    val panorama get() = str("face_style", "classic") == "panorama"
    val textColor get() = int("text_color", 0xFFEAF0FF.toInt())
    val showWifi get() = bool("show_wifi", true)
    val burnIn get() = bool("burn_in", true)

    // Elastyczny układ, globalny font i liczba dni prognozy
    val globalFont get() = str("global_font", FontCatalog.CURRENT)
    val forecastDays get() = str("forecast_days", "3").toIntOrNull()?.coerceIn(0, 3) ?: 3
    fun loadLayout(): ClockLayout = if (sp.contains("layout_json")) {
        ClockLayout.fromJson(str("layout_json", ""))
    } else {
        LayoutPersistence.bundledDefault(appContext) ?: ClockLayout.default()
    }
    fun saveLayout(layout: ClockLayout) { sp.edit().putString("layout_json", layout.toJson()).apply() }
    fun saveLayoutWithBackup(layout: ClockLayout) { LayoutPersistence.saveWithBackup(appContext, layout) }
    fun defaultLayout(): ClockLayout = LayoutPersistence.bundledDefault(appContext) ?: ClockLayout.default()
    val edgePercent get() = int("edge_percent", 4).coerceIn(0, 8)
    val avoidCamera get() = bool("avoid_camera", false)
    val calendarFontPercent get() = int("calendar_font_percent", 78).coerceIn(40, 100)
    val warningFontPercent get() = int("warning_font_percent", 78).coerceIn(40, 100)

    // Zegar / temperatura / ikona
    val outlineWidth get() = int("outline_width", 0).coerceIn(0, 8)
    val outlineColor get() = int("outline_color", 0xFF000000.toInt())
    val tempColors get() = bool("temp_colors", false)
    val iconOpacity get() = int("icon_opacity", 55).coerceIn(0, 100) / 100f
    val iconDim get() = int("icon_dim", 20).coerceIn(0, 80) / 100f
    val hideIconWithClouds get() = bool("hide_icon_with_clouds", false)
    val iconSet get() = str("icon_set", "meteocons")
    val iconAnimated get() = bool("icon_animated", true)

    // Tło
    val bgMode get() = str("bg_mode", "gradient")
    /** Panorama zna tylko krajobraz, zdjęcia z ramki i obraz; inny wybór (z Klasycznego) zostaje w ustawieniach nietknięty. */
    val activeBgMode get() = if (panorama && bgMode !in PANORAMA_BACKGROUNDS) "landscape" else bgMode
    val bgColor1 get() = int("bg_color1", 0xFF13284A.toInt())
    val bgColor2 get() = int("bg_color2", 0xFF070D1C.toInt())
    val bgDir get() = str("bg_dir", "vertical")
    val bgFit get() = str("bg_fit", "crop")
    val bgImageDim get() = int("bg_image_dim", 40).coerceIn(0, 90)
    val bgImageGradient get() = bool("bg_image_gradient", true)
    val bgImageBlur get() = int("bg_image_blur", 0).coerceIn(0, 20)
    val bgImageVer get() = sp.getLong("bg_image_ver", 0L)
    // Ramka na zdjęcia: adres folderu (SAF), czas zmiany, kolejność i ostatnio pokazane zdjęcie
    val frameFolder get() = str("frame_folder", "")
    fun setFrameFolder(uri: String) { sp.edit().putString("frame_folder", uri).apply() }
    val frameIntervalMinutes get() = str("frame_interval", "5").toIntOrNull()?.coerceIn(3, 30) ?: 5
    val frameOrder get() = str("frame_order", PhotoFrame.ORDER_NAME)
    val frameCurrent get() = str("frame_current", "")
    val frameIndex get() = int("frame_index", 0)
    fun rememberFrame(id: String, index: Int) {
        sp.edit().putString("frame_current", id).putInt("frame_index", index).apply()
    }
    // Sekcja Ramka (pełnoekranowy pokaz w Panoramie): układ, samoczynny powrót i ostatnio pokazane zdjęcie
    val frameLayout get() = if (str("frame_layout", FRAME_LAYOUT_AUTO) == FRAME_LAYOUT_SINGLE) FRAME_LAYOUT_SINGLE else FRAME_LAYOUT_AUTO
    fun setFrameLayout(value: String) { sp.edit().putString("frame_layout", value).apply() }
    val frameAutoReturnMinutes get() = str("frame_auto_return", "0").toIntOrNull()?.coerceIn(0, 120) ?: 0
    val frameShowCurrent get() = str("frame_show_current", "")
    fun rememberFrameShow(id: String) { sp.edit().putString("frame_show_current", id).apply() }
    val dayIntensity get() = int("day_intensity", 65).coerceIn(0, 100)
    // Sekcja Dom (widżety innych aplikacji w Panoramie): układ jako JSON i samoczynny powrót
    val domWidgetsJson get() = str("dom_widgets", "")
    fun setDomWidgetsJson(json: String) { sp.edit().putString("dom_widgets", json).apply() }
    val domAutoReturnMinutes get() = str("dom_auto_return", "10").toIntOrNull()?.takeIf { it in DOM_AUTO_RETURN } ?: 10

    // Kalendarz
    val calEnabled get() = bool("cal_enabled", true)

    // Ostrzeżenia meteorologiczne. USTAWIENIE TYMCZASOWE DLA DYSTRYBUCJI TESTOWEJ:
    // po testach zmienić domyślne imgw_enabled na false i usunąć domyślną lokalizację.
    val imgwEnabled get() = bool("imgw_enabled", true)
    val imgwApiUrl get() = str("imgw_api_url", "").trim()
    val imgwProvinceCode get() = str("imgw_province", "14")
    val imgwCountyCode get() = str("imgw_county", "1465")
    val imgwMunicipalityCode get() = str("imgw_municipality", "1465048")
    val imgwEligibleLocation: Boolean
        get() {
            if (imgwCountyCode.isBlank() || imgwMunicipalityCode.isBlank()) return false
            if (locMode == "city") return cityCountryCode.equals("PL", ignoreCase = true)
            val location = if (locMode == "auto" && hasAuto) Pair(autoLat, autoLon)
                else Pair(coordLat ?: cityLat, coordLon ?: cityLon)
            return location.first in 49.0..54.9 && location.second in 14.0..24.3
        }

    // Pogoda
    val weatherModel get() = str("weather_model", "best_match")
    val locMode get() = str("loc_mode", "city")
    val cityName get() = str("city_name", "Warszawa")
    val cityCountryCode get() = str("city_country_code", "PL")
    val cityLat get() = sp.getFloat("city_lat", 52.2297f).toDouble()
    val cityLon get() = sp.getFloat("city_lon", 21.0122f).toDouble()
    val coordLat get() = str("coord_lat", "52.2297").replace(',', '.').trim().toDoubleOrNull()
    val coordLon get() = str("coord_lon", "21.0122").replace(',', '.').trim().toDoubleOrNull()
    val hasAuto get() = sp.contains("auto_lat")
    val autoLat get() = sp.getFloat("auto_lat", 0f).toDouble()
    val autoLon get() = sp.getFloat("auto_lon", 0f).toDouble()
    val allowHttp get() = bool("allow_http", false)

    fun saveCity(name: String, lat: Double, lon: Double, countryCode: String = "") {
        sp.edit().putString("city_name", name).putFloat("city_lat", lat.toFloat())
            .putFloat("city_lon", lon.toFloat()).putString("city_country_code", countryCode)
            .putString("loc_mode", "city").apply()
    }

    fun saveAuto(lat: Double, lon: Double) {
        sp.edit().putFloat("auto_lat", lat.toFloat()).putFloat("auto_lon", lon.toFloat())
            .putLong("auto_time", System.currentTimeMillis()).apply()
    }

    // Efekty
    val effectsEnabled get() = bool("fx_enabled", true)
    val effectTypes: Set<String>
        get() = try {
            sp.getStringSet("fx_types", null) ?: ALL_FX
        } catch (e: ClassCastException) { ALL_FX }
    val intensity get() = when (str("fx_intensity", "medium")) { "low" -> 0.55f; "high" -> 1.6f; else -> 1f }
    val dayFlashes get() = bool("day_flashes", true)
    val nightFlashes get() = bool("night_flashes", false)

    // Jasność
    val brightMode get() = str("bright_mode", "auto")
    val brightMin get() = int("bright_min", 5)
    val brightMax get() = int("bright_max", 100)
    val brightFixed get() = int("bright_fixed", 70)
    val nightFrom get() = int("night_from", 22 * 60 + 30)
    val nightTo get() = int("night_to", 6 * 60 + 30)
    val nightLevel get() = int("night_level", 5)
    val nightCap get() = bool("night_cap", true)
    val extraDim get() = int("extra_dim", 30)
    val luxDark get() = int("lux_dark", 5)
    val luxBright get() = int("lux_bright", 300)

    // Urodziny z kontaktów (styl Panorama). Same dane kontaktów nigdy nie trafiają do ustawień.
    val birthdaysEnabled get() = bool("birthday_enabled", false)
    val birthdayDays get() = str("birthday_days", "7").toIntOrNull()?.coerceIn(0, 14) ?: 7

    // Paski systemowe i pasek skrótów (nazwy pakietów; pusty = brak skrótu)
    val showSystemBars get() = bool("show_system_bars", true)
    val shortcutsEnabled get() = bool("shortcuts_enabled", true)
    val shortcuts: List<String> get() = (1..Shortcuts.COUNT).map { str("shortcut_$it", "") }
    fun setShortcut(number: Int, packageName: String) { sp.edit().putString("shortcut_$number", packageName).apply() }

    // System
    val autostart get() = bool("autostart", true)
    val launcherMode get() = bool("launcher_mode", false)
    val dailyRestart get() = bool("daily_restart", true)
    val dailyRestartTime get() = int("daily_restart_time", 3 * 60 + 30)
    val crashRestart get() = bool("crash_restart", true)
    val wifiReconnectEnabled get() = bool("wifi_reconnect_enabled", true)
    val wifiReconnectMinutes get() = int("wifi_reconnect_minutes", 3).coerceIn(1, 15)
    val lastWifiNetworkId get() = int("wifi_last_network_id", -1)
    val lastWifiSsid get() = str("wifi_last_ssid", "")
    // USTAWIENIE TYMCZASOWE DLA WERSJI TESTOWEJ: po testach zmienić domyślne true na false
    // również w res/xml/preferences.xml.
    val remoteRadioEnabled get() = bool("remote_radio_enabled", true)
    val remoteRadioPort get() = str("remote_radio_port", "8080").toIntOrNull()?.coerceIn(1024, 65528) ?: 8080
    val remoteRadioActualPort get() = int("remote_radio_actual_port", 0).takeIf { it in 1..65535 }
    /** RDS: tytuł utworu z radia w polu daty. */
    val rdsEnabled get() = bool("rds_enabled", true)

    /** Ostatnio grająca stacja: przycisk odtwarzania w Panoramie włącza ją ponownie. */
    var lastStationId: String
        get() = str("radio_last_station", "")
        set(v) { sp.edit().putString("radio_last_station", v).apply() }

    fun rememberWifi(networkId: Int, ssid: String) {
        sp.edit().putInt("wifi_last_network_id", networkId).putString("wifi_last_ssid", ssid).apply()
    }

    fun rememberRemoteRadioPort(port: Int?) {
        val edit = sp.edit()
        if (port == null) edit.remove("remote_radio_actual_port") else edit.putInt("remote_radio_actual_port", port)
        edit.apply()
    }

    // Cache pogody i podgląd efektów
    var weatherJson: String?
        get() = sp.getString("weather_cache", null)
        set(v) { sp.edit().putString("weather_cache", v).apply() }

    var warningJson: String?
        get() = sp.getString("warning_cache", null)
        set(v) { sp.edit().putString("warning_cache", v).apply() }

    val previewFx get() = sp.getString("preview_fx", null)
    val previewUntil get() = sp.getLong("preview_until", 0L)

    companion object {
        val PANORAMA_BACKGROUNDS = listOf("landscape", "frame", "image")
        const val FRAME_LAYOUT_AUTO = "auto"
        const val FRAME_LAYOUT_SINGLE = "single"
        val DOM_AUTO_RETURN = listOf(0, 5, 10, 30)
        val ALL_FX = setOf("rain", "snow", "sleet", "storm", "clouds", "sun", "fog", "stars")
    }
}
