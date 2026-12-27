package pl.msoltysiak.deskclock

import android.annotation.TargetApi
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max

/** Zdjęcie w folderze ramki (oryginał, aplikacja nie robi kopii). */
data class FramePhoto(val id: String, val name: String, val modified: Long, val uri: Uri)

/** Wynik odczytu folderu ramki. */
class FrameFolder(val state: State, val photos: List<FramePhoto> = emptyList()) {
    enum class State { OK, NO_FOLDER, NO_ACCESS }
}

/**
 * Folder ze zdjęciami wybrany w systemowym oknie Androida (Storage Access Framework).
 * Aplikacja widzi tylko ten jeden folder, więc nie potrzebuje uprawnienia do zdjęć ani na
 * Androidzie 6, ani na 13+. Zdjęcia są tylko odczytywane; nic nie łączy się z siecią.
 */
object PhotoFrame {
    const val MAX_PHOTOS = 300
    const val ORDER_NAME = "name"
    const val ORDER_DATE = "date"
    const val ORDER_RANDOM = "random"

    /** Pamięć tabletu i karta SD. Dyski w chmurze mają innych dostawców i są odrzucane. */
    private const val LOCAL_AUTHORITY = "com.android.externalstorage.documents"
    private const val MAX_SOURCE_BYTES = 60L * 1024 * 1024
    private const val MAX_SIDE = 4096

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= 21

    @TargetApi(21)
    fun pickIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        // Android 6 domyślnie ukrywa w tym oknie pamięć wewnętrzną; ten znacznik ją pokazuje.
        .putExtra("android.content.extra.SHOW_ADVANCED", true)

    /** Zapamiętuje folder i trwały dostęp do odczytu. false = folder spoza tabletu albo brak dostępu. */
    @TargetApi(21)
    fun acceptFolder(context: Context, prefs: Prefs, uri: Uri): Boolean {
        if (uri.authority != LOCAL_AUTHORITY) return false
        val resolver = context.contentResolver
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Diag.log("Ramka – brak trwałego dostępu do folderu: ${e.message}")
            return false
        }
        prefs.setFrameFolder(uri.toString())
        // Dostęp do poprzednio wybranego folderu nie jest już potrzebny.
        resolver.persistedUriPermissions.filter { it.uri != uri && it.uri.authority == LOCAL_AUTHORITY }.forEach {
            try {
                resolver.releasePersistableUriPermission(it.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
            }
        }
        return true
    }

    /** Krótka nazwa folderu do ustawień, np. „DCIM/Camera”. */
    fun folderLabel(folder: String): String = try {
        val id = DocumentsContract.getTreeDocumentId(Uri.parse(folder))
        id.substringAfter(':').ifBlank { id }
    } catch (_: Exception) {
        folder
    }

