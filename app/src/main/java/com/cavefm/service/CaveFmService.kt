package com.cavefm.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.cavefm.CaveFmApp
import com.cavefm.MainActivity
import com.cavefm.R
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.radio.DirectorState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/**
 * 24/7 Foreground Service: owns the Radio Director loop, holds a partial
 * wake lock while active, stops playback on Bluetooth disconnect
 * (`ACTION_AUDIO_BECOMING_NOISY`), and drives the persistent ON AIR
 * notification without stealing Spotify's MediaSession transport focus.
 */
class CaveFmService : Service() {
    private val container get() = (application as CaveFmApp).container
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var noisyRegistered = false

    private val noisyReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                    container.player.stopActive()
                    container.recordBluetoothDisconnected()
                    container.logger.w("Bluetooth/audio output became noisy — halted active voice playback")
                }
            }
        }

    override fun onCreate() {
        super.onCreate()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock =
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire()
            }
        val fgsType =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification("CAVE FM 108.8 — MONITORING", null),
            fgsType,
        )
        ContextCompat.registerReceiver(
            this,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        noisyRegistered = true
        serviceScope.launch {
            container.director.state
                .distinctUntilChangedBy { listOf(it.phase, it.activePersona?.name, it.currentTrack?.id, it.muted) }
                .collect { state -> updateNotification(state) }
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
            ACTION_FORCE_BREAK -> container.director.forceBreak()
            ACTION_DROP_STINGER -> container.director.dropStinger()
            ACTION_TOGGLE_MUTE -> container.director.setMuted(!container.director.state.value.muted)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        if (noisyRegistered) {
            runCatching { unregisterReceiver(noisyReceiver) }
            noisyRegistered = false
        }
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        container.director.stop()
        super.onDestroy()
    }

    private fun buildNotification(
        title: String,
        subtitle: String?,
    ): Notification {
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
            .setContentTitle(title)
            .setContentText(subtitle ?: getString(R.string.station_frequency))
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

    private fun updateNotification(state: DirectorState) {
        val dj = state.activePersona?.name ?: "Cave FM"
        val phase =
            when (state.phase) {
                DirectorPhase.ON_AIR -> "ON AIR"
                DirectorPhase.ARMED -> "ARMED"
                DirectorPhase.PRE_GENERATING -> "PRE-GEN"
                DirectorPhase.MONITORING -> "MONITORING"
                DirectorPhase.STOPPED -> "STOPPED"
            }
        val title = "CAVE FM 108.8 — $phase [$dj]"
        val subtitle = state.currentTrack?.displayName ?: if (state.muted) "AI Breaks Muted" else "Waiting for Spotify"
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(title, subtitle))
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
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, CaveFmService::class.java).setAction(ACTION_STOP))
        }
    }
}
