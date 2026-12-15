package com.cavefm.radio

import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.telemetry.TelemetryCollector
import com.cavefm.testutil.FakeAudioPlayer
import com.cavefm.testutil.FakeBreakFactory
import com.cavefm.testutil.FakeBroadcastLogDao
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeContextProvider
import com.cavefm.testutil.FakeFallbackSource
import com.cavefm.testutil.FakeKeyValueStore
import com.cavefm.testutil.FakeMusicSource
import com.cavefm.testutil.FakeShoutoutSource
import com.cavefm.testutil.TestFixtures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ReplayStep(
    val tMs: Long,
    val cmd: String,
    val trackId: String? = null,
    val progressMs: Long = 0L,
    val durationMs: Long = 200_000L,
    val isPlaying: Boolean = true,
)

@Serializable
data class ReplayScenario(
    val name: String,
    val events: List<ReplayStep>,
)

data class ReplayOutcome(
    val name: String,
    val plays: Int,
    val finalPhase: DirectorPhase,
    val finalArmedTrackId: String?,
    val missedDeadlines: Int,
)

/** Replays symbolic JSON incident fixtures through DirectorFakes without any user logs. */
@OptIn(ExperimentalCoroutinesApi::class)
object IncidentReplayer {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun replay(
        fixtureJson: String,
        scope: TestScope,
    ): ReplayOutcome {
        val scenario = json.decodeFromString(ReplayScenario.serializer(), fixtureJson)
        val clock = FakeClock()
        val music = FakeMusicSource()
        val queue = FakeShoutoutSource().apply { pending.add(ShoutoutItem(id = 1, sender = "Demo", message = "Hi")) }
        val audio = FakeAudioPlayer()
        val stats = TelemetryCollector()
        val director =
            RadioDirector(
                music = music,
                personas =
                    object : PersonaSource {
                        override suspend fun all() = listOf(TestFixtures.persona())
                    },
                context = FakeContextProvider(),
                breaks = FakeBreakFactory(),
                fallbacks = FakeFallbackSource(),
                shoutouts = queue,
                logDao = FakeBroadcastLogDao(),
                player = audio,
                settingsRepo = SettingsRepository(FakeKeyValueStore()),
                clock = clock,
                scope = scope,
                telemetry = stats,
            )
        var lastT = 0L
        for (step in scenario.events) {
            val dt = (step.tMs - lastT).coerceAtLeast(0L)
            if (dt > 0) clock.advanceBy(dt)
            lastT = step.tMs
            when (step.cmd.uppercase()) {
                "TRACK" -> {
                    music.track =
                        TestFixtures.track(
                            id = requireNotNull(step.trackId),
                            durationMs = step.durationMs,
                            progressMs = step.progressMs,
                            isPlaying = step.isPlaying,
                        )
                    director.pollOnce()
                }
                "MUTE" -> director.setMuted(true)
                "UNMUTE" -> director.setMuted(false)
                "STOP" -> director.stop()
                "FORCE_BREAK" -> {
                    director.forceBreak()
                    director.pollOnce()
                }
            }
            scope.runCurrent()
        }
        return ReplayOutcome(
            name = scenario.name,
            plays = audio.plays.size,
            finalPhase = director.state.value.phase,
            finalArmedTrackId =
                director.state.value.armed
                    ?.armedForTrackId,
            missedDeadlines = stats.snapshot.value.pregenMissedDeadlines,
        )
    }
}
