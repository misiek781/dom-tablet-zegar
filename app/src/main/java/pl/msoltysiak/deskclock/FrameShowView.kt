@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.annotation.TargetApi
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.InputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Jeden krok pokazu: jedno zdjęcie albo dwa pionowe obok siebie.
 * [fit] = zdjęcie pionowe pokazane w całości na rozmytym tle ([backdrop]).
 */
class FrameSlide(
    val first: Bitmap,
    val second: Bitmap?,
    val backdrop: Bitmap?,
    val fit: Boolean,
    val index: Int,
    val total: Int,
    val key: String
) {
    val count get() = if (second != null) 2 else 1

    fun recycle() {
        first.recycle()
        second?.recycle()
        backdrop?.recycle()
    }
}

/** Odczyt wymiarów i orientacji EXIF bez dekodowania całego zdjęcia. Wywoływać poza wątkiem UI. */
object FrameDecoder {
    /** Wymiary po obrocie według EXIF. */
    class Size(val width: Int, val height: Int) {
        val portrait get() = height > width
    }

    private const val NORMAL = ExifInterface.ORIENTATION_NORMAL

    fun probe(context: Context, uri: Uri): Size? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null
        else {
            val o = orientation(context, uri)
            val sideways = o in ExifInterface.ORIENTATION_TRANSPOSE..ExifInterface.ORIENTATION_ROTATE_270
            if (sideways) Size(bounds.outHeight, bounds.outWidth) else Size(bounds.outWidth, bounds.outHeight)
        }
    } catch (e: Throwable) {
        null
    }

    private fun orientation(context: Context, uri: Uri): Int = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            if (Build.VERSION.SDK_INT >= 24) ModernExif.read(input) else jpegOrientation(input)
        } ?: NORMAL
    } catch (_: Exception) {
        NORMAL
    }

    /** Android 7+: ExifInterface czyta strumień (także HEIC od Androida 9). */
    @TargetApi(24)
    private object ModernExif {
        fun read(input: InputStream): Int = ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, NORMAL)
    }

    /**
     * Android 6: ExifInterface potrafi czytać tylko plik, więc orientację z JPEG odczytujemy sami
     * (segment APP1 „Exif”, znacznik 0x0112 w IFD0). Inne formaty = bez obrotu.
     */
    fun jpegOrientation(input: InputStream): Int = try {
        val s = DataInputStream(BufferedInputStream(input, 8192))
        var result = NORMAL
        if (s.readUnsignedShort() == 0xFFD8) {
            var segments = 0
            while (segments++ < 64) {
                if (s.readUnsignedByte() != 0xFF) break
                var type = s.readUnsignedByte()
                while (type == 0xFF) type = s.readUnsignedByte()
                if (type == 0xDA || type == 0xD9) break
                if (type == 0x01 || type in 0xD0..0xD7) continue
                val length = s.readUnsignedShort() - 2
                if (length < 0) break
                if (type == 0xE1 && length >= 14) {
                    val data = ByteArray(length)
                    s.readFully(data)
                    if (isExifHeader(data)) {
                        result = tiffOrientation(data, 6)
                        break
                    }
                } else {
                    skipFully(s, length)
                }
            }
        }
        result
    } catch (_: Exception) {
        NORMAL
    }

    private fun isExifHeader(d: ByteArray): Boolean = d.size >= 6 &&
        d[0] == 'E'.code.toByte() && d[1] == 'x'.code.toByte() && d[2] == 'i'.code.toByte() &&
        d[3] == 'f'.code.toByte() && d[4] == 0.toByte() && d[5] == 0.toByte()

    private fun skipFully(s: DataInputStream, n: Int) {
        var left = n.toLong()
        while (left > 0) {
            val skipped = s.skip(left)
            if (skipped > 0) left -= skipped else { s.readByte(); left-- }
        }
    }

    /** Nagłówek TIFF zaczyna się w [d] od pozycji [base]. */
    fun tiffOrientation(d: ByteArray, base: Int): Int {
        if (d.size < base + 8) return NORMAL
        val little = d[base] == 'I'.code.toByte()
        fun u16(at: Int): Int {
            if (at < 0 || at + 2 > d.size) throw IndexOutOfBoundsException()
            val a = d[at].toInt() and 0xFF
            val b = d[at + 1].toInt() and 0xFF
            return if (little) a or (b shl 8) else (a shl 8) or b
        }
        fun u32(at: Int): Long {
            val hi = u16(if (little) at + 2 else at).toLong()
            val lo = u16(if (little) at else at + 2).toLong()
            return (hi shl 16) or lo
        }
        val offset = u32(base + 4)
        if (offset < 8 || offset > d.size) return NORMAL
        val ifd = base + offset.toInt()
        val entries = u16(ifd)
        for (i in 0 until min(entries, 200)) {
            val e = ifd + 2 + i * 12
            if (u16(e) == 0x0112) {
                val v = u16(e + 8)
                return if (v in 1..8) v else NORMAL
            }
        }
        return NORMAL
    }

    /** Zdjęcie obrócone według EXIF i zmniejszone tak, żeby pokryło ([cover]) albo zmieściło się w podanym polu. */
    fun decode(context: Context, photo: FramePhoto, targetW: Int, targetH: Int, cover: Boolean): Bitmap? {
        val w = max(1, targetW)
        val h = max(1, targetH)
        val raw = PhotoFrame.decode(context, photo, w, h) ?: return null
        return scaled(raw, w, h, cover)
    }

    private fun scaled(source: Bitmap, w: Int, h: Int, cover: Boolean): Bitmap {
        val sw = w.toFloat() / source.width
        val sh = h.toFloat() / source.height
        val scale = if (cover) max(sw, sh) else min(sw, sh)
        if (scale >= 0.9f) return source
        val out = try {
            Bitmap.createScaledBitmap(source, max(1, (source.width * scale).roundToInt()), max(1, (source.height * scale).roundToInt()), true)
        } catch (e: Throwable) {
            return source
        }
        if (out !== source) source.recycle()
        return out
    }
}

