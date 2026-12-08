@file:Suppress("DEPRECATION")

package pl.msoltysiak.deskclock

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.ConnectivityManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pełnoekranowy edytor WYSIWYG uruchamiany z Ustawień albo long-pressem pola. */
class LayoutEditorActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private lateinit var bg: BackgroundView
    private lateinit var editor: LayoutEditorView
    private lateinit var panel: LinearLayout
    private lateinit var menuButton: Button
    private lateinit var selectedLabel: TextView
    private lateinit var visibilityButton: Button
    private lateinit var elementsBox: LinearLayout
    private lateinit var horizontalAlignButtons: List<Button>
    private lateinit var verticalAlignButtons: List<Button>
    private val undo = ArrayDeque<String>()
    private val handler = Handler(Looper.getMainLooper())
    private var weather: WeatherData? = null
    private var panelOpen = true
    private var panelDragRawX = 0f
    private var panelDragRawY = 0f
    private var panelDragStartX = 0f
    private var panelDragStartY = 0f

    companion object {
        const val EXTRA_SELECTED_ELEMENT = "selected_element"
        private const val REQ_EXPORT_LAYOUT = 81
        private const val REQ_IMPORT_LAYOUT = 82
    }

    private val tick = object : Runnable {
        override fun run() {
            fillLiveData()
            handler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        requestedOrientation = when (prefs.landscapeMode) {
            "normal" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            "reverse" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        setupWindow()
        weather = WeatherData.fromJson(prefs.weatherJson)

        root = FrameLayout(this)
        bg = BackgroundView(this)
        editor = LayoutEditorView(this).apply {
            layout = prefs.loadLayout().deepCopy()
            selectedId = intent.getStringExtra(EXTRA_SELECTED_ELEMENT)
                ?.takeIf { it in LayoutElementId.ALL } ?: LayoutElementId.CLOCK
            onSelectionChanged = { updateSelectedLabel() }
            onEditStart = { pushUndo() }
            configureFace(this)
        }
        bg.configure(prefs, weather)
        root.addView(bg, FrameLayout.LayoutParams(-1, -1))
        root.addView(editor, FrameLayout.LayoutParams(-1, -1))
        buildPanel()
        setContentView(root)
        setupInsets()
        fillLiveData()
        loadCalendar()
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    override fun onBackPressed() { finish() }

    private fun setupWindow() {
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
    }

    private fun hideSystemUi() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_FULLSCREEN
        }
    }

    private fun setupInsets() {
        if (Build.VERSION.SDK_INT >= 28) {
            root.setOnApplyWindowInsetsListener { _, insets ->
                val cut = insets.displayCutout
                if (cut != null) editor.safe.set(cut.safeInsetLeft, cut.safeInsetTop, cut.safeInsetRight, cut.safeInsetBottom)
                else editor.safe.set(0, 0, 0, 0)
                editor.invalidate()
                insets
            }
        }
    }

    private fun configureFace(face: ClockFaceView) {
        val density = resources.displayMetrics.density
        face.globalFontKey = prefs.globalFont
        face.forecastDays = prefs.forecastDays
        face.showWifiName = prefs.showWifi
        face.textColor = prefs.textColor
        face.outlinePx = prefs.outlineWidth * density
        face.outlineColor = prefs.outlineColor
        face.tempColors = prefs.tempColors
        face.iconOpacity = prefs.iconOpacity
        face.iconDim = prefs.iconDim
        face.iconSet = prefs.iconSet
        face.edgePercent = prefs.edgePercent
        face.avoidCamera = prefs.avoidCamera
        face.calendarFontPercent = prefs.calendarFontPercent
        face.warningFontPercent = prefs.warningFontPercent
        face.showHiddenRadioInEditor = true
        face.showNowPlayingPlaceholder = true
        face.shiftX = 0f
        face.shiftY = 0f
    }

    private fun buildPanel() {
        val d = resources.displayMetrics.density
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
            setBackgroundColor(0xE6182233.toInt())
        }
        val width = (310 * d).toInt().coerceAtMost((resources.displayMetrics.widthPixels * 0.42f).toInt())
        val panelHeight = min(
            (resources.displayMetrics.heightPixels * 0.92f).toInt(),
            resources.displayMetrics.heightPixels - (16 * d).toInt()
        ).coerceAtLeast(1)
        val panelLp = FrameLayout.LayoutParams(width, panelHeight, Gravity.END or Gravity.TOP)
        root.addView(panel, panelLp)

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = TextView(this).apply {
            text = getString(R.string.layout_editor_title)
            textSize = 18f; setTextColor(Color.WHITE)
            setPadding(0, 0, (6 * d).toInt(), 0)
            setOnTouchListener { _, event -> dragPanel(event) }
        }
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(button("×") { setPanelOpen(false) }, LinearLayout.LayoutParams((48 * d).toInt(), -2))
        panel.addView(header)

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        selectedLabel = TextView(this).apply { textSize = 14f; setTextColor(0xFF69D8FF.toInt()) }
        body.addView(selectedLabel)
        body.addView(TextView(this).apply {
            text = getString(R.string.layout_editor_hint); textSize = 11f; setTextColor(0xFFD4D9E2.toInt())
            setPadding(0, (3 * d).toInt(), 0, (5 * d).toInt())
        })

        visibilityButton = button("") { toggleSelectedVisibility() }
        body.addView(visibilityButton, LinearLayout.LayoutParams(-1, -2))

        elementsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(elementsBox, LinearLayout.LayoutParams(-1, -2))

        body.addView(sectionLabel(R.string.layout_align_horizontal))
        horizontalAlignButtons = listOf(
            alignmentButton("⇤", R.string.layout_align_left) { setHorizontalAlignment(HorizontalAlignment.LEFT) },
            alignmentButton("≡", R.string.layout_align_center) { setHorizontalAlignment(HorizontalAlignment.CENTER) },
            alignmentButton("⇥", R.string.layout_align_right) { setHorizontalAlignment(HorizontalAlignment.RIGHT) }
        )
        body.addView(threeButtons(horizontalAlignButtons))

        body.addView(sectionLabel(R.string.layout_align_vertical))
        verticalAlignButtons = listOf(
            alignmentButton("↑", R.string.layout_align_top) { setVerticalAlignment(VerticalAlignment.TOP) },
            alignmentButton("↕", R.string.layout_align_middle) { setVerticalAlignment(VerticalAlignment.CENTER) },
            alignmentButton("↓", R.string.layout_align_bottom) { setVerticalAlignment(VerticalAlignment.BOTTOM) }
        )
        body.addView(threeButtons(verticalAlignButtons))

        body.addView(horizontalButtons(
            button(getString(R.string.layout_back)) { changeLayer(front = false) },
            button(getString(R.string.layout_front)) { changeLayer(front = true) }
        ))
        body.addView(horizontalButtons(
            button(getString(R.string.layout_undo)) { undo() },
            button(getString(R.string.layout_reset)) { confirmReset() }
        ))
        body.addView(horizontalButtons(
            button(getString(R.string.layout_history)) { showHistory() },
            button(getString(R.string.layout_import)) { importLayout() }
        ))
        body.addView(horizontalButtons(
            button(getString(R.string.layout_export)) { exportLayout() },
            button(getString(R.string.layout_settings)) {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
        ))
        body.addView(horizontalButtons(
            button(getString(R.string.layout_cancel)) { finish() },
            button(getString(R.string.layout_save)) { saveAndFinish() }
        ))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            scrollBarStyle = View.SCROLLBARS_INSIDE_INSET
            addView(body, FrameLayout.LayoutParams(-1, -2))
        }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        menuButton = button("☰") { setPanelOpen(true) }.apply {
            textSize = 22f
            visibility = View.GONE
            setBackgroundColor(0xDD182233.toInt())
            setTextColor(Color.WHITE)
        }
        val menuLp = FrameLayout.LayoutParams((54 * d).toInt(), (50 * d).toInt(), Gravity.TOP or Gravity.END).apply {
            topMargin = (8 * d).toInt(); rightMargin = (8 * d).toInt()
        }
        root.addView(menuButton, menuLp)
        rebuildElementRows()
        updateSelectedLabel()
        refreshAlignmentButtons()
    }

    private fun horizontalButtons(a: Button, b: Button): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(a, LinearLayout.LayoutParams(0, -2, 1f))
        addView(b, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun threeButtons(buttons: List<Button>): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        buttons.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
    }

    private fun sectionLabel(textRes: Int) = TextView(this).apply {
        setText(textRes)
        textSize = 11f
        setTextColor(0xFFD4D9E2.toInt())
        val d = resources.displayMetrics.density
        setPadding(0, (4 * d).toInt(), 0, 0)
    }

    private fun alignmentButton(symbol: String, descriptionRes: Int, click: () -> Unit) = button(symbol, click).apply {
        textSize = 18f
        contentDescription = getString(descriptionRes)
    }

    private fun button(label: String, click: () -> Unit) = Button(this).apply {
        text = label; textSize = 11f; setOnClickListener { click() }
    }

    private fun setPanelOpen(open: Boolean) {
        panelOpen = open
        panel.visibility = if (open) View.VISIBLE else View.GONE
        menuButton.visibility = if (open) View.GONE else View.VISIBLE
    }

    private fun dragPanel(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                panelDragRawX = event.rawX; panelDragRawY = event.rawY
                panelDragStartX = panel.x; panelDragStartY = panel.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val maxX = max(0f, root.width.toFloat() - panel.width)
                val maxY = max(0f, root.height.toFloat() - panel.height)
                panel.x = (panelDragStartX + event.rawX - panelDragRawX).coerceIn(0f, maxX)
                panel.y = (panelDragStartY + event.rawY - panelDragRawY).coerceIn(0f, maxY)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
        }
        return false
    }

    private fun rebuildElementRows() {
        elementsBox.removeAllViews()
        LayoutElementId.ALL.forEach { id ->
            val item = editor.layout.item(id) ?: return@forEach
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 1, 0, 1)
            }
            val name = TextView(this).apply {
                text = elementName(id); textSize = 13f
                setTextColor(if (id == editor.selectedId) 0xFF69D8FF.toInt() else Color.WHITE)
                setPadding(8, 8, 8, 8)
                setOnClickListener { editor.selectedId = id; editor.invalidate(); rebuildElementRows(); updateSelectedLabel() }
            }
            val visible = CheckBox(this).apply {
                isChecked = item.visible
                contentDescription = elementName(id)
                setOnCheckedChangeListener { _, checked ->
                    if (item.visible == checked) return@setOnCheckedChangeListener
                    pushUndo()
                    item.visible = checked
                    editor.selectedId = id
                    editor.invalidate()
                    rebuildElementRows()
                    updateSelectedLabel()
                }
            }
            row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(visible, LinearLayout.LayoutParams(-2, -2))
            elementsBox.addView(row)
        }
    }

    private fun updateSelectedLabel() {
        if (!::selectedLabel.isInitialized) return
        selectedLabel.text = elementName(editor.selectedId)
        updateVisibilityButton()
        if (::elementsBox.isInitialized) rebuildElementRows()
        refreshAlignmentButtons()
    }

    private fun updateVisibilityButton() {
        if (!::visibilityButton.isInitialized) return
        val visible = editor.layout.item(editor.selectedId)?.visible ?: true
        visibilityButton.setText(if (visible) R.string.layout_hide else R.string.layout_show)
    }

    private fun toggleSelectedVisibility() {
        val item = editor.layout.item(editor.selectedId) ?: return
        pushUndo()
        item.visible = !item.visible
        editor.invalidate()
        rebuildElementRows()
        updateSelectedLabel()
    }

    private fun setHorizontalAlignment(value: String) {
        val item = editor.layout.item(editor.selectedId) ?: return
        if (item.horizontalAlign == value) return
        pushUndo()
        item.horizontalAlign = HorizontalAlignment.validOrDefault(value, item.id)
        editor.invalidate()
        refreshAlignmentButtons()
    }

    private fun setVerticalAlignment(value: String) {
        val item = editor.layout.item(editor.selectedId) ?: return
        if (item.verticalAlign == value) return
        pushUndo()
        item.verticalAlign = VerticalAlignment.validOrDefault(value)
        editor.invalidate()
        refreshAlignmentButtons()
    }

    private fun refreshAlignmentButtons() {
        if (!::horizontalAlignButtons.isInitialized || !::verticalAlignButtons.isInitialized) return
        val item = editor.layout.item(editor.selectedId) ?: return
        updateAlignmentButtons(horizontalAlignButtons, HorizontalAlignment.ALL, item.horizontalAlign)
        updateAlignmentButtons(verticalAlignButtons, VerticalAlignment.ALL, item.verticalAlign)
    }

    private fun updateAlignmentButtons(buttons: List<Button>, values: List<String>, active: String) {
        buttons.forEachIndexed { index, button ->
            val selected = values.getOrNull(index) == active
            button.setBackgroundColor(if (selected) 0xFF2176A5.toInt() else 0xFF35404F.toInt())
            button.setTextColor(if (selected) Color.WHITE else 0xFFD4D9E2.toInt())
        }
    }

    private fun elementName(id: String): String = getString(when (id) {
        LayoutElementId.CLOCK -> R.string.element_clock
        LayoutElementId.DATE -> R.string.element_date
        LayoutElementId.CALENDAR -> R.string.element_calendar
        LayoutElementId.WARNING -> R.string.element_warning
        LayoutElementId.MIN_MAX -> R.string.element_min_max
        LayoutElementId.FORECAST -> R.string.element_forecast
        LayoutElementId.TEMPERATURE -> R.string.element_temperature
        LayoutElementId.STATUS -> R.string.element_status
        LayoutElementId.PRESSURE -> R.string.element_pressure
        LayoutElementId.RADIO -> R.string.element_radio
        LayoutElementId.NOW_PLAYING -> R.string.element_now_playing
        else -> R.string.element_weather_icon
    })

    private fun pushUndo() {
        val json = editor.layout.toJson()
        if (undo.peekLast() != json) undo.addLast(json)
        while (undo.size > 40) undo.removeFirst()
    }

    private fun undo() {
        val json = if (undo.isEmpty()) null else undo.removeLast()
        if (json != null) {
            editor.layout = ClockLayout.fromJson(json)
            if (editor.layout.item(editor.selectedId) == null) editor.selectedId = LayoutElementId.CLOCK
            editor.invalidate(); rebuildElementRows(); updateSelectedLabel()
        }
    }

    private fun changeLayer(front: Boolean) {
        val item = editor.layout.item(editor.selectedId) ?: return
        pushUndo()
        item.z = if (front) (editor.layout.items.maxOfOrNull { it.z } ?: 0) + 1
        else (editor.layout.items.minOfOrNull { it.z } ?: 0) - 1
        editor.layout.normalizeLayers()
        editor.invalidate()
    }

    private fun confirmReset() {
        AlertDialog.Builder(this).setTitle(R.string.layout_reset_title).setMessage(R.string.layout_reset_message)
            .setPositiveButton(R.string.layout_reset) { _, _ ->
                pushUndo(); editor.layout = prefs.defaultLayout(); editor.selectedId = LayoutElementId.CLOCK
                rebuildElementRows(); updateSelectedLabel()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun saveAndFinish() {
        prefs.saveLayoutWithBackup(editor.layout)
        Toast.makeText(this, R.string.layout_saved, Toast.LENGTH_SHORT).show()
        setResult(RESULT_OK)
        finish()
    }

    private fun showHistory() {
        val history = LayoutPersistence.loadHistory(this)
        if (history.isEmpty()) {
            Toast.makeText(this, R.string.layout_history_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val format = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault())
        val labels = history.map { format.format(Date(it.savedAt)) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.layout_history)
            .setItems(labels) { _, which ->
                val backup = history.getOrNull(which) ?: return@setItems
                pushUndo()
                editor.layout = ClockLayout.fromJson(backup.layoutJson)
                if (editor.layout.item(editor.selectedId) == null) editor.selectedId = LayoutElementId.CLOCK
                editor.invalidate()
                rebuildElementRows()
                updateSelectedLabel()
                Toast.makeText(this, R.string.layout_history_restored_preview, Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun exportLayout() {
        val bucket = LayoutBuckets.forContext(this)
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "DeskClock-layout-${LayoutBuckets.displayName(bucket).replace(':', '-')}.json")
        }
        try {
            startActivityForResult(intent, REQ_EXPORT_LAYOUT)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.layout_file_picker_error, Toast.LENGTH_LONG).show()
        }
    }

    private fun importLayout() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
        }
        try {
            startActivityForResult(intent, REQ_IMPORT_LAYOUT)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.layout_file_picker_error, Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT_LAYOUT -> {
                val ok = try {
                    contentResolver.openOutputStream(uri, "w")?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(LayoutPersistence.exportJson(this, editor.layout))
                    } != null
                } catch (e: Exception) {
                    Diag.log("Eksport layoutu: ${e.message}")
                    false
                }
                Toast.makeText(this, if (ok) R.string.layout_exported else R.string.layout_export_failed, Toast.LENGTH_LONG).show()
            }
            REQ_IMPORT_LAYOUT -> {
                try {
                    val text = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: throw IllegalStateException(getString(R.string.layout_import_failed))
                    val imported = LayoutPersistence.importJson(text)
                    val currentBucket = LayoutBuckets.forContext(this)
                    if (imported.bucket != currentBucket) {
                        AlertDialog.Builder(this)
                            .setTitle(R.string.layout_import_wrong_bucket_title)
                            .setMessage(getString(
                                R.string.layout_import_wrong_bucket,
                                LayoutBuckets.displayName(imported.bucket),
                                LayoutBuckets.displayName(currentBucket)
                            ))
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                        return
                    }
                    pushUndo()
                    editor.layout = imported.layout
                    if (editor.layout.item(editor.selectedId) == null) editor.selectedId = LayoutElementId.CLOCK
                    editor.invalidate()
                    rebuildElementRows()
                    updateSelectedLabel()
                    Toast.makeText(this, R.string.layout_imported_preview, Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Diag.log("Import layoutu: ${e.message}")
                    AlertDialog.Builder(this)
                        .setTitle(R.string.layout_import)
                        .setMessage(e.message ?: getString(R.string.layout_import_failed))
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
        }
    }

    private fun fillLiveData() {
        val loc = if (Locale.getDefault().language == "pl") Locale("pl", "PL") else Locale.UK
        val now = Date(TimeSource.now().takeIf { TimeSource.valid() } ?: System.currentTimeMillis())
        val dateFmt = try { SimpleDateFormat(prefs.dateFormat, loc) } catch (_: Exception) { SimpleDateFormat("d MMM yyyy EEEE", loc) }
        val timeFmt = SimpleDateFormat(if (prefs.use24h) "HH:mm" else "h:mm", loc)
        editor.dateText = dateFmt.format(now)
        editor.timeText = timeFmt.format(now)
        editor.ampmText = if (prefs.use24h) "" else SimpleDateFormat("a", loc).format(now)
        editor.ssidText = readNetworkName()
        editor.warningText = getString(R.string.warning_editor_sample)
        editor.warningColor = 0xFFFFD54F.toInt()
        val w = weather
        if (w != null) {
            editor.kind = w.kind; editor.isDay = w.isDay; editor.tempValue = w.temp
            editor.tempText = plainTemp(w.temp)
            editor.minText = "↓ ${shortTemp(w.tMin)}"; editor.maxText = "↑ ${shortTemp(w.tMax)}"
            editor.updateText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(w.fetchedAt))
            editor.pressureText = w.pressure?.let { pressure ->
                val p = pressure.roundToInt(); val delta = (w.pressureDelta3h ?: 0.0).roundToInt()
                if (abs(delta) >= 2) "$p hPa ${if (delta > 0) "↗" else "↘"} (${if (delta > 0) "+$delta" else "-${abs(delta)}"} hPa)" else "$p hPa →"
            } ?: ""
            editor.forecast = buildForecast(w)
        } else {
            editor.kind = WeatherKind.PARTLY; editor.isDay = true; editor.tempValue = null
            editor.tempText = "3"; editor.minText = "↓ 1°"; editor.maxText = "↑ 4°"
            editor.updateText = "--:--"; editor.pressureText = "1022 hPa →"
            val days = resources.getStringArray(R.array.day_short)
            val todayIndex = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1
            editor.forecast = (0 until prefs.forecastDays).map { FcItem(days[(todayIndex + it + 1) % 7], WeatherKind.PARTLY, "2°/0°") }
        }
        editor.invalidate()
    }

    private fun buildForecast(w: WeatherData): List<FcItem> {
        val count = prefs.forecastDays
        if (count <= 0) return emptyList()
        val iso = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val today = iso.format(Date(TimeSource.now()))
        val names = resources.getStringArray(R.array.day_short)
        val cal = Calendar.getInstance()
        return w.nextDays(today, count).mapNotNull { day ->
            try {
                cal.time = iso.parse(day.date) ?: return@mapNotNull null
                FcItem(names[(cal.get(Calendar.DAY_OF_WEEK) - 1).coerceIn(0, 6)], day.kind,
                    shortTemp(day.tMax) + "/" + shortTemp(day.tMin))
            } catch (_: Exception) { null }
        }
    }

    private fun loadCalendar() {
        if (!prefs.calEnabled || !CalendarReader.hasPermission(this)) return
        Thread {
            val value = try { CalendarReader.todayText(applicationContext, prefs, TimeSource.now()) } catch (_: Exception) { "" }
            runOnUiThread { editor.calText = value; editor.invalidate() }
        }.start()
    }

    private fun plainTemp(value: Double): String {
        val r = value.roundToInt(); return if (r < 0) "-${-r}" else "$r"
    }
    private fun shortTemp(value: Double): String {
        val r = value.roundToInt(); return if (r < 0) "-${-r}°" else "$r°"
    }

    private fun readNetworkName(): String {
        if (!prefs.showWifi) return ""
        return try {
            val cm = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val ni = cm.activeNetworkInfo ?: return getString(R.string.no_wifi)
            if (!ni.isConnected) return getString(R.string.no_wifi)
            if (ni.type == ConnectivityManager.TYPE_ETHERNET) return getString(R.string.ethernet)
            if (ni.type != ConnectivityManager.TYPE_WIFI) return ni.typeName ?: ""
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wm.connectionInfo?.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" } ?: getString(R.string.wifi_generic)
        } catch (_: Exception) { getString(R.string.wifi_generic) }
    }
}

/** Interaktywna nakładka: zaznaczanie, przesuwanie, cztery uchwyty i przyciąganie. */
class LayoutEditorView(context: Context) : ClockFaceView(context) {
    var selectedId: String = LayoutElementId.CLOCK
        set(value) { field = value; onSelectionChanged?.invoke(); invalidate() }
    var onSelectionChanged: (() -> Unit)? = null
    var onEditStart: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.3f * density }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xFF69D8FF.toInt() }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 11f * density; setShadowLayer(3f, 0f, 0f, Color.BLACK) }
    private val handleRadius = 7f * density
    private val hitRadius = 22f * density
    private val snapPx = 8f * density
    private var mode = Mode.NONE
    private var startX = 0f
    private var startY = 0f
    private var original: LayoutItem? = null
    private var changed = false

    private enum class Mode { NONE, MOVE, LEFT_TOP, RIGHT_TOP, LEFT_BOTTOM, RIGHT_BOTTOM }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        layout.items.sortedBy { it.z }.forEach { item ->
            if (!item.visible && item.id != LayoutElementId.RADIO) return@forEach
            val r = elementRectOnScreen(item.id, RectF(), includeShift = false) ?: return@forEach
            val selected = item.id == selectedId
            framePaint.color = if (selected) 0xFF69D8FF.toInt() else 0x668FD7EE
            framePaint.strokeWidth = (if (selected) 2.2f else 1f) * density
            canvas.drawRect(r, framePaint)
            if (selected) {
                handles(r).forEach { canvas.drawCircle(it.first, it.second, handleRadius, handlePaint) }
                canvas.drawText(elementShortName(item.id), r.left + 4f * density,
                    max(r.top + labelPaint.textSize, 2f + labelPaint.textSize), labelPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val item = layout.item(selectedId)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                var target: LayoutItem? = item
                mode = if (target != null && (target.visible || target.id == LayoutElementId.RADIO)) hitHandle(event.x, event.y, target) else Mode.NONE
                if (mode == Mode.NONE) {
                    target = layout.items.filter { it.visible || it.id == LayoutElementId.RADIO }
                        .sortedByDescending { it.z }
                        .firstOrNull { elementRectOnScreen(it.id, RectF(), false)?.contains(event.x, event.y) == true }
                    if (target != null) mode = Mode.MOVE
                }
                val picked = target ?: return true
                if (picked.id != selectedId) selectedId = picked.id
                onEditStart?.invoke()
                original = picked.copyMutable()
                startX = event.x; startY = event.y; changed = false
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val current = layout.item(selectedId) ?: return true
                val start = original ?: return true
                val content = contentRectOnScreen(RectF())
                if (content.width() <= 0f || content.height() <= 0f) return true
                val dx = (event.x - startX) / content.width()
                val dy = (event.y - startY) / content.height()
                if (mode == Mode.MOVE) moveItem(current, start, dx, dy, content)
                else resizeItem(current, start, dx, dy, content)
                changed = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                mode = Mode.NONE; original = null
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }

    private fun moveItem(item: LayoutItem, start: LayoutItem, dx: Float, dy: Float, content: RectF) {
        var nx = (start.x + dx).coerceIn(0f, 1f - start.width)
        var ny = (start.y + dy).coerceIn(0f, 1f - start.height)
        val tx = snapPx / content.width(); val ty = snapPx / content.height()
        nx += bestMoveCorrection(nx, start.width, true, tx, item.id)
        ny += bestMoveCorrection(ny, start.height, false, ty, item.id)
        item.x = nx.coerceIn(0f, 1f - item.width)
        item.y = ny.coerceIn(0f, 1f - item.height)
    }

    private fun bestMoveCorrection(pos: Float, size: Float, horizontal: Boolean, threshold: Float, id: String): Float {
        val targets = ArrayList<Float>().apply {
            add(0f); add(1f); add(0.5f)
            layout.items.filter { it.id != id && it.visible }.forEach {
                add(if (horizontal) it.x else it.y)
                add(if (horizontal) it.x + it.width else it.y + it.height)
            }
        }
        val features = floatArrayOf(pos, pos + size)
        var best = 0f; var distance = threshold + 1f
        features.forEach { feature -> targets.forEach { target ->
            val d = target - feature
            if (abs(d) < distance) { distance = abs(d); best = d }
        } }
        val centerCorrection = 0.5f - (pos + size / 2f)
        if (abs(centerCorrection) < distance) { distance = abs(centerCorrection); best = centerCorrection }
        return if (distance <= threshold) best else 0f
    }

    private fun resizeItem(item: LayoutItem, start: LayoutItem, dx: Float, dy: Float, content: RectF) {
        var left = start.x; var right = start.x + start.width
        var top = start.y; var bottom = start.y + start.height
        if (mode == Mode.LEFT_TOP || mode == Mode.LEFT_BOTTOM) left = (start.x + dx).coerceIn(0f, right - LayoutItem.MIN_SIZE)
        if (mode == Mode.RIGHT_TOP || mode == Mode.RIGHT_BOTTOM) right = (start.x + start.width + dx).coerceIn(left + LayoutItem.MIN_SIZE, 1f)
        if (mode == Mode.LEFT_TOP || mode == Mode.RIGHT_TOP) top = (start.y + dy).coerceIn(0f, bottom - LayoutItem.MIN_SIZE)
        if (mode == Mode.LEFT_BOTTOM || mode == Mode.RIGHT_BOTTOM) bottom = (start.y + start.height + dy).coerceIn(top + LayoutItem.MIN_SIZE, 1f)
        val xTargets = edgeTargets(true, item.id); val yTargets = edgeTargets(false, item.id)
        if (mode == Mode.LEFT_TOP || mode == Mode.LEFT_BOTTOM) left = snapEdge(left, xTargets, snapPx / content.width()).coerceAtMost(right - LayoutItem.MIN_SIZE)
        if (mode == Mode.RIGHT_TOP || mode == Mode.RIGHT_BOTTOM) right = snapEdge(right, xTargets, snapPx / content.width()).coerceAtLeast(left + LayoutItem.MIN_SIZE)
        if (mode == Mode.LEFT_TOP || mode == Mode.RIGHT_TOP) top = snapEdge(top, yTargets, snapPx / content.height()).coerceAtMost(bottom - LayoutItem.MIN_SIZE)
        if (mode == Mode.LEFT_BOTTOM || mode == Mode.RIGHT_BOTTOM) bottom = snapEdge(bottom, yTargets, snapPx / content.height()).coerceAtLeast(top + LayoutItem.MIN_SIZE)
        item.x = left.coerceIn(0f, 1f); item.y = top.coerceIn(0f, 1f)
        item.width = (right - left).coerceAtLeast(LayoutItem.MIN_SIZE)
        item.height = (bottom - top).coerceAtLeast(LayoutItem.MIN_SIZE)
        item.sanitize()
    }

    private fun edgeTargets(horizontal: Boolean, id: String): List<Float> = ArrayList<Float>().apply {
        add(0f); add(0.5f); add(1f)
        layout.items.filter { it.id != id && it.visible }.forEach {
            add(if (horizontal) it.x else it.y)
            add(if (horizontal) it.x + it.width else it.y + it.height)
        }
    }

    private fun snapEdge(value: Float, targets: List<Float>, threshold: Float): Float {
        val target = targets.minByOrNull { abs(it - value) } ?: return value
        return if (abs(target - value) <= threshold) target else value
    }

    private fun hitHandle(x: Float, y: Float, item: LayoutItem): Mode {
        val r = elementRectOnScreen(item.id, RectF(), false) ?: return Mode.NONE
        val points = handles(r)
        val modes = arrayOf(Mode.LEFT_TOP, Mode.RIGHT_TOP, Mode.LEFT_BOTTOM, Mode.RIGHT_BOTTOM)
        points.forEachIndexed { index, point ->
            if (abs(x - point.first) <= hitRadius && abs(y - point.second) <= hitRadius) return modes[index]
        }
        return Mode.NONE
    }

    private fun handles(r: RectF) = listOf(
        Pair(r.left, r.top), Pair(r.right, r.top), Pair(r.left, r.bottom), Pair(r.right, r.bottom)
    )

    private fun elementShortName(id: String): String = context.getString(when (id) {
        LayoutElementId.CLOCK -> R.string.element_clock
        LayoutElementId.DATE -> R.string.element_date
        LayoutElementId.CALENDAR -> R.string.element_calendar
        LayoutElementId.WARNING -> R.string.element_warning
        LayoutElementId.MIN_MAX -> R.string.element_min_max
        LayoutElementId.FORECAST -> R.string.element_forecast
        LayoutElementId.TEMPERATURE -> R.string.element_temperature
        LayoutElementId.STATUS -> R.string.element_status
        LayoutElementId.PRESSURE -> R.string.element_pressure
        LayoutElementId.RADIO -> R.string.element_radio
        LayoutElementId.NOW_PLAYING -> R.string.element_now_playing
        else -> R.string.element_weather_icon
    })
}