    /** Zdjęcia leżące bezpośrednio w folderze, bez podfolderów. Wywoływać poza wątkiem UI. */
    fun read(context: Context, folder: String): FrameFolder {
        if (!isSupported() || folder.isBlank()) return FrameFolder(FrameFolder.State.NO_FOLDER)
        return try {
            val tree = Uri.parse(folder)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            val photos = ArrayList<FramePhoto>()
            val cursor = context.contentResolver.query(children, columns, null, null, null)
                ?: return FrameFolder(FrameFolder.State.NO_ACCESS)
            cursor.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1).orEmpty()
                    if (name.startsWith(".") || !isPhoto(c.getString(2).orEmpty())) continue
                    photos += FramePhoto(id, name, c.getLong(3), DocumentsContract.buildDocumentUriUsingTree(tree, id))
                }
            }
            FrameFolder(FrameFolder.State.OK, photos)
        } catch (e: Exception) {
            // SecurityException = cofnięty dostęp; IllegalArgumentException = folder usunięty lub karta wyjęta.
            Diag.log("Ramka – folder niedostępny: ${e.javaClass.simpleName}")
            FrameFolder(FrameFolder.State.NO_ACCESS)
        }
    }

    /** Formaty, które dana wersja Androida umie odczytać. */
    private fun isPhoto(mime: String): Boolean = when (mime.lowercase(Locale.ROOT)) {
        "image/jpeg", "image/jpg", "image/png", "image/webp", "image/bmp", "image/x-ms-bmp", "image/gif" -> true
        "image/heic", "image/heif" -> Build.VERSION.SDK_INT >= 28
        "image/avif" -> Build.VERSION.SDK_INT >= 31
        else -> false
    }

    /** Kolejność wyświetlania, najwyżej [MAX_PHOTOS] zdjęć. */
    fun ordered(photos: List<FramePhoto>, order: String): List<FramePhoto> = when (order) {
        ORDER_RANDOM -> photos.shuffled()
        ORDER_DATE -> photos.sortedWith(compareBy({ it.modified }, { it.name.lowercase(Locale.ROOT) }))
        else -> photos.sortedWith(compareBy({ it.name.lowercase(Locale.ROOT) }, { it.id }))
    }.take(MAX_PHOTOS)

    /** Zdjęcie obrócone według EXIF i pomniejszone do ekranu; null, gdy nie da się go odczytać. */
    fun decode(context: Context, photo: FramePhoto, targetW: Int, targetH: Int): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 28) ModernDecoder.decode(context, photo.uri, targetW, targetH)
        else decodeLegacy(context, photo.uri, targetW, targetH)
    } catch (e: Throwable) {
        // Throwable: na starym tablecie duże zdjęcie może też zgłosić OutOfMemoryError.
        Diag.log("Ramka – pominięto zdjęcie: ${e.javaClass.simpleName}")
        null
    }

    /** Próbkowanie: obraz nadal pokrywa ekran, ale nie jest dużo większy (oszczędność pamięci). */
    fun sampleSize(w: Int, h: Int, targetW: Int, targetH: Int): Int {
        require(targetW > 0 && targetH > 0)
        var sample = 1
        while (w / (sample * 2) >= targetW && h / (sample * 2) >= targetH) sample *= 2
        while (max(w, h) / sample > MAX_SIDE ||
            (w / sample).toLong() * (h / sample) > 4L * targetW * targetH) sample *= 2
        return sample
    }

    /** Macierz dla ośmiu wartości EXIF Orientation, razem z odbiciami lustrzanymi. */
    fun orientationMatrix(orientation: Int): Matrix? {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.setRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.setRotate(-90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.setRotate(-90f)
            else -> return null
        }
        return m
    }

    /** Android do 8.1: ExifInterface wymaga pliku, więc zdjęcie na chwilę trafia do pamięci podręcznej. */
    private fun decodeLegacy(context: Context, uri: Uri, targetW: Int, targetH: Int): Bitmap? {
        // Osobny plik dla każdego wątku: tło i sekcja Ramka mogą dekodować jednocześnie.
        val tmp = File(context.cacheDir, "frame-${Thread.currentThread().id}.tmp")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { source ->
                FileOutputStream(tmp).use { out ->
                    val buffer = ByteArray(16 * 1024)
                    var copied = 0L
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        copied += n
                        if (copied > MAX_SOURCE_BYTES) throw IOException("Plik jest zbyt duży")
                        out.write(buffer, 0, n)
                    }
                }
            }
            val orientation = try {
                ExifInterface(tmp.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val sideways = orientation in ExifInterface.ORIENTATION_TRANSPOSE..ExifInterface.ORIENTATION_ROTATE_270
            val options = BitmapFactory.Options().apply {
                inSampleSize = if (sideways) sampleSize(bounds.outHeight, bounds.outWidth, targetW, targetH)
                else sampleSize(bounds.outWidth, bounds.outHeight, targetW, targetH)
            }
            val source = BitmapFactory.decodeFile(tmp.absolutePath, options) ?: return null
            val matrix = orientationMatrix(orientation) ?: return source
            val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            if (rotated != source) source.recycle()
            return rotated
        } finally {
            tmp.delete()
        }
    }

    /** Osobna klasa, żeby starsze Androidy nie ładowały nieznanego im ImageDecoder. */
    @TargetApi(28)
    private object ModernDecoder {
        /** ImageDecoder sam stosuje obrót i odbicie z EXIF, także dla HEIC. */
        fun decode(context: Context, uri: Uri, targetW: Int, targetH: Int): Bitmap =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(sampleSize(info.size.width, info.size.height, targetW, targetH))
            }
    }
}

/**
 * Pokaz zdjęć: wybiera kolejne zdjęcie, dekoduje je w tle i oddaje w wątku UI.
 * Folder jest czytany przy każdej zmianie, więc dodane i usunięte zdjęcia uwzględniają się same.
 * Metody publiczne wywoływać w wątku UI.
 */
