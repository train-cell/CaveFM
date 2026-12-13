package com.cavefm.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.cavefm.CaveFmApp
import com.cavefm.MainActivity
import com.cavefm.R
import com.cavefm.domain.model.DirectorPhase
import kotlinx.coroutines.launch

/**
 * 24/7 Foreground Service: owns the Radio Director loop, holds a partial
 * wake lock while active, and drives the ON AIR notification + MediaSession.
 */
class CaveFmService : Service() {
    private val container get() = (application as CaveFmApp).container
    private var wakeLock: PowerManager.WakeLock? = null
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock =
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire()
            }
        startForeground(NOTIFICATION_ID, buildNotification("MONITORING"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        session =
            MediaSession(this, "CaveFmSession").apply {
                setCallback(object : MediaSession.Callback() {})
                isActive = true
            }
        container.appScope.launch {
            container.director.state.collect { state ->
                updateNotification(state)
                updateSession(state)
            }
        }
        container.director.start()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                container.director.stop()
                stopSelf()
            }
            ACTION_FORCE_BREAK -> container.appScope.launch { container.director.forceBreak() }
            ACTION_DROP_STINGER -> container.appScope.launch { container.director.dropStinger() }
            ACTION_TOGGLE_MUTE -> container.director.setMuted(!container.director.state.value.muted)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        session?.isActive = false
        session?.release()
        session = null
        container.director.stop()
        super.onDestroy()
    }

    private fun buildNotification(text: String): Notification {
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat
            .Builder(this, CaveFmApp.CHANNEL_RADIO)
            .setSmallIcon(R.drawable.ic_station)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, getString(R.string.notification_action_force_break), action(ACTION_FORCE_BREAK))
            .addAction(0, getString(R.string.notification_action_mute), action(ACTION_TOGGLE_MUTE))
            .addAction(0, getString(R.string.notification_action_stop), action(ACTION_STOP))
            .build()
    }

    private fun action(actionName: String): PendingIntent =
        PendingIntent.getService(
            this,
            actionName.hashCode(),
            Intent(this, CaveFmService::class.java).setAction(actionName),
            PendingIntent.FLAG_IMMUTABLE,
        )

    private fun updateNotification(state: com.cavefm.radio.DirectorState) {
        val dj = state.activePersona?.name ?: "Cave FM"
        val phase =
            when (state.phase) {
                DirectorPhase.ON_AIR -> "ON AIR"
                DirectorPhase.ARMED -> "ARMED"
                DirectorPhase.PRE_GENERATING -> "PRE-GEN"
                DirectorPhase.MONITORING -> "MONITORING"
                DirectorPhase.STOPPED -> "STOPPED"
            }
        val track = state.currentTrack?.displayName
        val text =
            buildString {
                append("CAVE FM 108.8 — $phase [$dj]")
                if (track != null) append(" — $track")
            }
        getSystemService(android.app.NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun updateSession(state: com.cavefm.radio.DirectorState) {
        val s = session ?: return
        s.setMetadata(
            MediaMetadata
                .Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "CAVE FM 108.8")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, state.activePersona?.name ?: "Cave FM")
                .build(),
        )
        s.setPlaybackState(
            PlaybackState
                .Builder()
                .setState(
                    if (state.phase == DirectorPhase.ON_AIR) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    android.os.SystemClock.elapsedRealtime(),
                    1f,
                ).build(),
        )
    }

    companion object {
        const val ACTION_START = "com.cavefm.action.START"
        const val ACTION_STOP = "com.cavefm.action.STOP"
        const val ACTION_FORCE_BREAK = "com.cavefm.action.FORCE_BREAK"
        const val ACTION_DROP_STINGER = "com.cavefm.action.DROP_STINGER"
        const val ACTION_TOGGLE_MUTE = "com.cavefm.action.TOGGLE_MUTE"
        const val WAKE_LOCK_TAG = "CaveFM:RadioDirectorWakeLock"
        const val NOTIFICATION_ID = 1088

        fun start(context: Context) {
            val intent = Intent(context, CaveFmService::class.java).setAction(ACTION_START)
            androidx.core.content.ContextCompat
                .startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, CaveFmService::class.java).setAction(ACTION_STOP))
        }
    }
}
