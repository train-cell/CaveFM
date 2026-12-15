package com.cavefm.telemetry

import com.cavefm.audio.dsp.ProgramMeter
import com.cavefm.core.SecretRedactor
import com.cavefm.data.db.BreakEvent
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.data.db.RequestEvent
import com.cavefm.data.db.TelemetrySampleEntity
import com.cavefm.domain.model.DeviceHealth
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TelemetrySnapshot
import com.cavefm.radio.AssetHealth
import com.cavefm.radio.AssetInspection
import com.cavefm.radio.MusicSourceType
import com.cavefm.testutil.FakeClock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.PI
import kotlin.math.sin

class HomeLabObservabilityTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun ewmaScoreboardPromotesFasterHealthyModelWithoutBypassingExclusions() {
        val board = EwmaModelScoreboard()
        repeat(5) {
            board.record("k1", "slow-model", latencyMs = 2400L, success = true)
            board.record("k1", "fast-model", latencyMs = 600L, success = true)
        }
        val ranked = board.rankModels(listOf("slow-model", "fast-model"), excluded = emptySet())
        assertEquals("fast-model", ranked.first())

        val statsFast = board.scores().first { it.model == "fast-model" }
        assertEquals(5, statsFast.samples)
        assertEquals(100, statsFast.successPct)
        assertTrue(statsFast.ewmaMs < 1000L)

        // Exclusions / cooldowns are strictly respected
        val withoutFast = board.rankModels(listOf("slow-model", "fast-model"), excluded = setOf("fast-model"))
        assertEquals(listOf("slow-model"), withoutFast)

