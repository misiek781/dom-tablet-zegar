package pl.msoltysiak.deskclock

import android.app.Activity
import android.app.AlertDialog
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import java.nio.charset.Charset
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Instrukcja i „Co nowego” wbudowane w APK (assets: MANUAL_PL.md, WHATS_NEW_PL.md,
 * kopiowane podczas budowania z katalogu docs/). Aplikacja nie pobiera ich z sieci.
 */
object AppDocuments {
    private const val KEY_VERSION_SEEN = "documents_version_seen"
    private const val KEY_MANUAL_SHOWN = "manual_first_run_shown"
    private const val KEY_CHANGELOG_VERSION = "whats_new_version_shown"
    private val startupLoading = AtomicBoolean(false)

    fun maybeShowStartup(activity: Activity) {
        val prefs = Prefs(activity)
        val current = BuildConfig.VERSION_CODE
        val recorded = prefs.sp.getInt(KEY_VERSION_SEEN, 0)
        if (recorded == current) return

        if (recorded == 0) {
            val packageInfo = try { activity.packageManager.getPackageInfo(activity.packageName, 0) } catch (_: Exception) { null }
            val looksFresh = packageInfo == null || kotlin.math.abs(packageInfo.lastUpdateTime - packageInfo.firstInstallTime) < 5_000L
            if (looksFresh && !prefs.sp.getBoolean(KEY_MANUAL_SHOWN, false)) {
                loadStartup(activity, Document.MANUAL)
            } else if (prefs.sp.getInt(KEY_CHANGELOG_VERSION, 0) != current) {
                loadStartup(activity, Document.CHANGELOG)
            }
        } else if (recorded < current && prefs.sp.getInt(KEY_CHANGELOG_VERSION, 0) != current) {
            loadStartup(activity, Document.CHANGELOG)
        }
    }

    fun showManual(activity: Activity) {
        fetch(activity, Document.MANUAL) { title, text ->
            if (!activity.isFinishing) showDialog(activity, title, text, null)
        }
    }

    private fun loadStartup(activity: Activity, document: Document) {
        if (!startupLoading.compareAndSet(false, true)) return
        fetch(activity, document) { title, text ->
            startupLoading.set(false)
            if (activity.isFinishing) return@fetch
            showDialog(activity, title, text) {
                val edit = Prefs(activity).sp.edit().putInt(KEY_VERSION_SEEN, BuildConfig.VERSION_CODE)
                if (document == Document.MANUAL) edit.putBoolean(KEY_MANUAL_SHOWN, true)
                else edit.putInt(KEY_CHANGELOG_VERSION, BuildConfig.VERSION_CODE)
                edit.apply()
            }
        }
    }

    private fun fetch(activity: Activity, document: Document, done: (String, String) -> Unit) {
        val app = activity.applicationContext
        Thread {
            val bundled = try {
                app.assets.open(document.fileName).use { input ->
                    input.readBytes().toString(Charset.forName("UTF-8"))
                }.takeIf { it.isNotBlank() }
            } catch (e: Exception) {
                Diag.log("Dokument ${document.fileName}: ${e.message}")
                null
            }
            val source = bundled ?: activity.getString(document.fallback)
            val selected = if (document == Document.CHANGELOG) currentVersionSection(source) else source
            val title = if (document == Document.MANUAL) activity.getString(R.string.manual_title)
                else activity.getString(R.string.whats_new_title, BuildConfig.VERSION_NAME)
            activity.runOnUiThread { done(title, markdownToText(selected)) }
        }.start()
    }

    private fun showDialog(activity: Activity, title: String, text: String, onDismissed: (() -> Unit)?) {
        val density = activity.resources.displayMetrics.density
        val padding = (18 * density).toInt()
        val body = TextView(activity).apply {
            this.text = text
            textSize = 15f
            setLineSpacing(0f, 1.12f)
            setPadding(padding, padding, padding, padding)
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            addView(body, ViewGroup.LayoutParams(-1, -2))
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton(R.string.document_understood, null)
            .create()
        dialog.setOnDismissListener { onDismissed?.invoke() }
        dialog.show()
        val maxHeight = (activity.resources.displayMetrics.heightPixels * 0.72f).toInt()
        scroll.layoutParams = scroll.layoutParams?.apply { height = maxHeight }
    }

    /** Exact version, then the 4.1.x family, finally the newest (first) section. */
    private fun currentVersionSection(markdown: String): String {
        val lines = markdown.lines()
        val headings = lines.indices.filter { lines[it].trimStart().startsWith("## ") }
        if (headings.isEmpty()) return markdown
        val exact = BuildConfig.VERSION_NAME
        val family = exact.substringBeforeLast('.', exact) + ".x"
        val start = headings.firstOrNull { lines[it].contains(exact, ignoreCase = true) }
            ?: headings.firstOrNull { lines[it].contains(family, ignoreCase = true) }
            ?: headings.first()
        val end = headings.firstOrNull { it > start } ?: lines.size
        return lines.subList(start, end).joinToString("\n")
    }

    private fun markdownToText(markdown: String): String = markdown
        .replace(Regex("(?m)^#{1,6}\\s*"), "")
        .replace(Regex("\\[([^]]+)]\\(([^)]+)\\)"), "${'$'}1 (${'$'}2)")
        .replace("**", "")
        .replace("`", "")
        .trim()

    private enum class Document(val fileName: String, val fallback: Int) {
        MANUAL("MANUAL_PL.md", R.string.manual_fallback),
        CHANGELOG("WHATS_NEW_PL.md", R.string.whats_new_fallback)
    }
}