class PhotoSlideshow(
    context: Context,
    private val process: (Bitmap) -> Bitmap?,
    private val onResult: (Bitmap?, FrameFolder.State) -> Unit
) {
    private val app = context.applicationContext
    private val prefs = Prefs(app)
    private val handler = Handler(Looper.getMainLooper())
    private val advance = Runnable { load(next = true) }

    private var folder = ""
    private var order = PhotoFrame.ORDER_NAME
    private var intervalMs = 0L
    private var key = ""
    private var targetW = 0
    private var targetH = 0
    private var hasPhoto = false
    private var nextAt = 0L

    /** Zmienia się przy starcie i zatrzymaniu; wynik ze starszego zlecenia jest odrzucany. */
    @Volatile private var generation = 0

    /** Kolejka trybu losowego; używana wyłącznie w wątku [WORKER]. */
    private val randomQueue = ArrayList<String>()

    /** Uruchamia lub wznawia pokaz. Bez zmiany ustawień zostaje bieżące zdjęcie i jego czas. */
    fun start(folder: String, order: String, intervalMinutes: Int, look: String, width: Int, height: Int) {
        val newKey = "$folder|$order|$look"
        val same = newKey == key
        val newInterval = intervalMinutes * 60_000L
        targetW = width
        targetH = height
        this.folder = folder
        this.order = order
        if (same && hasPhoto) {
            if (newInterval != intervalMs) nextAt = SystemClock.elapsedRealtime() + newInterval
            intervalMs = newInterval
            handler.removeCallbacks(advance)
            handler.postDelayed(advance, max(0L, nextAt - SystemClock.elapsedRealtime()))
            return
        }
        key = newKey
        intervalMs = newInterval
        load(next = false)
    }

    /** Wstrzymuje zmiany (ekran niewidoczny); bieżące zdjęcie zostaje. */
    fun pause() {
        generation++
        handler.removeCallbacks(advance)
    }

    fun stop() {
        pause()
        key = ""
        hasPhoto = false
    }

    private fun load(next: Boolean) {
        handler.removeCallbacks(advance)
        val gen = ++generation
        val folder = folder
        val order = order
        val w = targetW
        val h = targetH
        WORKER.execute {
            if (gen != generation) return@execute
            val content = PhotoFrame.read(app, folder)
            val bitmap = if (content.photos.isEmpty()) null else pick(content.photos, order, next, w, h, gen)
            handler.post {
                if (gen != generation) return@post
                hasPhoto = bitmap != null
                val delay = if (bitmap != null) intervalMs else RETRY_MS
                nextAt = SystemClock.elapsedRealtime() + delay
                handler.postDelayed(advance, delay)
                onResult(bitmap, content.state)
            }
        }
    }

    /** Pierwsze zdjęcie, które da się odczytać; uszkodzone pliki są pomijane. */
    private fun pick(all: List<FramePhoto>, order: String, next: Boolean, w: Int, h: Int, gen: Int): Bitmap? {
        val current = prefs.frameCurrent
        val random = order == PhotoFrame.ORDER_RANDOM
        val candidates: List<FramePhoto>
        if (random) {
            val byId = all.associateBy { it.id }
            randomQueue.retainAll(byId.keys)
            if (randomQueue.isEmpty()) {
                randomQueue += PhotoFrame.ordered(all, order).map { it.id }
                // Nowe tasowanie nie zaczyna się od zdjęcia, które właśnie widać.
                if (randomQueue.size > 1 && randomQueue[0] == current) randomQueue.add(randomQueue.removeAt(0))
            }
            val shown = if (next) null else byId[current]
            candidates = listOfNotNull(shown) + randomQueue.mapNotNull { byId[it] }
        } else {
            val list = PhotoFrame.ordered(all, order)
            val index = list.indexOfFirst { it.id == current }
            val start = when {
                index >= 0 -> if (next) index + 1 else index
                // Bieżące zdjęcie usunięto: przejdź do miejsca, w którym było.
                else -> prefs.frameIndex.coerceAtLeast(0)
            } % list.size
            candidates = list.drop(start) + list.take(start)
        }
        for (photo in candidates.take(MAX_ATTEMPTS)) {
            if (gen != generation) return null
            randomQueue.remove(photo.id)
            val bitmap = PhotoFrame.decode(app, photo, w, h)?.let(process) ?: continue
            val index = if (random) 0 else PhotoFrame.ordered(all, order).indexOfFirst { it.id == photo.id }
            prefs.rememberFrame(photo.id, index)
            return bitmap
        }
        return null
    }

    companion object {
        /** Gdy folder jest pusty lub niedostępny (np. karta SD jeszcze się nie zgłosiła). */
        private const val RETRY_MS = 60_000L
        private const val MAX_ATTEMPTS = 10
        private val WORKER: ExecutorService = Executors.newSingleThreadExecutor { task ->
            Thread(task, "DeskClock-frame").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
        }
    }
}