        // Consecutive failures demote a model
        repeat(3) { board.record("k1", "fast-model", latencyMs = 500L, success = false) }
        val afterFail = board.rankModels(listOf("slow-model", "fast-model"), excluded = emptySet())
        assertEquals("slow-model", afterFail.first())
    }

    @Test
    fun structuredJsonlLoggerRedactsSecretsEmailsAndNewlinesIntoValidJsonLines() {
        val redactor = SecretRedactor().apply { register("MY_TOP_SECRET_KEY_12345") }
        val file = temp.newFile("structured.jsonl")
        val logger = StructuredJsonlLogger(redactor, file)

        logger.log(
            level = "W",
            module = "Spotify",
            breakId = "brk_abc123",
            message = "Token Bearer eyJhbGciOi.test failed for user@example.com with MY_TOP_SECRET_KEY_12345\nsecond line",
        )
        val lines = file.readLines().filter { it.isNotBlank() }
        assertEquals(1, lines.size)
        val parsed = Json.parseToJsonElement(lines.single()).jsonObject
        val msg = parsed["msg"].toString()
        assertFalse("MY_TOP_SECRET_KEY_12345" in msg)
        assertFalse("eyJhbGciOi" in msg)
        assertFalse("user@example.com" in msg)
        assertEquals("\"brk_abc123\"", parsed["breakId"].toString())
        assertEquals(1, logger.filter(module = "Spotify", minLevel = "W").size)
        assertEquals(0, logger.filter(module = "LLM", minLevel = "I").size)
    }

    @Test
    fun readinessMatrixAndStationDoctorAreSourceAwareAndFlagUnknownBatteryCap() {
        val readiness =
            ReadinessEvaluator.evaluate(
                serviceRunning = true,
                outputLost = false,
                btSpeakerName = null,
                sourceType = MusicSourceType.LOCAL_FOLDER,
                spotifyConnected = false,
                aiAvailable = false,
                fallbackCount = 3,
                lastPollEpochMs = 1000L,
            )
        assertTrue(readiness.livenessOk)
        assertTrue("Offline local folder must not require Spotify", readiness.musicSourceOk)
        assertFalse(readiness.aiPoolOk)
        assertTrue(readiness.fallbackReady)
        assertFalse(readiness.btOutputOk)

        val report =
            StationDoctor.diagnose(
                DoctorInput(
                    dozeExempt = false,
                    batteryCapSupported = false,
                    device = DeviceHealth(batteryTempC = 43.0f, diskFreeMb = 250L, btSpeakerName = null),
                    sourceType = MusicSourceType.SPOTIFY,
                    spotifyConnected = false,
                    geminiKeyCount = 0,
                    assets = listOf(AssetInspection("fallback_1", AssetHealth.CORRUPT)),
                ),
            )
        assertTrue(report.checks.any { it.id == "doze" && it.status == CheckStatus.FAIL && it.fixAction == DoctorFixAction.REQUEST_DOZE })
        assertTrue(report.checks.any { it.id == "battery_cap" && it.status == CheckStatus.UNKNOWN })
        assertTrue(
            report.checks.any { it.id == "assets" && it.status == CheckStatus.FAIL && it.fixAction == DoctorFixAction.REBUILD_ASSETS },
        )
        assertTrue(report.checks.any { it.id == "disk" && it.status == CheckStatus.FAIL && it.fixAction == DoctorFixAction.CLEAR_CACHE })
        assertFalse(report.canStartWithLocalOnly)
    }

    @Test
    fun quotaBurnRateAndProgramMeterAndFailureTaxonomyWorkAccurately() {
        val clock = FakeClock(startEpochMs = 1_750_000_000_000L)
        val now = clock.epochMillis()
        val events =
            listOf(
                RequestEvent(timeMs = now - 10 * 60_000L, keyId = "k1", model = "m1", purpose = "LIVE", outcome = "ok", latencyMs = 900),
                RequestEvent(timeMs = now - 20 * 60_000L, keyId = "k1", model = "m1", purpose = "LIVE", outcome = "429", latencyMs = 200),
                RequestEvent(timeMs = now - 2 * 3600_000L, keyId = "k1", model = "m1", purpose = "BATCH", outcome = "ok", latencyMs = 1200),
            )
        val summary = QuotaBurnRateEstimator.estimate(events, now, dailyLimit = 100)
        assertEquals(2, summary.requestsLastHour)
        assertEquals(3, summary.requestsLast24h)
        assertEquals(1, summary.rateLimited24h)
        assertNotNull(summary.estimatedHoursRemaining)

        // Unknown limit returns null remaining hours (UI renders em-dash)
        assertNull(QuotaBurnRateEstimator.estimate(events, now, dailyLimit = null).estimatedHoursRemaining)

        // ProgramMeter precision: silence -> null; 1kHz sine -> finite peak & LUFS
        val silence = ProgramMeter.read(FloatArray(24_000), 24_000)
        assertNull(silence.peakDb)
        assertNull(silence.lufs)
        val tone = FloatArray(48_000) { i -> (0.5 * sin(2 * PI * 1000.0 * i / 48_000)).toFloat() }
        val metered = ProgramMeter.read(tone, 48_000)
        assertNotNull(metered.peakDb)
        assertNotNull(metered.lufs)
        assertTrue(metered.peakDb!! in -6.5f..-5.5f)

        // Failure taxonomy normalizes raw errors to bounded enum
        assertEquals(FailureCause.LLM_TIMEOUT, FailureTaxonomy.classify("llm_timeout"))
        assertEquals(FailureCause.NETWORK_OFFLINE, FailureTaxonomy.classify("Unable to resolve host DNS"))
    }

    @Test
    fun shiftReportWeeklyWrappedAndRedactedIssueDiagnosticsStripPrivateData() {
        val now = 1_750_000_000_000L
        val events =
            listOf(
                BreakEvent(
                    "b1",
                    now - 3600_000,
                    "aired",
                    true,
                    "TRACK_BRIDGE",
                    now - 3595_000,
                    now - 3590_000,
                    now - 3580_000,
                    "live",
                    4000,
                ),
                BreakEvent(
                    "b2",
                    now - 1800_000,
                    "aired",
                    true,
                    "OFFLINE_FALLBACK",
                    now - 1799_000,
                    now - 1798_000,
                    now - 1792_000,
                    "fallback",
                    1000,
                    reason = "tts_timeout",
                ),
                BreakEvent(
                    "b3",
                    now - 900_000,
                    "no_asset",
                    true,
                    "TRACK_BRIDGE",
                    null,
                    null,
                    now - 890_000,
                    null,
                    null,
                    reason = "no_asset",
                ),
            )
        val samples =
            listOf(
                TelemetrySampleEntity(
                    sampledAtEpochMs = now - 4 * 3600_000,
                    batteryPct = 80,
                    batteryTempC = 28f,
                    diskFreeMb = 5000,
                    memoryRssMb = 150,
                    pregenP95Ms = 5000,
                ),
                // 3-hour gap here -> must be reported as gap, NOT filled with zeros!
                TelemetrySampleEntity(
                    sampledAtEpochMs = now - 1 * 3600_000,
                    batteryPct = 80,
                    batteryTempC = 30f,
                    diskFreeMb = 5000,
                    memoryRssMb = 150,
                    pregenP95Ms = 6000,
                ),
            )
        val logs =
            listOf(
                BroadcastLogEntity(
                    createdAtEpochMs = now - 3600_000,
                    shiftId = "echo",
                    personaName = "Echo",
                    segmentType = "TRACK_BRIDGE",
                    prevTrack = "Song A — Daft Punk",
                    nextTrack = "Song B — Massive Attack",
                    transcript = "Late night line",
                    avoidSummary = null,
                    llmModel = "gemini-3.5-flash-lite",
                    llmKeyId = "kf_1",
                    ttsModel = "gemini-3.8-flash-tts",
                    ttsKeyId = "kf_1",
                    llmMs = 1200,
                    ttsMs = 3100,
                    dspMs = 45,
                    durationSec = 14.5f,
                    audioFilePath = null,
                ),
            )
        val report = ShiftAndWeeklyDigest.shiftReport(events, samples, now - 5 * 3600_000, now)
        assertEquals(3, report.scheduledBreaks)
        assertEquals(1, report.originalAired)
        assertEquals(1, report.fallbackAired)
        assertEquals(1, report.missedBreaks)
        assertTrue(report.gapMinutes >= 120)

        val wrapped = ShiftAndWeeklyDigest.weeklyWrapped(logs, samples)
        assertEquals("Echo", wrapped.topDj)
        assertEquals("gemini-3.5-flash-lite", wrapped.fastestModel)
        assertEquals(14.5f, wrapped.totalVoiceSeconds, 0.01f)
        assertTrue("Daft Punk" in wrapped.topArtists)

        // Issue diagnostics (A27) omits email, query, track titles, coordinates, tokens
        val settings = StationSettings(city = "Athens", lat = 37.9838, lon = 23.7275)
        val bundle =
            IssueDiagnosticsBuilder.build(
                appVersion = "2.0.0",
                sourceType = MusicSourceType.LOCAL_FOLDER,
                snapshot = TelemetrySnapshot(),
                settings = settings,
                recentLogs = listOf("user@secret.io query=private_song AIzaSyFakeKey12345678901234567890"),
                includeLogs = true,
            )
        assertFalse("37.9838" in bundle.previewText)
        assertFalse("user@secret.io" in bundle.previewText)
        assertFalse("AIzaSyFakeKey" in bundle.previewText)
        assertFalse("private_song" in bundle.previewText)
    }
}
