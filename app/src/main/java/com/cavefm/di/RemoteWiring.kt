package com.cavefm.di

import com.cavefm.core.TimeProvider
import com.cavefm.data.db.CaveFmDatabase
import com.cavefm.data.db.GuestDedicationEntity
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.radio.MusicSourceType
import com.cavefm.radio.ShoutoutStatusResolver
import com.cavefm.remote.RemoteCommandResult
import com.cavefm.service.StationCommand
import com.cavefm.service.execute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** FIX-21 & NEW-15: Honest, idempotent Couch Remote command & guest-inbox handlers. */
internal object RemoteWiring {
    fun commandHandler(
        radio: RadioGraph,
        storage: StorageGraph,
        db: CaveFmDatabase,
        clock: TimeProvider,
        roster: () -> List<String>,
    ): (String, String, String?) -> RemoteCommandResult =
        { action, payload, reqId ->
            when (action) {
                "shoutout" -> handleShoutout(radio, db, clock, payload, reqId)
                "command" -> handleCommand(radio, storage, payload, reqId)
                "dj" -> handleDj(radio, payload, roster(), reqId)
                else -> RemoteCommandResult(false, "rejected", "unknown", requestId = reqId)
            }
        }

    private fun handleShoutout(
        radio: RadioGraph,
        db: CaveFmDatabase,
        clock: TimeProvider,
        payload: String,
        reqId: String?,
    ): RemoteCommandResult {
        val msg = payload.take(240).trim()
        if (msg.isBlank()) return RemoteCommandResult(false, "rejected", "empty", requestId = reqId)
        val savedId =
            runCatching {
                runBlocking(Dispatchers.IO) {
                    withTimeout(3_000L) {
                        if (!reqId.isNullOrBlank()) {
                            db.shoutoutDao().findByRequestId(reqId)?.let { return@withTimeout it.id }
                        }
                        radio.shoutoutSource.insert(
                            ShoutoutItem(
                                sender = "Couch Remote",
                                message = msg,
                                createdAtEpochMs = clock.epochMillis(),
                                requestId = reqId,
                            ),
                        )
                    }
                }
            }.getOrNull()
        return if (savedId == null || savedId <= 0L) {
            RemoteCommandResult(false, "rejected", "storage", requestId = reqId)
        } else {
            RemoteCommandResult(true, "queued", shoutoutId = savedId, requestId = reqId)
        }
    }

    private fun handleCommand(
        radio: RadioGraph,
        storage: StorageGraph,
        payload: String,
        reqId: String?,
    ): RemoteCommandResult {
        val cmd =
            when (payload) {
                "FORCE_BREAK" -> StationCommand.FORCE_BREAK
                "STINGER" -> StationCommand.DROP_STINGER
                "SKIT" -> StationCommand.SKIT
                else -> null
            } ?: return RemoteCommandResult(false, "rejected", "unknown", requestId = reqId)
        val st = radio.director.state.value
        val settings = storage.settingsRepo.settings.value
        val quiet = storage.scheduleController.isVoiceSuppressed(settings)
        return when {
            st.phase == DirectorPhase.STOPPED -> RemoteCommandResult(false, "rejected", "stopped", requestId = reqId)
            radio.musicSource.type == MusicSourceType.DEMO -> RemoteCommandResult(false, "rejected", "demo", requestId = reqId)
            st.outputLost -> RemoteCommandResult(false, "rejected", "output_lost", requestId = reqId)
            st.muted || quiet -> RemoteCommandResult(false, "rejected", "quiet", requestId = reqId)
            st.phase == DirectorPhase.ON_AIR -> RemoteCommandResult(false, "rejected", "busy", requestId = reqId)
            else -> {
                radio.director.execute(cmd)
                RemoteCommandResult(true, "queued", requestId = reqId)
            }
        }
    }

    private fun handleDj(
        radio: RadioGraph,
        payload: String,
        roster: List<String>,
        reqId: String?,
    ): RemoteCommandResult {
        val valid = payload.isEmpty() || payload in roster
        if (!valid) return RemoteCommandResult(false, "rejected", "unknown_dj", requestId = reqId)
        radio.director.execute(StationCommand.BROADCASTER, payload.ifEmpty { null })
        return RemoteCommandResult(true, "queued", requestId = reqId)
    }

    fun shoutoutStatus(
        radio: RadioGraph,
        db: CaveFmDatabase,
        clock: TimeProvider,
        id: Long,
    ): String =
        runCatching {
            runBlocking(Dispatchers.IO) {
                withTimeout(2_000L) {
                    val row = db.shoutoutDao().getById(id) ?: return@withTimeout "not_found"
                    val st = radio.director.state.value
                    ShoutoutStatusResolver
                        .resolve(row, st.armed, st.speaking, st.outputLost, st.muted, clock.epochMillis())
                        .name
                        .lowercase()
                }
            }
        }.getOrDefault("unknown")

    fun guestSubmitHandler(
        db: CaveFmDatabase,
        clock: TimeProvider,
        enabled: () -> Boolean,
    ): (String, String, String, Boolean, String?) -> RemoteCommandResult =
        { token, sender, msg, allowAi, reqId ->
            if (!enabled()) {
                RemoteCommandResult(false, "rejected", "guest_disabled", requestId = reqId)
            } else {
                val id =
                    runCatching {
                        runBlocking(Dispatchers.IO) {
                            withTimeout(3_000L) {
                                if (!reqId.isNullOrBlank()) {
                                    db.guestDedicationDao().findByRequest(token, reqId)?.let { return@withTimeout it.id }
                                }
                                db.guestDedicationDao().insert(
                                    GuestDedicationEntity(
                                        guestToken = token,
                                        requestId = reqId.orEmpty(),
                                        sender = sender.ifBlank { "Guest" },
                                        message = msg.take(240),
                                        createdAtEpochMs = clock.epochMillis(),
                                        expiresEpochMs = clock.epochMillis() + 6 * 3600_000L,
                                        allowAiProvider = allowAi,
                                    ),
                                )
                            }
                        }
                    }.getOrNull()
                if (id == null || id <= 0L) {
                    RemoteCommandResult(false, "rejected", "storage", requestId = reqId)
                } else {
                    RemoteCommandResult(true, "pending_review", shoutoutId = id, requestId = reqId)
                }
            }
        }

    fun guestStatusJson(
        db: CaveFmDatabase,
        radio: RadioGraph,
        clock: TimeProvider,
        token: String,
    ): String =
        runCatching {
            runBlocking(Dispatchers.IO) {
                withTimeout(2_000L) {
                    db.guestDedicationDao().expireBefore(clock.epochMillis())
                    val rows = db.guestDedicationDao().listForGuest(token)
                    val st = radio.director.state.value
                    Json.encodeToString(
                        buildJsonObject {
                            put(
                                "items",
                                buildJsonArray {
                                    rows.forEach { g ->
                                        val effective =
                                            if (g.status == "approved" && g.shoutoutId != null) {
                                                val sRow = db.shoutoutDao().getById(g.shoutoutId)
                                                if (sRow != null) {
                                                    ShoutoutStatusResolver
                                                        .resolve(sRow, st.armed, st.speaking, st.outputLost, st.muted, clock.epochMillis())
                                                        .name
                                                        .lowercase()
                                                } else {
                                                    "approved"
                                                }
                                            } else {
                                                g.status
                                            }
                                        add(
                                            buildJsonObject {
                                                put("id", g.id)
                                                put("status", effective)
                                            },
                                        )
                                    }
                                },
                            )
                        },
                    )
                }
            }
        }.getOrDefault("""{"items":[]}""")
}
