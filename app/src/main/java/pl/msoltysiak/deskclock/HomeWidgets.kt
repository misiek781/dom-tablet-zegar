@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.annotation.TargetApi
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.SizeF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.Collator
import kotlin.math.ceil
import kotlin.math.max

/**
 * Widżet na planszy sekcji Dom: id z AppWidgetHost, rozmiar w komórkach siatki i nazwa zapamiętana
 * przy dodawaniu (pokazywana, gdy aplikacji widżetu już nie ma).
 */
data class HomeWidgetSlot(val id: Int, val cols: Int, val rows: Int, val label: String = "")

/** Komórka siatki (lewy górny róg kafelka). */
data class HomeWidgetCell(val col: Int, val row: Int)

/**
 * Siatka sekcji Dom: 3 kolumny × 2 wiersze. Kafelki układają się w kolejności listy, każdy
 * w pierwszym wolnym miejscu (wierszami, od lewej). Czysta logika bez Androida – łatwa do testów.
 */
object HomeWidgetGrid {
    const val COLS = 3
    const val ROWS = 2
    /** Rozmiary dostępne przy zmianie rozmiaru, w tej kolejności. */
    val SIZES = listOf(1 to 1, 2 to 1, 2 to 2, 3 to 1, 3 to 2)

    /** Położenie każdego kafelka albo null, gdy nie wszystkie się mieszczą. */
    fun place(list: List<HomeWidgetSlot>): List<HomeWidgetCell>? {
        val used = Array(ROWS) { BooleanArray(COLS) }
        val out = ArrayList<HomeWidgetCell>()
        for (slot in list) {
            val cell = firstFree(used, slot.cols, slot.rows) ?: return null
            for (r in cell.row until cell.row + slot.rows) for (c in cell.col until cell.col + slot.cols) used[r][c] = true
            out += cell
        }
        return out
    }

    /** Wolne komórki 1×1 po ułożeniu kafelków (wierszami). */
    fun freeCells(list: List<HomeWidgetSlot>): List<HomeWidgetCell> {
        val cells = place(list) ?: return emptyList()
        val used = Array(ROWS) { BooleanArray(COLS) }
        list.forEachIndexed { i, slot ->
            val cell = cells[i]
            for (r in cell.row until cell.row + slot.rows) for (c in cell.col until cell.col + slot.cols) used[r][c] = true
        }
        val out = ArrayList<HomeWidgetCell>()
        for (r in 0 until ROWS) for (c in 0 until COLS) if (!used[r][c]) out += HomeWidgetCell(c, r)
        return out
    }

    private fun firstFree(used: Array<BooleanArray>, cols: Int, rows: Int): HomeWidgetCell? {
        for (r in 0..ROWS - rows) for (c in 0..COLS - cols) {
            var free = true
            for (rr in r until r + rows) for (cc in c until c + cols) if (used[rr][cc]) free = false
            if (free) return HomeWidgetCell(c, r)
        }
        return null
    }

    /** Następny rozmiar z [SIZES], przy którym wszystko się mieści; ten sam, gdy innego nie ma. */
    fun nextSize(list: List<HomeWidgetSlot>, index: Int): Pair<Int, Int> {
        val slot = list[index]
        val current = SIZES.indexOf(slot.cols to slot.rows)
        for (step in 1..SIZES.size) {
            val size = SIZES[(current + step + SIZES.size) % SIZES.size]
            val changed = list.toMutableList().apply { this[index] = slot.copy(cols = size.first, rows = size.second) }
            if (place(changed) != null) return size
        }
        return slot.cols to slot.rows
    }

    /** Rozmiar dla nowego kafelka: żądany albo największy mniejszy, który się zmieści; null = brak miejsca. */
    fun fitNew(list: List<HomeWidgetSlot>, cols: Int, rows: Int): Pair<Int, Int>? {
        val wanted = cols.coerceIn(1, COLS) to rows.coerceIn(1, ROWS)
        val candidates = listOf(wanted) + SIZES.filter { it.first <= wanted.first && it.second <= wanted.second }
            .sortedByDescending { it.first * it.second }
        return candidates.firstOrNull { place(list + HomeWidgetSlot(-1, it.first, it.second)) != null }
    }

