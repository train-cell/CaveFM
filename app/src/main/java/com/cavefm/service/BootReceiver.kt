package com.cavefm.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.cavefm.CaveFmApp

/** Auto-starts the station after boot when the user enabled it in Settings. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val container = (context.applicationContext as CaveFmApp).container
        if (container.settingsRepo.settings.value.autoStartOnBoot) {
            CaveFmService.start(context)
        }
    }
}
