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
    private var mediaControl: MediaSessionControl? = null

    private val noisyReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                    container.recordBluetoothDisconnected()
                    container.director.setOutputLost(true)
                    serviceScope.launch { container.radio.transport.pauseForOutputLoss() }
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
            buildNotification(identity(), null),
            fgsType,
        )
        ContextCompat.registerReceiver(
            this,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        noisyRegistered = true
        mediaControl =
            MediaSessionControl(
                context = this,
                scope = serviceScope,
                onCommand = { cmd -> container.radio.transport.let { t -> serviceScope.launch { t.control(cmd) } } },
                onStopStation = { stop(this@CaveFmService) },
            )
        serviceScope.launch {
            kotlinx.coroutines.flow
                .combine(
                    container.director.state.distinctUntilChangedBy {
                        listOf(it.phase, it.activePersona?.name, it.currentTrack?.id, it.currentTrack?.isPlaying, it.muted, it.outputLost)
                    },
                    container.settingsRepo.settings.distinctUntilChangedBy { it.lockScreenHideTitles },
                ) { state, settings -> state to settings.lockScreenHideTitles }
                .collect { (state, hideTitles) ->
                    val ownSession =
                        state.phase != DirectorPhase.STOPPED &&
                            container.radio.musicSource.type == com.cavefm.radio.MusicSourceType.LOCAL_FOLDER
                    if (ownSession) {
                        mediaControl?.ensure()
                        mediaControl?.update(state, hideTitles)
                    } else {
                        mediaControl?.release()
                    }
                    updateNotification(state, ownSession, hideTitles)
                }
        }
        serviceScope.launch {
            val timer = container.storage.scheduleController
            var fading = false
            while (true) {
                val left = timer.sleepRemainingMs()
                if (left == 0L) {
                    timer.sleep(0)
                    stop(this@CaveFmService)
                    break
                }
                if (left != null && left < 30000) {
                    container.radio.transport.volume(left / 30000f)
                    fading = true
                } else if (fading) {
                    container.radio.transport.volume(1f)
                    fading = false
                }
                kotlinx.coroutines.delay(500)
            }
        }
        serviceScope.launch(Dispatchers.IO) {
            while (true) {
                try {
                    container.director.maintain()
                    com.cavefm.di.EventPersistence.pruneAll(
                        container.db,
                        container.clock.epochMillis(),
                        container.settingsRepo.settings.value.historyRetentionDays,
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    container.logger.w("Maintenance failed")
                }
                kotlinx.coroutines.delay(3_600_000L)
            }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val cmd =
            if (intent == null) {
                StationCommand.START
            } else {
                StationCommand.entries.firstOrNull {
                    intent.action == "com.cavefm.action." + it.name
                }
            }
        val stopped = container.director.state.value.phase == DirectorPhase.STOPPED
        if (cmd == null || cmd == StationCommand.STOP || (stopped && cmd != StationCommand.START)) {
            if (cmd == StationCommand.STOP) {
                container.clearOutputResume()
                container.radio.transport.stop()
                container.director.stop()
            }
            if (stopped &&
                cmd != null &&
                cmd in setOf(StationCommand.TOGGLE_MUTE, StationCommand.BROADCASTER, StationCommand.CONFIRM_OUTPUT)
            ) {
                if (cmd == StationCommand.CONFIRM_OUTPUT)container.confirmOutput()
                container.director.execute(cmd, intent?.getStringExtra("value"))
            }
            if (stopped || cmd == StationCommand.STOP) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (cmd == StationCommand.START)container.radio.transport.start()
        if (cmd == StationCommand.CONFIRM_OUTPUT) container.confirmOutput()
        container.director.execute(cmd, intent?.getStringExtra("value"))
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        container.radio.transport.stop()
        container.storage.scheduleController.sleep(0)
        serviceScope.cancel()
        mediaControl?.release()
        mediaControl = null
        if (noisyRegistered) {
            runCatching { unregisterReceiver(noisyReceiver) }
            noisyRegistered = false
        }
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        if (container.director.state.value.phase != DirectorPhase.STOPPED)container.director.stop()
        super.onDestroy()
    }

    private fun buildNotification(
        title: String,
        subtitle: String?,
        ownMediaSession: Boolean = false,
        hideTitles: Boolean = false,
    ): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val mc = mediaControl
        if (mc != null) {
            return mc.buildServiceNotification(
                title,
                subtitle,
                identity(),
                ownMediaSession,
                hideTitles,
                open,
                action(ACTION_FORCE_BREAK),
                action(ACTION_TOGGLE_MUTE),
                action(ACTION_STOP),
            )
        }
        return NotificationCompat
            .Builder(this, CaveFmApp.CHANNEL_RADIO)
            .setSmallIcon(R.drawable.ic_station)
            .setContentTitle(title)
            .setContentText(subtitle ?: getString(R.string.station_frequency))
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun action(actionName: String): PendingIntent =
        PendingIntent.getService(
            this,
            actionName.hashCode(),
            Intent(this, CaveFmService::class.java).setAction(actionName),
            PendingIntent.FLAG_IMMUTABLE,
        )

    private fun identity() =
        container.settingsRepo.settings.value
            .let { it.stationName + " " + it.frequency }

    private fun updateNotification(
        state: DirectorState,
        ownMediaSession: Boolean = false,
        hideTitles: Boolean = container.settingsRepo.settings.value.lockScreenHideTitles,
    ) {
        val (title, subtitle) =
            mediaControl?.formatTitleAndSubtitle(identity(), state, hideTitles)
                ?: (identity() to getString(R.string.station_frequency))
        getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION_ID,
            buildNotification(title, subtitle, ownMediaSession, hideTitles),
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

        fun dispatch(
            context: Context,
            command: StationCommand,
            value: String? = null,
        ) {
            val intent = Intent(context, CaveFmService::class.java).setAction("com.cavefm.action." + command.name).putExtra("value", value)
            if (command == StationCommand.START) ContextCompat.startForegroundService(context, intent) else context.startService(intent)
        }

        fun start(context: Context) {
            val intent = Intent(context, CaveFmService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, CaveFmService::class.java).setAction(ACTION_STOP))
        }
    }
}
