package pl.msoltysiak.deskclock

import android.annotation.TargetApi
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationManagerCompat
import kotlin.math.max

/** Dane kafelka „Teraz gra”. */
data class NowPlayingInfo(
    val title: String,
    val artist: String,
    val art: Bitmap?,
    val playing: Boolean,
    val canPrev: Boolean,
    val canNext: Boolean
)

enum class NowPlayingState { HIDDEN, NO_ACCESS, ACTIVE }

enum class NowPlayingAction { PREV, PLAY_PAUSE, NEXT }

/**
 * Odczyt systemowych sesji multimediów (Android 5.0+, API 21). Działa wyłącznie lokalnie:
 * nie wykonuje żadnych połączeń sieciowych, okładka pochodzi tylko z bitmap w metadanych.
 */
object NowPlaying {
    private const val MAX_ART_PX = 256
    private const val ACTION_LISTENER_SETTINGS = "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var onChange: ((NowPlayingState, NowPlayingInfo?) -> Unit)? = null
    private var sessionManager: Any? = null
    private var sessionsListener: Any? = null
    private var controller: Any? = null
    private var controllerCallback: Any? = null

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= 21

    fun hasAccess(context: Context): Boolean = try {
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    } catch (_: Exception) {
        false
    }

    fun openAccessSettings(activity: Activity) {
        try {
            activity.startActivity(Intent(ACTION_LISTENER_SETTINGS))
        } catch (e: Exception) {
            Diag.log("Teraz gra: nie można otworzyć ustawień dostępu: ${e.message}")
        }
    }

    fun start(context: Context, callback: (NowPlayingState, NowPlayingInfo?) -> Unit) {
        stop()
        appContext = context.applicationContext
        onChange = callback
        if (!isSupported()) {
            publish(NowPlayingState.HIDDEN, null)
            return
        }
        startSessions()
    }

    fun stop() {
        if (isSupported()) stopSessions()
        onChange = null
        appContext = null
    }

    fun perform(action: NowPlayingAction) {
        if (isSupported()) performApi21(action)
    }

    private fun publish(state: NowPlayingState, info: NowPlayingInfo?) {
        val cb = onChange ?: return
        handler.post { if (onChange === cb) cb(state, info) }
    }

    // ---------------------------------------------------------------- API 21+

    @TargetApi(21)
    private fun startSessions() {
        val ctx = appContext ?: return
        if (!hasAccess(ctx)) {
            publish(NowPlayingState.NO_ACCESS, null)
            return
        }
        val manager = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        if (manager == null) {
            publish(NowPlayingState.HIDDEN, null)
            return
        }
        val component = ComponentName(ctx, NowPlayingListenerService::class.java)
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { list -> selectController(list) }
        try {
            manager.addOnActiveSessionsChangedListener(listener, component, handler)
            sessionManager = manager
            sessionsListener = listener
            selectController(manager.getActiveSessions(component))
        } catch (e: SecurityException) {
            Diag.log("Teraz gra: brak dostępu do sesji multimediów")
            publish(NowPlayingState.NO_ACCESS, null)
        } catch (e: Exception) {
            Diag.log("Teraz gra: ${e.message}")
            publish(NowPlayingState.HIDDEN, null)
        }
    }

    @TargetApi(21)
    private fun stopSessions() {
        detachController()
        val manager = sessionManager as? MediaSessionManager
        val listener = sessionsListener as? MediaSessionManager.OnActiveSessionsChangedListener
        if (manager != null && listener != null) {
            try { manager.removeOnActiveSessionsChangedListener(listener) } catch (_: Exception) { }
        }
        sessionManager = null
        sessionsListener = null
    }

    @TargetApi(21)
    private fun selectController(list: List<MediaController>?) {
        val sessions = list.orEmpty()
        val chosen = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull { it.metadata != null }
        val current = controller as? MediaController
        if (chosen == null) {
            detachController()
            publish(NowPlayingState.HIDDEN, null)
            return
        }
        if (current == null || current.sessionToken != chosen.sessionToken) {
            detachController()
            val callback = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
                override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
                override fun onSessionDestroyed() {
                    detachController()
                    rescan()
                }
            }
            chosen.registerCallback(callback, handler)
            controller = chosen
            controllerCallback = callback
        }
        refresh()
    }

    @TargetApi(21)
    private fun rescan() {
        val ctx = appContext ?: return
        val manager = sessionManager as? MediaSessionManager ?: return
        try {
            selectController(manager.getActiveSessions(ComponentName(ctx, NowPlayingListenerService::class.java)))
        } catch (_: SecurityException) {
            publish(NowPlayingState.NO_ACCESS, null)
        } catch (_: Exception) {
            publish(NowPlayingState.HIDDEN, null)
        }
    }

    @TargetApi(21)
    private fun detachController() {
        val current = controller as? MediaController
        val callback = controllerCallback as? MediaController.Callback
        if (current != null && callback != null) {
            try { current.unregisterCallback(callback) } catch (_: Exception) { }
        }
        controller = null
        controllerCallback = null
    }

    @TargetApi(21)
    private fun refresh() {
        val current = controller as? MediaController ?: return
        val metadata = current.metadata
        val state = current.playbackState
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: ""
        if (title.isBlank() && artist.isBlank() && state?.state != PlaybackState.STATE_PLAYING) {
            publish(NowPlayingState.HIDDEN, null)
            return
        }
        val actions = state?.actions ?: 0L
        val info = NowPlayingInfo(
            title = title.trim(),
            artist = artist.trim(),
            art = scaledArt(metadata),
            playing = state?.state == PlaybackState.STATE_PLAYING || state?.state == PlaybackState.STATE_BUFFERING,
            canPrev = (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L,
            canNext = (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L
        )
        publish(NowPlayingState.ACTIVE, info)
    }

    @TargetApi(21)
    private fun scaledArt(metadata: MediaMetadata?): Bitmap? {
        if (metadata == null) return null
        val source = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: return null
        return try {
            val longest = max(source.width, source.height)
            if (longest <= MAX_ART_PX) source
            else {
                val scale = MAX_ART_PX.toFloat() / longest
                Bitmap.createScaledBitmap(source, (source.width * scale).toInt().coerceAtLeast(1),
                    (source.height * scale).toInt().coerceAtLeast(1), true)
            }
        } catch (_: Exception) {
            null
        }
    }

    @TargetApi(21)
    private fun performApi21(action: NowPlayingAction) {
        val current = controller as? MediaController ?: return
        try {
            val controls = current.transportControls
            when (action) {
                NowPlayingAction.PREV -> controls.skipToPrevious()
                NowPlayingAction.NEXT -> controls.skipToNext()
                NowPlayingAction.PLAY_PAUSE ->
                    if (current.playbackState?.state == PlaybackState.STATE_PLAYING) controls.pause() else controls.play()
            }
        } catch (e: Exception) {
            Diag.log("Teraz gra: sterowanie nie powiodło się: ${e.message}")
        }
    }
}