    /** Zamiana miejscami z sąsiadem; null, gdy po zamianie coś by się nie zmieściło. */
    fun move(list: List<HomeWidgetSlot>, index: Int, direction: Int): List<HomeWidgetSlot>? {
        val target = index + direction
        if (index !in list.indices || target !in list.indices) return null
        val out = list.toMutableList()
        out[index] = list[target]
        out[target] = list[index]
        return if (place(out) != null) out else null
    }

    fun toJson(list: List<HomeWidgetSlot>): String = JSONArray().apply {
        for (slot in list) put(JSONObject().put("id", slot.id).put("cols", slot.cols).put("rows", slot.rows).put("label", slot.label))
    }.toString()

    /**
     * Odczyt układu. Nieznane rozmiary stają się 1×1, powtórzone id są pomijane, a kafelek, który
     * się nie mieści, zmniejsza się do 1×1 albo – gdy i to nie pomaga – trafia do [overflow].
     */
    fun fromJson(json: String, overflow: MutableList<Int>? = null): List<HomeWidgetSlot> {
        if (json.isBlank()) return emptyList()
        val array = try { JSONArray(json) } catch (_: Exception) { return emptyList() }
        val out = ArrayList<HomeWidgetSlot>()
        val seen = HashSet<Int>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.optInt("id", -1)
            if (id < 0 || !seen.add(id)) continue
            var size = o.optInt("cols", 1) to o.optInt("rows", 1)
            if (size !in SIZES) size = 1 to 1
            var slot = HomeWidgetSlot(id, size.first, size.second, o.optString("label", ""))
            if (place(out + slot) == null) slot = slot.copy(cols = 1, rows = 1)
            if (place(out + slot) == null) { overflow?.add(id); continue }
            out += slot
        }
        return out
    }

    fun load(prefs: Prefs, overflow: MutableList<Int>? = null) = fromJson(prefs.domWidgetsJson, overflow)

    fun save(prefs: Prefs, list: List<HomeWidgetSlot>) = prefs.setDomWidgetsJson(toJson(list))
}

/**
 * Hostowanie widżetów innych aplikacji przez oficjalne AppWidgetHost. Zgoda na dodanie widżetu idzie
 * przez systemowe okno ACTION_APPWIDGET_BIND (aplikacja nie ma i nie może mieć uprawnienia
 * BIND_APPWIDGET), potem – jeśli widżet go ma – przez ekran konfiguracji widżetu.
 * Wyniki obu okien trafiają do [onActivityResult] aktywności.
 */
class HomeWidgetsController(private val activity: Activity) {
    private val app = activity.applicationContext
    val manager: AppWidgetManager? = try { AppWidgetManager.getInstance(app) } catch (_: Exception) { null }
    private val host = AppWidgetHost(app, HOST_ID)
    private var listening = false

    private var pendingId = -1
    private var pendingCols = 1
    private var pendingRows = 1

    /** Widżet dodany i skonfigurowany: id, kolumny, wiersze. */
    var onAdded: (Int, Int, Int) -> Unit = { _, _, _ -> }

