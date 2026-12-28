@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.preference.EditTextPreference
import android.preference.ListPreference
import android.preference.MultiSelectListPreference
import android.preference.PreferenceFragment
import android.preference.PreferenceScreen
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val fragment = SettingsFragment().apply { arguments = intent.extras }
            fragmentManager.beginTransaction().replace(android.R.id.content, fragment).commit()
        }
    }

    companion object {
        const val EXTRA_SCREEN = "screen"

        /** Otwiera od razu wskazaną sekcję ustawień, np. screen_weather. */
        fun open(context: Context, screen: String) {
            context.startActivity(Intent(context, SettingsActivity::class.java).putExtra(EXTRA_SCREEN, screen))
        }
    }
}

class SettingsFragment : PreferenceFragment(), SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var prefs: Prefs

    companion object {
        private const val REQ_IMAGE = 7
        private const val REQ_FRAME_FOLDER = 8
        private const val REQ_PERM_LOC = 2
        private const val REQ_PERM_CAL = 3
        private const val REQ_PERM_CONTACTS = 4
        /** Czy prośba o dostęp do kontaktów była już pokazana (do rozpoznania trwałej odmowy). */
        private const val KEY_CONTACTS_ASKED = "birthday_perm_asked"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addPreferencesFromResource(R.xml.preferences)
        prefs = Prefs(activity)

        click("city_search") { showCitySearch() }
        click("fx_preview") { showPreviewChooser() }
        click("diagnostics") { showDiagnostics() }
        click("cal_select") { showCalendarChooser() }
        click("bg_image_pick") { pickImage() }
        click("frame_folder") { pickFrameFolder() }
        click("layout_editor") { startActivity(Intent(activity, LayoutEditorActivity::class.java)) }
        for (number in 1..Shortcuts.COUNT) click("shortcut_$number") { showShortcutChooser(number) }
        click("user_manual") { activity?.let { AppDocuments.showManual(it) } }
        click("now_playing_access") { activity?.let { NowPlaying.openAccessSettings(it) } }
        findPreference("remote_radio_address")?.isSelectable = true
        click("remote_radio_address") { showRemoteRadioQr() }
        setupTerytPreferences()
        click("about") {
            AlertDialog.Builder(activity).setTitle(R.string.p_about)
                .setMessage(getString(R.string.about_text, BuildConfig.VERSION_NAME))
                .setPositiveButton(R.string.close, null).show()
        }
        click("sensor_info") { showDiagnostics() }
        click("birthday_permission") { onBirthdayPermissionClick() }
        click("birthday_preview") { showBirthdayPreview() }

        openRequestedScreen()
    }

    private fun click(key: String, action: () -> Unit) {
        findPreference(key)?.setOnPreferenceClickListener { action(); true }
    }

    override fun onResume() {
        super.onResume()
        preferenceScreen.sharedPreferences.registerOnSharedPreferenceChangeListener(this)
        updateSummaries()
    }

    /** Sama wskazana sekcja, żeby przycisk Wstecz wracał prosto do zegara. */
    private fun openRequestedScreen() {
        val key = arguments?.getString(SettingsActivity.EXTRA_SCREEN) ?: return
        val screen = findPreference(key) as? PreferenceScreen ?: return
        activity.title = screen.title
        preferenceScreen = screen
    }

    override fun onPause() {
        preferenceScreen.sharedPreferences.unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
        when (key) {
            "launcher_mode" -> applyLauncherMode()
            "loc_mode" -> if (prefs.locMode == "auto") askLocationPermission()
            "show_wifi" -> if (prefs.showWifi) askLocationPermission()
            "cal_enabled" -> if (prefs.calEnabled) askCalendarPermission()
            "birthday_enabled" -> if (prefs.birthdaysEnabled) askContactsPermission()
            "remote_radio_port" -> prefs.rememberRemoteRadioPort(null)
            "imgw_province" -> {
                prefs.sp.edit().remove("imgw_county").remove("imgw_municipality").remove("warning_cache").apply()
                populateCounties()
                populateMunicipalities()
            }
            "imgw_county" -> {
                prefs.sp.edit().remove("imgw_municipality").remove("warning_cache").apply()
                populateMunicipalities()
            }
        }
        updateSummaries()
    }

    private fun askLocationPermission() {
        if (Build.VERSION.SDK_INT >= 23 && !LocationHelper.hasFinePermission(activity)) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_PERM_LOC)
        }
    }

    private fun askCalendarPermission() {
        if (Build.VERSION.SDK_INT >= 23 && !CalendarReader.hasPermission(activity)) {
            requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQ_PERM_CAL)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        updateSummaries()
    }

    // ---------------------------------------------------------------- urodziny
    /** Prośba o READ_CONTACTS tylko po włączeniu funkcji (nigdy przy starcie aplikacji). */
    private fun askContactsPermission() {
        if (Build.VERSION.SDK_INT < 23 || BirthdayReader.hasPermission(activity)) return
        prefs.sp.edit().putBoolean(KEY_CONTACTS_ASKED, true).apply()
        requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_PERM_CONTACTS)
    }

    /** Po trwałej odmowie system nie pokaże już okna – zostaje ekran informacji o aplikacji. */
    private fun contactsBlocked(): Boolean = Build.VERSION.SDK_INT >= 23 &&
        !BirthdayReader.hasPermission(activity) &&
        prefs.sp.getBoolean(KEY_CONTACTS_ASKED, false) &&
        !shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)

    private fun onBirthdayPermissionClick() {
        val act = activity ?: return
        when {
            BirthdayReader.hasPermission(act) -> Toast.makeText(act, R.string.birthday_perm_granted, Toast.LENGTH_SHORT).show()
            contactsBlocked() -> openAppInfo()
            else -> askContactsPermission()
        }
    }

    private fun openAppInfo() {
        val act = activity ?: return
        try {
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", act.packageName, null)))
        } catch (e: Exception) {
            Diag.log("Urodziny: nie udało się otworzyć informacji o aplikacji")
        }
    }

    private fun updateBirthdaySummaries(act: Activity) {
        val pref = findPreference("birthday_permission") ?: return
        val granted = BirthdayReader.hasPermission(act)
        pref.title = getString(if (granted) R.string.p_birthday_permission_granted else R.string.p_birthday_permission)
        pref.summary = getString(when {
            granted -> R.string.birthday_perm_granted
            contactsBlocked() -> R.string.birthday_perm_blocked
            else -> R.string.birthday_perm_missing
        })
        enable("birthday_days", prefs.birthdaysEnabled)
        enable("birthday_preview", prefs.birthdaysEnabled)
    }

    /** Lista urodzin w ciągu 366 dni – do sprawdzenia, czy kontakty się zsynchronizowały. Nic nie zapisuje. */
    private fun showBirthdayPreview() {
        val act = activity ?: return
        if (!BirthdayReader.hasPermission(act) && BirthdayReader.testEntries == null) {
            Toast.makeText(act, R.string.birthday_preview_no_perm, Toast.LENGTH_SHORT).show()
            onBirthdayPermissionClick()
            return
        }
        Thread {
            val read = try { BirthdayReader.read(act.applicationContext) } catch (e: Exception) { BirthdayRead(emptyList(), 0) }
            BirthdayReader.logResult(read)
            val list = Birthdays.upcoming(read.entries, TimeSource.now(), 366)
            act.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                val lines = ArrayList<String>()
                if (list.isEmpty()) lines += getString(R.string.birthday_preview_empty)
                else list.forEach { lines += Birthdays.listLine(act, it) }
                if (read.skipped > 0) lines += "\n" + getString(R.string.birthday_preview_skipped, read.skipped)
                AlertDialog.Builder(act).setTitle(R.string.birthday_preview_title)
                    .setMessage(lines.joinToString("\n"))
                    .setPositiveButton(R.string.close, null).show()
            }
        }.start()
    }

    private fun applyLauncherMode() {
        val on = prefs.launcherMode
        val cn = ComponentName(activity, "pl.msoltysiak.deskclock.HomeAlias")
        activity.packageManager.setComponentEnabledSetting(
            cn,
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        )
        Diag.log("Tryb ekranu startowego: " + if (on) "włączony" else "wyłączony")
        if (on) {
            AlertDialog.Builder(activity).setTitle(R.string.p_launcher)
                .setMessage(R.string.launcher_hint).setPositiveButton(android.R.string.ok, null).show()
        }
    }

    /** W Panoramie do wyboru są tylko tła, które do niej pasują. */
    private fun updateBackgroundChoices() {
        val list = findPreference("bg_mode") as? ListPreference ?: return
        val values = resources.getStringArray(R.array.bg_mode_values)
        val entries = resources.getStringArray(R.array.bg_mode_entries)
        val shown = if (prefs.panorama) Prefs.PANORAMA_BACKGROUNDS.map { values.indexOf(it) } else values.indices.toList()
        list.entries = shown.map { entries[it] }.toTypedArray()
        list.entryValues = shown.map { values[it] }.toTypedArray()
    }

    private fun enable(key: String, on: Boolean) {
        findPreference(key)?.isEnabled = on
    }

    private fun setupTerytPreferences() {
        val repository = TerytRepository.get(activity)
        (findPreference("imgw_province") as? ListPreference)?.apply {
            entries = (listOf(getString(R.string.teryt_none)) + repository.provinces.map { "${it.name} (${it.code})" }).toTypedArray()
            entryValues = (listOf("") + repository.provinces.map { it.code }).toTypedArray()
            val selected = value
            if (selected == null || (selected.isNotBlank() && repository.unit(selected) == null)) value = "14"
        }
        populateCounties()
        populateMunicipalities()
    }

    private fun populateCounties() {
        val repository = TerytRepository.get(activity)
        val province = repository.unit(prefs.imgwProvinceCode)
        val counties = repository.counties(prefs.imgwProvinceCode)
        (findPreference("imgw_county") as? ListPreference)?.apply {
            entries = (listOf(getString(R.string.teryt_none)) +
                counties.map { "${it.name} — ${province?.name ?: it.provinceCode} (${it.code})" }).toTypedArray()
            entryValues = (listOf("") + counties.map { it.code }).toTypedArray()
            if (counties.none { it.code == value }) value = ""
        }
    }

    private fun populateMunicipalities() {
        val repository = TerytRepository.get(activity)
        val municipalities = repository.municipalities(prefs.imgwCountyCode)
        (findPreference("imgw_municipality") as? ListPreference)?.apply {
            entries = (listOf(getString(R.string.teryt_none)) + municipalities.map { unit ->
                val suffix = unit.kind.takeIf { it.isNotBlank() }?.let { " – $it" } ?: ""
                "${unit.name}$suffix (${unit.code})"
            }).toTypedArray()
            entryValues = (listOf("") + municipalities.map { it.code }).toTypedArray()
            if (municipalities.none { it.code == value }) value = ""
        }
    }

    private fun updateSummaries() {
        val act = activity ?: return
        findPreference("now_playing_access")?.let { pref ->
            pref.isEnabled = NowPlaying.isSupported()
            pref.summary = getString(when {
                !NowPlaying.isSupported() -> R.string.now_playing_access_unsupported
                NowPlaying.hasAccess(act) -> R.string.now_playing_access_on
                else -> R.string.now_playing_access_off
            })
        }
        updateBackgroundChoices()
        listOf("date_format", "time_format", "landscape_mode", "global_font", "forecast_days", "loc_mode",
            "face_style", "fx_intensity", "bright_mode", "bg_mode", "bg_dir", "bg_fit", "icon_set",
            "imgw_province", "imgw_county", "imgw_municipality").forEach { k ->
            (findPreference(k) as? ListPreference)?.let { it.summary = it.entry ?: "" }
        }
        (findPreference("fx_types") as? MultiSelectListPreference)?.let { p ->
            val entries = p.entries
            val values = p.entryValues
            val sel = p.values
            val names = values.indices.filter { sel.contains(values[it].toString()) }.map { entries[it] }
            p.summary = if (names.isEmpty()) "—" else names.joinToString(", ")
        }
        listOf("coord_lat", "coord_lon").forEach { k ->
            (findPreference(k) as? EditTextPreference)?.let { it.summary = it.text ?: "" }
        }
        (findPreference("imgw_api_url") as? EditTextPreference)?.summary = prefs.imgwApiUrl
        findPreference("city_search")?.summary = String.format(Locale.US, "%s (%.3f, %.3f)", prefs.cityName, prefs.cityLat, prefs.cityLon)
        val mode = prefs.locMode
        enable("city_search", mode == "city")
        enable("coord_lat", mode == "coords")
        enable("coord_lon", mode == "coords")

        val bm = prefs.brightMode
        enable("bright_fixed", bm == "fixed")
        enable("night_cap", bm == "auto")
        enable("lux_dark", bm == "auto")
        enable("lux_bright", bm == "auto")

        findPreference("sensor_info")?.summary = if (Status.hasLightSensor || hasLightSensor())
            getString(R.string.sensor_yes, if (Status.lastLux >= 0) String.format(Locale.US, "%.0f", Status.lastLux) else "–")
        else getString(R.string.sensor_no)
        enable("daily_restart_time", prefs.dailyRestart)

        val remoteOn = prefs.remoteRadioEnabled
        enable("remote_radio_port", remoteOn)
        (findPreference("remote_radio_port") as? EditTextPreference)?.summary =
            getString(R.string.remote_radio_port_summary, prefs.remoteRadioPort)
        val remoteUrl = currentRemoteRadioUrl()
        findPreference("remote_radio_address")?.isSelectable = remoteOn && remoteUrl != null
        findPreference("remote_radio_address")?.summary = when {
            !remoteOn -> getString(R.string.remote_radio_address_off)
            remoteUrl != null -> getString(R.string.remote_radio_address_value, remoteUrl) + "\n" +
                getString(R.string.remote_radio_qr_tap_hint)
            else -> getString(R.string.remote_radio_address_unavailable)
        }

        val imgwOn = prefs.imgwEnabled
        listOf("imgw_api_url", "imgw_province", "imgw_county", "imgw_municipality", "warning_font_percent")
            .forEach { enable(it, imgwOn) }
        enable("imgw_county", imgwOn && prefs.imgwProvinceCode.isNotBlank())
        enable("imgw_municipality", imgwOn && prefs.imgwCountyCode.isNotBlank())

        // tło
        val panorama = prefs.panorama
        val bg = prefs.activeBgMode
        if (panorama) (findPreference("bg_mode") as? ListPreference)?.let { list ->
            list.summary = list.entries[list.findIndexOfValue(bg).coerceAtLeast(0)]
        }
        enable("bg_color1", bg == "solid" || bg == "gradient")
        enable("bg_color2", bg == "gradient")
        enable("bg_dir", bg == "gradient")
        enable("day_intensity", bg == "daycycle")
        val img = bg == "image"
        enable("bg_image_pick", true)
        val frame = bg == "frame"
        enable("frame_folder", PhotoFrame.isSupported())
        // Interwał i kolejność dotyczą też sekcji Ramka w Panoramie.
        enable("frame_interval", frame || panorama)
        enable("frame_order", frame || panorama)
        enable("frame_layout", panorama)
        enable("frame_auto_return", panorama)
        enable("dom_auto_return", panorama)
        updateFrameFolderSummary(act)
        enable("icon_animated", prefs.iconSet == "meteocons")
        enable("bg_fit", img || frame)
        // Panorama przyciemnia zdjęcia sama.
        enable("bg_image_dim", (img || frame) && !panorama)
        enable("bg_image_gradient", (img || frame) && !panorama)
        enable("bg_image_blur", img || frame)
        findPreference("bg_image_pick")?.summary = getString(
            if (BackgroundView.imageFile(act).exists()) R.string.p_bg_pick_sum_ok else R.string.p_bg_pick_sum_none
        )

        // pasek skrótów
        prefs.shortcuts.forEachIndexed { index, packageName ->
            enable("shortcut_${index + 1}", prefs.shortcutsEnabled)
            findPreference("shortcut_${index + 1}")?.summary = when {
                packageName.isBlank() -> getString(R.string.shortcut_none)
                else -> Shortcuts.label(act, packageName) ?: getString(R.string.shortcut_missing_fmt, packageName)
            }
        }

        // ikona / obrys
        enable("outline_color", (prefs.outlineWidth) > 0)
        enable("wifi_reconnect_minutes", prefs.wifiReconnectEnabled)

        updateBirthdaySummaries(act)

        // kalendarz
        enable("cal_select", prefs.calEnabled)
        val calPref = findPreference("cal_select")
        if (!CalendarReader.hasPermission(act)) {
            calPref?.summary = getString(R.string.cal_no_perm)
        } else {
            Thread {
                val list = CalendarReader.listCalendars(act)
                val n = CalendarReader.selectedIds(prefs, list).count { id -> list.any { it.id.toString() == id } }
                act.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    calPref?.summary = if (list.isEmpty()) getString(R.string.cal_none) else getString(R.string.cal_selected_fmt, n)
                }
            }.start()
        }
    }

    private fun currentRemoteRadioUrl(): String? {
        val act = activity ?: return null
        if (!prefs.remoteRadioEnabled) return null
        val actualPort = prefs.remoteRadioActualPort ?: return null
        return RemoteNetworkAddress.controlUrl(act, actualPort)
    }

    private fun showRemoteRadioQr() {
        val act = activity ?: return
        val address = currentRemoteRadioUrl() ?: return
        val density = resources.displayMetrics.density
        val padding = (20 * density).toInt()
        val imageSize = minOf((resources.displayMetrics.widthPixels * 0.72f).toInt(), (320 * density).toInt())
        val bitmap = try {
            QrCodeGenerator.createBitmap(address, imageSize)
        } catch (e: Exception) {
            Diag.log("Kod QR sterowania radiem: ${e.javaClass.simpleName}")
            Toast.makeText(act, R.string.remote_radio_qr_error, Toast.LENGTH_SHORT).show()
            return
        }
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(padding, padding, padding, padding / 2)
        }
        box.addView(ImageView(act).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = getString(R.string.remote_radio_qr_description)
            setImageBitmap(bitmap)
        }, LinearLayout.LayoutParams(imageSize, imageSize))
        box.addView(TextView(act).apply {
            text = address
            gravity = Gravity.CENTER
            textSize = 14f
            setTextIsSelectable(true)
            setPadding(0, padding / 2, 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        AlertDialog.Builder(act)
            .setTitle(R.string.remote_radio_qr_title)
            .setView(box)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun hasLightSensor(): Boolean {
        val sm = activity.getSystemService(android.content.Context.SENSOR_SERVICE) as android.hardware.SensorManager
        return sm.getDefaultSensor(android.hardware.Sensor.TYPE_LIGHT) != null
    }

    // ---------------------------------------------------------------- kalendarze
    private fun showCalendarChooser() {
        val act = activity ?: return
        if (!CalendarReader.hasPermission(act)) {
            askCalendarPermission()
            Toast.makeText(act, R.string.cal_no_perm, Toast.LENGTH_SHORT).show()
            return
        }
        Thread {
            val list = CalendarReader.listCalendars(act)
            act.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                if (list.isEmpty()) {
                    Toast.makeText(act, R.string.cal_none, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val sel = CalendarReader.selectedIds(prefs, list)
                val checked = BooleanArray(list.size) { sel.contains(list[it].id.toString()) }
                val labels = Array<CharSequence>(list.size) { i ->
                    val ci = list[i]
                    val s = SpannableString("●  ${ci.name}  (${ci.account})")
                    s.setSpan(ForegroundColorSpan(ci.color or 0xFF000000.toInt()), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    s
                }
                AlertDialog.Builder(act).setTitle(R.string.p_cal_select)
                    .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        val ids = HashSet<String>()
                        for (i in list.indices) if (checked[i]) ids.add(list[i].id.toString())
                        prefs.sp.edit().putStringSet("cal_ids", ids).apply()
                        Diag.log("Wybrane kalendarze: ${ids.size}")
                        updateSummaries()
                    }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        }.start()
    }

    // ---------------------------------------------------------------- pasek skrótów
    private fun showShortcutChooser(number: Int) {
        val act = activity ?: return
        Toast.makeText(act, R.string.shortcut_loading, Toast.LENGTH_SHORT).show()
        Thread {
            val apps = try { Shortcuts.installedApps(act) } catch (e: Exception) {
                Diag.log("Lista aplikacji: ${e.javaClass.simpleName}: ${e.message}")
                emptyList()
            }
            act.runOnUiThread {
                if (!isAdded || act.isFinishing) return@runOnUiThread
                AlertDialog.Builder(act).setTitle(getString(R.string.shortcut_choose, number))
                    .setAdapter(AppListAdapter(act, apps)) { _, which -> prefs.setShortcut(number, apps[which].packageName) }
                    .setNeutralButton(R.string.shortcut_remove) { _, _ -> prefs.setShortcut(number, "") }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        }.start()
    }

    /** Wiersz listy: ikona i nazwa aplikacji. */
    private class AppListAdapter(context: Context, apps: List<LaunchableApp>) :
        ArrayAdapter<LaunchableApp>(context, android.R.layout.simple_list_item_1, apps) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = super.getView(position, convertView, parent) as TextView
            val app = getItem(position) ?: return row
            val density = context.resources.displayMetrics.density
            val size = (36 * density).toInt()
            app.icon?.setBounds(0, 0, size, size)
            row.text = app.label
            row.compoundDrawablePadding = (14 * density).toInt()
            row.setCompoundDrawables(app.icon, null, null, null)
            return row
        }
    }

    // ---------------------------------------------------------------- ramka na zdjęcia
    private fun pickFrameFolder() {
        try {
            startActivityForResult(PhotoFrame.pickIntent(), REQ_FRAME_FOLDER)
        } catch (e: Exception) {
            Diag.log("Ramka – brak okna wyboru folderu: ${e.javaClass.simpleName}")
            Toast.makeText(activity, R.string.frame_no_picker, Toast.LENGTH_LONG).show()
        }
    }

    private fun onFrameFolderPicked(uri: Uri) {
        val act = activity ?: return
        if (PhotoFrame.acceptFolder(act, prefs, uri)) {
            (findPreference("bg_mode") as? ListPreference)?.value = "frame"
        } else {
            Toast.makeText(act, R.string.frame_only_local, Toast.LENGTH_LONG).show()
        }
        updateSummaries()
    }

    private fun updateFrameFolderSummary(act: Activity) {
        val pref = findPreference("frame_folder") ?: return
        val folder = prefs.frameFolder
        when {
            !PhotoFrame.isSupported() -> pref.summary = getString(R.string.frame_unsupported)
            folder.isBlank() -> pref.summary = getString(R.string.p_frame_folder_none)
            else -> Thread {
                val content = PhotoFrame.read(act, folder)
                act.runOnUiThread {
                    if (!isAdded || prefs.frameFolder != folder) return@runOnUiThread
                    pref.summary = when {
                        content.state != FrameFolder.State.OK -> getString(R.string.frame_hint_no_access)
                        content.photos.size > PhotoFrame.MAX_PHOTOS -> getString(
                            R.string.p_frame_folder_limited, PhotoFrame.folderLabel(folder), content.photos.size, PhotoFrame.MAX_PHOTOS)
                        else -> getString(R.string.p_frame_folder_value, PhotoFrame.folderLabel(folder), content.photos.size)
                    }
                }
            }.start()
        }
    }

    // ---------------------------------------------------------------- obraz tła
    private fun pickImage() {
        val i = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        try {
            startActivityForResult(Intent.createChooser(i, getString(R.string.p_bg_pick)), REQ_IMAGE)
        } catch (e: Exception) {
            Toast.makeText(activity, R.string.img_error, Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FRAME_FOLDER && resultCode == Activity.RESULT_OK) {
            data?.data?.let { onFrameFolderPicked(it) }
            return
        }
        if (requestCode != REQ_IMAGE || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val act = activity ?: return
        Thread {
            val ok = BackgroundView.importImage(act, uri)
            act.runOnUiThread {
                if (ok) {
                    prefs.sp.edit().putLong("bg_image_ver", System.currentTimeMillis()).apply()
                    if (isAdded) (findPreference("bg_mode") as? ListPreference)?.value = "image"
                    Toast.makeText(act, R.string.img_saved, Toast.LENGTH_SHORT).show()
                    Diag.log("Zapisano obraz tła")
                } else {
                    Toast.makeText(act, R.string.img_error, Toast.LENGTH_LONG).show()
                }
                if (isAdded) updateSummaries()
            }
        }.start()
    }

    // ---------------------------------------------------------------- wyszukiwanie miasta
    private fun showCitySearch() {
        val act = activity ?: return
        val input = EditText(act).apply {
            hint = getString(R.string.city_hint)
            setSingleLine()
            setText(prefs.cityName)
            setSelection(text.length)
        }
        AlertDialog.Builder(act).setTitle(R.string.city_search_title).setView(input)
            .setPositiveButton(R.string.search) { _, _ -> doSearch(input.text.toString()) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun doSearch(q: String) {
        if (q.isBlank()) return
        val act = activity ?: return
        Toast.makeText(act, R.string.searching, Toast.LENGTH_SHORT).show()
        val allowHttp = prefs.allowHttp
        Thread {
            val res: List<City>? = try {
                WeatherApi.searchCity(q, allowHttp)
            } catch (e: Exception) {
                Diag.log("Wyszukiwanie miasta: ${e.javaClass.simpleName}: ${e.message}")
                null
            }
            act.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                when {
                    res == null -> Toast.makeText(act, R.string.search_error, Toast.LENGTH_LONG).show()
                    res.isEmpty() -> Toast.makeText(act, R.string.search_none, Toast.LENGTH_LONG).show()
                    else -> {
                        val labels = res.map { if (it.detail.isBlank()) it.name else "${it.name} – ${it.detail}" }.toTypedArray()
                        AlertDialog.Builder(act).setTitle(R.string.choose_city)
                            .setItems(labels) { _, which ->
                                val city = res[which]
                                prefs.saveCity(city.name, city.lat, city.lon, city.countryCode)
                                (findPreference("loc_mode") as? ListPreference)?.value = "city"
                                Diag.log("Wybrano miasto: ${city.name} (${city.lat}, ${city.lon})")
                                updateSummaries()
                            }
                            .setNegativeButton(android.R.string.cancel, null).show()
                    }
                }
            }
        }.start()
    }

    // ---------------------------------------------------------------- podgląd efektów
    private fun showPreviewChooser() {
        val act = activity ?: return
        val entries = resources.getStringArray(R.array.fx_entries)
        val values = resources.getStringArray(R.array.fx_values)
        AlertDialog.Builder(act).setTitle(R.string.p_fx_preview)
            .setItems(entries) { _, which ->
                prefs.sp.edit().putString("preview_fx", values[which])
                    .putLong("preview_until", System.currentTimeMillis() + 20_000L).commit()
                Toast.makeText(act, R.string.preview_started, Toast.LENGTH_SHORT).show()
                act.finish()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    // ---------------------------------------------------------------- diagnostyka
    private fun showDiagnostics() {
        val act = activity ?: return
        val df = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        sb.append("Wersja: ").append(BuildConfig.VERSION_NAME).append('\n')
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        sb.append("Urządzenie: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        sb.append("Lokalizacja: ").append(Status.location).append('\n')
        sb.append("Ostatnie pobranie: ").append(if (Status.lastFetch > 0) df.format(Date(Status.lastFetch)) else "–").append('\n')
        sb.append("Połączenie: ").append(Status.lastTransport).append('\n')
        sb.append("Ostatni błąd: ").append(Status.lastError).append('\n')
        sb.append("Kalendarz – uprawnienie: ").append(if (CalendarReader.hasPermission(act)) "tak" else "nie").append('\n')
        sb.append("Czujnik światła: ").append(if (Status.hasLightSensor) String.format(Locale.US, "tak, %.0f lx", Status.lastLux) else "brak").append('\n')
        sb.append("Jasność: ").append(if (Status.brightness >= 0) String.format(Locale.US, "%.0f%%", Status.brightness * 100) else "–").append('\n')
        sb.append("Jakość efektów: ").append(String.format(Locale.US, "%.0f%%", Status.effectsQuality * 100)).append('\n')
        sb.append("Zegar systemowy poprawny: ").append(if (TimeSource.systemValid()) "tak" else "nie").append("\n\n")
        val base = sb.toString()
        Toast.makeText(act, R.string.reading_sensors, Toast.LENGTH_SHORT).show()
        SensorDiagnostics.collect(act) { sensors ->
            if (!isAdded) return@collect
            val text = base + sensors + "\nDziennik / Log:\n" + Diag.text().ifBlank { "(empty)" }
            val pad = (16 * resources.displayMetrics.density).toInt()
            val tv = TextView(act).apply {
                this.text = text
                typeface = Typeface.MONOSPACE
                textSize = 11f
                setPadding(pad, pad, pad, pad)
                setTextIsSelectable(true)
            }
            val scroll = ScrollView(act).apply { addView(tv) }
            AlertDialog.Builder(act).setTitle(R.string.p_diag).setView(scroll)
                .setPositiveButton(R.string.close, null)
                .setNeutralButton(R.string.clear) { _, _ -> Diag.clear() }
                .show()
        }
    }
}
