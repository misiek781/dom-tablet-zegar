@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.ExifInterface
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Calendar

/**
 * Sekcja Ramka stylu Panorama: wejście przyciskiem „Ramka”, oba układy, przyciski i powrót.
 * Zdjęcia powstają w teście (poziome, pionowe i poziome z obrotem EXIF = pionowe).
 * Zrzuty trafiają do katalogu „ramka”, który workflow zapisuje jako artefakt.
 */
class FrameShowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val prefs = Prefs(context)
    private val sp = prefs.sp
    private val keys = listOf("face_style", "bg_mode", "weather_cache", "frame_layout", "frame_show_current",
        "frame_auto_return", "frame_order", "frame_folder", "city_name")
    private val dir = File(context.cacheDir, "ramka-test")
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
        dir.deleteRecursively()
        wyczysc()
    }

    @Test
    fun orientacjaExifZJpeg() {
        dir.mkdirs()
        val file = File(dir, "exif.jpg")
        zapisz(file, 1200, 900, 0xFF3070B0.toInt(), 6)
        // Własny odczyt dla Androida 6 musi dać ten sam wynik co ExifInterface.
        val ours = FileInputStream(file).use { FrameDecoder.jpegOrientation(it) }
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, ours)
        val size = FrameDecoder.probe(context, Uri.fromFile(file))
        assertNotNull(size)
        assertTrue("zdjęcie z obrotem 90° jest pionowe", size!!.portrait)
        val plain = File(dir, "plain.jpg")
        zapisz(plain, 1200, 900, 0xFF3070B0.toInt(), 0)
        assertEquals(ExifInterface.ORIENTATION_NORMAL, FileInputStream(plain).use { FrameDecoder.jpegOrientation(it) })
        assertFalse(FrameDecoder.probe(context, Uri.fromFile(plain))!!.portrait)
    }

    @Test
    fun ukladyPrzyciskiIPowrot() {
        FrameShowView.testFolder = zdjecia()
        val frame = otworzRamke()

        czekaj(frame, "1 / 5")
        instrumentation.runOnMainSync { assertFalse(frame.showsPair) }
        zrzut("ramka-jedno-zdjecie")

        instrumentation.runOnMainSync { frame.next() }
        czekaj(frame, "2\u20133 / 5")
        instrumentation.runOnMainSync { assertTrue("dwa pionowe obok siebie", frame.showsPair) }
        zrzut("ramka-dwa-zdjecia")

        instrumentation.runOnMainSync {
            frame.showControls()
            assertTrue(frame.controlsShown)
        }
        SystemClock.sleep(300)
        zrzut("ramka-przyciski")
        instrumentation.runOnMainSync {
            // Wymiary są w pikselach projektu 1340×800 i skalują się z oknem (na API 37 okno bywa mniejsze niż ekran).
            val scale = minOf(frame.width / 1340f, frame.height / 800f)
            val pill = szukaj(frame) { it is LinearLayout && it.visibility == View.VISIBLE && it.childCount == 7 } as LinearLayout
            for (i in 0 until pill.childCount) {
                val child = pill.getChildAt(i)
                if (child.isClickable) {
                    // 46 px w projekcie, wymaganie: co najmniej 44.
                    assertTrue("za mały przycisk: ${child.height} px przy skali $scale (okno ${frame.width}×${frame.height})",
                        child.height >= (44 * scale).toInt())
                    assertNotNull("brak opisu dla czytnika ekranu", child.contentDescription ?: (child as? android.widget.TextView)?.text)
                }
            }
        }

        // Dwa zdjęcia = krok o dwa.
        instrumentation.runOnMainSync { frame.next() }
        czekaj(frame, "4 / 5")
        instrumentation.runOnMainSync { frame.previous() }
        czekaj(frame, "2\u20133 / 5")

        // „Układ: jedno” pokazuje pionowe zdjęcie w całości na rozmytym tle.
        instrumentation.runOnMainSync { frame.toggleLayout() }
        czekaj(frame, "2 / 5")
        assertEquals(Prefs.FRAME_LAYOUT_SINGLE, prefs.frameLayout)
        instrumentation.runOnMainSync { frame.hideControls() }
        zrzut("ramka-pionowe-rozmyte-tlo")

        // Przycisk Wstecz wraca do Panoramy.
        instrumentation.runOnMainSync { activity!!.onBackPressed() }
        SystemClock.sleep(300)
        instrumentation.runOnMainSync {
            assertNull(znajdz<FrameShowView>())
            assertEquals(View.VISIBLE, znajdz<PanoramaView>()!!.visibility)
            assertFalse(activity!!.isFinishing)
        }
    }

    @Test
    fun brakZdjec() {
        FrameShowView.testFolder = emptyList()
        val frame = otworzRamke()
        val deadline = SystemClock.uptimeMillis() + 10_000L
        var empty = false
        while (!empty && SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync { empty = frame.showsEmpty }
            if (!empty) SystemClock.sleep(100)
        }
        assertTrue("brak komunikatu o folderze", empty)
        zrzut("ramka-brak-zdjec")
    }

    private fun otworzRamke(): FrameShowView {
        uruchom()
        instrumentation.runOnMainSync {
            val panorama = znajdz<PanoramaView>()!!
            val sections = panorama.getChildAt(1) as LinearLayout
            // Pogoda, Radio, Ramka, …
            assertTrue(sections.getChildAt(2).performClick())
        }
        var frame: FrameShowView? = null
        instrumentation.runOnMainSync {
            frame = znajdz<FrameShowView>()
            assertEquals(View.GONE, znajdz<PanoramaView>()!!.visibility)
        }
        return frame!!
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
        // Przenikanie trwa 600 ms.
        SystemClock.sleep(900)
    }

    /** 01 poziome, 02 pionowe, 03 poziome z EXIF „obrót 90°”, 04 poziome, 05 pionowe. */
    private fun zdjecia(): List<FramePhoto> {
        dir.mkdirs()
        val specs = listOf(
            Triple(1600, 1000, 0xFF2F6F8F.toInt()) to 0,
            Triple(900, 1200, 0xFFC07040.toInt()) to 0,
            Triple(1200, 900, 0xFF507F3F.toInt()) to 6,
            Triple(1600, 1000, 0xFF7F4F8F.toInt()) to 0,
            Triple(900, 1200, 0xFF8F8F3F.toInt()) to 0
        )
        return specs.mapIndexed { i, (spec, orientation) ->
            val name = "%02d.jpg".format(i + 1)
            val file = File(dir, name)
            zapisz(file, spec.first, spec.second, spec.third, orientation)
            FramePhoto(name, name, file.lastModified(), Uri.fromFile(file))
        }
    }

    private fun zapisz(file: File, w: Int, h: Int, color: Int, orientation: Int) {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), color, 0xFF101820.toInt(), Shader.TileMode.CLAMP)
            drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            paint.shader = null
            // Słońce u góry obrazu: po obrocie EXIF widać, czy zdjęcie stoi prosto.
            paint.color = 0xFFF5F0E0.toInt()
            drawCircle(w / 2f, h * 0.25f, minOf(w, h) * 0.12f, paint)
            paint.color = 0xFF0A0F18.toInt()
            drawRect(0f, h * 0.8f, w.toFloat(), h.toFloat(), paint)
        }
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        bitmap.recycle()
        if (orientation != 0) {
            ExifInterface(file.absolutePath).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                saveAttributes()
            }
        }
    }

    /** 27 grudnia 2026, niedziela, 12:38. */
    private fun ustawPogode() {
        val now = Calendar.getInstance().run { clear(); set(2026, Calendar.DECEMBER, 27, 12, 38, 5); timeInMillis }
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

    private fun zrzut(name: String) {
        instrumentation.runOnMainSync {
            znajdz<FrameShowView>()?.setRadio("Radio Nowy Świat · Przykładowy wykonawca – Bardzo długi tytuł utworu", true)
        }
        SystemClock.sleep(200)
        val shot = instrumentation.uiAutomation.takeScreenshot() ?: narysujOkno()
        val out = File(context.getExternalFilesDir(null), "ramka").apply { mkdirs() }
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
