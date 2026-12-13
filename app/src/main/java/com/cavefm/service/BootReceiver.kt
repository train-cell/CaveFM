package com.cavefm.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.cavefm.CaveFmApp
import com.cavefm.MainActivity
import com.cavefm.R

/**
 * Auto-starts the station after boot when the user enabled it in Settings.
 * On Android 12–16+, catches foreground-service start restrictions gracefully
 * and posts a 1-tap resume notification instead of crashing.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as? CaveFmApp ?: return
        if (!app.container.settingsRepo.settings.value.autoStartOnBoot) return
        runCatching {
            CaveFmService.start(context)
        }.onFailure { err ->
            app.container.logger.w("Boot FGS start restricted by OS; posting resume notification", err)
            postResumeNotification(context)
        }
    }

    private fun postResumeNotification(context: Context) {
        val open =
            PendingIntent.getActivity(
                context,
                BOOT_NOTIFICATION_ID,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat
                .Builder(context, CaveFmApp.CHANNEL_RADIO)
                .setSmallIcon(R.drawable.ic_station)
                .setContentTitle("Cave FM Rebooted")
                .setContentText("Tap to resume 24/7 autonomous broadcast")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        context.getSystemService(NotificationManager::class.java)?.notify(BOOT_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val BOOT_NOTIFICATION_ID = 1089
    }
}
