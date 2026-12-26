package com.cavefm.music

import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.cavefm.domain.model.TrackInfo
import com.cavefm.radio.MusicSource
import com.cavefm.radio.MusicSourceType
import com.cavefm.radio.SourceCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure, testable MediaSession track sensor (`UPG-02` / `FEA-07`): deduplicates
 * sub-50ms MediaController callbacks against REST polls so transitions never fire
 * twice, tracks callback latency, and degrades cleanly to polling if permission
 * is absent or revoked. Never inspects notification text or extras.
 */
class MediaSessionTrackSensor(
    private val isListenerPermitted: () -> Boolean,
    private val allowsAiMetadata: () -> Boolean = { true },
) : MusicSource {
    private val lock = Any()
    private val _current = MutableStateFlow<TrackInfo?>(null)
    val current: StateFlow<TrackInfo?> = _current.asStateFlow()

    @Volatile var activePackage: String? = null
        private set

    @Volatile var transitionCount: Int = 0
        private set

    @Volatile var lastCallbackLatencyMs: Long? = null
        private set

    private var lastTrackId: String? = null
    private var received = 0L

    val isActive: Boolean
        get() {
            val ok = isListenerPermitted()
            if (!ok) {
                activePackage = null
                _current.value = null
            }
            return ok
        }

    override val type: MusicSourceType = MusicSourceType.MEDIA_SESSION
    override val capabilities: SourceCapabilities
        get() =
            SourceCapabilities(
                canBrowsePlaylists = false,
                canControlPlayback = false,
                canQueue = false,
                allowsAiMetadata = allowsAiMetadata(),
            )

    /** Returns true iff this callback represents a fresh track transition. */
    fun onMediaControllerMetadata(
        track: TrackInfo,
        packageName: String? = null,
        latencyMs: Long? = null,
    ): Boolean =
        synchronized(lock) {
            if (!isListenerPermitted()) {
                activePackage = null
                return false
            }
            if (packageName == SELF_PACKAGE) return false
            activePackage = packageName ?: activePackage
            if (latencyMs != null) lastCallbackLatencyMs = latencyMs
            received = System.nanoTime()
            _current.value = track
            val isNew = lastTrackId != track.id
            if (isNew) {
                lastTrackId = track.id
                transitionCount++
            }
            isNew
        }

    /** Deduplicates a slower REST poll against an already-delivered MediaController callback. */
    fun onRestPoll(track: TrackInfo?): Boolean =
        synchronized(lock) {
            if (track == null) return false
            if (lastTrackId == track.id) return false
            lastTrackId = track.id
            transitionCount++
            received = System.nanoTime()
            _current.value = track
            true
        }

    fun detach() =
        synchronized(lock) {
            activePackage = null
            _current.value = null
        }

    override suspend fun state(): TrackInfo? =
        synchronized(lock) {
            if (!isActive)return null
            val track = _current.value ?: return null
            if (!track.isPlaying || track.durationMs <= 0)return track
            val elapsed = (System.nanoTime() - received) / 1000000
            track.copy(progressMs = (track.progressMs + elapsed).coerceAtMost(track.durationMs))
        }

    override suspend fun nextInQueue(): TrackInfo? = null

    override suspend fun playContext(uri: String?): Boolean = false

    override fun close() = detach()

    companion object {
        const val SELF_PACKAGE = "com.cavefm"
    }
}

/**
 * Opt-in NotificationListenerService used ONLY to attach a [MediaController.Callback]
 * via [MediaSessionManager.getActiveSessions]. Explicitly ignores notification text,
 * titles, and private extras (`onNotificationPosted` is a strict no-op).
 */
class CaveFmMediaListener : NotificationListenerService() {
    private var controller: MediaController? = null
    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { rebindActiveSession() }
    private val callback =
        object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) {
                publish(controller)
            }

            override fun onPlaybackStateChanged(state: PlaybackState?) {
                publish(controller)
            }
        }

    override fun onListenerConnected() {
        super.onListenerConnected()
        runCatching {
            getSystemService(
                MediaSessionManager::class.java,
            ).addOnActiveSessionsChangedListener(sessionsChanged, ComponentName(this, CaveFmMediaListener::class.java))
        }
        rebindActiveSession()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Intentionally never reads notification content/extras.
    }

    override fun onListenerDisconnected() {
        detachController()
        sensor?.detach()
        runCatching { getSystemService(MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(sessionsChanged) }
        super.onListenerDisconnected()
    }

    private fun rebindActiveSession() {
        val mgr = getSystemService(MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val sessions = runCatching { mgr.getActiveSessions(ComponentName(this, CaveFmMediaListener::class.java)) }.getOrNull().orEmpty()
        val chosen = sessions.firstOrNull { it.packageName != packageName }
        if (chosen?.sessionToken == controller?.sessionToken) return
        detachController()
        sensor?.detach()
        controller = chosen?.also { it.registerCallback(callback) }
        publish(controller)
    }

    private fun detachController() {
        runCatching { controller?.unregisterCallback(callback) }
        controller = null
    }

    private fun publish(ctrl: MediaController?) {
        val meta = ctrl?.metadata ?: return
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        if (title.isBlank()) return
        val dur = meta.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
        val pb = ctrl.playbackState
        val pos = pb?.position?.coerceAtLeast(0L) ?: 0L
        val playing = pb?.state == PlaybackState.STATE_PLAYING
        val id = "${ctrl.packageName}:$artist:$title"
        sensor?.onMediaControllerMetadata(
            TrackInfo(id = id, name = title, artist = artist, durationMs = dur, progressMs = pos, isPlaying = playing),
            packageName = ctrl.packageName,
        )
    }

    companion object {
        @Volatile var sensor: MediaSessionTrackSensor? = null
    }
}
