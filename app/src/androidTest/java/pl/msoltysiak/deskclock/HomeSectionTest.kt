@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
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
 * Stały pasek sekcji i sekcja Dom. Prawdziwego widżetu nie da się dodać w teście bez systemowego okna
 * zgody, więc układ dostaje id widżetów, których nie ma: tak sprawdzane są zapis i odczyt układu,
 * tryb edycji oraz karta „aplikacji widżetu nie ma”. Zrzuty trafiają do katalogu „dom”.
 */
class HomeSectionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val prefs = Prefs(context)
    private val sp = prefs.sp
    private val keys = listOf("face_style", "bg_mode", "weather_cache", "dom_widgets", "dom_auto_return",
        "frame_folder", "city_name", "launcher_mode", "shortcuts_enabled", "shortcut_1")
    private var activity: Activity? = null

    @Before
    fun przygotuj() {
        sp.edit().putInt("documents_version_seen", BuildConfig.VERSION_CODE).commit()
        wyczysc()
        sp.edit().putString("face_style", "panorama").commit()
        ustawPogode()
    }

    @After
    fun posprzataj() {
        zamknij()
        FrameShowView.testFolder = null
        TimeSource.fixedNow = null
        wyczysc()
    }

    @Test
    fun siatkaIZapisUkladu() {
        val a = HomeWidgetSlot(1, 2, 1, "SmartThings")
        val b = HomeWidgetSlot(2, 1, 1, "Hue")
        assertEquals(listOf(HomeWidgetCell(0, 0), HomeWidgetCell(2, 0)), HomeWidgetGrid.place(listOf(a, b)))
        assertNull("3×2 i 1×1 się nie mieszczą", HomeWidgetGrid.place(listOf(HomeWidgetSlot(1, 3, 2), b)))
        assertEquals(4, HomeWidgetGrid.freeCells(listOf(a)).size)
        // 2×1 → 2×2 (mieści się obok 1×1), a przy pełnej planszy rozmiar zostaje.
        assertEquals(2 to 2, HomeWidgetGrid.nextSize(listOf(a, b), 0))
        assertEquals(1 to 1, HomeWidgetGrid.nextSize(listOf(b, HomeWidgetSlot(3, 2, 2)), 0))
        assertEquals("za duży widżet dostaje mniejszy rozmiar", 3 to 1,
            HomeWidgetGrid.fitNew(listOf(HomeWidgetSlot(1, 1, 1), HomeWidgetSlot(2, 1, 1)), 3, 2))
        assertEquals(1 to 1, HomeWidgetGrid.fitNew(listOf(HomeWidgetSlot(1, 1, 1), HomeWidgetSlot(2, 1, 2)), 3, 2))
        assertNull(HomeWidgetGrid.fitNew(listOf(HomeWidgetSlot(1, 3, 2)), 1, 1))
        assertEquals(listOf(b, a), HomeWidgetGrid.move(listOf(a, b), 0, 1))
        assertNull(HomeWidgetGrid.move(listOf(a, b), 1, 1))

        val json = HomeWidgetGrid.toJson(listOf(a, b))
        assertEquals(listOf(a, b), HomeWidgetGrid.fromJson(json))
        // Uszkodzony zapis, powtórzone id, nieznany rozmiar i kafelek, który się nie mieści.
        assertTrue(HomeWidgetGrid.fromJson("{nie json").isEmpty())
        val overflow = ArrayList<Int>()
        val read = HomeWidgetGrid.fromJson("""[{"id":1,"cols":3,"rows":2},{"id":1,"cols":1,"rows":1},
            {"id":2,"cols":7,"rows":1},{"id":-4}]""", overflow)
        assertEquals(listOf(HomeWidgetSlot(1, 3, 2)), read)
        assertEquals(listOf(2), overflow)

        assertEquals("domyślnie 10 min", 10, prefs.domAutoReturnMinutes)
        sp.edit().putString("dom_auto_return", "5").commit()
        assertEquals(5, prefs.domAutoReturnMinutes)
        sp.edit().putString("dom_auto_return", "7").commit()
        assertEquals(10, prefs.domAutoReturnMinutes)
    }

    @Test
    fun pasekWPanoramieRamceIDom() {
        FrameShowView.testFolder = emptyList()
        uruchom()
        zrzut("panorama")
        instrumentation.runOnMainSync {
            val bar = pasek()
            assertEquals(View.VISIBLE, bar.visibility)
            assertNull("w Panoramie nic nie jest podświetlone", bar.activeId)
            val root = activity!!.window.decorView.findViewById<View>(android.R.id.content)
            val expected = SectionBar.heightFor(root.height)
            assertTrue("wysokość paska ${bar.height}, oczekiwano $expected", abs(bar.height - expected) <= 1)
            assertEquals(root.height, bar.bottom)
            val frame = bar.itemFor(SectionBar.FRAME)!!
            assertEquals(context.getString(R.string.panorama_frame), frame.contentDescription)
            assertTrue(frame.performClick())
        }
        SystemClock.sleep(500)
        zrzut("ramka-nad-paskiem")
        instrumentation.runOnMainSync {
            val bar = pasek()
            val frame = znajdz<FrameShowView>()!!
            assertEquals(View.VISIBLE, bar.visibility)
            assertEquals(SectionBar.FRAME, bar.activeId)
            assertTrue("Ramka kończy się nad paskiem (${frame.bottom} > ${bar.top})", frame.bottom <= bar.top)
            val item = bar.itemFor(SectionBar.FRAME)!!
            assertEquals(context.getString(R.string.section_current, context.getString(R.string.panorama_frame)), item.contentDescription)
            // Ponowne dotknięcie podświetlonej sekcji wraca do Panoramy.
            assertTrue(item.performClick())
        }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            assertNull(znajdz<FrameShowView>())
            assertNull(pasek().activeId)
            assertEquals(View.VISIBLE, znajdz<PanoramaView>()!!.visibility)
            assertTrue(pasek().itemFor(SectionBar.HOME)!!.performClick())
        }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            val bar = pasek()
            val home = znajdz<HomeWidgetsView>()!!
            assertEquals(View.VISIBLE, bar.visibility)
            assertEquals(SectionBar.HOME, bar.activeId)
            assertTrue(home.bottom <= bar.top)
            assertEquals(View.GONE, znajdz<PanoramaView>()!!.visibility)
            // Z Dom wprost do Ramki.
            assertTrue(bar.itemFor(SectionBar.FRAME)!!.performClick())
        }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            assertNull(znajdz<HomeWidgetsView>())
            assertNotNull(znajdz<FrameShowView>())
            assertEquals(SectionBar.FRAME, pasek().activeId)
            // Systemowy Wstecz wraca do Panoramy.
            activity!!.onBackPressed()
            assertNull(znajdz<FrameShowView>())
            assertTrue(pasek().itemFor(SectionBar.HOME)!!.performClick())
        }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            assertNotNull(znajdz<HomeWidgetsView>())
            activity!!.onBackPressed()
            assertNull(znajdz<HomeWidgetsView>())
            assertNull(pasek().activeId)
            assertEquals(View.VISIBLE, znajdz<PanoramaView>()!!.visibility)
            assertFalse(activity!!.isFinishing)
        }
    }

    @Test
    fun pustyStanDom() {
        val home = otworzDom()
        instrumentation.runOnMainSync {
            assertTrue(home.widgetCards.isEmpty())
            assertEquals("pusta plansza = same karty „Dodaj widżet”", HomeWidgetGrid.COLS * HomeWidgetGrid.ROWS, home.addCards.size)
            assertFalse(home.editing)
            assertEquals(context.getString(R.string.dom_edit), home.editButton.text.toString())
        }
        zrzut("dom-pusty")
    }

    @Test
    fun trybEdycjiIBrakujacaAplikacja() {
        // Id, których system nie zna: aplikacje „zniknęły”.
        val start = listOf(HomeWidgetSlot(900001, 2, 1, "SmartThings"), HomeWidgetSlot(900002, 1, 1, "Hue"),
            HomeWidgetSlot(900003, 1, 1, ""))
        HomeWidgetGrid.save(prefs, start)
        val home = otworzDom()
        instrumentation.runOnMainSync {
            assertEquals(start, home.slots)
            assertEquals(3, home.widgetCards.size)
            assertEquals("brakująca aplikacja = karta z komunikatem", 3, home.missingCount)
            assertEquals("poza edycją jedna karta „Dodaj widżet”", 1, home.addCards.size)
            val card = home.widgetCards[0] as ViewGroup
            assertNotNull("tekst o brakującej aplikacji",
                szukaj(card) { it is TextView && it.isShown && it.text.toString().contains("SmartThings") })
            assertNotNull("przycisk Usuń bez trybu edycji",
                szukaj(card) { it is TextView && it.isShown && it.text.toString() == context.getString(R.string.dom_remove) })
        }
        zrzut("dom-brak-aplikacji")

        instrumentation.runOnMainSync {
            assertTrue(home.editButton.performClick())
            assertTrue(home.editing)
            assertEquals(context.getString(R.string.dom_done), home.editButton.text.toString())
            assertEquals("w edycji wszystkie wolne komórki", 2, home.addCards.size)
            for (i in home.slots.indices) {
                val buttons = home.editButtons(i)
                assertTrue("za mało przycisków edycji: ${buttons.size}", buttons.size >= 3)
                for (b in buttons) assertNotNull("brak opisu dla czytnika ekranu", b.contentDescription)
            }
        }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            val scale = minOf(home.width / 1340f, home.height / 716f)
            for (b in home.editButtons(1)) {
                assertTrue("za mały przycisk: ${b.width}×${b.height} px przy skali $scale (okno ${home.width}×${home.height})",
                    b.height >= (44 * scale).toInt() && b.width >= (44 * scale).toInt())
            }
        }
        zrzut("dom-edycja")

        instrumentation.runOnMainSync {
            // 2×1 → 2×2; obok mieszczą się jeszcze oba 1×1.
            home.cycleSize(0)
            assertEquals(HomeWidgetSlot(900001, 2, 2, "SmartThings"), home.slots[0])
            assertEquals(HomeWidgetCell(2, 1), home.cellOf(2))
            assertTrue(home.moveWidget(1, -1))
            assertEquals(listOf(900002, 900001, 900003), home.slots.map { it.id })
            home.removeWidget(900003)
            assertEquals(2, home.slots.size)
            assertEquals(home.slots, HomeWidgetGrid.load(prefs))
            assertTrue(home.editButton.performClick())
            assertFalse(home.editing)
            activity!!.onBackPressed()
        }
        SystemClock.sleep(300)
        // Układ wraca po ponownym otwarciu.
        instrumentation.runOnMainSync { assertTrue(pasek().itemFor(SectionBar.HOME)!!.performClick()) }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            val again = znajdz<HomeWidgetsView>()!!
            assertEquals(listOf(HomeWidgetSlot(900002, 1, 1, "Hue"), HomeWidgetSlot(900001, 2, 2, "SmartThings")), again.slots)
            assertEquals(2, again.missingCount)
        }
    }

    private fun abs(v: Int) = if (v < 0) -v else v

    private fun pasek() = znajdz<SectionBar>()!!

    private fun otworzDom(): HomeWidgetsView {
        uruchom()
        instrumentation.runOnMainSync { assertTrue(pasek().itemFor(SectionBar.HOME)!!.performClick()) }
        SystemClock.sleep(500)
        var home: HomeWidgetsView? = null
        instrumentation.runOnMainSync { home = znajdz<HomeWidgetsView>() }
        return home!!
    }

    /** 27 grudnia 2026, niedziela, 12:38. */
    private fun ustawPogode() {
        val now = Calendar.getInstance().run { clear(); set(2026, Calendar.DECEMBER, 27, 12, 38, 5); timeInMillis }
        TimeSource.fixedNow = now
        val sunrise = now - (4 * 60 + 54) * 60_000L
        val sunset = now + (2 * 60 + 51) * 60_000L
        val firstHour = now - now % 3_600_000L + 3_600_000L
        val hours = (0 until PanoramaView.HOURS).map { i ->
            HourForecast(firstHour + i * 3_600_000L, 3.0 - i, WeatherKind.PARTLY, true, i * 25)
        }
        val data = WeatherData(3.4, 2, WeatherKind.PARTLY, true, 40, 0.0, -1.0, 4.0, emptyList(), 1015.0, 0.0,
            sunrise, sunset, now, "test", WeatherApi.locKey(prefs.cityLat, prefs.cityLon, prefs.weatherModel), -0.6, hours)
        sp.edit().putString("weather_cache", data.toJson()).commit()
    }

    private fun zrzut(name: String) {
        SystemClock.sleep(400)
        val shot = instrumentation.uiAutomation.takeScreenshot() ?: narysujOkno()
        val out = File(context.getExternalFilesDir(null), "dom").apply { mkdirs() }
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

    private fun wyczysc() {
        val edit = sp.edit()
        keys.forEach { edit.remove(it) }
        edit.commit()
    }
}