    fun startListening() {
        if (listening) return
        try {
            host.startListening()
            listening = true
        } catch (e: Exception) {
            Diag.log("Dom: startListening: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    fun stopListening() {
        if (!listening) return
        listening = false
        try { host.stopListening() } catch (e: Exception) { Diag.log("Dom: stopListening: ${e.message}") }
    }

    /** Opis widżetu albo null, gdy jego aplikacji już nie ma (albo id jest nieznane). */
    fun info(id: Int): AppWidgetProviderInfo? = try { manager?.getAppWidgetInfo(id) } catch (_: Exception) { null }

    fun createView(context: Context, id: Int, info: AppWidgetProviderInfo): AppWidgetHostView? = try {
        host.createView(context, id, info)
    } catch (e: Exception) {
        Diag.log("Dom: createView: ${e.javaClass.simpleName}: ${e.message}")
        null
    }

    fun delete(id: Int) {
        try { host.deleteAppWidgetId(id) } catch (e: Exception) { Diag.log("Dom: deleteAppWidgetId: ${e.message}") }
    }

    /** Rozmiar kafelka w dp, tak jak podaje go ekran startowy. */
    fun updateSize(id: Int, widthDp: Int, heightDp: Int) {
        val m = manager ?: return
        try {
            val options = Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, widthDp)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, widthDp)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, heightDp)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, heightDp)
            }
            if (Build.VERSION.SDK_INT >= 31) Sizes31.put(options, widthDp, heightDp)
            m.updateAppWidgetOptions(id, options)
        } catch (e: Exception) {
            Diag.log("Dom: updateAppWidgetOptions: ${e.message}")
        }
    }

    @TargetApi(31)
    private object Sizes31 {
        fun put(options: Bundle, w: Int, h: Int) {
            options.putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(w.toFloat(), h.toFloat())))
        }
    }

    /** Widżety do wyboru: tylko te, które można postawić na ekranie startowym. */
    fun providers(): List<AppWidgetProviderInfo> {
        val m = manager ?: return emptyList()
        return try {
            m.installedProviders.filter { info ->
                info.provider.packageName != app.packageName &&
                    info.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0
            }
        } catch (e: Exception) {
            Diag.log("Dom: getInstalledProviders: ${e.message}")
            emptyList()
        }
    }

    /** Usuwa id przydzielone wcześniej, ale nieużywane w układzie (np. po przerwanym dodawaniu). Android 8+. */
    fun cleanup(used: Collection<Int>) {
        if (Build.VERSION.SDK_INT < 26) return
        try {
            for (id in Ids26.all(host)) if (id !in used && id != pendingId) delete(id)
        } catch (e: Exception) {
            Diag.log("Dom: porządki: ${e.message}")
        }
    }

    @TargetApi(26)
    private object Ids26 {
        fun all(host: AppWidgetHost): IntArray = host.appWidgetIds
    }

    /** Krok 1: przydziela id i prosi o zgodę na powiązanie widżetu. */
    fun add(info: AppWidgetProviderInfo, cols: Int, rows: Int) {
        val m = manager
        if (m == null) {
            toast(R.string.dom_not_supported)
            return
        }
        cancel()
        val id = try { host.allocateAppWidgetId() } catch (e: Exception) {
            Diag.log("Dom: allocateAppWidgetId: ${e.message}")
            toast(R.string.dom_add_failed)
            return
        }
        pendingId = id
        pendingCols = cols
        pendingRows = rows
        val allowed = try {
            if (Build.VERSION.SDK_INT >= 21) m.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)
            else m.bindAppWidgetIdIfAllowed(id, info.provider)
        } catch (e: Exception) {
            Diag.log("Dom: bindAppWidgetIdIfAllowed: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
        if (allowed) configure(id, info) else requestBind(id, info)
    }

    private fun requestBind(id: Int, info: AppWidgetProviderInfo) {
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
        if (Build.VERSION.SDK_INT >= 21) intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
        try {
            activity.startActivityForResult(intent, REQ_BIND)
        } catch (e: Exception) {
            Diag.log("Dom: okno zgody: ${e.javaClass.simpleName}: ${e.message}")
            cancel()
            toast(R.string.dom_add_failed)
        }
    }

    /** Krok 2: ekran konfiguracji widżetu (jeśli go ma). */
    private fun configure(id: Int, info: AppWidgetProviderInfo) {
        val optional = Build.VERSION.SDK_INT >= 31 &&
            info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (info.configure == null || optional) {
            finish()
            return
        }
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                host.startAppWidgetConfigureActivityForResult(activity, id, 0, REQ_CONFIGURE, null)
                return
            } catch (e: Exception) {
                Diag.log("Dom: konfiguracja przez host: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        try {
            activity.startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                .setComponent(info.configure)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id), REQ_CONFIGURE)
        } catch (e: Exception) {
            Diag.log("Dom: konfiguracja: ${e.javaClass.simpleName}: ${e.message}")
            cancel()
            toast(R.string.dom_configure_failed)
        }
    }

    /** true = wynik dotyczył dodawania widżetu. */
    fun onActivityResult(requestCode: Int, resultCode: Int): Boolean {
        if (requestCode != REQ_BIND && requestCode != REQ_CONFIGURE) return false
        val id = pendingId
        if (id < 0) return true
        if (resultCode != Activity.RESULT_OK) {
            Diag.log("Dom: dodawanie anulowane (krok ${if (requestCode == REQ_BIND) "zgoda" else "konfiguracja"})")
            cancel()
            return true
        }
        if (requestCode == REQ_BIND) {
            val info = info(id)
            if (info == null) {
                cancel()
                toast(R.string.dom_add_failed)
            } else {
                configure(id, info)
            }
        } else {
            finish()
        }
        return true
    }

    private fun finish() {
        val id = pendingId
        pendingId = -1
        if (id < 0) return
        Diag.log("Dom: dodano widżet $id (${pendingCols}×$pendingRows)")
        onAdded(id, pendingCols, pendingRows)
    }

    /** Przerwane dodawanie: zwalnia przydzielone id. */
    private fun cancel() {
        val id = pendingId
        pendingId = -1
        if (id >= 0) delete(id)
    }

    fun save(out: Bundle) {
        if (pendingId >= 0) out.putIntArray(STATE, intArrayOf(pendingId, pendingCols, pendingRows))
    }

    fun restore(state: Bundle?) {
        val saved = state?.getIntArray(STATE) ?: return
        if (saved.size == 3) {
            pendingId = saved[0]
            pendingCols = saved[1]
            pendingRows = saved[2]
        }
    }

    private fun toast(text: Int) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    companion object {
        private const val HOST_ID = 0x0D0E
        const val REQ_BIND = 7101
        const val REQ_CONFIGURE = 7102
        private const val STATE = "dom_pending_widget"

        fun label(context: Context, info: AppWidgetProviderInfo): String {
            val label: String? = try {
                if (Build.VERSION.SDK_INT >= 21) info.loadLabel(context.packageManager) else info.label
            } catch (_: Exception) {
                null
            }
            return if (label.isNullOrBlank()) info.provider.className.substringAfterLast('.') else label
        }

        fun preview(context: Context, info: AppWidgetProviderInfo): Drawable? = try {
            if (Build.VERSION.SDK_INT >= 21) info.loadPreviewImage(context, 0)
            else if (info.previewImage != 0) context.packageManager.getDrawable(info.provider.packageName, info.previewImage, null)
            else null
        } catch (_: Throwable) {
            null
        }

        fun icon(context: Context, info: AppWidgetProviderInfo): Drawable? {
            val own: Drawable? = try {
                if (Build.VERSION.SDK_INT >= 21) info.loadIcon(context, 0) else null
            } catch (_: Throwable) {
                null
            }
            return own ?: Shortcuts.icon(context, info.provider.packageName)
        }
    }
}

