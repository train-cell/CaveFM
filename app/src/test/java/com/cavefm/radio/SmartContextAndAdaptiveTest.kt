package com.cavefm.radio

import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.TrackInfo
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SmartContextAndAdaptiveTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun outroTalkoverRespects10sBoundaryPauseSeekAndDedicationTarget() {
        val cue =
            ArmedBreak(
                armedForTrackId = "t1",
                segmentType = SegmentType.TRACK_BRIDGE,
                filePath = "/tmp/a.wav",
                transcript = "hi",
                personaName = "Static",
                llmModel = "m",
                ttsModel = "t",
                llmKeyId = "k",
                ttsKeyId = "k",
                llmMs = 1,
                ttsMs = 1,
                dspMs = 1,
                durationSec = 6f,
            )
        val t10001 = TrackInfo("t1", "Song", "Artist", durationMs = 200_000, progressMs = 189_999, isPlaying = true)
        val t10000 = TrackInfo("t1", "Song", "Artist", durationMs = 200_000, progressMs = 190_000, isPlaying = true)
        val paused = t10000.copy(isPlaying = false)

        assertFalse(DirectorReducer.shouldFireOutro(cue, t10001, nextTrack = null, enabled = true))
        assertTrue(DirectorReducer.shouldFireOutro(cue, t10000, nextTrack = null, enabled = true))
        assertFalse(DirectorReducer.shouldFireOutro(cue, paused, nextTrack = null, enabled = true))
        assertFalse(DirectorReducer.shouldFireOutro(cue, t10000, nextTrack = null, enabled = false))

        // Targeted dedication must verify upcoming track matches targetUri before firing during outro
        val targeted = cue.copy(segmentType = SegmentType.LISTENER_SHOUTOUT, targetUri = "spotify:track:t2")
        val wrongNext = TrackInfo("t3", "Other", "Band", durationMs = 180_000, progressMs = 0, isPlaying = false)
        val rightNext = TrackInfo("t2", "Target", "Band", durationMs = 180_000, progressMs = 0, isPlaying = false)
        assertFalse(DirectorReducer.shouldFireOutro(targeted, t10000, wrongNext, enabled = true))
        assertTrue(DirectorReducer.shouldFireOutro(targeted, t10000, rightNext, enabled = true))
    }

    @Test
    fun listeningBehaviorTracks3ArtistStreakAndEarlySkipWithoutDoubleCountingPolls() {
        val tracker = ListeningBehaviorTracker()
        val a1 = TrackInfo("1", "Track 1", "Daft Punk", durationMs = 200_000, progressMs = 10_000, isPlaying = true)
        tracker.onPoll(a1, allowsAiMetadata = true)
        tracker.onPoll(a1.copy(progressMs = 20_000), allowsAiMetadata = true) // same poll -> no duplicate count
        assertEquals(1, tracker.artistStreak)
        assertFalse(tracker.lastTrackSkippedEarly)

        // Early skip (<25% progress) into 2nd track by same artist
        val a2 = TrackInfo("2", "Track 2", "Daft Punk", durationMs = 200_000, progressMs = 180_000, isPlaying = true)
        tracker.onPoll(a2, allowsAiMetadata = true)
        assertTrue(tracker.lastTrackSkippedEarly)
        assertEquals(2, tracker.artistStreak)

        // Natural finish (>80%) into 3rd track by same artist
        val a3 = TrackInfo("3", "Track 3", "Daft Punk", durationMs = 200_000, progressMs = 5_000, isPlaying = true)
        tracker.onPoll(a3, allowsAiMetadata = true)
        assertFalse(tracker.lastTrackSkippedEarly)
        assertEquals(3, tracker.artistStreak)

        // Metadata restricted -> hides artist streak from AI prompt summary
        assertNull(tracker.promptHint(allowsAiMetadata = false))
        assertNotNull(tracker.promptHint(allowsAiMetadata = true))
    }

    @Test
    fun openMeteoGeocoderReturnsChoicesAndZeroResultGracefully() =
        runTest {
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {"results":[
                      {"name":"Athens","country":"Greece","latitude":37.9838,"longitude":23.7275,"timezone":"Europe/Athens"},
                      {"name":"Athens","country":"United States","latitude":33.9519,"longitude":-83.3576,"timezone":"America/New_York"}
                    ]}
                    """.trimIndent(),
                ),
            )
            val geocoder = OpenMeteoGeocoder(OkHttpClient(), server.url("/search").toString())
            val candidates = geocoder.search("Athens")
            assertEquals(2, candidates.size)
            assertEquals("Europe/Athens", candidates[0].timezone)

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{}"""))
            assertTrue(geocoder.search("NowhereCity").isEmpty())
        }

    @Test
    fun adaptiveDeadlineComputes25sFloorAnd36sBudgetAndShadowEvaluatorCountsMissedVsWasted() {
        val evaluator = AdaptivePregenShadowEvaluator(minSamples = 5)
        // Below minSamples -> returns null (keep fixed ratio)
        assertNull(evaluator.recommendedLeadMs(p95Ms = 20_000L, sampleCount = 3))
        assertEquals(36_000L, evaluator.recommendedLeadMs(p95Ms = 20_000L, sampleCount = 10))
        assertEquals(25_000L, evaluator.recommendedLeadMs(p95Ms = 5_000L, sampleCount = 10))

        evaluator.observeTrack(
            durationMs = 90_000L,
            actualPregenMs = 30_000L,
            fixedRatio = 0.65f,
            adaptiveLeadMs = 36_000L,
            skippedBeforeEnd = false,
        )
        // Fixed 65% leaves 31.5s >= 30s (hit), adaptive leaves 36s >= 30s (hit)
        assertEquals(0, evaluator.fixedMissed)
        assertEquals(0, evaluator.adaptiveMissed)

        // Short 75s track with 30s pregen: fixed 65% leaves 26.25s -> MISS! Adaptive 36s -> HIT!
        evaluator.observeTrack(
            durationMs = 75_000L,
            actualPregenMs = 30_000L,
            fixedRatio = 0.65f,
            adaptiveLeadMs = 36_000L,
            skippedBeforeEnd = false,
        )
        assertEquals(1, evaluator.fixedMissed)
        assertEquals(0, evaluator.adaptiveMissed)
    }

    @Test
    fun handoverAndDebateCoordinatorsEnforceOncePerWindowAndPriority() {
        val clock = FakeClock()
        val store = FakeKeyValueStore()
        val staticDj = DjPersona(name = "Static", startHour = 7, endHour = 15, voiceName = "Charon")
        val echoDj = DjPersona(name = "Echo", startHour = 23, endHour = 7, voiceName = "Enceladus")

        val handover = ShiftHandoverCoordinator.plan(outgoing = echoDj, incoming = staticDj, approvedNote = "Night ran smooth.")
        assertTrue(handover.twoSpeaker)
        assertEquals("Enceladus", handover.outgoingVoice)
        assertEquals("Charon", handover.incomingVoice)
        assertEquals("Night ran smooth.", handover.approvedNote)

        // Single-DJ fallback when no outgoing DJ exists
        val solo = ShiftHandoverCoordinator.plan(outgoing = null, incoming = staticDj, approvedNote = null)
        assertFalse(solo.twoSpeaker)

        // Hourly debate scheduler: max once/hour across restarts, defers to handover
        val debate = HourlyDebateScheduler(store, clock)
        assertFalse(debate.isDue(enabled = true, handoverPending = true, rosterSize = 2))
        assertTrue(debate.isDue(enabled = true, handoverPending = false, rosterSize = 2))
        debate.markAired()
        assertFalse(debate.isDue(enabled = true, handoverPending = false, rosterSize = 2))

        // Survives restart within same hour
        val reloaded = HourlyDebateScheduler(store, clock)
        assertFalse(reloaded.isDue(enabled = true, handoverPending = false, rosterSize = 2))
        clock.advanceBy(61 * 60_000L)
        assertTrue(reloaded.isDue(enabled = true, handoverPending = false, rosterSize = 2))
    }

    @Test
    fun curatedRssPacksParseRssAndAtomCleanHtmlAndRejectXxe() {
        assertEquals(6, CuratedRssPacks.categories.size)
        val atomXml =
            """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry><title>&lt;b&gt;New AI Chip&lt;/b&gt; Launches &amp; Breaks Records</title></entry>
              <entry><title>New AI Chip Launches &amp; Breaks Records</title></entry>
            </feed>
            """.trimIndent()
        val parsed = SafeFeedParser.parse(atomXml.toByteArray())
        assertEquals(listOf("New AI Chip Launches & Breaks Records"), parsed)

        val xxeXml =
            """
            <?xml version="1.0"?>
            <!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <rss><channel><item><title>&xxe;</title></item></channel></rss>
            """.trimIndent()
        val xxeParsed = SafeFeedParser.parse(xxeXml.toByteArray())
        assertTrue(xxeParsed.none { "root:" in it })
    }
}