/**
 * Sekcja „Ramka” stylu Panorama: pełnoekranowy pokaz zdjęć z folderu ramki z małym zegarem,
 * pogodą i paskiem radia. Dwa kolejne zdjęcia pionowe stają obok siebie (układ automatyczny).
 * Widok kończy się nad stałym paskiem sekcji ([SectionBar]), więc wymiary są podane dla obszaru
 * 1340×716 (ekran 1340×800 bez paska o wysokości 84). Metody publiczne wywoływać w wątku UI.
 */
class FrameShowView(context: Context) : android.view.ViewGroup(context) {
    var time = ""
    var ampm = ""
    var date = ""
    var weather: PanoramaWeather? = null
    /** Najbliższe urodziny z kontaktów (dodatkowy wiersz przy zegarze); null = bez wiersza. */
    var birthday: BirthdayBadge? = null

    var onExit: () -> Unit = {}
    var onRadioText: () -> Unit = {}
    var onRadioButton: () -> Unit = {}
    var onOpenSettings: () -> Unit = {}
    /** Każde dotknięcie ekranu (np. żeby ukryć paski systemowe). */
    var onTouched: () -> Unit = {}

    private val prefs = Prefs(context)
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private var sx = 1f
    private var sy = 1f
    private var s = 0f
    private var shiftX = 0f
    private var shiftY = 0f

    // ------------------------------------------------------------ stan pokazu
    private var photos: List<FramePhoto> = emptyList()
    private var listKey = ""
    private var folderState: FrameFolder.State? = null
    private var current: FrameSlide? = null
    private var previous: FrameSlide? = null
    private var fading = false
    private var fadeStart = 0L
    private val history = ArrayList<Int>()
    private var active = false
    private var loading = false
    /** Pokaz wstrzymany przyciskiem. */
    var paused = false
        private set
    @Volatile private var generation = 0
    /** Wymiary i orientacja zdjęć; używane wyłącznie w wątku [WORKER]. */
    private val probeCache = HashMap<String, FrameDecoder.Size?>()

    private val advance = Runnable { next() }
    private val retry = Runnable { reload() }
    private val autoReturn = Runnable { if (active) onExit() }
    private val hideControlsTask = Runnable { hideControls() }

