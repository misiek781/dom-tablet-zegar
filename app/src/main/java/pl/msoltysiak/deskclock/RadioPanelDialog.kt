package pl.msoltysiak.deskclock

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.text.InputType
import android.view.Gravity
import android.view.DragEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.min

/** Panel stacji z automatycznym zamknięciem po 20 sekundach bezczynności. */
class RadioPanelDialog(
    private val activity: Activity,
    private val repository: RadioStationRepository,
    private val controller: RadioController,
    private val remoteAddressProvider: () -> String?,
    private val onDismissed: () -> Unit
) {
    // Styl spójny z edytorem WYSIWYG. Dwie pierwsze cyfry po 0x to krycie (C0 = 75%, E6 = 90%).
    private val panelFill = 0xC0182233.toInt()
    private val childFill = 0xF0182233.toInt()
    private val panelStroke = 0x558FDCF8
    private val accent = 0xFF69D8FF.toInt()
    private val infoColor = 0xFFD4D9E2.toInt()
    private val errorColor = 0xFFFF8A80.toInt()
    private val primaryFill = 0xCC1F6FB2.toInt()
    private val dangerFill = 0xCCB3261E.toInt()

    private val handler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread({
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) } catch (_: Exception) { }
            task.run()
        }, "DeskClock-radio-network").apply { isDaemon = true }
    }
    private val stations = repository.load()
    private lateinit var dialog: Dialog
    private lateinit var stationBox: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var remoteAddressText: TextView
    private lateinit var remoteQrImage: ImageView
    private lateinit var stopButton: Button
    private lateinit var volumeSeek: SeekBar
    private var childDialog: Dialog? = null
    private var renderedQrAddress: String? = null
    private var timeoutPauseDepth = 0
    @Volatile private var dismissed = false
    private val timeout = Runnable { if (::dialog.isInitialized && dialog.isShowing && timeoutPauseDepth == 0) dialog.dismiss() }

    fun show() {
        if (dismissed) return
        val shell = FrameLayout(activity).apply {
            background = rounded(panelFill, panelStroke, 1, 20)
        }
        val content = TouchAwareLinearLayout(activity) { resetTimeout() }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(70))
        }
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(activity).apply {
            setText(R.string.radio_title)
            textSize = 22f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, dp(54), 0)
        }, LinearLayout.LayoutParams(-1, -2))
        content.addView(header, LinearLayout.LayoutParams(-1, -2))

        val closeButton = TextView(activity).apply {
            text = "×"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            contentDescription = activity.getString(R.string.close)
            isClickable = true
            background = rounded(0x22FFFFFF, 0x00000000, 0, 12)
            setOnClickListener { dialog.dismiss() }
        }

        statusText = TextView(activity).apply {
            textSize = 14f
            setTextColor(accent)
            setPadding(0, dp(2), 0, dp(10))
        }
        content.addView(statusText, LinearLayout.LayoutParams(-1, -2))
        val remoteRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        remoteAddressText = TextView(activity).apply {
            textSize = 11f
            setTextColor(infoColor)
            setPadding(0, 0, 0, dp(8))
        }
        remoteQrImage = ImageView(activity).apply {
            visibility = View.GONE
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = activity.getString(R.string.remote_radio_qr_description)
        }
        remoteRow.addView(remoteAddressText, LinearLayout.LayoutParams(0, -2, 1f))
        remoteRow.addView(remoteQrImage, LinearLayout.LayoutParams(dp(92), dp(92)).apply {
            leftMargin = dp(10)
            bottomMargin = dp(8)
        })
        content.addView(remoteRow, LinearLayout.LayoutParams(-1, -2))
        content.addView(View(activity).apply { setBackgroundColor(0x33FFFFFF) }, LinearLayout.LayoutParams(-1, dp(1)))

        stationBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        content.addView(stationBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val volumeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(6))
        }
        volumeRow.addView(TextView(activity).apply {
            setText(R.string.radio_volume)
            textSize = 14f
            setTextColor(infoColor)
        }, LinearLayout.LayoutParams(-2, -2))
        volumeSeek = SeekBar(activity).apply {
            max = 100
            progress = controller.volumePercent()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        controller.setVolumePercent(progress)
                        resetTimeout()
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { resetTimeout() }
                override fun onStopTrackingTouch(seekBar: SeekBar?) { resetTimeout() }
            })
        }
        volumeRow.addView(volumeSeek, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(volumeRow, LinearLayout.LayoutParams(-1, -2))

        stopButton = pillButton(activity.getString(R.string.radio_stop), dangerFill, Color.WHITE).apply {
            textSize = 18f
            setOnClickListener {
                controller.stop()
                resetTimeout()
                refresh()
            }
        }
        content.addView(stopButton, LinearLayout.LayoutParams(-1, dp(54)))

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            addView(content, ViewGroup.LayoutParams(-1, -2))
        }
        shell.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        shell.addView(closeButton, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.END or Gravity.TOP).apply {
            topMargin = dp(8)
            rightMargin = dp(8)
        })

        dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(shell)
            setCanceledOnTouchOutside(true)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window?.setDimAmount(0.25f)
        }
        dialog.setOnDismissListener {
            if (!dismissed) {
                dismissed = true
                childDialog?.dismiss()
                childDialog = null
                handler.removeCallbacks(timeout)
                executor.shutdownNow()
                onDismissed()
            }
        }
        dialog.setOnShowListener {
            val metrics = activity.resources.displayMetrics
            dialog.window?.setLayout(
                min((metrics.widthPixels * 0.92f).toInt(), dp(620)),
                (metrics.heightPixels * 0.88f).toInt()
            )
            refresh()
            resetTimeout()
        }
        dialog.show()
    }

    fun dismiss() {
        childDialog?.dismiss()
        childDialog = null
        if (::dialog.isInitialized && dialog.isShowing) dialog.dismiss()
    }

    fun onPlaybackChanged() {
        if (::dialog.isInitialized && dialog.isShowing) activity.runOnUiThread { refresh() }
    }

    fun onStationsChanged() {
        if (::dialog.isInitialized && dialog.isShowing) activity.runOnUiThread {
            reloadStations()
            refresh()
        }
    }

    fun onRemoteAddressChanged() {
        if (::dialog.isInitialized && dialog.isShowing) activity.runOnUiThread { updateRemoteAddress() }
    }

    private fun refresh() {
        if (!::stationBox.isInitialized) return
        rebuildStations()
        val station = controller.currentStation()
        val state = controller.currentState()
        statusText.text = when (state) {
            RadioController.State.IDLE -> activity.getString(R.string.radio_idle)
            RadioController.State.CONNECTING -> activity.getString(R.string.radio_connecting, station?.name.orEmpty())
            RadioController.State.PLAYING -> activity.getString(R.string.radio_playing, station?.name.orEmpty())
            RadioController.State.PAUSED -> activity.getString(R.string.radio_paused, station?.name.orEmpty())
            RadioController.State.RECONNECTING -> activity.getString(R.string.radio_reconnecting, station?.name.orEmpty())
            RadioController.State.ERROR -> activity.getString(R.string.radio_error, controller.currentDetail())
        }
        if (::volumeSeek.isInitialized && volumeSeek.progress != controller.volumePercent()) {
            volumeSeek.progress = controller.volumePercent()
        }
        updateRemoteAddress()
        stopButton.visibility = if (controller.isActive()) View.VISIBLE else View.GONE
    }

    private fun updateRemoteAddress() {
        if (!::remoteAddressText.isInitialized || !::remoteQrImage.isInitialized) return
        val address = remoteAddressProvider()
        remoteAddressText.visibility = if (address == null) View.GONE else View.VISIBLE
        remoteAddressText.text = if (address == null) "" else activity.getString(R.string.remote_radio_panel_address, address)
        if (address == null) {
            remoteQrImage.visibility = View.GONE
            remoteQrImage.setImageDrawable(null)
            renderedQrAddress = null
        } else {
            if (renderedQrAddress != address) {
                try {
                    remoteQrImage.setImageBitmap(QrCodeGenerator.createBitmap(address, dp(92)))
                    renderedQrAddress = address
                } catch (e: Exception) {
                    remoteQrImage.setImageDrawable(null)
                    renderedQrAddress = null
                    Diag.log("Kod QR sterowania radiem: ${e.javaClass.simpleName}")
                }
            }
            remoteQrImage.visibility = if (renderedQrAddress == address) View.VISIBLE else View.GONE
        }
    }

    private fun reloadStations() {
        stations.clear()
        stations.addAll(repository.load())
    }

    private fun rebuildStations() {
        stationBox.removeAllViews()
        val entries = ArrayList<RadioStation?>().apply {
            addAll(stations)
            add(null)
        }
        entries.chunked(3).forEach { chunk ->
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (index in 0 until 3) {
                val entry = chunk.getOrNull(index)
                val tile = if (index < chunk.size) {
                    if (entry == null) addTile() else stationTile(entry)
                } else View(activity)
                row.addView(tile, LinearLayout.LayoutParams(0, dp(96), 1f).apply {
                    val margin = dp(4)
                    setMargins(margin, margin, margin, margin)
                })
            }
            stationBox.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun stationTile(station: RadioStation): View {
        val active = controller.currentStation()?.id == station.id && controller.isActive()
        val tile = FrameLayout(activity).apply {
            background = tileBackground(station.name, active)
            isClickable = true
            isFocusable = true
            contentDescription = station.name
        }
        val inner = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(8), dp(5), dp(5))
            isClickable = true
            isFocusable = true
            contentDescription = station.name
            setOnClickListener {
                controller.toggle(station)
                resetTimeout()
                refresh()
            }
            setOnLongClickListener {
                val clip = ClipData.newPlainText("DeskClock station", station.id)
                @Suppress("DEPRECATION")
                if (android.os.Build.VERSION.SDK_INT >= 24) {
                    startDragAndDrop(clip, View.DragShadowBuilder(tile), station.id, 0)
                } else {
                    startDrag(clip, View.DragShadowBuilder(tile), station.id, 0)
                }
                resetTimeout()
                true
            }
        }
        if (station.faviconUrl.isNotBlank()) {
            val icon = ImageView(activity).apply {
                visibility = View.INVISIBLE
                scaleType = ImageView.ScaleType.CENTER_CROP
                tag = station.faviconUrl
            }
            inner.addView(icon, LinearLayout.LayoutParams(dp(38), dp(38)).apply { bottomMargin = dp(3) })
            loadFavicon(icon, station.faviconUrl)
        }
        inner.addView(TextView(activity).apply {
            text = station.name
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            maxLines = 2
            setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
        }, LinearLayout.LayoutParams(-1, -2))
        tile.addView(inner, FrameLayout.LayoutParams(-1, -1))
        tile.addView(TextView(activity).apply {
            text = "×"
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(0xFFD4D9E2.toInt())
            contentDescription = activity.getString(R.string.radio_remove)
            background = rounded(0x33000000, 0, 0, 10)
            setOnClickListener {
                resetTimeout()
                confirmRemoval(station)
            }
        }, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.END or Gravity.TOP))
        tile.setOnLongClickListener { inner.performLongClick() }
        tile.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is String
                DragEvent.ACTION_DRAG_ENTERED -> {
                    tile.background = rounded(0xCC315C4A.toInt(), accent, 2, 14)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED -> {
                    tile.background = tileBackground(station.name, active)
                    true
                }
                DragEvent.ACTION_DROP -> {
                    val sourceId = event.localState as? String
                    val moved = sourceId != null && repository.moveBefore(sourceId, station.id)
                    if (moved) {
                        reloadStations()
                        rebuildStations()
                    }
                    resetTimeout()
                    moved
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    tile.background = tileBackground(station.name, active)
                    true
                }
                else -> true
            }
        }
        return tile
    }

    private fun addTile(): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(5), dp(5), dp(5), dp(5))
        background = rounded(0x22FFFFFF, 0xAA69D8FF.toInt(), 1, 14)
        isClickable = true
        isFocusable = true
        contentDescription = activity.getString(R.string.radio_add_new)
        addView(TextView(activity).apply {
            text = "+"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(accent)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(TextView(activity).apply {
            setText(R.string.radio_add_new)
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(-1, -2))
        setOnClickListener {
            resetTimeout()
            showAddChoice()
        }
        setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is String
                DragEvent.ACTION_DROP -> {
                    val sourceId = event.localState as? String
                    val moved = sourceId != null && repository.moveToEnd(sourceId)
                    if (moved) {
                        reloadStations()
                        rebuildStations()
                    }
                    moved
                }
                else -> true
            }
        }
    }

    private fun confirmRemoval(station: RadioStation) {
        suspendTimeout()
        val body = TextView(activity).apply {
            text = activity.getString(R.string.radio_remove_message, station.name)
            textSize = 15f
            setTextColor(infoColor)
        }
        val confirm = styledChild(
            title = activity.getString(R.string.radio_remove_title),
            body = body,
            positiveText = activity.getString(R.string.radio_remove),
            positiveFill = dangerFill,
            onPositive = { dlg, _ ->
                if (controller.currentStation()?.id == station.id) controller.stop()
                repository.removeById(station.id)
                reloadStations()
                refresh()
                dlg.dismiss()
            },
            negativeText = activity.getString(android.R.string.cancel)
        )
        childDialog = confirm
        confirm.setOnDismissListener {
            if (childDialog === confirm) childDialog = null
            resumeTimeout()
        }
        confirm.show()
    }

    private fun showAddChoice() {
        suspendTimeout()
        val holder = arrayOfNulls<Dialog>(1)
        var nextAction: (() -> Unit)? = null
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val catalogButton = listButton(activity.getString(R.string.radio_search_catalog))
        catalogButton.setOnClickListener {
            nextAction = { showSearchDialog() }
            holder[0]?.dismiss()
        }
        val manualButton = listButton(activity.getString(R.string.radio_add_manual))
        manualButton.setOnClickListener {
            nextAction = { showManualDialog() }
            holder[0]?.dismiss()
        }
        body.addView(catalogButton, listParams())
        body.addView(manualButton, listParams())
        val choice = styledChild(
            title = activity.getString(R.string.radio_add_new),
            body = body,
            negativeText = activity.getString(android.R.string.cancel)
        )
        holder[0] = choice
        childDialog = choice
        choice.setOnDismissListener {
            if (childDialog === choice) childDialog = null
            resumeTimeout()
            // Na starszych Androidach nie pokazujemy nowego Dialogu nad zamykanym Dialogiem.
            // Najpierw kończymy animację/odpinamy okno wyboru, potem otwieramy właściwy formularz.
            nextAction?.let { action -> handler.post(action) }
        }
        choice.show()
    }

    private fun showSearchDialog() {
        suspendTimeout()
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val query = EditText(activity).apply {
            hint = activity.getString(R.string.radio_search_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
        }
        styleEdit(query)
        val search = pillButton(activity.getString(R.string.radio_search_button), primaryFill, Color.WHITE)
        val info = TextView(activity).apply {
            setTextColor(infoColor)
            textSize = 13f
            setPadding(0, dp(6), 0, dp(6))
        }
        val results = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(query, LinearLayout.LayoutParams(-1, -2))
        root.addView(search, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })
        root.addView(info, LinearLayout.LayoutParams(-1, -2))
        root.addView(ScrollView(activity).apply { addView(results) }, LinearLayout.LayoutParams(-1, dp(260)))
        val searchDialog = styledChild(
            title = activity.getString(R.string.radio_search_catalog),
            body = root,
            negativeText = activity.getString(R.string.close)
        )
        childDialog = searchDialog
        searchDialog.setOnDismissListener {
            if (childDialog === searchDialog) childDialog = null
            resumeTimeout()
        }
        search.setOnClickListener {
            val term = query.text.toString().trim()
            if (term.length < 2) {
                info.setText(R.string.radio_query_too_short)
                return@setOnClickListener
            }
            search.isEnabled = false
            results.removeAllViews()
            info.setText(R.string.radio_searching)
            executor.execute {
                try {
                    val found = RadioNetwork.searchStations(term)
                    runUi {
                        if (!searchDialog.isShowing) return@runUi
                        search.isEnabled = true
                        info.setText(if (found.isEmpty()) R.string.radio_no_results else R.string.radio_choose_result)
                        found.forEach { candidate ->
                            val candidateButton = listButton(candidate.name)
                            candidateButton.setOnClickListener {
                                showStreamPicker(candidate, searchDialog, info)
                            }
                            results.addView(candidateButton, listParams())
                        }
                    }
                } catch (e: Exception) {
                    runUi {
                        if (searchDialog.isShowing) {
                            search.isEnabled = true
                            info.text = activity.getString(R.string.radio_catalog_error, e.message ?: e.javaClass.simpleName)
                        }
                    }
                }
            }
        }
        searchDialog.show()
    }

    private fun showStreamPicker(candidate: RadioStation, parent: Dialog, parentInfo: TextView) {
        suspendTimeout()
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val info = TextView(activity).apply {
            setText(R.string.radio_loading_streams)
            setTextColor(infoColor)
            textSize = 13f
            setPadding(0, 0, 0, dp(8))
        }
        val streamsBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(info, LinearLayout.LayoutParams(-1, -2))
        root.addView(ScrollView(activity).apply { addView(streamsBox) }, LinearLayout.LayoutParams(-1, dp(280)))
        val streamDialog = styledChild(
            title = activity.getString(R.string.radio_streams_title, candidate.name),
            body = root,
            negativeText = activity.getString(android.R.string.cancel)
        )
        childDialog = streamDialog
        streamDialog.setOnDismissListener {
            if (childDialog === streamDialog) childDialog = parent.takeIf { it.isShowing }
            resumeTimeout()
        }
        streamDialog.show()
        executor.execute {
            try {
                val streams = RadioNetwork.searchStreams(candidate)
                runUi {
                    if (!streamDialog.isShowing) return@runUi
                    streamsBox.removeAllViews()
                    info.setText(if (streams.size > 1) R.string.radio_choose_stream else R.string.radio_one_stream)
                    streams.forEachIndexed { index, stream ->
                        val label = "${index + 1}. ${stream.streamUrl}"
                        val button = listButton(label).apply { textSize = 11f }
                        button.setOnClickListener {
                            button.isEnabled = false
                            info.setText(R.string.radio_validating)
                            validateAndAdd(
                                stream.copy(name = candidate.name, faviconUrl = candidate.faviconUrl),
                                trustedCatalogResult = true
                            ) { ok, message ->
                                if (ok) {
                                    streamDialog.dismiss()
                                    parent.dismiss()
                                } else {
                                    button.isEnabled = true
                                    info.text = message
                                    parentInfo.text = message
                                }
                            }
                        }
                        streamsBox.addView(button, LinearLayout.LayoutParams(-1, dp(56)).apply { bottomMargin = dp(8) })
                    }
                }
            } catch (e: Exception) {
                runUi {
                    if (streamDialog.isShowing) {
                        info.text = activity.getString(R.string.radio_catalog_error, e.message ?: e.javaClass.simpleName)
                    }
                }
            }
        }
    }

    private fun showManualDialog() {
        suspendTimeout()
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val name = EditText(activity).apply {
            hint = activity.getString(R.string.radio_station_name)
            isSingleLine = true
        }
        styleEdit(name)
        val url = EditText(activity).apply {
            hint = activity.getString(R.string.radio_stream_url)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
        }
        styleEdit(url)
        val info = TextView(activity).apply {
            setTextColor(errorColor)
            textSize = 13f
            setPadding(0, dp(6), 0, 0)
        }
        root.addView(name, LinearLayout.LayoutParams(-1, -2))
        root.addView(url, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(info, LinearLayout.LayoutParams(-1, -2))
        val manual = styledChild(
            title = activity.getString(R.string.radio_add_manual),
            body = root,
            positiveText = activity.getString(R.string.radio_save),
            positiveFill = primaryFill,
            onPositive = { dlg, save ->
                val stationName = name.text.toString().trim()
                val streamUrl = url.text.toString().trim()
                if (stationName.isBlank() || !RadioNetwork.isHttpUrl(streamUrl)) {
                    info.setTextColor(errorColor)
                    info.setText(R.string.radio_manual_invalid)
                } else {
                    save.isEnabled = false
                    info.setTextColor(infoColor)
                    info.setText(R.string.radio_validating)
                    val candidate = RadioStation(RadioStation.stableId(stationName, streamUrl), stationName.take(80), streamUrl)
                    validateAndAdd(candidate) { ok, message ->
                        if (ok) dlg.dismiss()
                        else {
                            save.isEnabled = true
                            info.setTextColor(errorColor)
                            info.text = message
                        }
                    }
                }
            },
            negativeText = activity.getString(android.R.string.cancel)
        )
        childDialog = manual
        manual.setOnDismissListener {
            if (childDialog === manual) childDialog = null
            resumeTimeout()
        }
        manual.show()
    }

    private fun validateAndAdd(
        candidate: RadioStation,
        trustedCatalogResult: Boolean = false,
        finished: (Boolean, String) -> Unit
    ) {
        executor.execute {
            // Radio Browser zwraca tu wyłącznie lastcheckok=1 i URL po rozwiązaniu
            // przekierowań. Ponowne otwieranie nieskończonego streamu blokowało zapis
            // na części starszych urządzeń; walidację sieciową zachowujemy dla URL ręcznych.
            val validation = if (trustedCatalogResult) {
                RadioNetwork.Validation(true, candidate.streamUrl)
            } else {
                RadioNetwork.validateStream(candidate.streamUrl)
            }
            val addResult = if (validation.ok && !dismissed && !Thread.currentThread().isInterrupted) {
                repository.addIfAbsent(candidate.copy(streamUrl = validation.resolvedUrl))
            } else null
            runUi {
                if (!validation.ok) {
                    finished(false, activity.getString(R.string.radio_validation_failed, validation.detail))
                    return@runUi
                }
                if (addResult == RadioStationRepository.AddResult.DUPLICATE) {
                    finished(false, activity.getString(R.string.radio_already_added)); return@runUi
                }
                if (addResult != RadioStationRepository.AddResult.ADDED) {
                    finished(false, activity.getString(R.string.remote_radio_save_failed)); return@runUi
                }
                reloadStations()
                refresh()
                Toast.makeText(activity, R.string.radio_added, Toast.LENGTH_SHORT).show()
                finished(true, "")
            }
        }
    }

    private fun loadFavicon(view: ImageView, url: String) {
        executor.execute {
            val bitmap = RadioNetwork.loadFavicon(url) ?: return@execute
            runUi {
                if (view.tag == url && !bitmap.isRecycled) {
                    view.setImageBitmap(bitmap)
                    view.visibility = View.VISIBLE
                }
            }
        }
    }

    /** Okno pomocnicze w tym samym stylu co panel: ciemne, zaokrąglone, z własnymi przyciskami. */
    private fun styledChild(
        title: String,
        body: View?,
        positiveText: String? = null,
        positiveFill: Int = primaryFill,
        onPositive: ((Dialog, Button) -> Unit)? = null,
        negativeText: String? = null
    ): Dialog {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(14))
            background = rounded(childFill, panelStroke, 1, 18)
        }
        card.addView(TextView(activity).apply {
            text = title
            textSize = 19f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        }, LinearLayout.LayoutParams(-1, -2))
        if (body != null) card.addView(body, LinearLayout.LayoutParams(-1, -2))

        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val buttons = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(12), 0, 0)
        }
        if (negativeText != null) {
            val negative = pillButton(negativeText, 0x33FFFFFF, Color.WHITE)
            negative.setOnClickListener { dlg.dismiss() }
            buttons.addView(negative, LinearLayout.LayoutParams(-2, dp(44)).apply { rightMargin = dp(8) })
        }
        if (positiveText != null) {
            val positive = pillButton(positiveText, positiveFill, Color.WHITE)
            positive.setOnClickListener { onPositive?.invoke(dlg, positive) }
            buttons.addView(positive, LinearLayout.LayoutParams(-2, dp(44)))
        }
        card.addView(buttons, LinearLayout.LayoutParams(-1, -2))

        dlg.setContentView(card)
        dlg.setCanceledOnTouchOutside(true)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        dlg.window?.setDimAmount(0.45f)
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dlg.setOnShowListener {
            val metrics = activity.resources.displayMetrics
            dlg.window?.setLayout(
                min((metrics.widthPixels * 0.86f).toInt(), dp(480)),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        return dlg
    }

    private fun pillButton(label: String, fill: Int, textColor: Int): Button = Button(activity).apply {
        text = label
        isAllCaps = false
        setTextColor(textColor)
        background = rounded(fill, panelStroke, 1, 14)
        setPadding(dp(14), 0, dp(14), 0)
    }

    private fun listButton(label: String): Button = Button(activity).apply {
        text = label
        textSize = 14f
        isAllCaps = false
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setTextColor(Color.WHITE)
        background = rounded(0x26FFFFFF, panelStroke, 1, 12)
        setPadding(dp(14), 0, dp(14), 0)
    }

    private fun listParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) }

    private fun styleEdit(edit: EditText) {
        edit.setTextColor(Color.WHITE)
        edit.setHintTextColor(0xFF8A97A8.toInt())
        edit.background = rounded(0x33FFFFFF, panelStroke, 1, 10)
        edit.setPadding(dp(12), dp(10), dp(12), dp(10))
    }

    private fun tileBackground(name: String, active: Boolean): GradientDrawable {
        val colors = intArrayOf(0x24496B, 0x5A356F, 0x315C4A, 0x6B4430, 0x3E4D70, 0x6A3546)
        val index = abs(name.hashCode() % colors.size)
        val fill = withAlpha(colors[index], if (active) 0xE6 else 0x99)
        return rounded(fill, if (active) 0xFFFFD54F.toInt() else panelStroke, if (active) 3 else 1, 14)
    }

    private fun withAlpha(rgb: Int, alpha: Int): Int = (rgb and 0x00FFFFFF) or (alpha shl 24)

    private fun rounded(fill: Int, stroke: Int, strokeDp: Int, radiusDp: Int = 10): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeDp > 0) setStroke(dp(strokeDp), stroke)
    }

    private fun suspendTimeout() {
        timeoutPauseDepth++
        handler.removeCallbacks(timeout)
    }

    private fun resumeTimeout() {
        if (timeoutPauseDepth > 0) timeoutPauseDepth--
        resetTimeout()
    }

    private fun resetTimeout() {
        handler.removeCallbacks(timeout)
        if (!dismissed && timeoutPauseDepth == 0 && ::dialog.isInitialized && dialog.isShowing) {
            handler.postDelayed(timeout, 20_000L)
        }
    }

    private fun runUi(block: () -> Unit) {
        if (!dismissed && !activity.isFinishing) activity.runOnUiThread(block)
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density + 0.5f).toInt()
}

private class TouchAwareLinearLayout(context: Context, private val touched: () -> Unit) : LinearLayout(context) {
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) touched()
        return super.dispatchTouchEvent(event)
    }
}
