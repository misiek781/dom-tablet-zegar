package pl.msoltysiak.deskclock

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import com.airbnb.lottie.LottieComposition
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable
import com.airbnb.lottie.RenderMode
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Zestaw „Meteocons” (Bas Milius, MIT, styl Fill): animacje Lottie i statyczne PNG wbudowane w APK.
 * Nic nie jest pobierane z sieci. PNG widać do czasu wczytania animacji oraz zamiast niej, gdy jest
 * wyłączona, nie da się jej odczytać albo tablet rysuje ją za wolno.
 * [small] wygładza ikonę statyczną rysowaną dużo mniejszą niż plik PNG.
 * Jeden egzemplarz na widok; metody wywoływać w wątku UI.
 */
class MeteoconsIcons(private val view: View, private val small: Boolean = false) {
    private class Icon(val image: Int, val animation: Int)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private var imageId = 0
    private var image: Bitmap? = null

    private var animationId = 0
    private var animation: LottieDrawable? = null
    private var frame: Bitmap? = null
    private var frameCanvas: Canvas? = null
    private var frameAt = 0L
    private var framesDrawn = 0
    private var averageMs = 0f
    private var tooSlow = false

    /** Rysuje ikonę. true = animacja działa i za [FRAME_MS] potrzebna jest następna klatka. */
    fun draw(canvas: Canvas, kind: WeatherKind, isDay: Boolean, box: RectF, alpha: Int, dim: Float, animated: Boolean): Boolean {
        val icon = iconFor(kind, isDay)
        val current = if (animated && !tooSlow) animationFrame(icon.animation, box.width().toInt()) else {
            releaseAnimation()
            null
        }
        val bitmap = current ?: staticImage(icon.image) ?: return false
        paint.alpha = alpha.coerceIn(0, 255)
        val v = (255f * (1f - dim.coerceIn(0f, 0.8f))).toInt()
        paint.colorFilter = if (dim > 0.001f) LightingColorFilter(Color.rgb(v, v, v), 0) else null
        canvas.drawBitmap(bitmap, null, box, paint)
        return current != null
    }

    private fun staticImage(id: Int): Bitmap? {
        if (imageId != id) {
            image = BitmapFactory.decodeResource(view.resources, id)?.apply { if (small) setHasMipMap(true) }
            imageId = id
        }
        return image
    }

    /** Bieżąca klatka jako bitmapa: krycie i przyciemnienie działają wtedy na całą ikonę, a nie na jej warstwy. */
    private fun animationFrame(id: Int, side: Int): Bitmap? {
        if (animationId != id) load(id)
        val drawable = animation ?: return null
        val size = side.coerceIn(1, MAX_SIDE)
        val now = SystemClock.uptimeMillis()
        var bitmap = frame
        if (bitmap != null && bitmap.width == size && now - frameAt < FRAME_MS) return bitmap
        try {
            if (bitmap == null || bitmap.width != size) {
                bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                frame = bitmap
                frameCanvas = Canvas(bitmap)
            }
            val started = System.nanoTime()
            val durationMs = drawable.composition.duration.toLong().coerceAtLeast(1L)
            bitmap.eraseColor(Color.TRANSPARENT)
            drawable.setBounds(0, 0, size, size)
            drawable.progress = (now % durationMs) / durationMs.toFloat()
            drawable.draw(frameCanvas ?: return null)
            frameAt = now
            measure((System.nanoTime() - started) / 1e6f)
            return bitmap
        } catch (e: Throwable) {
            // Throwable: na starym tablecie także OutOfMemoryError. Zostaje ikona statyczna.
            Diag.log("Ikona pogody – błąd animacji: ${e.javaClass.simpleName}: ${e.message}")
            animation = null
            frame = null
            frameCanvas = null
            return null
        }
    }

    /** Pierwsze klatki są zawsze wolniejsze, więc się nie liczą. */
    private fun measure(ms: Float) {
        framesDrawn++
        if (framesDrawn <= WARM_UP_FRAMES) {
            averageMs = ms
            return
        }
        averageMs = averageMs * 0.95f + ms * 0.05f
        if (framesDrawn > WARM_UP_FRAMES * 3 && averageMs > MAX_FRAME_COST_MS) {
            tooSlow = true
            Diag.log("Ikona pogody – animacja za wolna (${averageMs.toInt()} ms na klatkę), ikona statyczna")
        }
    }

    private fun load(id: Int) {
        releaseAnimation()
        animationId = id
        val context = view.context.applicationContext
        LOADER.execute {
            val result = try {
                LottieCompositionFactory.fromRawResSync(context, id)
            } catch (e: Throwable) {
                null
            }
            MAIN.post { onLoaded(id, result?.value, result?.exception) }
        }
    }

