package com.cavefm.di

import com.cavefm.core.RedactedLogger
import com.cavefm.core.TimeProvider
import com.cavefm.data.db.BreakDecisionEntity
import com.cavefm.data.db.BreakEvent
import com.cavefm.data.db.CaveFmDatabase
import com.cavefm.telemetry.TelemetryCollector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * FIX-19 & NEW-20: Bounded retry, terminal-event priority, and restart
 * reconciliation so slow/failing Room writes never silently lose final events
 * or leave an old attempt stuck in "planned" forever.
 */
internal object EventPersistence {
    private val NON_TERMINAL = setOf("planned", "armed", "playing")

    fun isTerminal(status: String): Boolean = status !in NON_TERMINAL

    fun enqueueEvent(
        scope: CoroutineScope,
        attempts: Channel<BreakEvent>,
        db: CaveFmDatabase,
        logger: RedactedLogger,
        telemetry: TelemetryCollector,
        clock: TimeProvider,
        event: BreakEvent,
    ) {
        if (attempts.trySend(event).isSuccess) return
        if (isTerminal(event.status)) {
            // Terminal events get an async direct IO write so final outcomes are never dropped.
            scope.launch(Dispatchers.IO) {
                writeWithRetry(event, db, logger, telemetry, clock)
            }
        } else {
            logger.w("Event buffer full — dropped non-terminal ${event.status}")
            telemetry.recordQueueDrop("attempts")
        }
    }

    fun start(
        scope: CoroutineScope,
        attempts: Channel<BreakEvent>,
        decisions: Channel<BreakDecisionEntity>,
        db: CaveFmDatabase,
        logger: RedactedLogger,
        telemetry: TelemetryCollector,
        clock: TimeProvider,
    ) {
        scope.launch(Dispatchers.IO) {
            reconcileOnRestart(db, clock)
            for (event in attempts) {
                writeWithRetry(event, db, logger, telemetry, clock)
            }
        }
        scope.launch(Dispatchers.IO) {
            for (decision in decisions) {
                runCatching {
                    db.breakDecisionDao().upsert(decision)
                    telemetry.recordGoodWrite(clock.epochMillis())
                }.onFailure {
                    if (it is CancellationException) throw it
                    telemetry.recordQueueDrop("decisions")
                }
            }
        }
    }

    /** Reconcile stale non-terminal rows after a process restart against broadcast_log. */
    suspend fun reconcileOnRestart(
        db: CaveFmDatabase,
        clock: TimeProvider,
    ) = runCatching {
        val now = clock.epochMillis()
        val recentEvents = db.ledger().events(now - 7 * 86_400_000L).first()
        val airedIds =
            db
                .ledger()
                .aired(now - 7 * 86_400_000L)
                .first()
                .mapNotNull { it.breakId }
                .toSet()
        recentEvents.filter { it.status in NON_TERMINAL && now - it.startedMs > 60_000L }.forEach { stale ->
            val fixed =
                if (stale.breakId in airedIds) {
                    stale.copy(status = "aired", endedMs = stale.endedMs ?: now, reason = stale.reason ?: "reconciled")
                } else {
                    stale.copy(status = "unknown", endedMs = null, reason = "interrupted_restart")
                }
            db.ledger().write(fixed)
        }
    }

    /** Hourly retention & WAL checkpoint used by CaveFmService. */
    suspend fun pruneAll(
        db: CaveFmDatabase,
        now: Long,
        historyRetentionDays: Int,
    ) {
        val cutoff = now - 30L * 86_400_000L
        db.broadcastLogDao().pruneOlderThan(cutoff)
        db.telemetrySampleDao().pruneOlderThan(cutoff)
        db.usedHeadlineDao().pruneOlderThan(cutoff)
        db.listeningHistoryDao().pruneOlderThan(now - historyRetentionDays.coerceIn(1, 30) * 86_400_000L)
        db.guestDedicationDao().expireBefore(now)
        db.breakDecisionDao().pruneOlderThan(cutoff)
        db.shoutoutDao().deleteConsumed()
        db.ledger().pruneEvents(cutoff)
        db.ledger().pruneRequests(cutoff)
        db.query("PRAGMA wal_checkpoint(PASSIVE)", emptyArray()).use { it.moveToFirst() }
    }

    private suspend fun writeWithRetry(
        event: BreakEvent,
        db: CaveFmDatabase,
        logger: RedactedLogger,
        telemetry: TelemetryCollector,
        clock: TimeProvider,
    ) {
        var attemptsLeft = 3
        while (attemptsLeft > 0) {
            try {
                logger.trace(event.breakId, event.status, event.reason)
                db.ledger().write(event)
                telemetry.recordGoodWrite(clock.epochMillis())
                return
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                attemptsLeft--
                if (attemptsLeft == 0) {
                    logger.w("Cannot persist station event ${event.breakId}")
                    telemetry.recordQueueDrop("attempts_write")
                } else {
                    delay(200)
                }
            }
        }
    }
}
