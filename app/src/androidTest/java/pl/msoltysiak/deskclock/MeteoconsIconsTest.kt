package pl.msoltysiak.deskclock

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * Każdy stan pogody (dzień i noc) musi mieć ikonę statyczną i działającą animację o podobnej wielkości.
 * Podgląd wszystkich ikon trafia do pliku meteocons.png, który workflow zapisuje jako artefakt.
 */
class MeteoconsIconsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun wszystkieStanyMajaIkoneIAnimacje() {
        val kinds = WeatherKind.values()
        // Wiersze: statyczna i dwie klatki animacji dla dnia, potem to samo dla nocy.
        val sheet = Bitmap.createBitmap(kinds.size * SIZE, 6 * SIZE, Bitmap.Config.ARGB_8888)
        val sheetCanvas = Canvas(sheet)
        sheetCanvas.drawColor(0xFF1B3050.toInt())
        val problems = ArrayList<String>()

        for ((column, kind) in kinds.withIndex()) for ((half, isDay) in listOf(true, false).withIndex()) {
            val name = "$kind ${if (isDay) "dzień" else "noc"}"
            lateinit var icons: MeteoconsIcons
            instrumentation.runOnMainSync { icons = MeteoconsIcons(View(instrumentation.targetContext)) }

            val (still, stillAnimates) = draw(icons, kind, isDay, animated = false)
            assertFalse(name, stillAnimates)
            val expected = visiblePixels(still)
            if (expected < SIZE) problems += "$name: pusta ikona statyczna"
            sheetCanvas.drawBitmap(still, column * SIZE.toFloat(), half * 3f * SIZE, null)

            val deadline = SystemClock.uptimeMillis() + 10_000L
            while (!draw(icons, kind, isDay, animated = true).second && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
            for (row in 1..2) {
                SystemClock.sleep(400)
                val started = System.nanoTime()
                val (frame, animates) = draw(icons, kind, isDay, animated = true)
                Log.i("MeteoconsTest", "$name: ${(System.nanoTime() - started) / 1_000_000} ms")
                if (!animates) problems += "$name: animacja nie działa"
                val pixels = visiblePixels(frame)
                if (pixels < expected / 2 || pixels > expected * 2) problems += "$name: klatka $pixels px, statyczna $expected px"
                sheetCanvas.drawBitmap(frame, column * SIZE.toFloat(), (half * 3f + row) * SIZE, null)
            }
        }

        val dir = instrumentation.targetContext.getExternalFilesDir(null)
        FileOutputStream(File(dir, "meteocons.png")).use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun draw(icons: MeteoconsIcons, kind: WeatherKind, isDay: Boolean, animated: Boolean): Pair<Bitmap, Boolean> {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        var animates = false
        instrumentation.runOnMainSync {
            animates = icons.draw(Canvas(bitmap), kind, isDay, RectF(0f, 0f, SIZE.toFloat(), SIZE.toFloat()), 255, 0f, animated)
        }
        return bitmap to animates
    }

    private fun visiblePixels(bitmap: Bitmap): Int {
        val pixels = IntArray(SIZE * SIZE)
        bitmap.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        return pixels.count { Color.alpha(it) > 128 }
    }

    private companion object {
        const val SIZE = 160
    }
}