    private fun onLoaded(id: Int, composition: LottieComposition?, error: Throwable?) {
        if (animationId != id) return
        if (composition == null) {
            // animationId zostaje, żeby nie próbować ponownie przy każdym rysowaniu.
            Diag.log("Ikona pogody – nie wczytano animacji: ${error?.message}")
            return
        }
        animation = LottieDrawable().apply {
            // Rysujemy do własnej bitmapy, więc Lottie nie potrzebuje drugiej (domyślnie tworzy ją do API 25).
            renderMode = RenderMode.HARDWARE
            this.composition = composition
        }
        view.invalidate()
    }

    private fun releaseAnimation() {
        animationId = 0
        animation = null
        frame = null
        frameCanvas = null
        frameAt = 0L
    }

    private fun iconFor(kind: WeatherKind, isDay: Boolean): Icon = iconOf(kind, isDay)

    companion object {
        /** Około 15 klatek na sekundę: płynnie, a stary tablet nadąża. */
        const val FRAME_MS = 66L
        private const val MAX_SIDE = 512
        private const val WARM_UP_FRAMES = 15
        private const val MAX_FRAME_COST_MS = 30f
        private val MAIN = Handler(Looper.getMainLooper())
        private val LOADER: ExecutorService = Executors.newSingleThreadExecutor { task ->
            Thread(task, "DeskClock-meteocons").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
        }
        private val SMALL = HashMap<Long, Bitmap>()

        /**
         * Statyczna ikona pomniejszona przy odczycie (np. 128 px zamiast 512 px) i wspólna dla wszystkich
         * widoków: kilkadziesiąt małych ikon prognozy zajmuje wtedy kilkaset kB zamiast dziesiątek MB.
         * Tylko w wątku UI.
         */
        fun smallImage(resources: Resources, kind: WeatherKind, isDay: Boolean, side: Int): Bitmap? {
            val id = iconOf(kind, isDay).image
            var sample = 1
            while (sample < 8 && MAX_SIDE / (sample * 2) >= side) sample *= 2
            val key = (id.toLong() shl 8) or sample.toLong()
            SMALL[key]?.let { return it }
            val bitmap = try {
                BitmapFactory.decodeResource(resources, id, BitmapFactory.Options().apply { inSampleSize = sample })
            } catch (_: Throwable) { null } ?: return null
            SMALL[key] = bitmap
            return bitmap
        }

        private fun iconOf(kind: WeatherKind, isDay: Boolean): Icon = when (kind) {
            WeatherKind.CLEAR -> if (isDay) Icon(R.drawable.weather_meteocons_clear_day, R.raw.weather_meteocons_clear_day)
                else Icon(R.drawable.weather_meteocons_clear_night, R.raw.weather_meteocons_clear_night)
            WeatherKind.PARTLY -> if (isDay) Icon(R.drawable.weather_meteocons_partly_day, R.raw.weather_meteocons_partly_day)
                else Icon(R.drawable.weather_meteocons_partly_night, R.raw.weather_meteocons_partly_night)
            WeatherKind.CLOUDY -> if (isDay) Icon(R.drawable.weather_meteocons_cloudy_day, R.raw.weather_meteocons_cloudy_day)
                else Icon(R.drawable.weather_meteocons_cloudy_night, R.raw.weather_meteocons_cloudy_night)
            WeatherKind.FOG -> if (isDay) Icon(R.drawable.weather_meteocons_fog_day, R.raw.weather_meteocons_fog_day)
                else Icon(R.drawable.weather_meteocons_fog_night, R.raw.weather_meteocons_fog_night)
            WeatherKind.DRIZZLE -> if (isDay) Icon(R.drawable.weather_meteocons_drizzle_day, R.raw.weather_meteocons_drizzle_day)
                else Icon(R.drawable.weather_meteocons_drizzle_night, R.raw.weather_meteocons_drizzle_night)
            WeatherKind.RAIN -> if (isDay) Icon(R.drawable.weather_meteocons_rain_day, R.raw.weather_meteocons_rain_day)
                else Icon(R.drawable.weather_meteocons_rain_night, R.raw.weather_meteocons_rain_night)
            WeatherKind.SLEET -> if (isDay) Icon(R.drawable.weather_meteocons_sleet_day, R.raw.weather_meteocons_sleet_day)
                else Icon(R.drawable.weather_meteocons_sleet_night, R.raw.weather_meteocons_sleet_night)
            WeatherKind.SNOW -> if (isDay) Icon(R.drawable.weather_meteocons_snow_day, R.raw.weather_meteocons_snow_day)
                else Icon(R.drawable.weather_meteocons_snow_night, R.raw.weather_meteocons_snow_night)
            WeatherKind.STORM -> if (isDay) Icon(R.drawable.weather_meteocons_storm_day, R.raw.weather_meteocons_storm_day)
                else Icon(R.drawable.weather_meteocons_storm_night, R.raw.weather_meteocons_storm_night)
        }
    }
}
