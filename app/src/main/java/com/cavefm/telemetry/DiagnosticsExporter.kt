package com.cavefm.telemetry

import com.cavefm.core.SecretRedactor
import com.cavefm.domain.model.StationAlert
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TelemetrySnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Secret-redacted diagnostics export: JSON for bug reports, /healthz, webhooks,
 * and Prometheus text for scraping. Passes every byte through [SecretRedactor]
 * and never exports track titles, URLs, or personal identifiers.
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
        readiness: StationReadiness? = null,
        alerts: List<StationAlert> = emptyList(),
        transition: String? = null,
        timestampMs: Long? = null,
    ): String {
        val raw =
            json.encodeToString(
                buildJsonObject {
                    put("station", settings.stationName)
                    put("frequency", settings.frequency)
                    timestampMs?.let { put("timestampMs", it) }
                    transition?.let { put("transition", it) }
                    readiness?.let { r ->
                        put(
                            "service",
                            buildJsonObject {
                                put("status", r.status.name)
                                put("healthy", r.healthy)
                                put("live", r.serviceLive)
                                put("source", r.sourceType.name)
                                put("sourceReady", r.sourceReady)
                                put("playbackConfirmed", r.playbackConfirmed)
                                put("outputLost", r.outputLost)
                                put("staleSample", r.staleSample)
                                put("cause", r.cause ?: "")
                                put("lastSuccessAgeMs", r.lastSuccessAgeMs ?: -1L)
                            },
                        )
                    }
                    put(
                        "activeAlerts",
                        buildJsonArray {
                            alerts
                                .map { it::class.simpleName.orEmpty() }
                                .distinct()
                                .sorted()
                                .forEach { add(JsonPrimitive(it)) }
                        },
                    )
                    put("language", settings.language.name)
                    put("timezone", settings.timezone)
                    put("edginess", settings.edginess)
                    put("sla", snapshot.preGenSlaPercent.takeIf { it.isFinite() })
                    put("pregenHits", snapshot.pregenHits)
                    put("pregenMissedDeadlines", snapshot.pregenMissedDeadlines)
                    put("offlineFallbacksPrepared", snapshot.offlineFallbacks)
                    put("offlineFallbacks", snapshot.offlineFallbacksAired)
                    put("offlineFallbacksAired", snapshot.offlineFallbacksAired)
                    put("offlineFallbacksCancelled", snapshot.offlineFallbacksCancelled)
                    put("scriptRepairs", snapshot.scriptRepairs)
                    put(
                        "breaksAiredByType",
                        buildJsonObject { snapshot.breaksAiredByType.forEach { (k, v) -> put(k, v) } },
                    )
                    put(
                        "queueDrops",
                        buildJsonObject { snapshot.queueDrops.forEach { (k, v) -> put(k, v) } },
                    )
                    put("lastGoodWriteEpochMs", snapshot.lastGoodWriteEpochMs)
                    put(
                        "latency",
                        buildJsonObject {
                            put("llmP50", snapshot.llm.p50)
                            put("llmP95", snapshot.llm.p95)
                            put("ttsP50", snapshot.tts.p50)
                            put("ttsP95", snapshot.tts.p95)
                            put("dspP50", snapshot.dsp.p50)
                            put("dspP95", snapshot.dsp.p95)
                            put("autoPregenP95", snapshot.autoPregen.p95)
                            put("autoPregenCount", snapshot.autoPregen.count)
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
                            put("memoryRssMb", snapshot.device.memoryRssMb)
                            put("heapMb", snapshot.device.heapMb)
                            put("outputCategory", snapshot.device.outputCategory.name)
                            put("processUptimeSec", snapshot.device.uptimeSec)
                            put("broadcastUptimeSec", snapshot.broadcastUptimeSec)
                            put("confirmedPlaybackSec", snapshot.confirmedPlaybackSec)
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
                appendLine("# TYPE cavefm_broadcast_uptime_seconds gauge")
                appendLine("cavefm_broadcast_uptime_seconds ${snapshot.broadcastUptimeSec}")
                appendLine("# TYPE cavefm_confirmed_playback_seconds gauge")
                appendLine("cavefm_confirmed_playback_seconds ${snapshot.confirmedPlaybackSec}")
                appendLine("# TYPE cavefm_pregen_sla_percent gauge")
                appendLine("cavefm_pregen_sla_percent ${snapshot.preGenSlaPercent}")
                appendLine("# TYPE cavefm_pregen_hits_total counter")
                appendLine("cavefm_pregen_hits_total ${snapshot.pregenHits}")
                appendLine("# TYPE cavefm_pregen_missed_total counter")
                appendLine("cavefm_pregen_missed_total ${snapshot.pregenMissedDeadlines}")
                appendLine("# TYPE cavefm_offline_fallbacks_total counter")
                appendLine("cavefm_offline_fallbacks_total ${snapshot.offlineFallbacksAired}")
                appendLine("# TYPE cavefm_offline_fallbacks_prepared_total counter")
                appendLine("cavefm_offline_fallbacks_prepared_total ${snapshot.offlineFallbacks}")
                appendLine("# TYPE cavefm_offline_fallbacks_aired_total counter")
                appendLine("cavefm_offline_fallbacks_aired_total ${snapshot.offlineFallbacksAired}")
                appendLine("# TYPE cavefm_offline_fallbacks_cancelled_total counter")
                appendLine("cavefm_offline_fallbacks_cancelled_total ${snapshot.offlineFallbacksCancelled}")
                snapshot.offlineFallbacksCancelledByCause.forEach { (cause, count) ->
                    appendLine("cavefm_offline_fallbacks_cancelled_by_cause_total{reason=\"$cause\"} $count")
                }
                appendLine("# TYPE cavefm_script_repairs_total counter")
                appendLine("cavefm_script_repairs_total ${snapshot.scriptRepairs}")
                appendLine("# TYPE cavefm_llm_latency_p95_ms gauge")
                appendLine("cavefm_llm_latency_p95_ms ${snapshot.llm.p95}")
                appendLine("# TYPE cavefm_tts_latency_p95_ms gauge")
                appendLine("cavefm_tts_latency_p95_ms ${snapshot.tts.p95}")
                appendLine("# TYPE cavefm_dsp_latency_p95_ms gauge")
                appendLine("cavefm_dsp_latency_p95_ms ${snapshot.dsp.p95}")
                appendLine("# TYPE cavefm_auto_pregen_latency_p95_ms gauge")
                appendLine("cavefm_auto_pregen_latency_p95_ms ${snapshot.autoPregen.p95}")
                appendLine("# TYPE cavefm_battery_temp_celsius gauge")
                appendLine("cavefm_battery_temp_celsius ${snapshot.device.batteryTempC}")
                appendLine("# TYPE cavefm_device_battery_percent gauge")
                appendLine("cavefm_device_battery_percent ${snapshot.device.batteryPct}")
                appendLine("# TYPE cavefm_device_disk_free_mb gauge")
                appendLine("cavefm_device_disk_free_mb ${snapshot.device.diskFreeMb}")
                appendLine("# TYPE cavefm_process_rss_mb gauge")
                appendLine("cavefm_process_rss_mb ${snapshot.device.memoryRssMb}")
                appendLine("# TYPE cavefm_process_heap_mb gauge")
                appendLine("cavefm_process_heap_mb ${snapshot.device.heapMb}")
                appendLine("# TYPE cavefm_telemetry_queue_drops_total counter")
                if (snapshot.queueDrops.isEmpty()) {
                    appendLine("cavefm_telemetry_queue_drops_total{queue=\"none\"} 0")
                } else {
                    snapshot.queueDrops.forEach { (queue, count) ->
                        appendLine("cavefm_telemetry_queue_drops_total{queue=\"$queue\"} $count")
                    }
                }
                appendLine("# TYPE cavefm_source_poll_p95_ms gauge")
                snapshot.pollBySource.forEach { (source, stats) ->
                    appendLine("cavefm_source_poll_p95_ms{source=\"$source\"} ${stats.p95}")
                }
                appendLine("# TYPE cavefm_breaks_aired_total counter")
                snapshot.breaksAiredByType.forEach { (type, count) ->
                    appendLine("cavefm_breaks_aired_total{segment=\"$type\"} $count")
                }
            }
        return redactor.redact(raw)
    }
}
