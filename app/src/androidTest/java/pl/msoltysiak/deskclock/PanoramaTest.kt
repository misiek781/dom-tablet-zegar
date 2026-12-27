@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Calendar

/**
 * Styl Panorama na prawdziwym ekranie. Zrzuty dla czterech godzin i zdjęcia w tle trafiają do katalogu
 * „panorama”, który workflow zapisuje jako artefakt. Czas, pogoda i tytuł z radia są przykładowe.
 */
class PanoramaTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val prefs = Prefs(context)
    private val sp = prefs.sp
    private val keys = listOf("face_style", "bg_mode", "bg_fit", "bg_image_ver", "weather_cache", "launcher_mode",
        "shortcuts_enabled", "shortcut_1", "city_name")
    private var activity: Activity? = null

    @Before
    fun przygotuj() {
        sp.edit().putInt("documents_version_seen", BuildConfig.VERSION_CODE).commit()
        wyczysc()
        sp.edit().putString("face_style", "panorama").commit()
    }

    @After
    fun posprzataj() {
        zamknij()
        TimeSource.fixedNow = null
        BackgroundView.imageFile(context).delete()
        wyczysc()
    }

    @Test
    fun zrzutyDlaCzterechGodzin() {
        val scenes = listOf(
            Triple(8, 15, WeatherKind.PARTLY), Triple(12, 38, WeatherKind.CLEAR),
            Triple(16, 0, WeatherKind.CLOUDY), Triple(21, 30, WeatherKind.CLEAR)
        )
        for ((hour, minute, kind) in scenes) {
            ustaw(czas(hour, minute), kind)
            pokaz("panorama-%02d-%02d".format(hour, minute))
        }
    }

    @Test
    fun zrzutZeZdjeciemIRozmytymTlem() {
        val photo = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888)
        Canvas(photo).apply {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(0f, 0f, 900f, 1200f, 0xFFE0A050.toInt(), 0xFF206080.toInt(), Shader.TileMode.CLAMP)
            drawRect(0f, 0f, 900f, 1200f, paint)
            paint.shader = null
            paint.color = 0xFFF5F0E0.toInt()
            drawCircle(450f, 500f, 220f, paint)
        }
        FileOutputStream(BackgroundView.imageFile(context)).use { photo.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        sp.edit().putString("bg_mode", "image").putString("bg_fit", "fit_blur").putLong("bg_image_ver", 1L).commit()
        ustaw(czas(12, 38), WeatherKind.RAIN)
        pokaz("panorama-zdjecie")
    }

    @Test
    fun poraDniaIPolozenieSlonca() {
        val sunrise = czas(7, 44)
        val sunset = czas(15, 29)
        fun phase(hour: Int, minute: Int) = SkyModel.at(czas(hour, minute), sunrise, sunset).phase
        assertEquals(SkyPhase.DUSK, phase(7, 0))
        assertEquals(SkyPhase.DAWN, phase(8, 15))
        assertEquals(SkyPhase.DAY, phase(12, 38))
        assertEquals(SkyPhase.DUSK, phase(15, 10))
        assertEquals(SkyPhase.DUSK, phase(16, 0))
        assertEquals(SkyPhase.NIGHT, phase(21, 30))
        assertEquals(SkyPhase.NIGHT, phase(3, 0))
        // Prognoza sprzed trzech dni daje to samo.
        val old = SkyModel.at(czas(12, 38), sunrise - 3 * 86_400_000L, sunset - 3 * 86_400_000L)
        assertEquals(SkyPhase.DAY, old.phase)
        assertTrue(old.isSun)
        // Bez danych o wschodzie i zachodzie.
        assertEquals(SkyPhase.DAY, SkyModel.at(czas(12, 0), 0L, 0L).phase)
    }

    @Test
    fun paskiIPrzelaczanieStylu() {
        assertEquals("5 sekcji i Pulpit", 6, sekcje())
        sp.edit().putString("shortcut_1", "pl.nie.ma.takiej.aplikacji").commit()
        assertEquals("ze skrótem", 7, sekcje())
        sp.edit().putBoolean("launcher_mode", true).commit()
        assertEquals("launcher: bez Pulpitu", 6, sekcje())
        sp.edit().putBoolean("launcher_mode", false).putBoolean("shortcuts_enabled", false).commit()
        assertEquals("skróty wyłączone: Pulpit zostaje", 6, sekcje())
        sp.edit().remove("shortcuts_enabled").commit()

        uruchom(MainActivity::class.java)
        instrumentation.runOnMainSync {
            assertEquals(View.GONE, znajdz<ClockFaceView>()!!.visibility)
            assertEquals(View.GONE, znajdz<ShortcutBar>()!!.visibility)
        }
        zamknij()
        sp.edit().remove("face_style").commit()
        uruchom(MainActivity::class.java)
        instrumentation.runOnMainSync {
            assertNull(znajdz<PanoramaView>())
            assertEquals(View.VISIBLE, znajdz<ClockFaceView>()!!.visibility)
        }
    }

    @Test
    fun przyciskiNieWywracajaZegara() {
        for (screen in listOf("screen_weather", "screen_background")) {
            instrumentation.runOnMainSync { SettingsActivity.open(context.applicationContextWithNewTask(), screen) }
            SystemClock.sleep(1500)
        }
        uruchom(MainActivity::class.java)
        instrumentation.runOnMainSync {
            val view = znajdz<PanoramaView>()!!
            view.onRadioText()
        }
        SystemClock.sleep(500)
        // Zegar emulatora wymaga uprawnienia SET_ALARM, więc to sprawdza też wyjście awaryjne.
        instrumentation.runOnMainSync { Shortcuts.openAlarms(activity!!) }
        SystemClock.sleep(1500)
    }

    @Test
    fun pogodaMaTemperatureOdczuwalnaIGodziny() {
        val data = try {
            WeatherApi.fetch(52.2297, 21.0122, "best_match", false).first
        } catch (e: IOException) {
            Assume.assumeNoException("Open-Meteo niedostępne", e)
            return
        }
        assertNotNull(data.apparent)
        assertNotNull("wiatr w bieżących danych", data.windSpeed)
        assertNotNull(data.windDirection)
        assertTrue("prognoza na 5 dni z dzisiejszym", data.days.size >= 5)
        val again = WeatherData.fromJson(data.toJson())!!
        assertEquals(data.windSpeed, again.windSpeed)
        assertEquals(data.days, again.days)
        val hours = WeatherData.fromJson(data.toJson())!!.nextHours(TimeSource.now(), PanoramaView.HOURS)
        assertEquals(PanoramaView.HOURS, hours.size)
        assertTrue(hours.all { it.rainChance != null })
    }

    /** 27 grudnia 2026, niedziela. */
    private fun czas(hour: Int, minute: Int): Long = Calendar.getInstance().run {
        clear()
        set(2026, Calendar.DECEMBER, 27, hour, minute, 5)
        timeInMillis
    }

    private fun ustaw(now: Long, kind: WeatherKind) {
        TimeSource.fixedNow = now
        val sunrise = czas(7, 44)
        val sunset = czas(15, 29)
        val firstHour = now - now % 3_600_000L + 3_600_000L
        val kinds = listOf(kind, WeatherKind.CLOUDY, WeatherKind.RAIN, WeatherKind.SNOW)
        val hours = kinds.mapIndexed { i, k ->
            val time = firstHour + i * 3_600_000L
            HourForecast(time, 3.0 - i, k, time in sunrise..sunset, i * 25)
        }
        val data = WeatherData(3.4, 2, kind, now in sunrise..sunset, 40, 0.0, -1.0, 4.0, emptyList(), 1015.0, 0.0,
            sunrise, sunset, now, "test", WeatherApi.locKey(prefs.cityLat, prefs.cityLon, prefs.weatherModel), -0.6, hours)
        sp.edit().putString("weather_cache", data.toJson()).commit()
    }

    private fun pokaz(name: String) {
        uruchom(MainActivity::class.java)
        instrumentation.runOnMainSync {
            val view = znajdz<PanoramaView>()!!
            assertTrue(view.time.isNotBlank() && view.date.isNotBlank())
            assertEquals(PanoramaView.HOURS, view.weather!!.hours.size)
            view.setRadio("Radio Nowy Świat · Przykładowy wykonawca – Bardzo długi tytuł utworu, który się nie mieści", true)
        }
        // Czas na wczytanie ikon i pierwsze klatki efektów; pogoda z sieci przychodzi dopiero po 10 s.
        SystemClock.sleep(2500)
        // Na emulatorze z API 23 system zwraca pusty zrzut; wtedy okno aplikacji rysuje się do bitmapy (bez pasków systemowych).
        val shot = instrumentation.uiAutomation.takeScreenshot() ?: narysujOkno()
        val dir = File(context.getExternalFilesDir(null), "panorama").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        zamknij()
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

    private fun sekcje(): Int {
        uruchom(MainActivity::class.java)
        var count = 0
        instrumentation.runOnMainSync {
            val row = znajdz<SectionBar>()!!
            count = row.items.size
            val minimum = 44
            assertTrue("za małe przyciski: ${row.height} px", row.height >= minimum && row.items[0].width >= minimum)
        }
        zamknij()
        return count
    }

    private inline fun <reified T : View> znajdz(): T? = szukaj(activity!!.window.decorView) { it is T } as T?

    private fun szukaj(view: View, matches: (View) -> Boolean): View? {
        if (matches(view)) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) szukaj(view.getChildAt(i), matches)?.let { return it }
        return null
    }

    private fun android.content.Context.applicationContextWithNewTask() = object : android.content.ContextWrapper(this) {
        override fun startActivity(intent: Intent) = super.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun uruchom(screen: Class<out Activity>) {
        activity = instrumentation.startActivitySync(Intent(context, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
        SystemClock.sleep(300)
    }

    private fun zamknij() {
        val current = activity ?: return
        activity = null
        instrumentation.runOnMainSync { current.finish() }
        val deadline = SystemClock.uptimeMillis() + 10_000L
        while (!current.isDestroyed && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
    }

    private fun wyczysc() {
        val edit = sp.edit()
        keys.forEach { edit.remove(it) }
        edit.commit()
    }
}
