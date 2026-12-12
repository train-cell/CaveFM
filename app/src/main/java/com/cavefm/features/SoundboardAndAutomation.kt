package com.cavefm.features

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import com.cavefm.CaveFmApp
import com.cavefm.R
import com.cavefm.audio.dsp.BroadcastDspChain
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.FxPreset
import com.cavefm.radio.LivePlaybackPriorityGate
import com.cavefm.radio.MoodMacroReducer
import com.cavefm.radio.PreviewPlaybackResult
import com.cavefm.radio.StationMoodPreset
import com.cavefm.service.CaveFmService
import com.cavefm.service.StationCommand
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest

data class AudioImportResult(
    val ok: Boolean,
    val file: File? = null,
    val durationSec: Float = 0f,
    val error: String? = null,
)

/**
 * Custom Audio Asset Importer & Personal Soundboard (`FEA-11`).
 * Validates MIME, disk space, WAV structure, and max duration (30s), masters
 * atomically into `filesDir/assets/soundboard/`, and respects live audio priority.
 */
class CustomAudioImporter(
    private val soundboardDir: File,
    private val minFreeDiskMb: Long = 50L,
    private val maxDurationSec: Float = 30.0f,
) {
    fun importWav(
        label: String,
        mimeType: String,
        bytes: ByteArray,
        freeDiskMb: Long,
    ): AudioImportResult {
        if (mimeType.lowercase() !in ALLOWED_MIMES) return AudioImportResult(ok = false, error = "unsupported_mime")
        if (freeDiskMb < minFreeDiskMb) return AudioImportResult(ok = false, error = "low_disk")
        val decoded = runCatching { WavCodec.decode(bytes) }.getOrElse { return AudioImportResult(ok = false, error = "invalid_audio") }
        if (decoded.samples.isEmpty()) return AudioImportResult(ok = false, error = "invalid_audio")
        if (decoded.durationSec > maxDurationSec) return AudioImportResult(ok = false, error = "duration_exceeded")

        soundboardDir.mkdirs()
        val slug =
            label
                .trim()
                .lowercase()
                .take(96)
                .map { if (it.isLetterOrDigit() || it == '-')it else '_' }
                .joinToString("")
                .ifBlank { "clip" }
        val target = File(soundboardDir, "$slug.wav")
        val tmp = File.createTempFile("clip-", ".part", soundboardDir)
        return try {
            val pcm =
                FloatArray(decoded.samples.size / decoded.channels) { i ->
                    if (decoded.channels ==
                        2
                    ) {
                        (decoded.samples[i * 2].toInt() + decoded.samples[i * 2 + 1]) / 65536f
                    } else {
                        decoded.samples[i] / 32768f
                    }
                }
            val mastered = BroadcastDspChain.process(pcm, decoded.sampleRate, FxPreset.FM_BROADCAST)
            val shorts = ShortArray(mastered.size) { (mastered[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
            tmp.writeBytes(WavCodec.encode(shorts, decoded.sampleRate))
            java.nio.file.Files.move(
                tmp.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
            AudioImportResult(ok = true, file = target, durationSec = decoded.durationSec)
        } finally {
            tmp.delete()
        }
    }

    fun listClips(): List<File> = soundboardDir.listFiles { f -> f.extension == "wav" }?.sortedBy { it.name }.orEmpty()

    suspend fun playClip(
        file: File,
        gate: LivePlaybackPriorityGate,
    ): PreviewPlaybackResult {
        if (!file.exists()) return PreviewPlaybackResult(success = false, rejectedReason = "missing_file")
        val wav =
            runCatching { WavCodec.decode(file.readBytes()) }.getOrNull()
                ?: return PreviewPlaybackResult(success = false, rejectedReason = "invalid_audio")
        val pcm = FloatArray(wav.samples.size) { wav.samples[it] / 32768f }
        return gate.playPreview(pcm, wav.sampleRate)
    }

    companion object {
        private val ALLOWED_MIMES = setOf("audio/wav", "audio/x-wav", "audio/wave", "audio/mpeg")
    }
}

data class AutomationDecision(
    val allowed: Boolean,
    val action: String = "",
    val value: String? = null,
    val reason: String? = null,
)

/** Opt-in local Intent automation policy (`FEA-12`), OFF by default with token verification. */
class AutomationCommandPolicy(
    private val enabledProvider: () -> Boolean,
    private val tokenProvider: () -> String,
) {
    fun validate(
        action: String?,
        providedToken: String?,
        value: String?,
    ): AutomationDecision {
        if (!enabledProvider()) return AutomationDecision(false, reason = "automation_disabled")
        val expected = tokenProvider().trim()
        val actual = providedToken?.trim().orEmpty()
        if (expected.isBlank() || actual.isBlank() || !MessageDigest.isEqual(expected.toByteArray(), actual.toByteArray())) {
            return AutomationDecision(false, reason = "unauthorized")
        }
        val act = action.orEmpty()
        if (act !in ALLOWED_ACTIONS) return AutomationDecision(false, reason = "unknown_action")
        if (act == ACTION_SET_MOOD && StationMoodPreset.entries.none { it.name == value }) {
            return AutomationDecision(false, reason = "invalid_mood")
        }
        if (act == ACTION_SHOUTOUT && value.isNullOrBlank()) {
            return AutomationDecision(false, reason = "empty_shoutout")
        }
        return AutomationDecision(true, action = act, value = value?.take(240))
    }

    companion object {
        const val ACTION_START = "com.cavefm.ACTION_START"
        const val ACTION_STOP = "com.cavefm.ACTION_STOP"
        const val ACTION_TRIGGER_BREAK = "com.cavefm.ACTION_TRIGGER_BREAK"
        const val ACTION_SHOUTOUT = "com.cavefm.ACTION_SHOUTOUT"
        const val ACTION_SET_MOOD = "com.cavefm.ACTION_SET_MOOD"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_VALUE = "value"

        val ALLOWED_ACTIONS = setOf(ACTION_START, ACTION_STOP, ACTION_TRIGGER_BREAK, ACTION_SHOUTOUT, ACTION_SET_MOOD)
    }
}

/** Local BroadcastReceiver for Home Assistant / Tasker / NFC triggers (`FEA-12`). */
class CaveFmAutomationReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext as? CaveFmApp ?: return
        val c = app.container
        val policy = AutomationCommandPolicy({ c.settingsRepo.settings.value.automationEnabled }, { c.secureStorage.automationToken })
        val decision =
            policy.validate(
                intent.action,
                intent.getStringExtra(AutomationCommandPolicy.EXTRA_TOKEN),
                intent.getStringExtra(AutomationCommandPolicy.EXTRA_VALUE),
            )
        if (!decision.allowed) return
        when (decision.action) {
            AutomationCommandPolicy.ACTION_START -> CaveFmService.dispatch(context, StationCommand.START)
            AutomationCommandPolicy.ACTION_STOP -> CaveFmService.dispatch(context, StationCommand.STOP)
            AutomationCommandPolicy.ACTION_TRIGGER_BREAK -> CaveFmService.dispatch(context, StationCommand.FORCE_BREAK)
            AutomationCommandPolicy.ACTION_SET_MOOD -> {
                val preset = StationMoodPreset.entries.firstOrNull { it.name == decision.value } ?: return
                c.settingsRepo.update { MoodMacroReducer().apply(it, preset) }
            }
            AutomationCommandPolicy.ACTION_SHOUTOUT -> {
                val text = decision.value ?: return
                val pending = goAsync()
                c.appScope.launch {
                    try {
                        c.shoutoutSource.insert(
                            com.cavefm.domain.model.ShoutoutItem(
                                sender = "Automation",
                                message = text,
                                createdAtEpochMs = c.clock.epochMillis(),
                            ),
                        )
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}

/** 5-second Talkover Gain Calibration session (`FEA-15`) with safe Cancel rollback. */
class TalkoverCalibrationSession(
    val initialGainDb: Float,
) {
    var previewGainDb: Float = initialGainDb
        private set

    fun adjustGain(db: Float) {
        previewGainDb = db.coerceIn(-6f, 6f)
    }

    fun cancel(): Float {
        previewGainDb = initialGainDb
        return initialGainDb
    }

    fun commit(): Float = previewGainDb
}

/** Quick Settings Tile (`FEA-15`): toggles CaveFM through single CaveFmService owner. */
class CaveFmTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val app = application as? CaveFmApp ?: return
        val active = app.container.director.state.value.phase != DirectorPhase.STOPPED
        qsTile?.apply {
            state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = app.container.settingsRepo.settings.value.stationName
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val app = application as? CaveFmApp ?: return
        val active = app.container.director.state.value.phase != DirectorPhase.STOPPED
        CaveFmService.dispatch(applicationContext, if (active) StationCommand.STOP else StationCommand.START)
        qsTile?.apply {
            state = if (active) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            updateTile()
        }
    }
}

/** Home-screen widget (`FEA-15`): Start/Stop, Force Break, Mute AI via CaveFmService. */
class CaveFmWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.cavefm_widget)
            views.setOnClickPendingIntent(R.id.widget_start, serviceIntent(context, StationCommand.START, 1))
            views.setOnClickPendingIntent(R.id.widget_break, serviceIntent(context, StationCommand.FORCE_BREAK, 2))
            views.setOnClickPendingIntent(R.id.widget_mute, serviceIntent(context, StationCommand.TOGGLE_MUTE, 3))
            views.setOnClickPendingIntent(R.id.widget_stop, serviceIntent(context, StationCommand.STOP, 4))
            appWidgetManager.updateAppWidget(id, views)
        }
    }

    private fun serviceIntent(
        context: Context,
        cmd: StationCommand,
        code: Int,
    ): PendingIntent =
        PendingIntent.getService(
            context,
            code,
            Intent(context, CaveFmService::class.java).setAction("com.cavefm.action." + cmd.name),
            PendingIntent.FLAG_IMMUTABLE,
        )
}
