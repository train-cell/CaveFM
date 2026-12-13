package com.cavefm.radio

import com.cavefm.data.db.UsedHeadlineDao
import com.cavefm.data.db.UsedHeadlineEntity
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.LanguageMode
import com.cavefm.testutil.FakeClock
import com.cavefm.testutil.FakeKeyValueStore
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ContextEngineTest {
    private lateinit var server: MockWebServer
    private lateinit var engine: ContextEngine
    private lateinit var clock: FakeClock
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var headlines: FakeUsedHeadlineDao

    private class FakeUsedHeadlineDao : UsedHeadlineDao {
        val rows = mutableMapOf<String, UsedHeadlineEntity>()

        override suspend fun insert(headline: UsedHeadlineEntity) {
            rows[headline.headlineHash] = headline
        }

        override suspend fun exists(hash: String): Boolean = rows.containsKey(hash)

        override suspend fun count(): Int = rows.size

        override suspend fun pruneOlderThan(cutoffEpochMs: Long): Int {
            val before = rows.size
            rows.entries.removeAll { it.value.usedAtEpochMs < cutoffEpochMs }
            return before - rows.size
        }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        clock = FakeClock()
        headlines = FakeUsedHeadlineDao()
        settingsRepo = SettingsRepository(FakeKeyValueStore())
        settingsRepo.update {
            it.copy(
                rssFeeds = listOf(server.url("/feed.xml").toString()),
                timezone = "Europe/Athens",
            )
        }
        engine =
            ContextEngine(
                http = OkHttpClient(),
                settingsRepo = settingsRepo,
                usedHeadlines = headlines,
                clock = clock,
                weatherUrl = server.url("/weather").toString(),
            )
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun wmoCodeTranslatesToNaturalGreekAndEnglish() =
        runTest {
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"current":{"temperature_2m":11.2,"weather_code":61}}""",
                ),
            )
            val greek = engine.weather()
            assertTrue("missing temp: $greek", greek.contains("11.2"))
            assertTrue("missing Greek rain label: $greek", greek.contains("βροχή"))

            settingsRepo.update { it.copy(language = LanguageMode.EN) }
            clock.advanceBy(31 * 60 * 1000L)
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"current":{"temperature_2m":18.0,"weather_code":95}}""",
                ),
            )
            val english = engine.weather()
            assertTrue("missing English storm label: $english", english.contains("thunderstorm"))
        }

    @Test
    fun weatherCachePreventsDuplicateHttpFor30MinutesAndDegradesOnError() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"current":{"temperature_2m":20.0,"weather_code":0}}"""))
            server.enqueue(MockResponse().setResponseCode(500))
            val first = engine.weather()
            assertTrue(first.contains("αίθριος"))
            engine.weather()
            assertEquals(1, server.requestCount)
            clock.advanceBy(31 * 60 * 1000L)
            val degraded = engine.weather()
            assertEquals("Stale good weather should survive 500 error", first, degraded)
        }

    @Test
    fun rssHeadlinesParseAndDeduplicateImmediatelyAndAcrossRestarts() =
        runTest {
            val rss =
                """<?xml version="1.0"?><rss><channel>""" +
                    "<item><title>Alpha story</title></item>" +
                    "<item><title>Beta story</title></item>" +
                    "</channel></rss>"
            server.enqueue(MockResponse().setResponseCode(200).setBody(rss))
            server.enqueue(MockResponse().setResponseCode(200).setBody(rss))

            assertEquals(listOf("Alpha story", "Beta story"), engine.headlines())
            engine.markHeadlineUsed("Alpha story")
            // Even within the 30-min cache window, used headline must not repeat.
            assertEquals("Beta story", engine.freshHeadline())

            // Simulated restart with fresh ContextEngine over the same Room DAO.
            val restarted = ContextEngine(OkHttpClient(), settingsRepo, headlines, clock, server.url("/weather").toString())
            assertEquals(listOf("Beta story"), restarted.headlines())
        }
}