/**
 * Własna lista widżetów (systemowej nie ma): pogrupowana po aplikacjach, z ikoną aplikacji,
 * nazwą i podglądem widżetu, jeśli aplikacja go podaje.
 */
object HomeWidgetPicker {
    private class Row(val appLabel: String, val appIcon: Drawable?, val info: AppWidgetProviderInfo?)

    /** [cellW] i [cellH] = rozmiar komórki w pikselach, do podpowiedzi rozmiaru kafelka. */
    fun show(activity: Activity, providers: List<AppWidgetProviderInfo>, cellW: Int, cellH: Int,
             onPick: (AppWidgetProviderInfo, Int, Int) -> Unit) {
        if (providers.isEmpty()) {
            Toast.makeText(activity, R.string.dom_no_widgets, Toast.LENGTH_LONG).show()
            return
        }
        val collator = Collator.getInstance()
        val groups = providers.groupBy { it.provider.packageName }
            .map { (pkg, list) -> Triple(Shortcuts.label(activity, pkg) ?: pkg, pkg, list) }
            .sortedWith { a, b -> collator.compare(a.first, b.first) }
        val rows = ArrayList<Row>()
        for ((label, pkg, list) in groups) {
            rows += Row(label, Shortcuts.icon(activity, pkg), null)
            list.sortedWith { a, b -> collator.compare(HomeWidgetsController.label(activity, a), HomeWidgetsController.label(activity, b)) }
                .forEach { rows += Row(label, null, it) }
        }
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        fun span(info: AppWidgetProviderInfo): Pair<Int, Int> {
            val cols = ceil(info.minWidth / max(1f, cellW.toFloat())).toInt().coerceIn(1, HomeWidgetGrid.COLS)
            val rowsNeeded = ceil(info.minHeight / max(1f, cellH.toFloat())).toInt().coerceIn(1, HomeWidgetGrid.ROWS)
            return cols to rowsNeeded
        }

        val list = ListView(activity)
        var dialog: AlertDialog? = null
        list.adapter = object : BaseAdapter() {
            override fun getCount() = rows.size
            override fun getItem(position: Int): Any = rows[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getViewTypeCount() = 2
            override fun getItemViewType(position: Int) = if (rows[position].info == null) 0 else 1
            override fun isEnabled(position: Int) = rows[position].info != null
            override fun areAllItemsEnabled() = false

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = rows[position]
                val info = row.info
                val view = (convertView as? LinearLayout) ?: LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    if (info == null) {
                        setPadding(dp(16), dp(14), dp(16), dp(6))
                        addView(ImageView(activity), LinearLayout.LayoutParams(dp(32), dp(32)))
                        addView(TextView(activity).apply { setTypeface(typeface, Typeface.BOLD); textSize = 17f },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(12) })
                    } else {
                        setPadding(dp(24), dp(8), dp(16), dp(8))
                        minimumHeight = dp(64)
                        addView(ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER },
                            LinearLayout.LayoutParams(dp(112), dp(72)))
                        addView(LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(TextView(activity).apply { textSize = 16f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                            addView(TextView(activity).apply { textSize = 13f; alpha = 0.7f })
                        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(16) })
                    }
                }
                if (info == null) {
                    (view.getChildAt(0) as ImageView).setImageDrawable(row.appIcon)
                    (view.getChildAt(1) as TextView).text = row.appLabel
                } else {
                    val preview = HomeWidgetsController.preview(activity, info) ?: HomeWidgetsController.icon(activity, info)
                    (view.getChildAt(0) as ImageView).setImageDrawable(preview)
                    val texts = view.getChildAt(1) as LinearLayout
                    val label = HomeWidgetsController.label(activity, info)
                    (texts.getChildAt(0) as TextView).text = label
                    val (c, r) = span(info)
                    (texts.getChildAt(1) as TextView).text = activity.getString(R.string.dom_widget_size, c, r)
                    view.contentDescription = "${row.appLabel}: $label"
                }
                return view
            }
        }
        list.setOnItemClickListener { _, _, position, _ ->
            val info = rows[position].info ?: return@setOnItemClickListener
            dialog?.dismiss()
            val (c, r) = span(info)
            onPick(info, c, r)
        }
        val created = AlertDialog.Builder(activity)
            .setTitle(R.string.dom_add_widget)
            .setView(list)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog = created
        created.show()
    }
}
