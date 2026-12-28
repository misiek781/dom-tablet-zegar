@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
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
import java.util.Locale
import java.util.TimeZone

/**
 * Urodziny z kontaktów: parsowanie dat, 29 lutego, wiek i odmiana „lat”, okno N dni na przełomie roku,
 * sortowanie i „+1”, brak uprawnienia. Zrzuty z listą wstrzykniętą zamiast prawdziwych kontaktów
 * trafiają do katalogów „panorama” i „ramka” (artefakty workflow jak dotychczasowe zrzuty).
 */
class BirthdaysTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val prefs = Prefs(context)
    private val sp = prefs.sp
    private val keys = listOf("face_style", "bg_mode", "weather_cache", "birthday_enabled", "birthday_days",
        "frame_layout", "frame_show_current", "frame_auto_return", "frame_order", "city_name")
    private val dir = File(context.cacheDir, "urodziny-test")
    private var activity: Activity? = null
    private val pl: Context by lazy { withLocale(Locale("pl", "PL")) }
    private val zone = TimeZone.getTimeZone("Europe/Warsaw")

    @Before
    fun przygotuj() {
        sp.edit().putInt("documents_version_seen", BuildConfig.VERSION_CODE).commit()
        wyczysc()
    }

    @After
    fun posprzataj() {
        zamknij()
        BirthdayReader.testEntries = null
        BirthdayReader.testPermission = null
        FrameShowView.testFolder = null
        TimeSource.fixedNow = null
        dir.deleteRecursively()
        wyczysc()
    }

    // ================================================================ logika
    @Test
    fun formatyDat() {
        assertEquals(BirthdayEntry("", 1, 2, 2014), Birthdays.parse("2014-01-02"))
        assertEquals(BirthdayEntry("", 1, 2, null), Birthdays.parse("--01-02"))
        assertEquals(BirthdayEntry("", 1, 2, null), Birthdays.parse("--0102"))
        assertEquals(BirthdayEntry("", 1, 2, 2014), Birthdays.parse("20140102"))
        assertEquals(BirthdayEntry("", 1, 2, 2014), Birthdays.parse("2014-01-02T00:00:00.000Z"))
        assertEquals(BirthdayEntry("", 1, 2, 2014), Birthdays.parse(" 2014-01-02 10:00:00 "))
        assertEquals(BirthdayEntry("", 1, 2, 2014), Birthdays.parse("02.01.2014"))
        assertEquals(BirthdayEntry("", 3, 7, 1980), Birthdays.parse("1980-3-7"))
        // Rok 1604 (iPhone) oznacza „bez roku”.
        assertEquals(BirthdayEntry("", 5, 12, null), Birthdays.parse("1604-05-12"))
        for (bad in listOf(null, "", "jutro", "2014-13-02", "2014-02-30", "--00-10", "2014/01/02", "201401021", "12 maja"))
            assertNull("„$bad” powinno zostać pominięte", Birthdays.parse(bad))
    }

    @Test
    fun dwudziestyDziewiatyLutego() {
        val leap = BirthdayEntry("Ola", 2, 29, 2012)
        // 2027 nie jest przestępny: obchody 28 lutego.
        val in2027 = Birthdays.upcoming(listOf(leap), czas(2027, 2, 28, 9, 0), 0, zone).single()
        assertEquals(28, in2027.day)
        assertEquals(15, in2027.age)
        assertTrue(in2027.today)
        assertTrue(Birthdays.upcoming(listOf(leap), czas(2027, 3, 1, 9, 0), 0, zone).isEmpty())
        // 2028 jest przestępny: 29 lutego, a 28 lutego to „jutro”.
        val in2028 = Birthdays.upcoming(listOf(leap), czas(2028, 2, 28, 9, 0), 7, zone).single()
        assertEquals(29, in2028.day)
        assertEquals(1, in2028.daysUntil)
        // 29 lutego z rokiem nieprzestępnym to błąd danych: dzień zostaje, wiek nie.
        assertEquals(BirthdayEntry("", 2, 29, null), Birthdays.parse("2013-02-29"))
    }

    @Test
    fun wiekIOdmianaLat() {
        val words = mapOf(1 to "rok", 2 to "lata", 4 to "lata", 5 to "lat", 11 to "lat", 12 to "lat", 13 to "lat",
            14 to "lat", 21 to "lat", 22 to "lata", 24 to "lata", 25 to "lat", 102 to "lata", 112 to "lat", 0 to "lat")
        for ((n, word) in words) assertEquals("$n", word, Birthdays.yearsWord(pl, n))

        val now = czas(2026, 12, 28, 12, 0)
        val today = Birthdays.upcoming(listOf(BirthdayEntry("Michalina", 12, 28, 2014)), now, 7, zone).single()
        assertEquals(12, today.age)
        assertEquals("Dziś Michalina kończy 12 lat!", Birthdays.text(pl, today))
        val two = Birthdays.upcoming(listOf(BirthdayEntry("Jaś", 12, 28, 2024)), now, 7, zone).single()
        assertEquals("Dziś Jaś kończy 2 lata!", Birthdays.text(pl, two))
        val one = Birthdays.upcoming(listOf(BirthdayEntry("Zosia", 12, 28, 2025)), now, 7, zone).single()
        assertEquals("Dziś Zosia kończy 1 rok!", Birthdays.text(pl, one))
        val noYear = Birthdays.upcoming(listOf(BirthdayEntry("Michalina", 12, 28, null)), now, 7, zone).single()
        assertNull(noYear.age)
        assertEquals("Dziś urodziny: Michalina!", Birthdays.text(pl, noYear))
        // Rok z przyszłości (błąd w kontakcie) nie daje wieku.
        assertNull(Birthdays.upcoming(listOf(BirthdayEntry("X", 12, 30, 2030)), now, 7, zone).single().age)
    }

    @Test
    fun oknoDniNaPrzelomieRoku() {
        val now = czas(2026, 12, 28, 23, 30)
        val list = Birthdays.upcoming(listOf(BirthdayEntry("Michalina", 1, 2, 2014)), now, 7, zone)
        val b = list.single()
        assertEquals(5, b.daysUntil)
        assertEquals(2027, b.year)
        assertEquals(13, b.age)
        assertEquals("Michalina · 13. urodziny za 5 dni", Birthdays.text(pl, b))
        assertEquals("Michalina · za 5 dni", Birthdays.shortText(pl, b))
        // Bez roku i „jutro”.
        val noYear = Birthdays.upcoming(listOf(BirthdayEntry("Michalina", 1, 2, null)), now, 7, zone).single()
        assertEquals("Michalina · urodziny za 5 dni", Birthdays.text(pl, noYear))
        val tomorrow = Birthdays.upcoming(listOf(BirthdayEntry("Michalina", 12, 29, 2014)), now, 7, zone).single()
        assertEquals("Michalina · 12. urodziny jutro", Birthdays.text(pl, tomorrow))
        // Granice okna: 4 dni (poza oknem 3), 0 = tylko dziś, wczorajsze = za rok (poza oknem).
        assertEquals(1, Birthdays.upcoming(listOf(BirthdayEntry("A", 1, 1, null)), now, 4, zone).size)
        assertTrue(Birthdays.upcoming(listOf(BirthdayEntry("A", 1, 1, null)), now, 3, zone).isEmpty())
        assertTrue(Birthdays.upcoming(listOf(BirthdayEntry("A", 12, 29, null)), now, 0, zone).isEmpty())
        assertTrue(Birthdays.upcoming(listOf(BirthdayEntry("A", 12, 27, null)), now, 14, zone).isEmpty())
        assertEquals(364, Birthdays.upcoming(listOf(BirthdayEntry("A", 12, 27, null)), now, 366, zone).single().daysUntil)
        // Dzień liczy się w strefie czasu tabletu: 23:30 w Warszawie to już 29 grudnia w Tokio.
        val tokyo = Birthdays.upcoming(listOf(BirthdayEntry("A", 1, 2, null)), now, 7, TimeZone.getTimeZone("Asia/Tokyo")).single()
        assertEquals(4, tokyo.daysUntil)
    }

    @Test
    fun sortowanieIPlusJeden() {
        val now = czas(2026, 12, 28, 12, 0)
        val entries = listOf(BirthdayEntry("Zenon", 1, 3, 1960), BirthdayEntry("Michalina", 1, 2, 2014),
            BirthdayEntry("Adam", 1, 3, null), BirthdayEntry("Daleki", 3, 1, 2000))
        val list = Birthdays.upcoming(entries, now, 7, zone)
        assertEquals(listOf("Michalina", "Adam", "Zenon"), list.map { it.name })
        val badge = Birthdays.badge(pl, list)!!
        assertEquals("Michalina · 13. urodziny za 5 dni +2", badge.full)
        assertEquals("Michalina · za 5 dni +2", badge.short)
        assertFalse(badge.today)
        assertEquals(3, badge.all.size)
        assertEquals("Michalina · 13. urodziny za 5 dni", Birthdays.badge(pl, list.take(1))!!.full)
        assertEquals("Michalina · 13. urodziny za 5 dni +1", Birthdays.badge(pl, list.take(2))!!.full)
        assertNull(Birthdays.badge(pl, emptyList()))
        assertTrue(Birthdays.listLine(pl, list[0]).startsWith("Michalina — 2 stycznia · 13. urodziny · za 5 dni"))
    }

    // ================================================================ na ekranie
    @Test
    fun brakUprawnieniaToBrakKafelka() {
        sp.edit().putString("face_style", "panorama").putBoolean("birthday_enabled", true).commit()
        BirthdayReader.testPermission = false
        ustawPogode(czas(2026, 12, 28, 12, 38))
        uruchom()
        SystemClock.sleep(800)
        instrumentation.runOnMainSync {
            val view = znajdz<PanoramaView>()!!
            assertNull(view.birthday)
            assertNull(view.birthdayBounds)
            assertFalse(activity!!.isFinishing)
        }
        zamknij()
        // Z uprawnieniem, ale bez kontaktów na emulatorze, też nie ma kafelka ani awarii.
        BirthdayReader.testPermission = null
        uruchom()
        SystemClock.sleep(1500)
        instrumentation.runOnMainSync {
            if (!BirthdayReader.hasPermission(context) || BirthdayReader.read(context).entries.isEmpty()) {
                assertNull(znajdz<PanoramaView>()!!.birthday)
            }
            assertFalse(activity!!.isFinishing)
        }
        // Funkcja wyłączona: brak kafelka mimo listy.
        zamknij()
        sp.edit().putBoolean("birthday_enabled", false).commit()
        BirthdayReader.testEntries = listOf(BirthdayEntry("Michalina", 1, 2, 2014))
        uruchom()
        SystemClock.sleep(800)
        instrumentation.runOnMainSync { assertNull(znajdz<PanoramaView>()!!.birthday) }
    }

    @Test
    fun zrzutPanoramaUrodzinyZa5Dni() {
        BirthdayReader.testEntries = listOf(BirthdayEntry("Michalina", 1, 2, 2014), BirthdayEntry("Kuba", 1, 4, null))
        val panorama = pokazPanorame(czas(2026, 12, 28, 12, 38))
        instrumentation.runOnMainSync {
            val badge = panorama.birthday
            assertNotNull(badge)
            assertFalse(badge!!.today)
            assertEquals(2, badge.all.size)
            sprawdzMiejsce(panorama)
        }
        zrzut("panorama", "panorama-urodziny-za-5-dni")
    }

    @Test
    fun zrzutPanoramaUrodzinyDzis() {
        BirthdayReader.testEntries = listOf(BirthdayEntry("Michalina", 12, 28, 2014))
        val panorama = pokazPanorame(czas(2026, 12, 28, 12, 38))
        instrumentation.runOnMainSync {
            assertTrue(panorama.birthday!!.today)
            sprawdzMiejsce(panorama)
        }
        zrzut("panorama", "panorama-urodziny-dzis")
    }

    @Test
    fun zrzutRamkaUrodziny() {
        BirthdayReader.testEntries = listOf(BirthdayEntry("Michalina", 1, 2, 2014))
        FrameShowView.testFolder = zdjecia()
        pokazPanorame(czas(2026, 12, 28, 12, 38))
        instrumentation.runOnMainSync { assertTrue(znajdz<SectionBar>()!!.itemFor(SectionBar.FRAME)!!.performClick()) }
        var frame: FrameShowView? = null
        instrumentation.runOnMainSync { frame = znajdz<FrameShowView>() }
        czekaj(frame!!, "1 / 3")
        instrumentation.runOnMainSync { assertNotNull(frame!!.birthday) }
        zrzut("ramka", "ramka-urodziny")
        instrumentation.runOnMainSync { frame!!.next() }
        czekaj(frame!!, "2\u20133 / 3")
        zrzut("ramka", "ramka-urodziny-dwa-zdjecia")

        // Dom i Pogoda: tort w nagłówku, dotknięcie nie wywraca aplikacji.
        for (id in listOf(SectionBar.HOME, SectionBar.WEATHER)) {
            instrumentation.runOnMainSync { assertTrue(znajdz<SectionBar>()!!.itemFor(id)!!.performClick()) }
            SystemClock.sleep(600)
            instrumentation.runOnMainSync {
                val chip = znajdz<BirthdayChip>()!!
                assertEquals(View.VISIBLE, chip.visibility)
                assertTrue("tort ma rozmiar", chip.width > 0 && chip.height > 0)
                assertNotNull(chip.contentDescription)
            }
            zrzut("ramka", "naglowek-urodziny-$id")
        }
    }

    /** Pigułka pod datą: nie nachodzi na cyfry zegara ani na pasek radia. */
    private fun sprawdzMiejsce(view: PanoramaView) {
        val pill = view.birthdayBounds!!
        // Pasek radia: 630 px w projekcie 1340×800, skala okna jak w widoku.
        val radioTop = 630f * view.height / 800f
        assertTrue("pigułka nad paskiem radia: $pill, radio $radioTop", pill.bottom < radioTop)
        assertTrue("pigułka w lewej kolumnie", pill.right < view.width * 0.56f)
        val scale = minOf(view.width / 1340f, view.height / 800f)
        assertTrue("wysokość pigułki 46 px w skali okna", kotlin.math.abs(pill.height() - 46 * scale) < 2f)
    }

    // ================================================================ pomocnicze
    private fun withLocale(locale: Locale): Context {
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        return context.createConfigurationContext(config)
    }

    private fun czas(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(zone).run {
            clear()
            set(year, month - 1, day, hour, minute, 5)
            timeInMillis
        }

    private fun pokazPanorame(now: Long): PanoramaView {
        sp.edit().putString("face_style", "panorama").putBoolean("birthday_enabled", true).commit()
        ustawPogode(now)
        uruchom()
        val deadline = SystemClock.uptimeMillis() + 5_000L
        var view: PanoramaView? = null
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync { view = znajdz<PanoramaView>() }
            var ready = false
            instrumentation.runOnMainSync { ready = view?.birthday != null }
            if (ready) break
            SystemClock.sleep(100)
        }
        instrumentation.runOnMainSync {
            assertNotNull("kafelek urodzin", view?.birthday)
            view!!.setRadio("Radio Nowy Świat · Przykładowy wykonawca – Bardzo długi tytuł utworu", true)
        }
        SystemClock.sleep(1500)
        return view!!
    }

    private fun ustawPogode(now: Long) {
        TimeSource.fixedNow = now
        val sunrise = now - (4 * 60 + 54) * 60_000L
        val sunset = now + (2 * 60 + 51) * 60_000L
        val firstHour = now - now % 3_600_000L + 3_600_000L
        val hours = (0 until PanoramaView.HOURS).map { i ->
            val time = firstHour + i * 3_600_000L
            HourForecast(time, 3.0 - i, WeatherKind.PARTLY, true, i * 25)
        }
        val data = WeatherData(3.4, 2, WeatherKind.PARTLY, true, 40, 0.0, -1.0, 4.0, emptyList(), 1015.0, 0.0,
            sunrise, sunset, now, "test", WeatherApi.locKey(prefs.cityLat, prefs.cityLon, prefs.weatherModel), -0.6, hours)
        sp.edit().putString("weather_cache", data.toJson()).commit()
    }

    /** 01 poziome, 02 i 03 pionowe (para). */
    private fun zdjecia(): List<FramePhoto> {
        dir.mkdirs()
        val specs = listOf(Triple(1600, 1000, 0xFF2F6F8F.toInt()), Triple(900, 1200, 0xFFC07040.toInt()),
            Triple(900, 1200, 0xFF507F3F.toInt()))
        return specs.mapIndexed { i, (w, h, color) ->
            val name = "%02d.jpg".format(i + 1)
            val file = File(dir, name)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).apply {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                paint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), color, 0xFF101820.toInt(), Shader.TileMode.CLAMP)
                drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            }
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            bitmap.recycle()
            FramePhoto(name, name, file.lastModified(), Uri.fromFile(file))
        }
    }

    private fun czekaj(frame: FrameShowView, counter: String) {
        val deadline = SystemClock.uptimeMillis() + 15_000L
        var seen = ""
        var ready = false
        while (!(ready && seen == counter) && SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync {
                ready = frame.isReady
                seen = frame.counter
            }
            if (!(ready && seen == counter)) SystemClock.sleep(100)
        }
        assertEquals("licznik zdjęć", counter, seen)
        SystemClock.sleep(900)
    }

    private fun zrzut(folder: String, name: String) {
        SystemClock.sleep(200)
        val shot = instrumentation.uiAutomation.takeScreenshot() ?: narysujOkno()
        val out = File(context.getExternalFilesDir(null), folder).apply { mkdirs() }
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
