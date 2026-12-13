package com.cavefm.radio

import com.cavefm.data.db.UsedHeadlineDao
import com.cavefm.data.db.UsedHeadlineEntity
import com.cavefm.data.repo.SettingsRepository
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
import java.security.SecureRandom

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ContextEngineTest {
    private lateinit var server: MockWebServer
    private lateinit var engine: ContextEngine
    private lateinit var clock: FakeClock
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
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val settingsRepo = SettingsRepository(FakeKeyValueStore())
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
    fun wmoCodeTranslatesToNaturalGreek() =
        runTest {
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"current":{"temperature_2m":11.2,"apparent_temperature":9.8,"weather_code":61,"wind_speed_10m":14.0}}""",
                ),
            )
            val weather = engine.weather()
            assertTrue("missing temp: $weather", weather.contains("11.2"))
            assertTrue("missing Greek rain label: $weather", weather.contains("βροχή"))
        }

    @Test
    fun weatherCachePreventsDuplicateHttpFor30Minutes() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"current":{"temperature_2m":20.0,"weather_code":0}}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"current":{"temperature_2m":21.0,"weather_code":0}}"""))
            engine.weather()
            engine.weather()
            assertEquals(1, server.requestCount)
            clock.advanceBy(31 * 60 * 1000L)
            engine.weather()
            assertEquals(2, server.requestCount)
        }

    @Test
    fun rssHeadlinesParseAndDeduplicateViaRoom() =
        runTest {
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """<?xml version="1.0"?><rss><channel>""" +
                        "<item><title>Alpha story</title></item>" +
                        "<item><title>Beta story</title></item>" +
                        "</channel></rss>",
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """<?xml version="1.0"?><rss><channel>""" +
                        "<item><title>Alpha story</title></item>" +
                        "<item><title>Beta story</title></item>" +
                        "</channel></rss>",
                ),
            )
            val first = engine.headlines()
            assertEquals(listOf("Alpha story", "Beta story"), first)
            engine.markHeadlineUsed("Alpha story")
            clock.advanceBy(31 * 60 * 1000L)
            val second = engine.headlines()
            assertEquals("used headline must never repeat", listOf("Beta story"), second)
        }
}
