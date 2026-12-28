@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.graphics.Typeface
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.system.exitProcess

class MainActivity : Activity() {

    private fun lowPriorityExecutor(name: String): ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread({
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) } catch (_: Exception) { }
            task.run()
        }, name).apply { isDaemon = true }
    }

    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private lateinit var bgView: BackgroundView
    private lateinit var backFx: EffectsView
    private lateinit var face: ClockFaceView
    private lateinit var frontFx: EffectsView
    private lateinit var shortcutBar: ShortcutBar
    /** Istnieje tylko w stylu Panorama; w Klasycznym null. */
    private var panorama: PanoramaView? = null
    /** Sekcja Ramka (pełnoekranowy pokaz zdjęć); istnieje tylko, gdy jest otwarta. */
    private var frameShow: FrameShowView? = null
    /** Sekcja Dom (widżety innych aplikacji); istnieje tylko, gdy jest otwarta. */
    private var homeView: HomeWidgetsView? = null
    /** Sekcja Pogoda (pełna prognoza); istnieje tylko, gdy jest otwarta. */
    private var weatherView: WeatherSectionView? = null
    /** Stały pasek sekcji stylu Panorama (jeden dla Panoramy, Ramki i Dom); w Klasycznym ukryty. */
    private lateinit var sectionBar: SectionBar
    private var homeWidgetsController: HomeWidgetsController? = null
    private var panoramaDate = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault())
    private var panoramaTime = SimpleDateFormat("H:mm", Locale.getDefault())
    private lateinit var dimView: View
    private lateinit var brightness: BrightnessController
    private lateinit var wifiReconnect: WifiReconnect
    private lateinit var radio: RadioCoordinator

    private val handler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = lowPriorityExecutor("DeskClock-weather-network")
    private val calExecutor: ExecutorService = lowPriorityExecutor("DeskClock-calendar")
    private val calendarObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            refreshCalendar()
        }
    }

    /** Urodziny z kontaktów: tylko w pamięci, nigdy w ustawieniach ani w dzienniku. */
    private var birthdayEntries: List<BirthdayEntry> = emptyList()
    private var birthdayBadge: BirthdayBadge? = null
    private var birthdayDayKey = -1
    private var birthdayLoading = false
    private var birthdayPending = false
    private var birthdayReadAt = 0L
    private var birthdayLogged = ""
    private var birthdayObserverRegistered = false
    private val birthdayObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            refreshBirthdays(force = false)
        }
    }
    private val birthdayRetry = Runnable { refreshBirthdays(force = false) }

    private var weather: WeatherData? = null
    private var warnings: List<WeatherWarning> = emptyList()
    private var currentWarning: WeatherWarning? = null
    private val warningSource: WarningSource = ImgwWarningSource()
    private var warningCycleKey = ""
    private var warningCycleStarted = 0L
    private var warningConfigKey = ""
    private var fetching = false
    private var lastError: String? = null

    private var dateFmt = SimpleDateFormat("d MMM yyyy EEEE", Locale.getDefault())
    private var timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private var ampmFmt: SimpleDateFormat? = null
    private val isoDay = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private var lastMinuteKey = -1L
    private var lastSsidCheck = 0L
    private var lastShift = 0L
    private var shiftIndex = 0
    private var lastLocRequest = 0L
    private var previewActive = false
    private var permissionAsked = false
    private var lastDark = false
    private var calLoading = false
    private var calendarRefreshPending = false
    private var calendarObserverRegistered = false
    private val startedAt = SystemClock.elapsedRealtime()
    private var wifiLock: WifiManager.WifiLock? = null
    private var refreshCycleNumber = 1
    private var refreshCycleStartedAt = 0L

    companion object {
        private var lastDailyRestartDay = -1

        private const val REFRESH_CYCLE_MS = 300_000L
        private const val WEATHER_OFFSET_MS = 10_000L
        private const val CALENDAR_OFFSET_MS = 90_000L
        /** Przyciemnienie Panoramy, gdy tłem jest zdjęcie. */
        private const val PHOTO_SCRIM = 0.40f
        private const val WEATHER_INTERVAL_MS = 15L * 60L * 1000L
        /** Zmiany w kontaktach czytamy najwyżej raz na minutę. */
        private const val BIRTHDAY_MIN_INTERVAL_MS = 60_000L

        /** Ustaw false, aby jutrzejszy komunikat kończył się na „Jutro …; 80%”. */
        private const val SHOW_START_TIME_FOR_TOMORROW = true
    }

    // ================================================================ cykl życia
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        CalendarSyncScheduler.schedule(this)
        wifiReconnect = WifiReconnect(this, prefs)
        migrate()
        setupWindow()

        root = FrameLayout(this)
        bgView = BackgroundView(this)
        backFx = EffectsView(this, front = false)
        face = ClockFaceView(this)
        frontFx = EffectsView(this, front = true)
        shortcutBar = ShortcutBar(this)
        sectionBar = SectionBar(this).apply { visibility = View.GONE }
        dimView = View(this).apply { setBackgroundColor(0xFF000000.toInt()); alpha = 0f }
        val mp = FrameLayout.LayoutParams.MATCH_PARENT
        root.addView(bgView, FrameLayout.LayoutParams(mp, mp))
        root.addView(backFx, FrameLayout.LayoutParams(mp, mp))
        root.addView(face, FrameLayout.LayoutParams(mp, mp))
        root.addView(frontFx, FrameLayout.LayoutParams(mp, mp))
        // Pod dimView, więc tryb nocny przyciemnia pasek razem z tarczą.
        root.addView(shortcutBar, FrameLayout.LayoutParams(mp, 0, Gravity.BOTTOM))
        // Nad Panoramą, Ramką i Dom, ale pod dimView: nocne przyciemnienie obejmuje też pasek.
        root.addView(sectionBar, FrameLayout.LayoutParams(mp, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        root.addView(dimView, FrameLayout.LayoutParams(mp, mp))
        root.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) handler.post { updateSectionMargins() }
        }
        setContentView(root)
        radio = RadioCoordinator(this, face)
        radio.listener = { updatePanoramaRadio() }

        setupInsets()
        setupGestures()
        if (savedInstanceState != null && prefs.panorama) homeWidgets().restore(savedInstanceState)

        brightness = BrightnessController(this, prefs) { overlay, dark -> onDimChanged(overlay, dark) }

        weather = WeatherData.fromJson(prefs.weatherJson)
        warnings = WeatherWarningCache.fromJson(prefs.warningJson)
        weather?.let { Status.lastFetch = it.fetchedAt; Status.lastTransport = it.transport }
        Diag.log("Start aplikacji ${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
        handler.postDelayed({ if (!isFinishing) AppDocuments.maybeShowStartup(this) }, 700L)
        restartRefreshCycle()
    }

    /** Jednorazowe dostosowanie ustawień po aktualizacji. */
    private fun migrate() {
        val sp = prefs.sp
        if (!sp.getBoolean("migr_sleet", false)) {
            val set = try { sp.getStringSet("fx_types", null) } catch (e: ClassCastException) { null }
            val ed = sp.edit()
            if (set != null && !set.contains("sleet")) ed.putStringSet("fx_types", HashSet(set).apply { add("sleet") })
            ed.putBoolean("migr_sleet", true).apply()
        }
        if (!sp.getBoolean("migr_flexible_layout", false)) {
            val oldForecast = try { sp.getBoolean("show_forecast", true) } catch (_: ClassCastException) { true }
            val ed = sp.edit().putBoolean("migr_flexible_layout", true)
            if (!sp.contains("forecast_days")) ed.putString("forecast_days", if (oldForecast) "3" else "0")
            ed.apply()
        }
        if (!sp.contains("city_country_code")) {
            val inPoland = prefs.cityLat in 49.0..54.9 && prefs.cityLon in 14.0..24.3
            sp.edit().putString("city_country_code", if (inPoland) "PL" else "").apply()
        }
        if (!sp.getBoolean("migr_no_ota", false)) {
            // Fork bez aktualizacji OTA: usuń pozostałości po kanale aktualizacji.
            sp.edit()
                .remove("update_channel")
                .remove("ota_last_check")
                .remove("ota_last_error")
                .remove("ota_cached_update")
                .putBoolean("migr_no_ota", true)
                .apply()
        }
    }

    override fun onResume() {
        super.onResume()
        applySettings()
        applySystemBars()
        brightness.start()
        acquireWifiLock()
        radio.startForForeground(prefs.remoteRadioEnabled, prefs.remoteRadioPort)
        maybeAskPermission()
        registerCalendarObserver()
        // Po starcie i po powrocie z ustawień (np. po włączeniu funkcji i przyznaniu dostępu).
        registerBirthdayObserver()
        refreshBirthdays(force = true)
        val covered = frameShow != null || homeView != null || weatherView != null
        backFx.setRunning(!covered)
        frontFx.setRunning(!covered)
        // Tło pod Ramką i Dom i tak jest zasłonięte, więc nie zmienia zdjęć.
        if (covered) bgView.pauseFrame()
        frameShow?.start()
        homeView?.start()
        weatherView?.start()
        handler.removeCallbacks(tick)
        handler.post(tick)
        startNowPlaying()
    }

    override fun onPause() {
        NowPlaying.stop()
        handler.removeCallbacks(tick)
        unregisterCalendarObserver()
        unregisterBirthdayObserver()
        handler.removeCallbacks(birthdayRetry)
        brightness.stop()
        backFx.setRunning(false)
        frontFx.setRunning(false)
        bgView.pauseFrame()
        frameShow?.pause()
        homeView?.pause()
        weatherView?.pause()
        releaseWifiLock()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        // Widżety sekcji Dom odświeżają się tylko wtedy, gdy aplikacja jest widoczna.
        if (prefs.panorama) homeWidgets().startListening()
    }

    override fun onStop() {
        // Bez usługi działającej w tle: po zniknięciu głównego ekranu zawsze zapada cisza.
        if (::radio.isInitialized) radio.stopForBackground()
        homeWidgetsController?.stopListening()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        homeWidgetsController?.save(outState)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (homeWidgetsController?.onActivityResult(requestCode, resultCode) == true) return
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onDestroy() {
        removeRefreshCycleCallbacks()
        if (::radio.isInitialized) radio.release()
        executor.shutdownNow()
        calExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySystemBars()
    }

    override fun onBackPressed() {
        if (frameShow != null) {
            closeFrame()
            return
        }
        if (homeView != null) {
            closeHome()
            return
        }
        if (weatherView != null) {
            closeWeather()
            return
        }
        if (prefs.launcherMode) return
        super.onBackPressed()
    }

    // ================================================================ okno / pełny ekran
    private fun setupWindow() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        if (Build.VERSION.SDK_INT < 30) {
            window.decorView.setOnSystemUiVisibilityChangeListener { vis ->
                if (vis and View.SYSTEM_UI_FLAG_FULLSCREEN == 0) {
                    handler.removeCallbacks(hideRunnable)
                    handler.postDelayed(hideRunnable, 2500)
                }
            }
        }
    }

    private val hideRunnable = Runnable { applySystemBars() }

    /** Ukrywa paski systemowe albo, gdy tak wybrano w ustawieniach, zostawia je stale widoczne. */
    private fun applySystemBars() = SystemBars.apply(window, prefs.showSystemBars)

    private fun setupInsets() {
        if (Build.VERSION.SDK_INT >= 28) {
            root.setOnApplyWindowInsetsListener { _, insets ->
                val cut = insets.displayCutout
                if (cut != null) face.safe.set(cut.safeInsetLeft, cut.safeInsetTop, cut.safeInsetRight, cut.safeInsetBottom)
                else face.safe.set(0, 0, 0, 0)
                face.invalidate()
                insets
            }
        }
    }

    /** Tylko orientacja pozioma (z opcją obrotu o 180°). */
    private fun applyOrientation() {
        val o = when (prefs.landscapeMode) {
            "normal" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            "reverse" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        if (requestedOrientation != o) requestedOrientation = o
    }

    // ================================================================ gesty
    private fun setupGestures() {
        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                panorama?.let {
                    if (it.isBirthday(e.x, e.y)) showBirthdays()
                    else if (it.isClock(e.x, e.y)) restartRefreshCycle()
                    applySystemBars()
                    return true
                }
                when (face.topmostElementAt(e.x, e.y)) {
                    LayoutElementId.WARNING -> currentWarning?.let { showWarningDetails(it) }
                    LayoutElementId.RADIO -> radio.openPanel()
                    LayoutElementId.CLOCK -> restartRefreshCycle()
                    LayoutElementId.NOW_PLAYING -> onNowPlayingTap(e.x, e.y)
                }
                applySystemBars()
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (panorama != null) {
                    startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
                    return
                }
                when (val element = face.topmostElementAt(e.x, e.y)) {
                    LayoutElementId.CLOCK -> startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
                    null -> Unit
                    else -> startActivity(Intent(this@MainActivity, LayoutEditorActivity::class.java).apply {
                        putExtra(LayoutEditorActivity.EXTRA_SELECTED_ELEMENT, element)
                    })
                }
            }
        })
        root.setOnTouchListener { _, ev -> gd.onTouchEvent(ev); true }
    }

    // ================================================================ Teraz gra
    /** Lokalny odczyt sesji multimediów; tylko gdy kafelek jest włączony w układzie. */
    private fun startNowPlaying() {
        if (panorama != null || face.layout.item(LayoutElementId.NOW_PLAYING)?.visible != true) {
            NowPlaying.stop()
            face.nowPlayingState = NowPlayingState.HIDDEN
            face.nowPlaying = null
            return
        }
        NowPlaying.start(this) { state, info ->
            if (isFinishing) return@start
            face.nowPlayingState = state
            face.nowPlaying = info
            face.invalidate()
        }
    }

    private fun onNowPlayingTap(x: Float, y: Float) {
        if (face.nowPlayingState == NowPlayingState.NO_ACCESS) {
            NowPlaying.openAccessSettings(this)
            return
        }
        face.nowPlayingActionAt(x, y)?.let { NowPlaying.perform(it) }
    }

    /**
     * Pięciominutowy cykl jest liczony od startu aplikacji. Dotknięcie zegara
     * zeruje go do n=1; nie uruchamia żadnego ciężkiego zadania na wątku UI.
     */
    private fun restartRefreshCycle() {
        removeRefreshCycleCallbacks()
        refreshCycleNumber = 1
        refreshCycleStartedAt = SystemClock.uptimeMillis()
        scheduleRefreshCycle(refreshCycleStartedAt)
        Diag.log("Cykl odświeżania: start n=1")
    }

    private val weatherCycleTask = Runnable {
        if (!isFinishing && refreshCycleNumber == 1) fetchWeatherInBackground()
    }

    private val calendarCycleTask = Runnable {
        if (!isFinishing) refreshCalendar()
    }

    private val nextRefreshCycleTask = Runnable {
        if (isFinishing) return@Runnable
        refreshCycleNumber = if (refreshCycleNumber >= 3) 1 else refreshCycleNumber + 1
        refreshCycleStartedAt += REFRESH_CYCLE_MS
        scheduleRefreshCycle(refreshCycleStartedAt)
        Diag.log("Cykl odświeżania: n=$refreshCycleNumber")
    }

    private fun scheduleRefreshCycle(startAt: Long) {
        if (refreshCycleNumber == 1) handler.postAtTime(weatherCycleTask, startAt + WEATHER_OFFSET_MS)
        handler.postAtTime(calendarCycleTask, startAt + CALENDAR_OFFSET_MS)
        handler.postAtTime(nextRefreshCycleTask, startAt + REFRESH_CYCLE_MS)
    }

    private fun removeRefreshCycleCallbacks() {
        handler.removeCallbacks(weatherCycleTask)
        handler.removeCallbacks(calendarCycleTask)
        handler.removeCallbacks(nextRefreshCycleTask)
    }

    // ================================================================ ustawienia
    private fun applySettings() {
        applyOrientation()
        warnings = WeatherWarningCache.fromJson(prefs.warningJson)
        val loc = if (Locale.getDefault().language == "pl") Locale("pl", "PL") else Locale.UK
        dateFmt = try { SimpleDateFormat(prefs.dateFormat, loc) } catch (e: Exception) { SimpleDateFormat("d MMM yyyy EEEE", loc) }
        if (prefs.use24h) {
            timeFmt = SimpleDateFormat("HH:mm", loc); ampmFmt = null
        } else {
            timeFmt = SimpleDateFormat("h:mm", loc); ampmFmt = SimpleDateFormat("a", loc)
        }

        val density = resources.displayMetrics.density
        face.layout = prefs.loadLayout()
        face.globalFontKey = prefs.globalFont
        face.forecastDays = prefs.forecastDays
        face.showWifiName = prefs.showWifi
        face.textColor = prefs.textColor
        face.outlinePx = prefs.outlineWidth * density
        face.outlineColor = prefs.outlineColor
        face.tempColors = prefs.tempColors
        face.iconOpacity = prefs.iconOpacity
        face.iconDim = prefs.iconDim
        face.iconSet = prefs.iconSet
        face.iconAnimated = prefs.iconAnimated
        face.edgePercent = prefs.edgePercent
        face.avoidCamera = prefs.avoidCamera
        face.calendarFontPercent = prefs.calendarFontPercent
        face.warningFontPercent = prefs.warningFontPercent
        if (!prefs.burnIn) { face.shiftX = 0f; face.shiftY = 0f }
        configureShortcutBar()
        configurePanorama(loc)

        bgView.configure(prefs, weather)

        previewActive = prefs.previewFx != null && System.currentTimeMillis() < prefs.previewUntil

        // Zmiana lokalizacji lub modelu rozpoczyna nowy cykl; pogoda ruszy po 10 s.
        val target = currentLocation()
        val w = weather
        if (target != null && (w == null || w.locKey != WeatherApi.locKey(target.first, target.second, prefs.weatherModel))) {
            restartRefreshCycle()
        }
        val newWarningConfig = listOf(prefs.imgwEnabled.toString(), prefs.imgwApiUrl,
            prefs.imgwCountyCode, prefs.imgwMunicipalityCode, prefs.imgwEligibleLocation.toString()).joinToString("|")
        if (newWarningConfig != warningConfigKey) {
            warningConfigKey = newWarningConfig
            restartRefreshCycle()
        }
        lastMinuteKey = -1L
        lastSsidCheck = 0L
        configureEffects()
        updateWeatherTexts()
        updateWarningDisplay(force = true)
        updateClock()
    }

    private fun maybeAskPermission() {
        if (permissionAsked || Build.VERSION.SDK_INT < 23) return
        val need = ArrayList<String>()
        if ((prefs.locMode == "auto" || prefs.showWifi) && !LocationHelper.hasFinePermission(this)) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION)
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (prefs.calEnabled && !CalendarReader.hasPermission(this)) {
            need.add(Manifest.permission.READ_CALENDAR)
        }
        if (need.isNotEmpty()) {
            permissionAsked = true
            requestPermissions(need.toTypedArray(), 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        lastSsidCheck = 0L
        lastLocRequest = 0L
        registerCalendarObserver()
        refreshCalendar()
    }

    // ================================================================ zegar (co 0,5 s)
    private val tick = object : Runnable {
        override fun run() {
            try { onTick() } catch (e: Exception) { Diag.log("Błąd w pętli: ${e.message}") }
            handler.postDelayed(this, 500)
        }
    }

    private fun onTick() {
        updateClock()
        brightness.update()
        updateWarningDisplay(force = false)
        wifiReconnect.tick()

        val el = SystemClock.elapsedRealtime()
        if (lastSsidCheck == 0L || el - lastSsidCheck > 30_000L) {
            lastSsidCheck = el
            face.ssidText = if (prefs.showWifi) readNetworkName() else ""
            face.invalidate()
        }
        if (prefs.locMode == "auto" && (lastLocRequest == 0L || el - lastLocRequest > 24 * 3600_000L)) {
            lastLocRequest = el
            requestAutoLocation()
        }
        if (prefs.burnIn && el - lastShift > 120_000L) {
            lastShift = el
            shiftIndex = (shiftIndex + 1) % 9
            val m = (panorama?.let { min(it.width, it.height) } ?: min(face.width, face.height)) * 0.012f
            face.shiftX = ((shiftIndex % 3) - 1) * m
            shortcutBar.translationX = face.shiftX
            face.shiftY = ((shiftIndex / 3) - 1) * m
            panorama?.setShift(face.shiftX, face.shiftY)
            frameShow?.setShift(face.shiftX, face.shiftY)
            homeView?.setShift(face.shiftX, face.shiftY)
            weatherView?.setShift(face.shiftX, face.shiftY)
            sectionBar.setShift(face.shiftX)
            face.invalidate()
        }
        if (previewActive && System.currentTimeMillis() > prefs.previewUntil) {
            previewActive = false
            prefs.sp.edit().remove("preview_fx").apply()
            configureEffects()
        }
        checkDailyRestart()
    }

    private fun updateClock() {
        if (!TimeSource.valid()) {
            if (face.timeText != "--:--") {
                face.timeText = "--:--"; face.ampmText = ""
                face.dateText = getString(R.string.waiting_for_time)
                face.invalidate()
                panorama?.apply { time = "–:––"; ampm = ""; date = getString(R.string.waiting_for_time); invalidate() }
                frameShow?.apply { time = "–:––"; ampm = ""; date = getString(R.string.waiting_for_time); invalidate() }
                homeView?.apply { time = "–:––"; ampm = ""; refreshHeader() }
                weatherView?.apply { time = "–:––"; ampm = ""; refreshHeader() }
            }
            return
        }
        val now = TimeSource.now()
        val minuteKey = now / 60_000L
        if (minuteKey == lastMinuteKey) return
        lastMinuteKey = minuteKey
        val d = Date(now)
        face.timeText = timeFmt.format(d)
        face.ampmText = ampmFmt?.format(d) ?: ""
        face.dateText = dateFmt.format(d)
        panorama?.apply {
            time = panoramaTime.format(d)
            ampm = face.ampmText
            date = panoramaDate.format(d)
        }
        frameShow?.apply {
            time = panoramaTime.format(d)
            ampm = face.ampmText
            date = panoramaDate.format(d)
            invalidate()
        }
        homeView?.apply {
            time = panoramaTime.format(d)
            ampm = face.ampmText
            refreshHeader()
        }
        weatherView?.apply {
            time = panoramaTime.format(d)
            ampm = face.ampmText
            refreshHeader()
        }
        bgView.onMinute()
        updateWeatherTexts()
        // Nowy dzień (północ albo zmiana strefy czasu): urodziny od nowa, z ponownym odczytem kontaktów.
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val dayKey = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
        if (dayKey != birthdayDayKey) {
            val first = birthdayDayKey == -1
            birthdayDayKey = dayKey
            if (!first) refreshBirthdays(force = true) else applyBirthdays()
        }
    }

    // ================================================================ urodziny
    private fun birthdaysWanted() = panorama != null && BirthdayReader.available(this, prefs)

    private fun registerBirthdayObserver() {
        if (birthdayObserverRegistered || !birthdaysWanted() || BirthdayReader.testEntries != null) return
        try {
            contentResolver.registerContentObserver(ContactsContract.AUTHORITY_URI, true, birthdayObserver)
            birthdayObserverRegistered = true
        } catch (e: Exception) {
            Diag.log("Urodziny – nie udało się włączyć obserwatora: ${e.javaClass.simpleName}")
        }
    }

    private fun unregisterBirthdayObserver() {
        if (!birthdayObserverRegistered) return
        try {
            contentResolver.unregisterContentObserver(birthdayObserver)
        } catch (_: Exception) {
        } finally {
            birthdayObserverRegistered = false
        }
    }

    /**
     * Odczyt kontaktów w tle. [force] = start, powrót z ustawień, nowy dzień; zmiany w kontaktach
     * (obserwator) najwyżej raz na minutę.
     */
    private fun refreshBirthdays(force: Boolean) {
        handler.removeCallbacks(birthdayRetry)
        if (!birthdaysWanted()) {
            birthdayEntries = emptyList()
            birthdayPending = false
            unregisterBirthdayObserver()
            applyBirthdays()
            return
        }
        if (birthdayLoading) {
            birthdayPending = true
            return
        }
        val since = SystemClock.elapsedRealtime() - birthdayReadAt
        if (!force && birthdayReadAt != 0L && since < BIRTHDAY_MIN_INTERVAL_MS) {
            handler.postDelayed(birthdayRetry, BIRTHDAY_MIN_INTERVAL_MS - since)
            return
        }
        birthdayPending = false
        birthdayLoading = true
        birthdayReadAt = SystemClock.elapsedRealtime()
        val ctx = applicationContext
        try {
            calExecutor.execute {
                val read = try { BirthdayReader.read(ctx) } catch (e: Exception) { BirthdayRead(emptyList(), 0) }
                handler.post {
                    birthdayLoading = false
                    if (isFinishing) return@post
                    birthdayEntries = read.entries
                    val summary = "${read.entries.size}|${read.skipped}"
                    if (summary != birthdayLogged) {
                        birthdayLogged = summary
                        BirthdayReader.logResult(read)
                    }
                    applyBirthdays()
                    if (birthdayPending) refreshBirthdays(force = false)
                }
            }
        } catch (e: Exception) {
            birthdayLoading = false
        }
    }

    /** Liczy kafelek z danych w pamięci (bez odczytu kontaktów) i przekazuje go widokom Panoramy. */
    private fun applyBirthdays() {
        val badge = if (birthdaysWanted() && TimeSource.valid()) {
            Birthdays.badge(this, Birthdays.upcoming(birthdayEntries, TimeSource.now(), prefs.birthdayDays))
        } else null
        birthdayBadge = badge
        panorama?.let { it.birthday = badge; it.invalidate() }
        frameShow?.let { it.birthday = badge; it.invalidate() }
        homeView?.birthday = badge
        weatherView?.birthday = badge
    }

    /** Proste okno z listą wszystkich nadchodzących urodzin z kafelka. */
    private fun showBirthdays() {
        val list = birthdayBadge?.all.orEmpty()
        if (list.isEmpty() || isFinishing) return
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.birthday_list_title)
            .setMessage(list.joinToString("\n") { Birthdays.listLine(this, it) })
            .setPositiveButton(R.string.close, null)
            .create()
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
        handler.postDelayed({ if (!isFinishing && dialog.isShowing) dialog.dismiss() }, 30_000L)
    }

    // ================================================================ kalendarz
    private fun registerCalendarObserver() {
        if (calendarObserverRegistered || !prefs.calEnabled || !CalendarReader.hasPermission(this)) return
        try {
            contentResolver.registerContentObserver(CalendarContract.Events.CONTENT_URI, true, calendarObserver)
            calendarObserverRegistered = true
        } catch (e: Exception) {
            Diag.log("Kalendarz – nie udało się włączyć obserwatora: ${e.message}")
        }
    }

    private fun unregisterCalendarObserver() {
        if (!calendarObserverRegistered) return
        try {
            contentResolver.unregisterContentObserver(calendarObserver)
        } catch (_: Exception) {
        } finally {
            calendarObserverRegistered = false
        }
    }

    private fun refreshCalendar() {
        if (!prefs.calEnabled || !TimeSource.valid()) {
            calendarRefreshPending = false
            if (face.calText.isNotEmpty()) { face.calText = ""; face.invalidate() }
            return
        }
        if (calLoading) {
            calendarRefreshPending = true
            return
        }
        calendarRefreshPending = false
        calLoading = true
        val now = TimeSource.now()
        val ctx = applicationContext
        try {
            calExecutor.execute {
                val text = try { CalendarReader.todayText(ctx, prefs, now) } catch (e: Exception) { "" }
                handler.post {
                    calLoading = false
                    if (text != face.calText) {
                        face.calText = text
                        face.invalidate()
                    }
                    if (calendarRefreshPending) refreshCalendar()
                }
            }
        } catch (e: Exception) {
            calLoading = false
        }
    }

    // ================================================================ ostrzeżenia meteorologiczne
    private fun updateWarningDisplay(force: Boolean) {
        val now = TimeSource.now()
        val active = if (prefs.imgwEnabled && prefs.imgwEligibleLocation) warnings
            .filter { it.appliesTo(prefs.imgwMunicipalityCode) && it.isVisible(now) }
            .sortedWith(WeatherWarningOrder.at(now))
        else emptyList()
        val key = active.joinToString("|") { it.id }
        if (key != warningCycleKey) {
            warningCycleKey = key
            warningCycleStarted = now
        }
        val selected = if (active.isEmpty()) null else {
            val index = (((now - warningCycleStarted).coerceAtLeast(0L) / 8_000L) % active.size).toInt()
            active[index]
        }
        val selectedLine = selected?.let { warningDisplayLine(it, now) } ?: ""
        if (force || selected?.id != currentWarning?.id || face.warningText != selectedLine) {
            currentWarning = selected
            face.warningText = selectedLine
            face.warningColor = warningColor(selected?.level ?: 1)
            face.invalidate()
            weatherView?.setWarning(selectedLine, face.warningColor)
        }
    }

    private fun warningDisplayLine(warning: WeatherWarning, now: Long): String {
        val base = warning.displayLine()
        return if (warning.validFrom > now) {
            val starts = getString(R.string.warning_starts_at, ImgwTime.formatClock(warning.validFrom))
            if (ImgwTime.isTomorrow(warning.validFrom, now)) {
                val tomorrow = getString(R.string.warning_tomorrow, base)
                if (SHOW_START_TIME_FOR_TOMORROW) "$tomorrow; $starts" else tomorrow
            } else {
                "$base; $starts"
            }
        } else if (warning.validTo > ImgwTime.endOfToday(now)) {
            "$base; ${getString(R.string.warning_until_tomorrow)}"
        } else {
            "$base; ${getString(R.string.warning_ends_at, ImgwTime.formatClock(warning.validTo))}"
        }
    }

    private fun warningColor(level: Int): Int = when (level) {
        1 -> 0xFFFFD54F.toInt() // żółty
        2 -> 0xFFFF9800.toInt() // pomarańczowy
        3 -> 0xFFF44336.toInt() // czerwony — najwyższy standardowy stopień IMGW
        else -> 0xFF9C27B0.toInt() // rezerwa dla niestandardowego/przyszłego stopnia 4+
    }

    private fun showWarningDetails(warning: WeatherWarning) {
        val probability = warning.probability.trim().removeSuffix("%").ifBlank { "—" }
        val lines = ArrayList<String>()
        lines += getString(R.string.warning_probability, probability)
        lines += getString(R.string.warning_valid_from, ImgwTime.format(warning.validFrom))
        lines += getString(R.string.warning_valid_to, ImgwTime.format(warning.validTo))
        if (warning.body.isNotBlank()) lines += "\n${warning.body}"
        if (warning.comment.isNotBlank() && !warning.comment.trim().equals("Brak.", ignoreCase = true)) {
            lines += "\n${warning.comment.trim()}"
        }
        if (warning.office.isNotBlank()) lines += "\n${getString(R.string.warning_office, warning.office)}"
        lines += getString(R.string.warning_source, ImgwWarningSource.SOURCE_NAME)
        val density = resources.displayMetrics.density
        val title = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBaselineAligned(true)
            setPadding((24 * density).toInt(), (14 * density).toInt(), (24 * density).toInt(), (4 * density).toInt())
        }
        val titleText = TextView(this).apply {
            text = warning.eventName
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
        }
        title.addView(WarningTriangleView(this).apply {
            warningColor = this@MainActivity.warningColor(warning.level)
            matchText(titleText.paint)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = (10 * density).toInt()
        })
        title.addView(titleText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val dialog = AlertDialog.Builder(this)
            .setCustomTitle(title)
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton(R.string.close, null)
            .create()
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
        handler.postDelayed({ if (!isFinishing && dialog.isShowing) dialog.dismiss() }, 30_000L)
    }

    /** Wywoływane wyłącznie razem z cyklem odświeżania pogody. */
    private fun refreshWarningsInBackground() {
        if (!prefs.imgwEnabled || !prefs.imgwEligibleLocation || prefs.imgwCountyCode.isBlank()) {
            handler.post { updateWarningDisplay(force = true) }
            return
        }
        val url = prefs.imgwApiUrl
        if (url.isBlank()) return
        try {
            val fetched = warningSource.fetch(url, prefs.imgwCountyCode, prefs.allowHttp)
            handler.post {
                warnings = fetched
                prefs.warningJson = WeatherWarningCache.toJson(fetched)
                updateWarningDisplay(force = true)
            }
        } catch (e: Exception) {
            Diag.log("Pobieranie ostrzeżeń ${warningSource.sourceName} nieudane – ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    // ================================================================ pogoda
    private fun currentLocation(): Pair<Double, Double>? = when (prefs.locMode) {
        "auto" -> if (prefs.hasAuto) Pair(prefs.autoLat, prefs.autoLon) else Pair(prefs.cityLat, prefs.cityLon)
        "coords" -> {
            val la = prefs.coordLat; val lo = prefs.coordLon
            if (la != null && lo != null && la in -90.0..90.0 && lo in -180.0..180.0) Pair(la, lo) else null
        }
        else -> Pair(prefs.cityLat, prefs.cityLon)
    }

    private fun requestAutoLocation() {
        LocationHelper.request(this, { lat, lon ->
            val changed = !prefs.hasAuto ||
                Math.abs(prefs.autoLat - lat) > 0.02 || Math.abs(prefs.autoLon - lon) > 0.02
            prefs.saveAuto(lat, lon)
            if (changed) {
                Diag.log(String.format(Locale.US, "Lokalizacja automatyczna: %.4f, %.4f", lat, lon))
                restartRefreshCycle()
            }
        }, { err ->
            Diag.log("Lokalizacja automatyczna: $err")
        })
    }

    private fun fetchWeatherInBackground() {
        if (fetching) return
        val loc = currentLocation()
        if (loc == null) {
            lastError = getString(R.string.no_location)
            updateWeatherTexts()
            return
        }
        fetching = true
        val allowHttp = prefs.allowHttp
        val model = prefs.weatherModel
        Status.location = String.format(Locale.US, "%s %.4f, %.4f (%s)", prefs.locMode, loc.first, loc.second, model)
        executor.execute {
            try {
                val (data, serverDate) = WeatherApi.fetch(loc.first, loc.second, model, allowHttp)
                handler.post {
                    TimeSource.onServerDate(serverDate)
                    val stamped = data.copy(fetchedAt = TimeSource.now())
                    weather = stamped
                    prefs.weatherJson = stamped.toJson()
                    fetching = false
                    lastError = null
                    Status.lastFetch = stamped.fetchedAt
                    Status.lastTransport = stamped.transport
                    bgView.setWeather(stamped)
                    lastMinuteKey = -1L
                    configureEffects()
                    updateWeatherTexts()
                    updateClock()
                }
            } catch (e: Exception) {
                val msg = "${e.javaClass.simpleName}: ${e.message}"
                Diag.log("Pobieranie pogody nieudane – $msg")
                handler.post {
                    fetching = false
                    lastError = msg
                    Status.lastError = msg
                    updateWeatherTexts()
                }
            } finally {
                // IMGW jest odświeżane bezpośrednio po zakończeniu próby pobrania pogody.
                refreshWarningsInBackground()
            }
        }
    }

    private fun plainTemp(v: Double): String {
        val r = v.roundToInt()
        return if (r < 0) "-${-r}" else "${if (r == 0) 0 else r}"
    }

    /** Krótki zapis z myślnikiem zgodnym z Androidem 4.4: 3°, -1°. */
    private fun shortTemp(v: Double): String {
        val r = v.roundToInt()
        return if (r < 0) "-${-r}°" else "$r°"
    }

    private fun buildForecast(w: WeatherData): List<FcItem> {
        val days = prefs.forecastDays
        if (days <= 0) return emptyList()
        val today = isoDay.format(Date(TimeSource.now()))
        val names = resources.getStringArray(R.array.day_short)
        val cal = Calendar.getInstance()
        return w.nextDays(today, days).mapNotNull { d ->
            try {
                cal.time = isoDay.parse(d.date) ?: return@mapNotNull null
                val name = names[(cal.get(Calendar.DAY_OF_WEEK) - 1).coerceIn(0, 6)]
                FcItem(name, d.kind, shortTemp(d.tMax) + "/" + shortTemp(d.tMin))
            } catch (e: Exception) { null }
        }
    }

    private fun updateWeatherTexts() {
        val w = weather
        if (w == null) {
            face.kind = null
            face.tempValue = null
            face.forecast = emptyList()
            face.tempText = ""; face.minText = ""; face.maxText = ""
            face.pressureText = ""
            face.updateText = "--:--"
            face.refreshing = fetching
            face.updateWarn = lastError != null
        } else {
            face.kind = w.kind
            face.isDay = w.isDay
            face.tempValue = w.temp
            face.tempText = plainTemp(w.temp)
            face.minText = "↓ ${shortTemp(w.tMin)}"
            face.maxText = "↑ ${shortTemp(w.tMax)}"
            face.forecast = buildForecast(w)
            val staleAfter = 2 * WEATHER_INTERVAL_MS
            val stale = TimeSource.now() - w.fetchedAt > staleAfter
            val hhmm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(w.fetchedAt))
            face.updateText = hhmm
            face.refreshing = fetching
            face.updateWarn = stale
            face.pressureText = w.pressure?.let { pressure ->
                val p = pressure.roundToInt()
                val d = (w.pressureDelta3h ?: 0.0).roundToInt()
                if (abs(d) >= 2) "$p hPa ${if (d > 0) "↗" else "↘"} (${if (d > 0) "+$d" else "-${abs(d)}"} hPa)"
                else "$p hPa →"
            } ?: ""
        }
        face.invalidate()
        updatePanoramaWeather()
    }

    // ================================================================ styl Panorama
    private fun configurePanorama(locale: Locale) {
        if (!prefs.panorama) {
            closeFrame()
            closeHome()
            closeWeather()
            sectionBar.visibility = View.GONE
            panorama?.let { root.removeView(it) }
            panorama = null
            face.visibility = View.VISIBLE
            return
        }
        val view = panorama ?: PanoramaView(this).also {
            panorama = it
            // W miejscu tarczy: nad tłem i chmurami, pod deszczem i nocnym przyciemnieniem.
            val fill = FrameLayout.LayoutParams.MATCH_PARENT
            root.addView(it, root.indexOfChild(face) + 1, FrameLayout.LayoutParams(fill, fill))
            face.visibility = View.GONE
            it.onRadioText = { radio.openPanel() }
            it.onRadioButton = { radio.togglePlayback() }
        }
        panoramaTime = SimpleDateFormat(if (prefs.use24h) "H:mm" else "h:mm", locale)
        panoramaDate = SimpleDateFormat("EEEE, d MMMM", locale)
        view.iconAnimated = prefs.iconAnimated
        view.location = when (prefs.locMode) {
            "auto" -> getString(R.string.panorama_auto_location)
            "coords" -> currentLocation()?.let { String.format(Locale.US, "%.2f, %.2f", it.first, it.second) } ?: getString(R.string.no_location)
            else -> prefs.cityName
        }
        view.setShift(face.shiftX, face.shiftY)
        weatherView?.let { it.location = view.location; it.hourFormat = panoramaTime; it.iconAnimated = prefs.iconAnimated }
        // Hue i SmartThings jako domyślne skróty, jeśli sloty nigdy nie były ustawiane (np. nowy profil).
        val defaults = Shortcuts.applyDefaults(prefs) { Shortcuts.isInstalled(this, it) }
        if (defaults.isNotEmpty()) Diag.log("Skróty: domyślnie ${defaults.joinToString()}")
        sectionBar.setSections(panoramaSections())
        sectionBar.setShift(face.shiftX)
        sectionBar.visibility = View.VISIBLE
        updatePanoramaRadio()
    }

    private fun panoramaSections(): List<PanoramaSection> {
        val out = ArrayList<PanoramaSection>()
        fun add(icon: Int, label: Int, action: () -> Unit) {
            out += PanoramaSection(resources.getDrawable(icon), getString(label), action = action)
        }
        // Pogoda, Ramka i Dom: podświetlone, gdy są otwarte; ponowne dotknięcie wraca do Panoramy.
        out += PanoramaSection(resources.getDrawable(R.drawable.ic_panorama_weather), getString(R.string.panorama_weather),
            SectionBar.WEATHER, tintable = true) { if (weatherView != null) closeWeather() else openWeather() }
        add(R.drawable.ic_panorama_radio, R.string.panorama_radio) { radio.openPanel() }
        out += PanoramaSection(resources.getDrawable(R.drawable.ic_panorama_frame), getString(R.string.panorama_frame),
            SectionBar.FRAME, tintable = true) { if (frameShow != null) closeFrame() else openFrame() }
        out += PanoramaSection(resources.getDrawable(R.drawable.ic_shortcut_home), getString(R.string.panorama_home),
            SectionBar.HOME, tintable = true) { if (homeView != null) closeHome() else openHome() }
        add(R.drawable.ic_panorama_alarm, R.string.panorama_alarm) { Shortcuts.openAlarms(this) }
        if (prefs.shortcutsEnabled) {
            for (packageName in prefs.shortcuts) {
                if (packageName.isBlank()) continue
                val (icon, label) = Shortcuts.button(this, packageName)
                out += PanoramaSection(icon, label) { Shortcuts.launch(this, packageName) }
            }
        }
        // Pulpit zawsze (poza trybem launchera): to jedyne wyjście z Panoramy do ekranu startowego tabletu.
        if (!prefs.launcherMode) add(R.drawable.ic_shortcut_desktop, R.string.shortcut_home) { Shortcuts.goHome(this) }
        return out
    }

    private fun updatePanoramaRadio() {
        val label = radio.label().ifBlank { getString(R.string.panorama_radio) }
        val playing = radio.isPlaying()
        panorama?.setRadio(label, playing)
        frameShow?.setRadio(label, playing)
    }

    // ================================================================ sekcja Ramka
    /**
     * Pełnoekranowy pokaz zdjęć nad Panoramą, w tej samej aktywności: radio gra dalej, a nocne
     * przyciemnienie (dimView leży wyżej) i jasność działają bez zmian.
     */
    private fun openFrame() {
        if (frameShow != null || panorama == null || isFinishing) return
        closeHome(reveal = false)
        closeWeather(reveal = false)
        val view = FrameShowView(this)
        frameShow = view
        // Pod paskiem sekcji i kończy się nad nim.
        root.addView(view, root.indexOfChild(sectionBar), aboveBar())
        view.onExit = { closeFrame() }
        view.onRadioText = { radio.openPanel() }
        view.onRadioButton = { radio.togglePlayback() }
        view.onOpenSettings = { SettingsActivity.open(this, "screen_background") }
        view.onTouched = { applySystemBars() }
        view.setShift(face.shiftX, face.shiftY)
        panorama?.let { view.time = it.time; view.ampm = it.ampm; view.date = it.date }
        view.birthday = birthdayBadge
        coverPanorama()
        sectionBar.setActive(SectionBar.FRAME)
        lastMinuteKey = -1L
        updateClock()
        updatePanoramaWeather()
        updatePanoramaRadio()
        view.start()
        Diag.log("Ramka: otwarta")
    }

    /** [reveal] = false przy przejściu wprost do innej sekcji: Panorama zostaje zasłonięta. */
    private fun closeFrame(reveal: Boolean = true) {
        val view = frameShow ?: return
        frameShow = null
        view.release()
        root.removeView(view)
        sectionBar.setActive(null)
        if (reveal) revealPanorama()
        Diag.log("Ramka: zamknięta")
    }

    /** Zasłonięte widoki nie muszą się rysować ani dekodować zdjęć tła. */
    private fun coverPanorama() {
        panorama?.visibility = View.GONE
        bgView.pauseFrame()
        bgView.visibility = View.INVISIBLE
        backFx.setRunning(false)
        frontFx.setRunning(false)
    }

    private fun revealPanorama() {
        panorama?.visibility = View.VISIBLE
        bgView.visibility = View.VISIBLE
        bgView.configure(prefs, weather)
        backFx.setRunning(true)
        frontFx.setRunning(true)
        lastMinuteKey = -1L
        updateClock()
    }

    /** Ramka i Dom kończą się nad paskiem sekcji. */
    private fun aboveBar(): FrameLayout.LayoutParams {
        val fill = FrameLayout.LayoutParams.MATCH_PARENT
        val height = if (root.height > 0) root.height else resources.displayMetrics.heightPixels
        return FrameLayout.LayoutParams(fill, fill).apply { bottomMargin = SectionBar.heightFor(height) }
    }

    private fun updateSectionMargins() {
        for (view in listOfNotNull<View>(frameShow, homeView, weatherView)) {
            val wanted = aboveBar().bottomMargin
            val lp = view.layoutParams as FrameLayout.LayoutParams
            if (lp.bottomMargin != wanted) {
                lp.bottomMargin = wanted
                view.layoutParams = lp
            }
        }
    }

    // ================================================================ sekcja Dom
    private fun homeWidgets(): HomeWidgetsController = homeWidgetsController
        ?: HomeWidgetsController(this).also {
            homeWidgetsController = it
            it.onAdded = { id, cols, rows -> onWidgetAdded(id, cols, rows) }
        }

    /** Plansza widżetów nad Panoramą, w tej samej aktywności (radio gra dalej). */
    private fun openHome() {
        if (homeView != null || panorama == null || isFinishing) return
        closeFrame(reveal = false)
        closeWeather(reveal = false)
        val controller = homeWidgets()
        controller.startListening()
        val view = HomeWidgetsView(this, controller)
        homeView = view
        root.addView(view, root.indexOfChild(sectionBar), aboveBar())
        view.onExit = { closeHome() }
        view.onAddWidget = { w, h -> pickWidget(w, h) }
        view.onTouched = { applySystemBars() }
        view.birthday = birthdayBadge
        view.onBirthdays = { showBirthdays() }
        view.setShift(face.shiftX, face.shiftY)
        coverPanorama()
        sectionBar.setActive(SectionBar.HOME)
        lastMinuteKey = -1L
        updateClock()
        updatePanoramaWeather()
        view.start()
        Diag.log("Dom: otwarta")
    }

    private fun closeHome(reveal: Boolean = true) {
        val view = homeView ?: return
        homeView = null
        view.release()
        root.removeView(view)
        sectionBar.setActive(null)
        if (reveal) revealPanorama()
        Diag.log("Dom: zamknięta")
    }

    // ================================================================ sekcja Pogoda
    /** Pełna prognoza nad Panoramą, w tej samej aktywności (radio gra dalej). */
    private fun openWeather() {
        if (weatherView != null || panorama == null || isFinishing) return
        closeFrame(reveal = false)
        closeHome(reveal = false)
        val view = WeatherSectionView(this)
        weatherView = view
        root.addView(view, root.indexOfChild(sectionBar), aboveBar())
        view.onExit = { closeWeather() }
        view.onOpenSettings = { SettingsActivity.open(this, "screen_weather") }
        view.onWarning = { currentWarning?.let { showWarningDetails(it) } }
        view.onTouched = { applySystemBars() }
        view.birthday = birthdayBadge
        view.onBirthdays = { showBirthdays() }
        view.location = panorama?.location ?: ""
        view.hourFormat = panoramaTime
        view.iconAnimated = prefs.iconAnimated
        view.setShift(face.shiftX, face.shiftY)
        coverPanorama()
        sectionBar.setActive(SectionBar.WEATHER)
        lastMinuteKey = -1L
        updateClock()
        updatePanoramaWeather()
        updateWarningDisplay(force = true)
        view.start()
        Diag.log("Pogoda: otwarta")
    }

    private fun closeWeather(reveal: Boolean = true) {
        val view = weatherView ?: return
        weatherView = null
        view.release()
        root.removeView(view)
        sectionBar.setActive(null)
        if (reveal) revealPanorama()
        Diag.log("Pogoda: zamknięta")
    }

    private fun pickWidget(cellW: Int, cellH: Int) {
        val slots = homeView?.slots ?: HomeWidgetGrid.load(prefs)
        if (HomeWidgetGrid.freeCells(slots).isEmpty()) {
            android.widget.Toast.makeText(this, R.string.dom_no_space, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val controller = homeWidgets()
        HomeWidgetPicker.show(this, controller.providers(), cellW, cellH) { info, cols, rows ->
            val current = homeView?.slots ?: HomeWidgetGrid.load(prefs)
            val size = HomeWidgetGrid.fitNew(current, cols, rows)
            if (size == null) {
                android.widget.Toast.makeText(this, R.string.dom_no_space, android.widget.Toast.LENGTH_LONG).show()
            } else {
                controller.add(info, size.first, size.second)
            }
        }
    }

    private fun onWidgetAdded(id: Int, cols: Int, rows: Int) {
        val controller = homeWidgets()
        val label = controller.info(id)?.let { HomeWidgetsController.label(this, it) } ?: ""
        val view = homeView
        if (view != null) {
            view.addWidget(id, cols, rows, label)
            return
        }
        // Sekcja zamknięta w międzyczasie: widżet trafia od razu do zapisanego układu.
        val current = HomeWidgetGrid.load(prefs)
        val size = HomeWidgetGrid.fitNew(current, cols, rows)
        if (size == null) controller.delete(id)
        else HomeWidgetGrid.save(prefs, current + HomeWidgetSlot(id, size.first, size.second, label))
    }

    private fun updatePanoramaWeather() {
        val view = panorama ?: return
        val now = TimeSource.now()
        view.scrim = if (prefs.activeBgMode == "landscape") SkyModel.at(now, weather?.sunrise ?: 0L, weather?.sunset ?: 0L).phase.scrim
            else PHOTO_SCRIM
        val data = weather?.let { w ->
            val kinds = resources.getStringArray(R.array.weather_kinds)
            val description = kinds[w.kind.ordinal] +
                (w.apparent?.let { " \u00B7 " + getString(R.string.panorama_feels_like, panoramaTemp(it)) } ?: "")
            PanoramaWeather(w.kind, w.isDay, panoramaTemp(w.temp), description,
                w.nextHours(now, PanoramaView.HOURS).map { hour ->
                    PanoramaHour(panoramaTime.format(Date(hour.time)), hour.kind, hour.isDay, panoramaTemp(hour.temp),
                        hour.rainChance?.let { "$it%" } ?: "–")
                })
        }
        view.weather = data
        view.invalidate()
        frameShow?.let { it.weather = data; it.invalidate() }
        homeView?.let { it.weather = data; it.refreshHeader() }
        weatherView?.setWeather(weather, now)
    }

    private fun panoramaTemp(v: Double) = "${v.roundToInt()}°".replace('-', '\u2212')

    // ================================================================ efekty
    private fun configureEffects() {
        val set = HashSet<Fx>()
        var strength = 1f
        var cover = 60
        if (previewActive) {
            if (prefs.previewFx == "sleet") {
                set += Fx.RAIN; set += Fx.SNOW; set += Fx.CLOUDS; cover = 90; strength = 0.5f
            } else when (Fx.byKey(prefs.previewFx)) {
                Fx.RAIN -> { set += Fx.RAIN; set += Fx.CLOUDS; cover = 90; strength = 0.8f }
                Fx.SNOW -> { set += Fx.SNOW; set += Fx.CLOUDS; cover = 90; strength = 0.8f }
                Fx.STORM -> { set += Fx.STORM; set += Fx.CLOUDS; cover = 100 }
                Fx.CLOUDS -> { set += Fx.CLOUDS; cover = 60 }
                Fx.SUN -> set += Fx.SUN
                Fx.FOG -> set += Fx.FOG
                Fx.STARS -> set += Fx.STARS
                null -> {}
            }
        } else {
            val w = weather
            if (prefs.effectsEnabled && w != null) {
                cover = w.cloudCover
                val p = w.precipitation.toFloat()
                val enabled = prefs.effectTypes
                when (w.kind) {
                    WeatherKind.CLEAR -> set += if (w.isDay) Fx.SUN else Fx.STARS
                    WeatherKind.PARTLY -> {
                        set += Fx.CLOUDS; cover = max(cover, 35)
                        set += if (w.isDay) Fx.SUN else Fx.STARS
                    }
                    WeatherKind.CLOUDY -> { set += Fx.CLOUDS; cover = max(cover, 85) }
                    WeatherKind.FOG -> set += Fx.FOG
                    WeatherKind.DRIZZLE -> { set += Fx.RAIN; set += Fx.CLOUDS; strength = 0.3f; cover = max(cover, 85) }
                    WeatherKind.RAIN -> {
                        set += Fx.RAIN; set += Fx.CLOUDS; cover = max(cover, 85)
                        strength = (0.45f + p / 5f).coerceIn(0.45f, 1f)
                    }
                    WeatherKind.SLEET -> {
                        set += Fx.CLOUDS; cover = max(cover, 85)
                        // deszcz ze śniegiem: krople + płatki, każde słabsze niż osobno
                        if (enabled.contains("sleet")) { set += Fx.RAIN; set += Fx.SNOW }
                        strength = (0.3f + p / 6f).coerceIn(0.3f, 0.6f)
                    }
                    WeatherKind.SNOW -> {
                        set += Fx.SNOW; set += Fx.CLOUDS; cover = max(cover, 85)
                        strength = (0.4f + p / 2f).coerceIn(0.4f, 1f)
                    }
                    WeatherKind.STORM -> { set += Fx.STORM; set += Fx.CLOUDS; cover = 100 }
                }
                // Krajobraz ma własne słońce i gwiazdy; drugie słońce w rogu wyglądałoby jak błąd.
                if (prefs.activeBgMode == "landscape") { set -= Fx.SUN; set -= Fx.STARS }
                if (w.kind != WeatherKind.SLEET) set.retainAll { enabled.contains(it.key) }
                else set.retainAll { it == Fx.RAIN || it == Fx.SNOW || enabled.contains(it.key) }
            }
        }
        val intensity = prefs.intensity
        backFx.setConfig(set, strength, intensity, cover)
        frontFx.setConfig(set, strength, intensity, cover)
        face.showIcon = !(prefs.hideIconWithClouds && Fx.CLOUDS in set)
        face.invalidate()
    }

    /** Pasek zajmuje własne miejsce na dole, żeby nie zasłaniał pól zegara. */
    private fun configureShortcutBar() {
        if (prefs.panorama) {
            // Skróty są w pasku sekcji Panoramy.
            shortcutBar.visibility = View.GONE
            return
        }
        shortcutBar.configure(prefs)
        shortcutBar.translationX = face.shiftX
        val height = ShortcutBar.reservedHeight(this, prefs)
        shortcutBar.layoutParams = shortcutBar.layoutParams.apply { this.height = height }
        face.layoutParams = (face.layoutParams as FrameLayout.LayoutParams).apply { bottomMargin = height }
    }

    private fun onDimChanged(overlay: Float, dark: Boolean) {
        if (dimView.alpha != overlay) dimView.alpha = overlay
        val fxDim = if (dark) 0.55f else 1f
        backFx.dim = fxDim
        frontFx.dim = fxDim
        frontFx.allowFlash = if (dark) prefs.nightFlashes else prefs.dayFlashes
        if (dark != lastDark) {
            lastDark = dark
            Diag.log(if (dark) "Tryb nocny / ciemno" else "Tryb dzienny / jasno")
        }
    }

    // ================================================================ sieć
    private fun readNetworkName(): String {
        try {
            val cm = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val ni = cm.activeNetworkInfo
            if (ni == null || !ni.isConnected) return getString(R.string.no_wifi)
            if (ni.type == ConnectivityManager.TYPE_ETHERNET) return getString(R.string.ethernet)
            if (ni.type != ConnectivityManager.TYPE_WIFI) return ni.typeName ?: ""
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val ssid = wm.connectionInfo?.ssid?.trim('"') ?: ""
            if (ssid.isBlank() || ssid == "<unknown ssid>" || ssid == "0x") {
                return if (LocationHelper.hasFinePermission(this)) getString(R.string.wifi_generic) else getString(R.string.wifi_no_perm)
            }
            return ssid
        } catch (e: Exception) {
            return getString(R.string.wifi_generic)
        }
    }

    private fun acquireWifiLock() {
        try {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "DeskClock").apply { setReferenceCounted(false) }
            }
            wifiLock?.acquire()
        } catch (e: Exception) {
            Diag.log("WifiLock: ${e.message}")
        }
    }

    private fun releaseWifiLock() {
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (e: Exception) { }
    }

    // ================================================================ codzienny restart
    private fun checkDailyRestart() {
        if (!prefs.dailyRestart || !TimeSource.valid()) return
        val cal = Calendar.getInstance().apply { timeInMillis = TimeSource.now() }
        val minute = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val day = cal.get(Calendar.DAY_OF_YEAR)
        if (minute != prefs.dailyRestartTime || day == lastDailyRestartDay) return
        if (SystemClock.elapsedRealtime() - startedAt < 30 * 60_000L) return
        lastDailyRestartDay = day
        Diag.log("Codzienny restart aplikacji", sync = true)
        if (Build.VERSION.SDK_INT >= 29) {
            recreate()
        } else {
            Restarter.scheduleStart(this, 2000)
            finish()
            Process.killProcess(Process.myPid())
            exitProcess(0)
        }
    }
}
