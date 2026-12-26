package com.cavefm.service

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import com.cavefm.music.PlaybackCommand
import com.cavefm.radio.DirectorState
import kotlinx.coroutines.CoroutineScope

/**
 * NEW-09: Lock-screen / headset MediaSession ONLY for app-owned local playback.
 * Never activates for Spotify or external MediaSession players; releases cleanly
 * on Stop or source switch; respects [hide] to keep titles & dedications private.
 */
class MediaSessionControl(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onCommand: (PlaybackCommand) -> Unit,
    private val onStopStation: () -> Unit,
) {
    private var session: MediaSession? = null

    val isActive: Boolean get() = session?.isActive == true
    val sessionToken: MediaSession.Token? get() = session?.sessionToken

    fun ensure() {
        if (session != null) return
        val s = MediaSession(context, "CaveFM")
        s.setCallback(
            object : MediaSession.Callback() {
                override fun onPlay() = onCommand(PlaybackCommand.PLAY)

                override fun onPause() = onCommand(PlaybackCommand.PAUSE)

                override fun onSkipToNext() = onCommand(PlaybackCommand.NEXT)

                override fun onSkipToPrevious() = onCommand(PlaybackCommand.PREVIOUS)

                override fun onStop() = onStopStation()
            },
        )
        s.isActive = true
        session = s
    }

    fun update(
        state: DirectorState,
        hide: Boolean,
    ) {
        val s = session ?: return
        val track = state.currentTrack
        val playing = track?.isPlaying == true
        val actions =
            PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                PlaybackState.ACTION_STOP
        s.setPlaybackState(
            PlaybackState
                .Builder()
                .setActions(actions)
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    track?.progressMs ?: 0L,
                    if (playing) 1f else 0f,
                ).build(),
        )
        // NEW-09: Never place dedications on the lock screen; hide titles when privacy toggle is ON.
        s.setMetadata(
            MediaMetadata
                .Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, if (hide) "Cave FM" else track?.name.orEmpty())
                .putString(MediaMetadata.METADATA_KEY_ARTIST, if (hide) "" else track?.artist.orEmpty())
                .putLong(MediaMetadata.METADATA_KEY_DURATION, track?.durationMs ?: 0L)
                .build(),
        )
    }

    fun release() {
        session?.isActive = false
        session?.release()
        session = null
    }

    /** NEW-09: Foreground notification with private lock-screen version & MediaStyle ONLY for local playback. */
    fun buildServiceNotification(
        title: String,
        subtitle: String?,
        stationIdentity: String,
        ownMediaSession: Boolean,
        hideTitles: Boolean,
        contentIntent: android.app.PendingIntent,
        forceBreakIntent: android.app.PendingIntent,
        muteIntent: android.app.PendingIntent,
        stopIntent: android.app.PendingIntent,
    ): android.app.Notification {
        val publicNote =
            androidx.core.app.NotificationCompat
                .Builder(context, com.cavefm.CaveFmApp.CHANNEL_RADIO)
                .setSmallIcon(com.cavefm.R.drawable.ic_station)
                .setContentTitle(stationIdentity)
                .setContentText(context.getString(com.cavefm.R.string.station_frequency))
                .setOngoing(true)
                .setSilent(true)
                .build()
        val note =
            androidx.core.app.NotificationCompat
                .Builder(context, com.cavefm.CaveFmApp.CHANNEL_RADIO)
                .setSmallIcon(com.cavefm.R.drawable.ic_station)
                .setContentTitle(title)
                .setContentText(subtitle ?: context.getString(com.cavefm.R.string.station_frequency))
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setSilent(true)
                .setVisibility(
                    if (hideTitles) {
                        androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE
                    } else {
                        androidx.core.app.NotificationCompat.VISIBILITY_PUBLIC
                    },
                ).setPublicVersion(publicNote)
                .addAction(0, context.getString(com.cavefm.R.string.notification_action_force_break), forceBreakIntent)
                .addAction(0, context.getString(com.cavefm.R.string.notification_action_mute), muteIntent)
                .addAction(0, context.getString(com.cavefm.R.string.notification_action_stop), stopIntent)
                .build()
        return if (ownMediaSession && sessionToken != null) {
            android.app.Notification.Builder
                .recoverBuilder(context, note)
                .setStyle(
                    android.app.Notification
                        .MediaStyle()
                        .setMediaSession(sessionToken),
                ).build()
        } else {
            note
        }
    }

    fun formatTitleAndSubtitle(
        identity: String,
        state: DirectorState,
        hideTitles: Boolean,
    ): Pair<String, String> {
        val dj = state.activePersona?.name ?: "Cave FM"
        val phase =
            when (state.phase) {
                com.cavefm.domain.model.DirectorPhase.ON_AIR -> context.getString(com.cavefm.R.string.mic)
                com.cavefm.domain.model.DirectorPhase.ARMED -> context.getString(com.cavefm.R.string.ready_cue)
                com.cavefm.domain.model.DirectorPhase.PRE_GENERATING -> context.getString(com.cavefm.R.string.preparing_cue)
                com.cavefm.domain.model.DirectorPhase.MONITORING -> context.getString(com.cavefm.R.string.music)
                com.cavefm.domain.model.DirectorPhase.STOPPED -> context.getString(com.cavefm.R.string.standby)
            }
        val subtitle =
            when {
                state.outputLost -> context.getString(com.cavefm.R.string.lost)
                state.muted -> context.getString(com.cavefm.R.string.music_only)
                hideTitles -> context.getString(com.cavefm.R.string.station_frequency)
                else -> state.currentTrack?.displayName ?: context.getString(com.cavefm.R.string.wait_track)
            }
        return "$identity — $phase [$dj]" to subtitle
    }
}
