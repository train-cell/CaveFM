package com.cavefm.telemetry

import com.cavefm.core.SecretRedactor
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TelemetrySnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Secret-redacted diagnostics export: JSON for bug reports and
 * Prometheus-style text for scraping. Passes every byte through
 * [SecretRedactor] so zero API keys or OAuth tokens can ever escape.
 */
object DiagnosticsExporter {
    private val json =
        Json {
            prettyPrint = true
            encodeDefaults = true
        }

    fun redactedJson(
        snapshot: TelemetrySnapshot,
        settings: StationSettings,
        redactor: SecretRedactor = SecretRedactor(),
    ): String {
        val raw =
            json.encodeToString(
                buildJsonObject {
                    put("station", settings.stationName)
                    put("frequency", settings.frequency)
                    put("language", settings.language.name)
                    put("timezone", settings.timezone)
                    put("edginess", settings.edginess)
                    put("sla", snapshot.preGenSlaPercent.takeIf { it.isFinite() })
                    put("pregenHits", snapshot.pregenHits)
                    put("pregenMissedDeadlines", snapshot.pregenMissedDeadlines)
                    put("offlineFallbacks", snapshot.offlineFallbacks)
                    put("scriptRepairs", snapshot.scriptRepairs)
                    put(
                        "breaksAiredByType",
                        buildJsonObject {
                            snapshot.breaksAiredByType.forEach { (k, v) -> put(k, v) }
                        },
                    )
                    put(
                        "latency",
                        buildJsonObject {
                            put("llmP50", snapshot.llm.p50)
                            put("llmP95", snapshot.llm.p95)
                            put("ttsP50", snapshot.tts.p50)
                            put("ttsP95", snapshot.tts.p95)
                            put("dspP50", snapshot.dsp.p50)
                            put("dspP95", snapshot.dsp.p95)
                            put("spotifyPollP50", snapshot.spotifyPoll.p50)
                            put("spotifyPollP95", snapshot.spotifyPoll.p95)
                        },
                    )
                    put(
                        "device",
                        buildJsonObject {
                            put("batteryPct", snapshot.device.batteryPct)
                            put("batteryTempC", snapshot.device.batteryTempC)
                            put("diskFreeMb", snapshot.device.diskFreeMb)
                            put("cacheFiles", snapshot.device.cacheFiles)
                            put("uptimeSec", snapshot.device.uptimeSec)
                        },
                    )
                    put(
                        "keys",
                        buildJsonObject {
                            snapshot.keyMetrics.forEach { m ->
                                put(
                                    "${m.keyId}:${m.modelName}",
                                    buildJsonObject {
                                        put("keyId", m.keyId)
                                        put("model", m.modelName)
                                        put("successes", m.successCount)
                                        put("err429Rpm", m.error429Rpm)
                                        put("err429Rpd", m.error429Rpd)
                                        put("errOther", m.errorOther)
                                    },
                                )
                            }
                        },
                    )
                },
            )
        return redactor.redact(raw)
    }

    fun prometheusText(
        snapshot: TelemetrySnapshot,
        redactor: SecretRedactor = SecretRedactor(),
    ): String {
        val raw =
            buildString {
                appendLine("# TYPE cavefm_uptime_seconds gauge")
                appendLine("cavefm_uptime_seconds ${snapshot.device.uptimeSec}")
                appendLine("# TYPE cavefm_pregen_sla_percent gauge")
                appendLine("cavefm_pregen_sla_percent ${snapshot.preGenSlaPercent}")
                appendLine("# TYPE cavefm_pregen_hits_total counter")
                appendLine("cavefm_pregen_hits_total ${snapshot.pregenHits}")
                appendLine("# TYPE cavefm_pregen_missed_total counter")
                appendLine("cavefm_pregen_missed_total ${snapshot.pregenMissedDeadlines}")
                appendLine("# TYPE cavefm_offline_fallbacks_total counter")
                appendLine("cavefm_offline_fallbacks_total ${snapshot.offlineFallbacks}")
                appendLine("# TYPE cavefm_script_repairs_total counter")
                appendLine("cavefm_script_repairs_total ${snapshot.scriptRepairs}")
                appendLine("# TYPE cavefm_llm_latency_p95_ms gauge")
                appendLine("cavefm_llm_latency_p95_ms ${snapshot.llm.p95}")
                appendLine("# TYPE cavefm_tts_latency_p95_ms gauge")
                appendLine("cavefm_tts_latency_p95_ms ${snapshot.tts.p95}")
                appendLine("# TYPE cavefm_dsp_latency_p95_ms gauge")
                appendLine("cavefm_dsp_latency_p95_ms ${snapshot.dsp.p95}")
                appendLine("# TYPE cavefm_battery_temp_celsius gauge")
                appendLine("cavefm_battery_temp_celsius ${snapshot.device.batteryTempC}")
                appendLine("# TYPE cavefm_device_battery_percent gauge")
                appendLine("cavefm_device_battery_percent ${snapshot.device.batteryPct}")
                appendLine("# TYPE cavefm_device_disk_free_mb gauge")
                appendLine("cavefm_device_disk_free_mb ${snapshot.device.diskFreeMb}")
                appendLine("# TYPE cavefm_breaks_aired_total counter")
                snapshot.breaksAiredByType.forEach { (type, count) ->
                    appendLine("cavefm_breaks_aired_total{segment=\"$type\"} $count")
                }
            }
        return redactor.redact(raw)
    }
}
