package com.cavefm.radio

import com.cavefm.data.db.BreakDecisionEntity
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.TrackInfo
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId
import java.util.UUID

/** Serialize input snapshots. No network request or playback holds the command lock. */
internal suspend fun RadioDirector.pollOnce() =
    pollMutex.withLock {
        val token = synchronized(this) { if (stopped) return@withLock else session }
        val settings = settingsRepo.settings.value
        val cfg = settings.formatClock
        val nowEpoch = clock.epochMillis()
        val nowMono = clock.monotonicMillis()
        val track = optional { music.state() }
        val pollLatency = (clock.monotonicMillis() - nowMono).coerceAtLeast(0L)
        telemetry?.recordSourcePoll(music.type, pollLatency)

        val deltaMono = if (lastPollMonoMs > 0L) (nowMono - lastPollMonoMs).coerceIn(0L, 60_000L) else 0L
        lastPollMonoMs = nowMono
        if (telemetry is com.cavefm.telemetry.TelemetryCollector) {
            val playingConfirmed = track?.isPlaying == true && !state.value.outputLost
            telemetry.addDurations(deltaMono, if (playingConfirmed) deltaMono else 0L)
        }

        val all = personas.all().filter { it.enabled }
        val zone = runCatching { ZoneId.of(settings.timezone) }.getOrDefault(ZoneId.of("UTC"))
        val nowZdt = clock.now(zone)
        val shift = all.firstOrNull { it.isActiveAt(nowZdt.hour) } ?: all.firstOrNull { it.isDefault } ?: all.firstOrNull()
        currentCoroutineContext().ensureActive()
        val suppressed = schedule?.isVoiceSuppressed(settings) == true
        val effectiveAllowsMeta =
            com.cavefm.music.MetadataPrivacyGate
                .effectiveAllows(settings.allowSourceMetadataToAi, music.capabilities)
        val privacy = music.capabilities.copy(allowsAiMetadata = effectiveAllowsMeta)

        if (track?.isPlaying == true && track.durationMs <= 0L) {
            unknownDurationActiveMs += deltaMono
        } else if (track == null || track.durationMs > 0L) {
            unknownDurationActiveMs = 0L
        }
        val due =
            DirectorReducer.due(
                track,
                cfg,
                telemetry?.pregenBudgetMs(),
                if (track != null && track.durationMs <= 0L) unknownDurationActiveMs else null,
            )

        val activeShow =
            WeeklyShowScheduler.activeShow(
                shows = settings.weeklyShows,
                now = nowZdt,
                manualOverride = broadcasterOverride,
                voiceSuppressed = suppressed,
                sourceType = music.type,
            )
        val needsNext =
            synchronized(this) {
                if (session != token) return@withLock
                if (privacy.allowsAiMetadata) continuity?.behavior?.onPoll(track, true) else continuity?.behavior?.reset()
                val dj =
                    all.firstOrNull { it.name == broadcasterOverride }
                        ?: activeShow?.let { show -> all.firstOrNull { it.name == show.djName } }
                        ?: shift

                val outcome = transition.step(track, nowMono)
                if (outcome.timedOut && state.value.phase != DirectorPhase.ON_AIR) {
                    delivery.cancel("transition_timeout")
                } else if (outcome.replaced && state.value.phase != DirectorPhase.ON_AIR) {
                    delivery.cancel("queue_changed")
                    attempted = false
                }

                stateFlow.update {
                    it.copy(
                        currentTrack = track,
                        activePersona = dj,
                        nextTrack = if (outcome.confirmed) null else it.nextTrack,
                    )
                }
                if (music.type == MusicSourceType.DEMO) {
                    manual = null
                    attempted = false
                    return@withLock
                }
                if (settings.listeningHistoryEnabled && track != null && track.isPlaying && !state.value.outputLost) {
                    val key = "${track.id}@${if (outcome.confirmed) nowEpoch else lastHistoryPlayKey?.substringAfter('@') ?: nowEpoch}"
                    if (outcome.confirmed || lastHistoryPlayKey?.substringBefore('@') != track.id) {
                        lastHistoryPlayKey = key
                        historyWrite = track to music.type
                    }
                }
                if (suppressed) {
                    if (outcome.confirmed && outcome.fromTrack != null && track != null && wasNaturalCompletion(outcome.fromTrack, track)) {
                        if (music.type != MusicSourceType.LOCAL_FOLDER) schedule?.consumeTrackFinished()
                    }
                    if (delivery.busy) delivery.cancel("quiet")
                    if (due) recordPreRejection("quiet")
                    manual = null
                    attempted = false
                    return@synchronized false
                }
                if (outcome.confirmed && outcome.fromTrack != null) {
                    attempted = false
                    clockState = FormatClock.onTrackPlayed(clockState)
                    columnState = ColumnScheduler.onTrack(columnState)
                    settingsRepo.saveClock(clockState)
                    val cue = state.value.armed
                    if (cue != null && DirectorReducer.canFire(cue, outcome.fromTrack, track)) {
                        delivery.play(cue, track)
                    } else if (state.value.phase != DirectorPhase.ON_AIR) {
                        delivery.cancel(if (cue != null) "queue_changed" else "deadline", deadline = true)
                    }
                } else if (settings.outroTalkoverEnabled) {
                    val cue = state.value.armed
                    if (cue != null && DirectorReducer.shouldFireOutro(cue, track, state.value.nextTrack, true)) {
                        delivery.play(cue, track)
                    }
                }
                if (state.value.outputLost && due) recordPreRejection("output_lost")
                if (state.value.muted && due) recordPreRejection("muted")
                if (delivery.busy || state.value.muted || state.value.outputLost) return@withLock
                outcome.confirmed || (due && !attempted) || state.value.nextTrack == null
            }

        val next = if (needsNext) optional { music.nextInQueue() } else state.value.nextTrack
        historyWrite?.let { (hw, src) ->
            historyWrite = null
            runCatching {
                history?.insert(
                    com.cavefm.data.db.ListeningHistoryEntity(
                        trackId = hw.id,
                        title = hw.name,
                        artist = hw.artist,
                        sourceType = src.name,
                        playedAtEpochMs = nowEpoch,
                    ),
                )
            }
        }
        if (suppressed) return@withLock
        val handover =
            synchronized(this) { broadcasterOverride == null && scheduled != null && shift != null && scheduled != shift.name }
        val pending = if (due && !attempted) DirectorReducer.eligibleMessage(shoutouts.pending(), next, clock.epochMillis()) else null
        val newsDue = due && !attempted && pending == null && FormatClock.newsDue(clockState, cfg, clock.epochMillis())
        val news = newsDue && optional { context.freshHeadline() } != null
        currentCoroutineContext().ensureActive()
        val playlist =
            synchronized(this) {
                if (session != token || delivery.busy || state.value.muted || state.value.outputLost) return@withLock
                stateFlow.update { it.copy(nextTrack = next) }
                val outgoing = scheduled
                scheduled = shift?.name
                if (manual == null && !handover && schedule?.shouldTriggerMorningWakeup(settings) == true && track?.isPlaying == true) {
                    schedule.markMorningWakeupFired(settings)
                    manual = SegmentType.TIME_WEATHER
                }
                val immediate = manual != null
                val activeColumns = ColumnScheduler.activeTemplates(settings.columnConfigs, activeShow?.name)
                val dueColumn =
                    if (!immediate && !handover && due && !attempted && pending == null && !news) {
                        activeColumns.firstOrNull { ColumnScheduler.due(columnState, it, false) }
                    } else {
                        null
                    }
                val timedStreamBreak =
                    !immediate && !handover && due && !attempted && track != null && track.durationMs <= 0L
                val decision =
                    when {
                        immediate -> FormatClockDecision(requireNotNull(manual), false)
                        handover -> FormatClockDecision(SegmentType.SHIFT_HANDOVER, false)
                        !due || attempted -> null
                        dueColumn != null -> FormatClockDecision(SegmentType.TRACK_BRIDGE, false)
                        timedStreamBreak ->
                            FormatClockDecision(
                                if (pending != null) SegmentType.LISTENER_SHOUTOUT else SegmentType.TRACK_BRIDGE,
                                false,
                            )
                        else -> FormatClock.decide(clockState, cfg, pending != null, false, newsDue, news)
                    } ?: return@withLock
                manual = null
                if (timedStreamBreak) {
                    unknownDurationActiveMs = 0L
                } else {
                    attempted = true
                }
                val persona =
                    state.value.activePersona ?: DjPersona(name = settings.stationName, fxPreset = settings.audio.defaultFxPreset)
                val usedVoice = continuity?.budget?.usedSeconds() ?: 0f
                if (!immediate && usedVoice >= settings.voiceBudgetSecPer30Min) {
                    recordPreRejection("voice_budget_exhausted", decision.segment.name, usedVoice)
                    return@withLock
                }
                val effectiveSettings =
                    if (activeShow != null && activeShow.mood.isNotBlank()) {
                        settings.copy(activeMoodPreset = activeShow.mood)
                    } else {
                        settings
                    }
                val basePlan = continuity?.plan(decision.segment, persona, outgoing, all, effectiveSettings)
                val finalPlan =
                    if (dueColumn != null) {
                        val topic = ColumnScheduler.topicFor(columnState, dueColumn, ColumnScheduler.topicsFor(dueColumn.id), columnSeed)
                        pendingColumnActive = true
                        pendingColumnTopic = topic
                        val colDir =
                            "Radio column «${dueColumn.title}»" +
                                (if (dueColumn.fiction) " (fiction)." else ".") +
                                (topic?.let { " Theme: $it." } ?: "") +
                                " Strictly max ${dueColumn.maxWords} words."
                        (basePlan ?: EditorialPlan()).copy(direction = ((basePlan?.direction ?: "") + "\n" + colDir).trim())
                    } else {
                        pendingColumnActive = false
                        pendingColumnTopic = null
                        basePlan
                    }
                plan = finalPlan
                val safeTrack =
                    if (track != null && track.durationMs <= 0L && track.name == "Live Stream") {
                        track.copy(name = "", artist = "")
                    } else {
                        com.cavefm.music.MetadataPrivacyGate
                            .forDirector(track, privacy)
                    }
                delivery.prepare(
                    decision.copy(plan = finalPlan),
                    safeTrack,
                    com.cavefm.music.MetadataPrivacyGate
                        .forDirector(next, privacy),
                    effectiveSettings,
                    persona,
                    pending?.takeIf { decision.segment == SegmentType.LISTENER_SHOUTOUT },
                    immediate || timedStreamBreak,
                    allowsAiMetadata = effectiveAllowsMeta,
                    privacyRecheck = {
                        com.cavefm.music.MetadataPrivacyGate.effectiveAllows(
                            settingsRepo.settings.value.allowSourceMetadataToAi,
                            music.capabilities,
                        )
                    },
                )
                shift?.assignedPlaylistUri?.takeIf { handover && !immediate && music.type == MusicSourceType.SPOTIFY }
            }
        playlist?.let { optional { music.playContext(it) } }
        Unit
    }

private fun wasNaturalCompletion(
    previous: TrackInfo,
    current: TrackInfo,
): Boolean =
    previous.durationMs > 0L &&
        previous.progressRatio >= 0.85f &&
        (current.id != previous.id || current.progressMs < 10_000L)

private fun RadioDirector.recordPreRejection(
    reason: String,
    segment: String? = null,
    voiceUsed: Float? = null,
) {
    if (lastDecisionReason == reason) return
    lastDecisionReason = reason
    telemetry?.recordDecision(
        BreakDecisionEntity(
            decisionId = "pre_" + UUID.randomUUID().toString().take(10),
            breakId = null,
            createdAtEpochMs = clock.epochMillis(),
            source = music.type.name,
            outputState = if (state.value.outputLost) "lost" else "ok",
            phase = state.value.phase.name,
            segment = segment,
            outcome = "rejected",
            reason = reason,
            voiceBudgetUsedSec = voiceUsed,
        ),
    )
}
