@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar

/**
 * Sekcja Pogoda i pełny pasek sekcji: Pulpit bez skrótów, domyślne skróty Hue i SmartThings, otwieranie
 * i zamykanie sekcji, widok z danymi testowymi i bez danych. Zrzuty trafiają do katalogu „pogoda”.
 */
class WeatherSectionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val prefs = Prefs(context)
    private val sp = prefs.sp
    // Dwie krótsze listy: na Androidzie 6 jedna lista 16 tekstów w konstruktorze kończyła się NullPointerException.
    private val keys = listOf("face_style", "bg_mode", "weather_cache", "warning_cache", "dom_auto_return", "city_name",
        "launcher_mode", "shortcuts_enabled") + (1..Shortcuts.COUNT).map { "shortcut_$it" } +
        listOf("imgw_enabled", "loc_mode", "coord_lat", "coord_lon")
    private var activity: Activity? = null

    @Before
    fun przygotuj() {
        sp.edit().putInt("documents_version_seen", BuildConfig.VERSION_CODE).commit()
        wyczysc()
        // Bez ostrzeżeń z sieci: pasek ostrzeżenia sprawdza test wprost.
        sp.edit().putString("face_style", "panorama").putBoolean("imgw_enabled", false).commit()
    }

    @After
    fun posprzataj() {
        zamknij()
        TimeSource.fixedNow = null
        wyczysc()
    }

    @Test
    fun domyslneSkrotyTylkoGdyNieUstawiane() {
        val all = { _: String -> true }
        // Nigdy nie ustawiane: Hue w slocie 1, SmartThings w slocie 2.
        assertTrue(Shortcuts.neverSet(prefs))
        assertEquals(Shortcuts.DEFAULTS, Shortcuts.applyDefaults(prefs, all))
        assertEquals(listOf(Shortcuts.HUE, Shortcuts.SMARTTHINGS, "", ""), prefs.shortcuts)
        // Drugie uruchomienie niczego nie zmienia.
        assertTrue(Shortcuts.applyDefaults(prefs, all).isEmpty())

        // Skrót wybrany przez użytkownika zostaje.
        wyczysc("shortcut_1", "shortcut_2", "shortcut_3", "shortcut_4")
        prefs.setShortcut(3, "pl.wybrany.przez.uzytkownika")
        assertTrue(Shortcuts.applyDefaults(prefs, all).isEmpty())
        assertEquals(listOf("", "", "pl.wybrany.przez.uzytkownika", ""), prefs.shortcuts)

        // Celowo wyczyszczony slot („Usuń”) to też decyzja użytkownika.
        wyczysc("shortcut_1", "shortcut_2", "shortcut_3", "shortcut_4")
        prefs.setShortcut(1, "")
        assertFalse(Shortcuts.neverSet(prefs))
        assertTrue(Shortcuts.applyDefaults(prefs, all).isEmpty())
        assertEquals(listOf("", "", "", ""), prefs.shortcuts)

        // Tylko zainstalowane, bez dziur; brak obu = nic nie jest zapisywane.
        wyczysc("shortcut_1", "shortcut_2", "shortcut_3", "shortcut_4")
        assertTrue(Shortcuts.applyDefaults(prefs) { false }.isEmpty())
        assertTrue("bez aplikacji sloty zostają nieustawione", Shortcuts.neverSet(prefs))
        assertEquals(listOf(Shortcuts.SMARTTHINGS), Shortcuts.applyDefaults(prefs) { it == Shortcuts.SMARTTHINGS })
        assertEquals(listOf(Shortcuts.SMARTTHINGS, "", "", ""), prefs.shortcuts)
        assertFalse("na emulatorze nie ma Hue", Shortcuts.isInstalled(context, Shortcuts.HUE))
    }

    @Test
    fun pulpitWidocznyBezSkrotow() {
        sp.edit().putBoolean("shortcuts_enabled", false).putString("shortcut_1", "pl.nie.ma.takiej.aplikacji").commit()
        uruchom()
        instrumentation.runOnMainSync {
            val labels = pasek().items.map { it.contentDescription.toString() }
            assertTrue("brak Pulpitu: $labels", context.getString(R.string.shortcut_home) in labels)
            assertFalse("skrót przy wyłączonych skrótach: $labels", labels.any { it.contains("pl.nie.ma") })
            assertNotNull(pasek().itemFor(SectionBar.WEATHER))
        }
    }

    @Test
    fun pelnyPasek() {
        // Cztery prawdziwe aplikacje z emulatora (ikony i nazwy), a gdy ich brak – pakiety, których nie ma.
        val apps = Shortcuts.installedApps(context).map { it.packageName }.take(Shortcuts.COUNT)
        val packages = (apps + List(Shortcuts.COUNT) { "pl.nie.ma.aplikacji.numer$it" }).take(Shortcuts.COUNT)
        val edit = sp.edit()
        packages.forEachIndexed { i, p -> edit.putString("shortcut_${i + 1}", p) }
        edit.commit()
        ustawPogode()
        uruchom()
        instrumentation.runOnMainSync {
            val bar = pasek()
            assertEquals("5 sekcji, 4 skróty i Pulpit", 10, bar.items.size)
            assertFalse(bar.scrollable)
            val scale = bar.width / 1340f
            val textScale = minOf(bar.width / 1340f, activity!!.window.decorView.findViewById<View>(android.R.id.content).height / 800f)
            for (item in bar.items) {
                assertTrue("przycisk ${item.contentDescription}: ${item.width} px przy skali $scale",
                    item.width >= (120 * scale).toInt())
                val icon = (item as LinearLayout).getChildAt(0)
                assertTrue("ikona ${item.contentDescription} niewidoczna (${icon.width}×${icon.height})", icon.width > 0 && icon.height > 0)
                val label = item.getChildAt(1) as TextView
                assertTrue("podpis ${label.text}: ${label.textSize} px", label.textSize >= 13 * textScale - 0.5f)
            }
            assertEquals("rząd wypełnia pasek", bar.width, bar.items.sumOf { it.width })
        }
        zrzut("pasek-pelny")
        // Więcej niż 10 pozycji: rząd przewija się poziomo, a przyciski zostają szerokie.
        instrumentation.runOnMainSync {
            val bar = pasek()
            val icon = context.resources.getDrawable(R.drawable.ic_shortcut_desktop)
            bar.setSections(List(12) { PanoramaSection(icon, "Pozycja ${it + 1}") { } })
        }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            val bar = pasek()
            assertTrue(bar.scrollable)
            assertEquals(12, bar.items.size)
            assertTrue("przycisk ${bar.items[0].width} px przy pasku ${bar.width} px", bar.items[0].width >= bar.width / 11)
        }
    }

    @Test
    fun sekcjaZPaskaPodswietlenieIPowrot() {
        ustawPogode()
        uruchom()
        instrumentation.runOnMainSync {
            val item = pasek().itemFor(SectionBar.WEATHER)!!
            assertEquals(context.getString(R.string.panorama_weather), item.contentDescription)
            assertTrue(item.performClick())
        }
        SystemClock.sleep(400)
        instrumentation.runOnMainSync {
            val bar = pasek()
            val view = znajdz<WeatherSectionView>()!!
            assertTrue("przycisk Pogoda nie otwiera już ustawień (okno zegara bez fokusu)", activity!!.hasWindowFocus())
            assertEquals(SectionBar.WEATHER, bar.activeId)
            assertEquals(View.VISIBLE, bar.visibility)
            assertTrue("Pogoda kończy się nad paskiem (${view.bottom} > ${bar.top})", view.bottom <= bar.top)
            assertEquals(View.GONE, znajdz<PanoramaView>()!!.visibility)
            val item = bar.itemFor(SectionBar.WEATHER)!!
            assertEquals(context.getString(R.string.section_current, context.getString(R.string.panorama_weather)), item.contentDescription)
            // Ponowne dotknięcie wraca do Panoramy.
            assertTrue(item.performClick())
        }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            assertNull(znajdz<WeatherSectionView>())
            assertNull(pasek().activeId)
            assertEquals(View.VISIBLE, znajdz<PanoramaView>()!!.visibility)
            assertTrue(pasek().itemFor(SectionBar.WEATHER)!!.performClick())
        }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            assertNotNull(znajdz<WeatherSectionView>())
            // Z Pogody wprost do Dom i z powrotem.
            assertTrue(pasek().itemFor(SectionBar.HOME)!!.performClick())
        }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            assertNull(znajdz<WeatherSectionView>())
            assertNotNull(znajdz<HomeWidgetsView>())
            assertEquals(SectionBar.HOME, pasek().activeId)
            assertTrue(pasek().itemFor(SectionBar.WEATHER)!!.performClick())
        }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            assertNull(znajdz<HomeWidgetsView>())
            assertNotNull(znajdz<WeatherSectionView>())
            assertEquals(SectionBar.WEATHER, pasek().activeId)
            // Systemowy Wstecz wraca do Panoramy, a nie zamyka aplikacji.
            activity!!.onBackPressed()
            assertNull(znajdz<WeatherSectionView>())
            assertNull(pasek().activeId)
            assertEquals(View.VISIBLE, znajdz<PanoramaView>()!!.visibility)
            assertFalse(activity!!.isFinishing)
        }
    }

    @Test
    fun widokZDanymi() {
        ustawPogode()
        val view = otworzPogode()
        instrumentation.runOnMainSync {
            assertEquals(View.GONE, view.emptyPanel.visibility)
            assertEquals(View.VISIBLE, view.nowCard.visibility)
            assertEquals("24 godziny", WeatherSectionView.HOURS, view.hoursStrip.hours.size)
            assertTrue("pasek godzin się przewija", view.hoursStrip.width > view.hoursScroll.width)
            val days = view.daysCard.days
            assertEquals(WeatherSectionView.DAYS, days.size)
            assertEquals(context.getString(R.string.weather_today), days[0].name)
            assertEquals(context.getString(R.string.weather_tomorrow), days[1].name)
            assertTrue("opad w prognozie: ${days[2].precipitation}", days[2].precipitation.isNotEmpty())
            assertTrue("bez opadu – bez tekstu", days[0].precipitation.isEmpty())
            val details = view.nowCard.details.map { it.first }
            assertEquals(listOf(R.string.weather_pressure, R.string.weather_wind, R.string.weather_sun).map { context.getString(it) }, details)
            assertTrue(view.nowCard.details[1].second.startsWith("14 km/h"))
            assertTrue(view.nowCard.description.contains(context.getString(R.string.panorama_feels_like, "\u22121°")))
            assertEquals(View.VISIBLE, view.updatedText.visibility)
            assertEquals(context.getString(R.string.weather_updated, "12:38"), view.updatedText.text.toString())
            assertEquals(View.GONE, view.warningBar.visibility)
            val scale = minOf(view.width / 1340f, view.height / 716f)
            val gear = view.settingsButton
            assertEquals(context.getString(R.string.weather_settings), gear.contentDescription)
            assertTrue("za mały przycisk ustawień: ${gear.width} px", gear.width >= (44 * scale).toInt() && gear.height >= (44 * scale).toInt())
            assertTrue("karty mieszczą się nad paskiem", view.daysCard.bottom <= view.height)
        }
        zrzut("pogoda-dane")

        // Ostrzeżenie IMGW: cienki pasek nad kartą dni, karta dni przesuwa się w dół.
        var daysTop = 0
        instrumentation.runOnMainSync {
            daysTop = view.daysCard.top
            view.setWarning("Silny wiatr; do 18:00", 0xFFFF9800.toInt())
        }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            assertEquals(View.VISIBLE, view.warningBar.visibility)
            assertTrue(view.warningBar.isClickable)
            assertTrue(view.daysCard.top > daysTop)
            assertTrue(view.warningBar.bottom <= view.daysCard.top)
            assertTrue(view.daysCard.bottom <= view.height)
        }
        zrzut("pogoda-ostrzezenie")
    }

    @Test
    fun widokBezDanych() {
        // Bez lokalizacji aplikacja nie pobiera pogody, więc danych na pewno nie ma.
        sp.edit().putString("loc_mode", "coords").putString("coord_lat", "brak").commit()
        val view = otworzPogode()
        instrumentation.runOnMainSync {
            assertEquals(View.VISIBLE, view.emptyPanel.visibility)
            assertEquals(View.GONE, view.nowCard.visibility)
            assertEquals(View.GONE, view.daysCard.visibility)
            assertEquals(View.GONE, view.updatedText.visibility)
            assertNotNull("komunikat o czekaniu na dane", szukaj(view.emptyPanel) {
                it is TextView && it.isShown && it.text.toString() == context.getString(R.string.panorama_no_weather)
            })
            assertNotNull("przycisk ustawień w pustym stanie", szukaj(view.emptyPanel) {
                it is TextView && it.isShown && it.isClickable && it.text.toString() == context.getString(R.string.weather_settings)
            })
            assertTrue(view.settingsButton.isShown)
            // Ostrzeżenie bez danych pogody się nie pokazuje.
            view.setWarning("Silny wiatr", 0xFFFFD54F.toInt())
            assertEquals(View.GONE, view.warningBar.visibility)
            view.setWarning("", 0xFFFFD54F.toInt())
        }
        zrzut("pogoda-brak")
    }

    @Test
    fun zapisPogodyZgodnyWstecz() {
        // Zapis z poprzedniej wersji (bez wiatru i sum opadów) nadal się wczytuje.
        val old = """{"temp":1.5,"code":3,"kind":"CLOUDY","isDay":true,"cover":90,"precip":0,"tMin":-1,"tMax":2,
            "days":[{"date":"2026-12-27","kind":"CLOUDY","tMax":2,"tMin":-1}],"sunrise":0,"sunset":0,"fetchedAt":5,
            "transport":"test","locKey":"x"}"""
        val read = WeatherData.fromJson(old)!!
        assertNull(read.windSpeed)
        assertNull(read.windDirection)
        assertEquals(0.0, read.days[0].rain, 0.0)
        val full = read.copy(windSpeed = 12.5, windDirection = 225,
            days = listOf(DayForecast("2026-12-28", WeatherKind.SNOW, 0.0, -4.0, 0.4, 3.2)))
        val again = WeatherData.fromJson(full.toJson())!!
        assertEquals(12.5, again.windSpeed!!, 0.0)
        assertEquals(225, again.windDirection)
        assertEquals(full.days, again.days)
    }

    // ================================================================ pomocnicze
    private fun pasek() = znajdz<SectionBar>()!!

    private fun otworzPogode(): WeatherSectionView {
        uruchom()
        instrumentation.runOnMainSync { assertTrue(pasek().itemFor(SectionBar.WEATHER)!!.performClick()) }
        SystemClock.sleep(600)
        var view: WeatherSectionView? = null
        instrumentation.runOnMainSync { view = znajdz<WeatherSectionView>() }
        return view!!
    }

    /** 27 grudnia 2026, niedziela, 12:38; 48 godzin i 6 dni (z wczorajszym). */
    private fun ustawPogode() {
        val now = Calendar.getInstance().run { clear(); set(2026, Calendar.DECEMBER, 27, 12, 38, 5); timeInMillis }
        TimeSource.fixedNow = now
        val sunrise = Calendar.getInstance().run { clear(); set(2026, Calendar.DECEMBER, 27, 7, 44, 0); timeInMillis }
        val sunset = Calendar.getInstance().run { clear(); set(2026, Calendar.DECEMBER, 27, 15, 29, 0); timeInMillis }
        val firstHour = now - now % 3_600_000L + 3_600_000L
        val kinds = listOf(WeatherKind.PARTLY, WeatherKind.CLOUDY, WeatherKind.RAIN, WeatherKind.SNOW, WeatherKind.CLEAR, WeatherKind.FOG)
        val hours = (0 until 48).map { i ->
            val time = firstHour + i * 3_600_000L
            val hour = Calendar.getInstance().apply { timeInMillis = time }.get(Calendar.HOUR_OF_DAY)
            HourForecast(time, 3.0 - (i % 12) * 0.8, kinds[(i / 4) % kinds.size], hour in 8..15, (i * 7) % 100)
        }
        val days = listOf(
            DayForecast("2026-12-26", WeatherKind.CLOUDY, 1.0, -2.0),
            DayForecast("2026-12-27", WeatherKind.PARTLY, 4.0, -1.0),
            DayForecast("2026-12-28", WeatherKind.CLOUDY, 2.0, -3.0),
            DayForecast("2026-12-29", WeatherKind.RAIN, 5.0, 1.0, 6.4, 0.0),
            DayForecast("2026-12-30", WeatherKind.SNOW, -1.0, -6.0, 0.3, 4.5),
            DayForecast("2026-12-31", WeatherKind.CLEAR, -3.0, -9.0)
        )
        val data = WeatherData(3.4, 2, WeatherKind.PARTLY, true, 40, 0.0, -1.0, 4.0, days, 1015.0, 2.6,
            sunrise, sunset, now, "test", WeatherApi.locKey(prefs.cityLat, prefs.cityLon, prefs.weatherModel), -0.6, hours,
            14.2, 225)
        sp.edit().putString("weather_cache", data.toJson()).commit()
    }

    private fun zrzut(name: String) {
        SystemClock.sleep(500)
        val shot = instrumentation.uiAutomation.takeScreenshot() ?: narysujOkno()
        val out = File(context.getExternalFilesDir(null), "pogoda").apply { mkdirs() }
        FileOutputStream(File(out, "$name.png")).use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun narysujOkno(): Bitmap {
        lateinit var bitmap: Bitmap
        instrumentation.runOnMainSync {
            val root = activity!!.window.decorView
            bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
        }
        return bitmap
    }

    private inline fun <reified T : View> znajdz(): T? = szukaj(activity!!.window.decorView) { it is T } as T?

    private fun szukaj(view: View, matches: (View) -> Boolean): View? {
        if (matches(view)) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) szukaj(view.getChildAt(i), matches)?.let { return it }
        return null
    }

    private fun uruchom() {
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val deadline = SystemClock.uptimeMillis() + 10_000L
        var ready = false
        while (!ready && SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync {
                val root = activity!!.window.decorView
                ready = root.height > 0 && root.width > root.height
            }
            if (!ready) SystemClock.sleep(100)
        }
        assertTrue("brak okna w orientacji poziomej", ready)
        SystemClock.sleep(500)
    }

    private fun zamknij() {
        val current = activity ?: return
        activity = null
        instrumentation.runOnMainSync { current.finish() }
        val deadline = SystemClock.uptimeMillis() + 10_000L
        while (!current.isDestroyed && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
    }

    private fun wyczysc(vararg only: String) {
        val edit = sp.edit()
        (if (only.isEmpty()) keys else only.toList()).forEach { edit.remove(it) }
        edit.commit()
    }
}
