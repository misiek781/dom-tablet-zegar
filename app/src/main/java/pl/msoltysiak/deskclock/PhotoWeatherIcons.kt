package pl.msoltysiak.deskclock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache

/** Raster "Photo" set. Assets are local PNGs; no Lottie, network loader or AndroidX. */
object PhotoWeatherIcons {
    private val cache = LruCache<Int, Bitmap>(12)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun draw(context: Context, canvas: Canvas, kind: WeatherKind, isDay: Boolean, box: RectF, alpha: Int, dim: Float) {
        val id = when (kind) {
            WeatherKind.CLEAR -> if (isDay) R.drawable.weather_photo_clear_day else R.drawable.weather_photo_clear_night
            WeatherKind.PARTLY -> if (isDay) R.drawable.weather_photo_partly_day else R.drawable.weather_photo_partly_night
            WeatherKind.CLOUDY -> R.drawable.weather_photo_cloudy
            WeatherKind.FOG -> R.drawable.weather_photo_fog
            WeatherKind.DRIZZLE -> R.drawable.weather_photo_drizzle
            WeatherKind.RAIN -> R.drawable.weather_photo_rain
            WeatherKind.SLEET -> R.drawable.weather_photo_sleet
            WeatherKind.SNOW -> R.drawable.weather_photo_snow
            WeatherKind.STORM -> R.drawable.weather_photo_storm
        }
        val bitmap = cache.get(id) ?: BitmapFactory.decodeResource(context.resources, id)?.also { cache.put(id, it) } ?: return
        paint.alpha = alpha.coerceIn(0, 255)
        val v = (255f * (1f - dim.coerceIn(0f, 0.8f))).toInt()
        paint.colorFilter = if (dim > 0.001f) LightingColorFilter(Color.rgb(v, v, v), 0) else null
        canvas.drawBitmap(bitmap, null, box, paint)
        paint.alpha = 255
        paint.colorFilter = null
    }
}