    // ------------------------------------------------------------ rysowanie
    private val display = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = PanoramaFonts.light(context) }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = PanoramaFonts.text(context) }
    private val bold = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(PanoramaFonts.text(context), Typeface.BOLD)
    }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = BORDER }
    private val shade = Paint(Paint.DITHER_FLAG)
    private var bottomShader: Shader? = null
    private var pairTopShader: Shader? = null
    private var pairBottomShader: Shader? = null
    private val birthdayArt by lazy { BirthdayArt(context) }
    private val box = RectF()
    private val dst = RectF()
    private val icon = MeteoconsIcons(this, small = true)

    // ------------------------------------------------------------ pasek radia
    private val radioIcon = ImageView(context).apply {
        setImageDrawable(context.resources.getDrawable(R.drawable.ic_panorama_wave))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val radioText = TextView(context).apply {
        typeface = PanoramaFonts.text(context)
        setTextColor(WHITE)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
        background = pressed()
        setOnClickListener { onRadioText() }
    }
    private val radioButton = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener { onRadioButton() }
    }
    private val radioFrame = GradientDrawable().apply { setColor(RADIO_FILL) }
    private val radioBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = radioFrame
        addView(radioIcon)
        addView(radioText)
        addView(radioButton)
    }

    // ------------------------------------------------------------ przyciski po dotknięciu
    private val backButton = textButton(context.getString(R.string.frame_show_back), highlighted = true) { onExit() }.apply {
        contentDescription = context.getString(R.string.frame_show_back_desc)
    }
    private val prevButton = iconButton(R.drawable.ic_frame_prev, R.string.frame_show_prev) { previous() }
    private val pauseButton = iconButton(R.drawable.ic_panorama_pause, R.string.frame_show_pause) { togglePause() }
    private val nextButton = iconButton(R.drawable.ic_frame_next, R.string.frame_show_next) { next() }
    private val layoutButton = textButton("", highlighted = false) { toggleLayout() }
    private val separators = listOf(separator(), separator())
    private val controlsFrame = GradientDrawable().apply { setColor(CONTROLS_FILL) }
    private val controls = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = controlsFrame
        visibility = View.GONE
        addView(backButton)
        addView(separators[0])
        addView(prevButton)
        addView(pauseButton)
        addView(nextButton)
        addView(separators[1])
        addView(layoutButton)
    }

    // ------------------------------------------------------------ brak zdjęć
    private val emptyTitle = TextView(context).apply {
        typeface = PanoramaFonts.text(context)
        setTextColor(WHITE)
        gravity = Gravity.CENTER
        text = context.getString(R.string.frame_show_pick)
    }
    private val emptyDetail = TextView(context).apply {
        typeface = PanoramaFonts.text(context)
        setTextColor(SOFT)
        gravity = Gravity.CENTER
    }
    private val emptyBack = textButton(context.getString(R.string.frame_show_back), highlighted = true) { onExit() }.apply {
        contentDescription = context.getString(R.string.frame_show_back_desc)
    }
    private val emptySettings = textButton(context.getString(R.string.frame_show_open_settings), highlighted = false) { onOpenSettings() }
    private val emptyRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        addView(emptyBack)
        addView(emptySettings)
    }
    private val emptyPanel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = View.GONE
        addView(emptyTitle)
        addView(emptyDetail)
        addView(emptyRow)
    }

    // ------------------------------------------------------------ dotyk
    private val slop = ViewConfiguration.get(context).scaledTouchSlop * 2f
    private var downX = 0f
    private var downY = 0f
    private var tracking = false

    init {
        setWillNotDraw(false)
        addView(radioBar)
        addView(emptyPanel)
        addView(controls)
        setRadio(context.getString(R.string.panorama_radio), false)
        updateControlLabels()
    }

    // ================================================================ sterowanie
    /** Wejście w Ramkę albo powrót do aplikacji: czyta folder i pokazuje zdjęcie, na którym skończono. */
    fun start() {
        active = true
        scheduleAutoReturn()
        reload()
    }

    /** Ekran niewidoczny: nic się nie zmienia ani nie dekoduje. Wznawia [start]. */
    fun pause() {
        active = false
        generation++
        loading = false
        main.removeCallbacks(advance)
        main.removeCallbacks(retry)
        main.removeCallbacks(autoReturn)
    }

    /** Wyjście z Ramki: zwalnia zdjęcia, gdy na pewno nie są już rysowane. */
    fun release() {
        pause()
        main.removeCallbacks(hideControlsTask)
        val a = current
        val b = previous
        current = null
        previous = null
        a?.let { releaseLater(it) }
        b?.let { releaseLater(it) }
    }

    fun next() {
        val c = current ?: return
        if (photos.size <= 1) { scheduleAdvance(); return }
        history += c.index
        if (history.size > HISTORY) history.removeAt(0)
        go(floorMod(c.index + c.count, photos.size), 1)
    }

    fun previous() {
        val c = current ?: return
        if (photos.size <= 1) return
        val target = if (history.isNotEmpty()) history.removeAt(history.size - 1) else floorMod(c.index - 1, photos.size)
        go(target, -1)
    }

    fun togglePause() {
        paused = !paused
        if (paused) main.removeCallbacks(advance) else scheduleAdvance()
        updateControlLabels()
    }

    fun toggleLayout() {
        prefs.setFrameLayout(if (prefs.frameLayout == Prefs.FRAME_LAYOUT_AUTO) Prefs.FRAME_LAYOUT_SINGLE else Prefs.FRAME_LAYOUT_AUTO)
        updateControlLabels()
        val c = current
        if (c != null) go(c.index, 1) else reload()
    }

    fun showControls() {
        if (emptyPanel.visibility == View.VISIBLE) return
        updateControlLabels()
        controls.visibility = View.VISIBLE
        main.removeCallbacks(hideControlsTask)
        main.postDelayed(hideControlsTask, CONTROLS_MS)
    }

    fun hideControls() {
        main.removeCallbacks(hideControlsTask)
        controls.visibility = View.GONE
    }

    fun setRadio(label: String, playing: Boolean) {
        if (radioText.text.toString() != label) radioText.text = label
        radioButton.setImageDrawable(resources.getDrawable(if (playing) R.drawable.ic_panorama_pause else R.drawable.ic_panorama_play))
        radioButton.contentDescription = context.getString(if (playing) R.string.panorama_pause else R.string.panorama_play)
    }

    /** Ochrona przed wypalaniem: przesuwa zegar, licznik i pasek radia; zdjęcia zostają na miejscu. */
    fun setShift(x: Float, y: Float) {
        shiftX = x
        shiftY = y
        radioBar.translationX = x
        radioBar.translationY = y
        invalidate()
    }

    // Do testów na emulatorze.
    val isReady get() = !loading && (current != null || emptyPanel.visibility == View.VISIBLE)
    val showsPair get() = current?.second != null
    val showsEmpty get() = emptyPanel.visibility == View.VISIBLE
    val controlsShown get() = controls.visibility == View.VISIBLE
    val counter get() = current?.let { counterLabel(it) } ?: ""

    private fun updateControlLabels() {
        pauseButton.setImageDrawable(resources.getDrawable(if (paused) R.drawable.ic_panorama_play else R.drawable.ic_panorama_pause))
        pauseButton.contentDescription = context.getString(if (paused) R.string.frame_show_resume else R.string.frame_show_pause)
        layoutButton.text = context.getString(
            if (prefs.frameLayout == Prefs.FRAME_LAYOUT_SINGLE) R.string.frame_show_layout_single else R.string.frame_show_layout_auto
        )
    }

    private fun scheduleAdvance() {
        main.removeCallbacks(advance)
        main.removeCallbacks(retry)
        if (!active) return
        when {
            photos.isEmpty() || current == null -> main.postDelayed(retry, RETRY_MS)
            !paused && photos.size > 1 -> main.postDelayed(advance, prefs.frameIntervalMinutes * 60_000L)
        }
    }

    private fun scheduleAutoReturn() {
        main.removeCallbacks(autoReturn)
        val minutes = prefs.frameAutoReturnMinutes
        if (active && minutes > 0) main.postDelayed(autoReturn, minutes * 60_000L)
    }

    private fun slideKey(w: Int, h: Int, single: Boolean) = "$w×$h|$single"

    /** Czyta folder od nowa; bez zmian w folderze i w ustawieniach zostaje bieżące zdjęcie. */
    private fun reload() {
        val w = width
        val h = height
        if (!active || w <= 0 || h <= 0) return // onSizeChanged wywoła ponownie
        main.removeCallbacks(retry)
        val gen = ++generation
        loading = true
        val folder = prefs.frameFolder
        val order = prefs.frameOrder
        val single = prefs.frameLayout == Prefs.FRAME_LAYOUT_SINGLE
        val oldKey = listKey
        val oldList = photos
        val shown = current
        val anchor = shown?.let { oldList.getOrNull(it.index)?.id } ?: prefs.frameShowCurrent
        val shownKey = shown?.key
        val shownIndex = shown?.index ?: -1
        val test = testFolder
        WORKER.execute {
            if (gen != generation) return@execute
            val content = if (test != null) FrameFolder(FrameFolder.State.OK, test) else PhotoFrame.read(app, folder)
            val key = order + "|" + content.photos.size + "|" +
                content.photos.joinToString(",") { it.id + ":" + it.modified }.hashCode()
            val list = if (key == oldKey) oldList else PhotoFrame.ordered(content.photos, order)
            val index = list.indexOfFirst { it.id == anchor }.coerceAtLeast(0)
            val slideKey = slideKey(w, h, single)
            val unchanged = key == oldKey && shownIndex == index && shownKey == slideKey
            val slide = if (unchanged || list.isEmpty()) null else build(list, index, 1, single, w, h, gen)
            main.post {
                if (gen != generation) {
                    slide?.recycle()
                    return@post
                }
                loading = false
                if (key != listKey) history.clear()
                photos = list
                listKey = key
                folderState = content.state
                when {
                    list.isEmpty() -> { showSlide(null); showEmpty(content.state) }
                    slide != null -> { showSlide(slide); showEmpty(null) }
                    unchanged -> showEmpty(null)
                    // Żadnego z kolejnych zdjęć nie da się odczytać.
                    else -> { showSlide(null); showEmpty(FrameFolder.State.OK) }
                }
                scheduleAdvance()
            }
        }
    }

    /** Pokazuje krok zaczynający się od zdjęcia [start]; uszkodzone pliki są pomijane w kierunku [step]. */
    private fun go(start: Int, step: Int) {
        val list = photos
        val w = width
        val h = height
        if (!active || list.isEmpty() || w <= 0 || h <= 0) return
        main.removeCallbacks(advance)
        val single = prefs.frameLayout == Prefs.FRAME_LAYOUT_SINGLE
        val gen = ++generation
        loading = true
        WORKER.execute {
            if (gen != generation) return@execute
            val slide = build(list, start, step, single, w, h, gen)
            main.post {
                if (gen != generation) {
                    slide?.recycle()
                    return@post
                }
                loading = false
                if (slide != null) showSlide(slide)
                scheduleAdvance()
            }
        }
    }

    /** W wątku [WORKER]. */
    private fun build(list: List<FramePhoto>, start: Int, step: Int, single: Boolean, w: Int, h: Int, gen: Int): FrameSlide? {
        val n = list.size
        val key = slideKey(w, h, single)
        val gap = max(1, (GAP * min(w / DESIGN_W, h / DESIGN_H)).roundToInt())
        for (attempt in 0 until min(n, MAX_ATTEMPTS)) {
            if (gen != generation) return null
            val i = floorMod(start + attempt * step, n)
            val photo = list[i]
            val size = probe(photo)
            if (size != null && size.portrait) {
                if (!single && i + 1 < n && probe(list[i + 1])?.portrait == true) {
                    val column = max(1, (w - gap) / 2)
                    val first = FrameDecoder.decode(app, photo, column, h, cover = true) ?: continue
                    if (gen != generation) { first.recycle(); return null }
                    val second = FrameDecoder.decode(app, list[i + 1], column, h, cover = true)
                    if (second != null) return FrameSlide(first, second, null, false, i, n, key)
                    return FrameSlide(first, null, backdrop(first), true, i, n, key)
                }
                val scale = min(w.toFloat() / size.width, h.toFloat() / size.height)
                val first = FrameDecoder.decode(app, photo, (size.width * scale).roundToInt(), (size.height * scale).roundToInt(), cover = false)
                    ?: continue
                return FrameSlide(first, null, backdrop(first), true, i, n, key)
            }
            val first = FrameDecoder.decode(app, photo, w, h, cover = true) ?: continue
            // Orientację da się poznać dopiero po zdekodowaniu (np. nietypowy format).
            val upright = first.height > first.width
            return FrameSlide(first, null, if (upright) backdrop(first) else null, upright, i, n, key)
        }
        return null
    }

    private fun probe(photo: FramePhoto): FrameDecoder.Size? {
        val key = photo.id + "@" + photo.modified
        if (probeCache.containsKey(key)) return probeCache[key]
        val size = FrameDecoder.probe(app, photo.uri)
        if (probeCache.size > 2 * PhotoFrame.MAX_PHOTOS) probeCache.clear()
        probeCache[key] = size
        return size
    }

    private fun backdrop(source: Bitmap): Bitmap? = try {
        BackgroundView.blurred(source, 20, keepSource = true)
    } catch (e: Throwable) {
        null
    }

    private fun showSlide(slide: FrameSlide?) {
        previous?.let { releaseLater(it) }
        if (slide == null) {
            current?.let { releaseLater(it) }
            current = null
            previous = null
            fading = false
        } else {
            previous = current
            current = slide
            fading = true
            fadeStart = SystemClock.uptimeMillis()
            photos.getOrNull(slide.index)?.let { prefs.rememberFrameShow(it.id) }
        }
        invalidate()
    }

    private fun showEmpty(state: FrameFolder.State?) {
        if (state == null) {
            emptyPanel.visibility = View.GONE
            return
        }
        hideControls()
        emptyDetail.text = context.getString(when (state) {
            FrameFolder.State.NO_FOLDER -> R.string.frame_show_pick_detail
            FrameFolder.State.NO_ACCESS -> R.string.frame_show_no_access
            FrameFolder.State.OK -> R.string.frame_show_empty
        })
        emptyPanel.visibility = View.VISIBLE
    }

    /** Bitmapa może jeszcze być w kolejce do narysowania, więc zwalniamy ją z opóźnieniem. */
    private fun releaseLater(slide: FrameSlide) {
        main.postDelayed({ slide.recycle() }, RECYCLE_DELAY_MS)
    }

    private fun floorMod(value: Int, n: Int) = ((value % n) + n) % n

    // ================================================================ dotyk
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            scheduleAutoReturn()
            if (controls.visibility == View.VISIBLE) {
                main.removeCallbacks(hideControlsTask)
                main.postDelayed(hideControlsTask, CONTROLS_MS)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                tracking = true
            }
            MotionEvent.ACTION_UP -> if (tracking) {
                tracking = false
                val dx = e.x - downX
                val dy = e.y - downY
                if (abs(dx) > SWIPE * max(s, 0.5f) && abs(dx) > abs(dy) * 1.5f) {
                    if (dx < 0) next() else previous()
                } else if (abs(dx) < slop && abs(dy) < slop) {
                    performClick()
                }
                onTouched()
            }
            MotionEvent.ACTION_CANCEL -> tracking = false
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (controls.visibility == View.VISIBLE) hideControls() else showControls()
        return true
    }

    // ================================================================ układ
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = MeasureSpec.getSize(heightSpec)
        setMeasuredDimension(w, h)
        if (w == 0 || h == 0) return
        sx = w / DESIGN_W
        sy = h / DESIGN_H
        val scale = min(sx, sy)
        if (scale != s) { s = scale; applyScale() }
        radioBar.measure(exactly(420 * s), exactly(56 * s))
        controls.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), exactly(60 * s))
        emptyPanel.measure(MeasureSpec.makeMeasureSpec((w * 0.86f).roundToInt(), MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        val radioRight = (w - 40 * sx).roundToInt()
        val radioBottom = (h - 44 * sy).roundToInt()
        radioBar.layout(radioRight - radioBar.measuredWidth, radioBottom - radioBar.measuredHeight, radioRight, radioBottom)
        val controlsLeft = (w - controls.measuredWidth) / 2
        val controlsTop = (24 * sy).roundToInt()
        controls.layout(controlsLeft, controlsTop, controlsLeft + controls.measuredWidth, controlsTop + controls.measuredHeight)
        val emptyLeft = (w - emptyPanel.measuredWidth) / 2
        val emptyTop = ((h * 0.42f) - emptyPanel.measuredHeight / 2f).roundToInt().coerceAtLeast(0)
        emptyPanel.layout(emptyLeft, emptyTop, emptyLeft + emptyPanel.measuredWidth, emptyTop + emptyPanel.measuredHeight)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bottomShader = null
        pairTopShader = null
        pairBottomShader = null
        // Pierwszy rozmiar po wejściu albo inny ekran: zdjęcia trzeba przygotować od nowa.
        if (w > 0 && h > 0) post { reload() }
    }

    private fun exactly(size: Float) = MeasureSpec.makeMeasureSpec(size.roundToInt(), MeasureSpec.EXACTLY)

    private fun px(value: Int) = (value * s).roundToInt()

    private fun applyScale() {
        val line = max(1, s.roundToInt())
        radioFrame.cornerRadius = 28 * s
        radioFrame.setStroke(line, BORDER)
        val wave = px(24)
        radioIcon.layoutParams = LinearLayout.LayoutParams(wave, wave).apply { leftMargin = px(18) }
        radioText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17 * s)
        radioText.layoutParams = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
            leftMargin = px(12); rightMargin = px(10)
        }
        val button = px(44)
        radioButton.layoutParams = LinearLayout.LayoutParams(button, button).apply { rightMargin = px(6) }
        radioButton.background = circleStates()

        controlsFrame.cornerRadius = 30 * s
        controlsFrame.setStroke(line, BORDER)
        controls.setPadding(px(7), 0, px(7), 0)
        for (b in listOf(prevButton, pauseButton, nextButton)) {
            b.layoutParams = LinearLayout.LayoutParams(px(46), px(46)).apply { leftMargin = px(2); rightMargin = px(2) }
            b.background = circleStates()
            b.setPadding(px(9), px(9), px(9), px(9))
        }
        for (sep in separators) {
            sep.layoutParams = LinearLayout.LayoutParams(line, px(28)).apply { leftMargin = px(10); rightMargin = px(10) }
        }
        for (b in listOf(backButton, layoutButton, emptyBack, emptySettings)) {
            b.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17 * s)
            b.minWidth = px(46)
            b.setPadding(px(18), 0, px(18), 0)
            b.background = roundStates(if (b === backButton || b === emptyBack) BACK_FILL else 0)
            b.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, px(46))
        }
        emptySettings.background = roundStates(SETTINGS_FILL)
        emptyTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, 30 * s)
        emptyDetail.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18 * s)
        emptyDetail.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(12); bottomMargin = px(26)
        }
        emptySettings.layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, px(46)).apply { leftMargin = px(14) }
    }

    private fun textButton(label: String, highlighted: Boolean, action: () -> Unit) = TextView(context).apply {
        text = label
        typeface = PanoramaFonts.text(context)
        setTextColor(if (highlighted) BACK_TEXT else WHITE)
        gravity = Gravity.CENTER
        setSingleLine()
        includeFontPadding = false
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun iconButton(iconId: Int, label: Int, action: () -> Unit) = ImageView(context).apply {
        setImageDrawable(context.resources.getDrawable(iconId))
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(label)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun separator() = View(context).apply {
        setBackgroundColor(0x40FFFFFF)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun circle(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    private fun circleStates() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), circle(0x66FFFFFF))
        addState(intArrayOf(), circle(0x1FFFFFFF))
    }

    private fun rounded(color: Int) = GradientDrawable().apply { cornerRadius = 23 * s; setColor(color) }

    private fun roundStates(color: Int) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), rounded(0x4DFFFFFF))
        addState(intArrayOf(), rounded(color))
    }

    private fun pressed() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(0x33FFFFFF))
        addState(intArrayOf(), ColorDrawable(0))
    }

    override fun onDetachedFromWindow() {
        main.removeCallbacks(hideControlsTask)
        super.onDetachedFromWindow()
    }

    // ================================================================ rysowanie
    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || s <= 0f) return
        c.drawColor(BG)
        val cur = current
        val prev = previous
        val progress = if (fading) ((SystemClock.uptimeMillis() - fadeStart) / FADE_MS.toFloat()).coerceIn(0f, 1f) else 1f
        if (prev != null && progress < 1f) drawSlide(c, prev, w, h)
        if (cur != null) {
            if (progress < 1f) {
                val save = c.saveLayerAlpha(0f, 0f, w, h, (progress * 255).roundToInt(), Canvas.ALL_SAVE_FLAG)
                drawSlide(c, cur, w, h)
                c.restoreToCount(save)
                postInvalidateOnAnimation()
            } else {
                drawSlide(c, cur, w, h)
            }
        }
        if (progress >= 1f) {
            fading = false
            if (prev != null) {
                previous = null
                releaseLater(prev)
            }
        }
        drawChrome(c, w, h, cur)
    }

    private fun drawSlide(c: Canvas, slide: FrameSlide, w: Float, h: Float) {
        if (slide.first.isRecycled) return
        val second = slide.second
        if (second != null) {
            if (second.isRecycled) return
            val gap = GAP * s
            val column = (w - gap) / 2f
            drawCover(c, slide.first, 0f, column, h)
            drawCover(c, second, column + gap, w, h)
            return
        }
        if (!slide.fit) {
            drawCover(c, slide.first, 0f, w, h)
            return
        }
        val back = slide.backdrop
        if (back != null && !back.isRecycled) {
            drawCover(c, back, 0f, w, h)
            c.drawColor(BACKDROP_DIM)
        }
        val b = slide.first
        val scale = min(w / b.width, h / b.height)
        val dw = b.width * scale
        val dh = b.height * scale
        dst.set((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f)
        c.drawBitmap(b, null, dst, bitmapPaint)
    }

    /** Wypełnia pas od [left] do [right] i przycina nadmiar. */
    private fun drawCover(c: Canvas, b: Bitmap, left: Float, right: Float, h: Float) {
        val width = right - left
        val scale = max(width / b.width, h / b.height)
        val dw = b.width * scale
        val dh = b.height * scale
        c.save()
        c.clipRect(left, 0f, right, h)
        dst.set(left + (width - dw) / 2f, (h - dh) / 2f, left + (width + dw) / 2f, (h + dh) / 2f)
        c.drawBitmap(b, null, dst, bitmapPaint)
        c.restore()
    }

    private fun drawChrome(c: Canvas, w: Float, h: Float, cur: FrameSlide?) {
        val pair = cur?.second != null
        if (pair) {
            val top = 180 * sy
            shade.shader = pairTopShader ?: LinearGradient(0f, 0f, 0f, top, SHADE_PAIR, SHADE_NONE, Shader.TileMode.CLAMP)
                .also { pairTopShader = it }
            c.drawRect(0f, 0f, w, top, shade)
            val bottom = h - 220 * sy
            shade.shader = pairBottomShader ?: LinearGradient(0f, bottom, 0f, h, SHADE_NONE, SHADE_PAIR, Shader.TileMode.CLAMP)
                .also { pairBottomShader = it }
            c.drawRect(0f, bottom, w, h, shade)
        } else {
            val top = h - 300 * sy
            shade.shader = bottomShader ?: LinearGradient(0f, top, 0f, h, SHADE_NONE, SHADE_SINGLE, Shader.TileMode.CLAMP)
                .also { bottomShader = it }
            c.drawRect(0f, top, w, h, shade)
        }
        c.save()
        c.translate(shiftX, shiftY)
        if (pair) drawCard(c, w, h) else drawCorner(c, w, h)
        if (cur != null) drawCounter(c, w, cur)
        c.restore()
    }

    /** Układ „Jedno zdjęcie”: zegar, data i pogoda w lewym dolnym rogu. */
    private fun drawCorner(c: Canvas, w: Float, h: Float) {
        val left = 48 * sx
        val bottomBase = h - 44 * sy - 21 * s * DESCENT
        val limit = w - left - 40 * sx - radioBar.width - 28 * s
        val badge = birthday
        // Wiersz urodzin pod datą; zegar i data podnoszą się o jego wysokość.
        val rowBase = if (badge != null) bottomBase - 17 * s * CAP - 14 * s else bottomBase
        if (badge != null) birthdayArt.drawRow(c, badge, left, bottomBase, limit, s, SOFT)
        style(text, 21f, SOFT, Paint.Align.LEFT)
        var x = left
        val dateText = fit(date, text, limit * 0.75f)
        c.drawText(dateText, x, rowBase, text)
        x += text.measureText(dateText)
        weather?.let { data ->
            x += 14 * s
            style(text, 21f, HALF, Paint.Align.LEFT)
            c.drawText("|", x, rowBase, text)
            x += text.measureText("|") + 14 * s
            // Widoczna ikona 26 px przy tekście 21 px.
            val size = 26 * s / ICON_ART
            val centre = rowBase - 21 * s * CAP / 2f
            box.set(x, centre - size / 2f, x + size, centre + size / 2f)
            icon.draw(c, data.kind, data.isDay, box, 255, 0f, false)
            x += size + 4 * s
            style(bold, 21f, WHITE, Paint.Align.LEFT)
            c.drawText(data.temp, x, rowBase, bold)
        }
        style(display, 96f, WHITE, Paint.Align.LEFT)
        val clockBase = rowBase - 21 * s * CAP - 20 * s
        c.drawText(time, left, clockBase, display)
        if (ampm.isNotEmpty()) {
            val after = left + display.measureText(time) + 10 * s
            style(text, 26f, SOFT, Paint.Align.LEFT)
            c.drawText(ampm, after, clockBase, text)
        }
    }

    /** Układ „Dwa zdjęcia”: zegar na karcie pośrodku ekranu. */
    private fun drawCard(c: Canvas, w: Float, h: Float) {
        val cx = w / 2f
        val maxContent = w * 0.42f
        style(display, 88f, WHITE)
        val timeW = display.measureText(time)
        style(text, 19f, SOFT)
        val dateText = fit(date, text, maxContent)
        val dateW = text.measureText(dateText)
        val data = weather
        // Widoczna ikona 24 px przy tekście 19 px.
        val iconSize = 24 * s / ICON_ART
        var description = ""
        var rowW = 0f
        if (data != null) {
            style(bold, 19f, WHITE, Paint.Align.LEFT)
            val tempW = bold.measureText(data.temp)
            style(text, 17f, SOFT, Paint.Align.LEFT)
            description = fit(data.description, text, maxContent - iconSize - tempW - 18 * s)
            rowW = iconSize + 4 * s + tempW + 10 * s + text.measureText(description)
        }
        val badge = birthday
        val birthdayW = badge?.let { birthdayArt.rowWidth(it, s) } ?: 0f
        val content = min(maxContent, max(max(timeW, birthdayW), max(dateW, rowW)))
        val clockCap = 88 * s * CAP
        val dateCap = 19 * s * CAP
        val birthdayH = if (badge != null) 14 * s + 17 * s * CAP else 0f
        val cardW = content + 68 * s
        val cardH = 18 * s + clockCap + 18 * s + dateCap + (if (data != null) 10 * s + iconSize else 0f) + birthdayH + 20 * s
        box.set(cx - cardW / 2f, h / 2f - cardH / 2f, cx + cardW / 2f, h / 2f + cardH / 2f)
        val radius = 24 * s
        fill.color = CARD_FILL
        c.drawRoundRect(box, radius, radius, fill)
        stroke.strokeWidth = max(1f, s)
        c.drawRoundRect(box, radius, radius, stroke)

        var y = box.top + 18 * s + clockCap
        style(display, 88f, WHITE)
        c.drawText(time, cx, y, display)
        if (ampm.isNotEmpty()) {
            style(text, 22f, SOFT, Paint.Align.LEFT)
            c.drawText(ampm, cx + timeW / 2f + 8 * s, y, text)
        }
        y += 18 * s + dateCap
        style(text, 19f, SOFT)
        c.drawText(dateText, cx, y, text)
        if (data != null) {
            y += 10 * s
            var x = cx - rowW / 2f
            val rect = RectF(x, y, x + iconSize, y + iconSize)
            icon.draw(c, data.kind, data.isDay, rect, 255, 0f, false)
            x += iconSize + 4 * s
            val base = y + iconSize / 2f + 19 * s * CAP / 2f
            style(bold, 19f, WHITE, Paint.Align.LEFT)
            c.drawText(data.temp, x, base, bold)
            x += bold.measureText(data.temp) + 10 * s
            style(text, 17f, SOFT, Paint.Align.LEFT)
            c.drawText(description, x, base, text)
            y += iconSize
        }
        if (badge != null) {
            y += birthdayH
            val lineW = min(birthdayW, content)
            birthdayArt.drawRow(c, badge, cx - lineW / 2f, y, content, s, SOFT)
        }
    }

    private fun counterLabel(slide: FrameSlide) =
        if (slide.second != null) "${slide.index + 1}\u2013${slide.index + 2} / ${slide.total}" else "${slide.index + 1} / ${slide.total}"

    private fun drawCounter(c: Canvas, w: Float, slide: FrameSlide) {
        val label = counterLabel(slide)
        style(text, 16f, WHITE)
        text.clearShadowLayer()
        val height = 32 * s
        val width = text.measureText(label) + 28 * s
        val right = w - 32 * sx
        val top = 28 * sy
        val rect = RectF(right - width, top, right, top + height)
        fill.color = COUNTER_FILL
        c.drawRoundRect(rect, height / 2f, height / 2f, fill)
        c.drawText(label, rect.centerX(), rect.centerY() + 16 * s * CAP / 2f, text)
    }

    private fun style(paint: TextPaint, size: Float, color: Int, align: Paint.Align = Paint.Align.CENTER) {
        paint.textSize = size * s
        paint.color = color
        paint.textAlign = align
        paint.setShadowLayer(14 * s, 0f, 2 * s, 0x59000000)
    }

    private fun fit(value: String, paint: TextPaint, width: Float) =
        TextUtils.ellipsize(value, paint, max(1f, width), TextUtils.TruncateAt.END).toString()

    companion object {
        /** Test na emulatorze podaje tu zdjęcia z plików zamiast folderu wybranego w ustawieniach. */
        @Volatile var testFolder: List<FramePhoto>? = null

        private const val DESIGN_W = 1340f
        /** Wysokość obszaru nad paskiem sekcji na ekranie 1340×800. */
        private const val DESIGN_H = 716f
        /** Rysunek Meteocons zajmuje około 3/4 pola ikony; pole jest więc większe od widocznej ikony. */
        private const val ICON_ART = 0.75f
        private const val GAP = 6f
        private const val SWIPE = 90f
        private const val FADE_MS = 600L
        private const val CONTROLS_MS = 5_000L
        private const val RETRY_MS = 60_000L
        private const val RECYCLE_DELAY_MS = 1_000L
        private const val MAX_ATTEMPTS = 10
        private const val HISTORY = 50
        private const val CAP = 0.7f
        private const val DESCENT = 0.22f

        private const val BG = 0xFF05070D.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val SOFT = 0xE6FFFFFF.toInt()
        private const val HALF = 0x80FFFFFF.toInt()
        private const val BORDER = 0x24FFFFFF
        private const val SHADE_NONE = 0x00030812
        private const val SHADE_SINGLE = 0x9E030812.toInt()
        private const val SHADE_PAIR = 0x8C030812.toInt()
        private const val BACKDROP_DIM = 0x73000000
        private const val RADIO_FILL = 0x99050E20.toInt()
        private const val CARD_FILL = 0x9E050E20.toInt()
        private const val CONTROLS_FILL = 0xB8050E20.toInt()
        private const val COUNTER_FILL = 0x73030812
        private const val BACK_FILL = 0x2E8FE0D2
        private const val BACK_TEXT = 0xFFBFF1E8.toInt()
        private const val SETTINGS_FILL = 0x29FFFFFF

        private val WORKER: ExecutorService = Executors.newSingleThreadExecutor { task ->
            Thread(task, "DeskClock-frame-show").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
        }
    }
}
