package com.cavefm.telemetry

import com.cavefm.core.SecretRedactor
import com.cavefm.domain.model.StationAlert
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TelemetrySnapshot
import com.cavefm.testutil.FakeClock
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LanAndWebhookTest {
    @Test
    fun lanMetricsServerIsOffByDefaultEnforcesBearerAuthAndMatchesGrafanaDashboard() {
        val token = "test-lan-bearer-token-9988"
        val server =
            LanMetricsServer(
                bindAddress = "127.0.0.1",
                port = 0,
                tokenProvider = { token },
                metricsProvider = { DiagnosticsExporter.prometheusText(TelemetrySnapshot()) },
                healthProvider = { """{"status":"ok","liveness":true}""" },
            )
        assertFalse(server.isRunning)

        server.start()
        try {
            assertTrue(server.isRunning)
            val port = server.boundPort
            val http = OkHttpClient()

            // Missing or wrong bearer token -> 401
            val unauth =
                http
                    .newCall(
                        Request
                            .Builder()
                            .url("http://127.0.0.1:$port/metrics")
                            .get()
                            .build(),
                    ).execute()
            assertEquals(401, unauth.code)
            unauth.close()

            val wrong =
                http
                    .newCall(
                        Request
                            .Builder()
                            .url("http://127.0.0.1:$port/healthz")
                            .header("Authorization", "Bearer wrong")
                            .get()
                            .build(),
                    ).execute()
            assertEquals(401, wrong.code)
            wrong.close()

            // Valid bearer -> 200 on both /metrics and /healthz
            val okMetrics =
                http
                    .newCall(
                        Request
                            .Builder()
                            .url("http://127.0.0.1:$port/metrics")
                            .header("Authorization", "Bearer $token")
                            .get()
                            .build(),
                    ).execute()
            assertEquals(200, okMetrics.code)
            val body = okMetrics.body?.string().orEmpty()
            okMetrics.close()
            assertTrue("cavefm_uptime_seconds" in body)
            assertTrue("cavefm_battery_temp_celsius" in body)

            val okHealth =
                http
                    .newCall(
                        Request
                            .Builder()
                            .url("http://127.0.0.1:$port/healthz")
                            .header("Authorization", "Bearer $token")
                            .get()
                            .build(),
                    ).execute()
            assertEquals(200, okHealth.code)
            okHealth.close()

            // Verify bundled Grafana dashboard selectors reference real emitted metric names
            val grafana =
                File("../deploy/grafana/cavefm-dashboard.json").takeIf { it.exists() }
                    ?: File("deploy/grafana/cavefm-dashboard.json")
            assertTrue("Missing deploy/grafana/cavefm-dashboard.json", grafana.exists())
            val dashText = grafana.readText()
            listOf(
                "cavefm_battery_temp_celsius",
                "cavefm_device_battery_percent",
                "cavefm_pregen_sla_percent",
                "cavefm_llm_latency_p95_ms",
            ).forEach { metric ->
                assertTrue("Metric $metric missing in dashboard", metric in dashText)
                assertTrue("Metric $metric missing in /metrics output", metric in body)
            }
        } finally {
            server.stop()
        }
        assertFalse(server.isRunning)
    }

    @Test
    fun outboundWebhookRespects5MinCadenceAndOnePushPerCriticalTransition() =
        runTest {
            val mock = MockWebServer()
            mock.start()
            try {
                mock.enqueue(MockResponse().setResponseCode(200))
                mock.enqueue(MockResponse().setResponseCode(200))
                mock.enqueue(MockResponse().setResponseCode(200))

                val clock = FakeClock(startEpochMs = 1_750_000_000_000L)
                val redactor = SecretRedactor().apply { register("SECRET_TOKEN_XYZ") }
                val webhook =
                    OutboundHealthWebhook(
                        http = OkHttpClient(),
                        clock = clock,
                        redactor = redactor,
                        urlProvider = { mock.url("/hook").toString() },
                        tokenProvider = { "SECRET_TOKEN_XYZ" },
                    )

                // First heartbeat sends
                assertTrue(webhook.tick(enabled = true, TelemetrySnapshot(), StationSettings(), emptyList()))
                assertEquals(1, mock.requestCount)
                val req1 = mock.takeRequest()
                assertEquals("Bearer SECRET_TOKEN_XYZ", req1.getHeader("Authorization"))
                assertFalse("SECRET_TOKEN_XYZ" in req1.body.readUtf8())

                // Within 5 minutes with no critical alert -> does NOT send again
                clock.advanceBy(60_000L)
                assertFalse(webhook.tick(enabled = true, TelemetrySnapshot(), StationSettings(), emptyList()))
                assertEquals(1, mock.requestCount)

                // Transition into critical alert -> sends ONCE immediately
                val crit = listOf(StationAlert.ThermalCritical(46.0f))
                assertTrue(webhook.tick(enabled = true, TelemetrySnapshot(), StationSettings(), crit))
                assertEquals(2, mock.requestCount)
                // Staying in same critical alert within 5m -> does NOT spam
                assertFalse(webhook.tick(enabled = true, TelemetrySnapshot(), StationSettings(), crit))
                assertEquals(2, mock.requestCount)

                // After 5 minutes -> next periodic heartbeat fires
                clock.advanceBy(5 * 60_000L)
                assertTrue(webhook.tick(enabled = true, TelemetrySnapshot(), StationSettings(), emptyList()))
                assertEquals(3, mock.requestCount)
            } finally {
                mock.shutdown()
            }
        }
}
