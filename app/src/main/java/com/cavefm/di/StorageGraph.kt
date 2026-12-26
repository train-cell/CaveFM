package com.cavefm.di

import android.content.Context
import androidx.room.Room
import com.cavefm.brain.RouterStateStore
import com.cavefm.brain.SynthesisBudget
import com.cavefm.core.RedactedLogger
import com.cavefm.core.SecretRedactor
import com.cavefm.core.SecureStorage
import com.cavefm.core.SharedPreferencesStore
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.CaveFmDatabase
import com.cavefm.data.repo.PersonaRepository
import com.cavefm.data.repo.SettingsRepository
import java.io.File
import java.time.ZoneId

/** Storage sub-graph: encrypted secrets, Room DB, settings, logs, and router persistence. */
class StorageGraph(
    context: Context,
    clock: TimeProvider,
    val secureStorage: SecureStorage = SecureStorage.fromContext(context),
) {
    val redactor = SecretRedactor()
    val jsonlLogger = com.cavefm.telemetry.StructuredJsonlLogger(redactor, File(context.filesDir, "logs/cavefm.jsonl"))
    val logger = RedactedLogger(redactor, structured = jsonlLogger)
    val requests = kotlinx.coroutines.channels.Channel<com.cavefm.data.db.RequestEvent>(256)
    val scoreboard = com.cavefm.telemetry.EwmaModelScoreboard()
    val prefsStore = SharedPreferencesStore(context.getSharedPreferences("cavefm_settings", Context.MODE_PRIVATE))
    val settingsRepo = SettingsRepository(prefsStore)
    val routerStateStore = RouterStateStore(prefsStore)
    val synthesisBudget =
        SynthesisBudget(
            store = prefsStore,
            clock = clock,
            zoneId = runCatching { ZoneId.of(settingsRepo.settings.value.timezone) }.getOrDefault(ZoneId.of("UTC")),
        )
    val db: CaveFmDatabase =
        Room
            .databaseBuilder(context, CaveFmDatabase::class.java, CaveFmDatabase.NAME)
            .addMigrations(CaveFmDatabase.UPGRADE_1_2, CaveFmDatabase.UPGRADE_2_3)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()
    val personaRepo = PersonaRepository(db.personaDao())
    val breaksCacheDir = File(context.cacheDir, "breaks")
    val assetsRoot = File(context.filesDir, "assets")
    val savedClipsDir = File(context.filesDir, "saved_clips")
    val soundboardDir = File(context.filesDir, "assets/soundboard")
    val hallOfFame = com.cavefm.features.HallOfFameManager(savedClipsDir)
    val customAudioImporter = com.cavefm.features.CustomAudioImporter(soundboardDir)
    val djMemory = com.cavefm.brain.DjMemoryEngine(prefsStore, clock)
    val callerSeries = com.cavefm.brain.CallerSeriesTracker(prefsStore, clock)
    val scheduleController =
        com.cavefm.radio.BroadcastScheduleController(
            prefsStore,
            clock,
            runCatching { ZoneId.of(settingsRepo.settings.value.timezone) }.getOrDefault(ZoneId.of("UTC")),
        )
    val moodReducer = com.cavefm.radio.MoodMacroReducer()
    val listenerFeedback = com.cavefm.radio.ListenerFeedbackStore(prefsStore, clock)

    fun syncRedactorSecrets() {
        secureStorage.allSecrets().forEach { redactor.register(it) }
    }
}
