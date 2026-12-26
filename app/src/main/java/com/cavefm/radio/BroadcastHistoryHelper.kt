package com.cavefm.radio

import com.cavefm.brain.AvoidEntry
import com.cavefm.data.db.BroadcastLogDao
import com.cavefm.data.db.BroadcastLogEntity
import com.cavefm.domain.model.ArmedBreak
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** History & log-entity helpers extracted from [RadioDirector] to keep it modular. */
internal object BroadcastHistoryHelper {
    private val hhmm = DateTimeFormatter.ofPattern("HH:mm")

    suspend fun recentAvoidHistory(
        logDao: BroadcastLogDao,
        limit: Int,
        timezone: String,
    ): List<AvoidEntry> {
        val recent = runCatching { logDao.recent(limit).first() }.getOrDefault(emptyList())
        val zone = ZoneId.of(timezone)
        return recent.map { row ->
            val words =
                row.transcript
                    .trim()
                    .split(Regex("\\s+"))
                    .filter { it.isNotBlank() }
                    .take(7)
            AvoidEntry(
                timeLabel = Instant.ofEpochMilli(row.createdAtEpochMs).atZone(zone).format(hhmm),
                firstWords = words.joinToString(" "),
                topic = row.segmentType.lowercase(),
            )
        }
    }

    fun toArmedBreak(
        artifact: BreakArtifact,
        track: com.cavefm.domain.model.TrackInfo?,
        shoutoutId: Long?,
        newsTitle: String?,
    ): ArmedBreak =
        ArmedBreak(
            armedForTrackId = track?.id ?: "",
            segmentType = artifact.segmentType,
            filePath = artifact.filePath,
            transcript = artifact.transcript,
            personaName = artifact.personaName,
            llmModel = artifact.llmModel,
            ttsModel = artifact.ttsModel,
            llmKeyId = artifact.llmKeyId,
            ttsKeyId = artifact.ttsKeyId,
            llmMs = artifact.llmMs,
            ttsMs = artifact.ttsMs,
            dspMs = artifact.dspMs,
            durationSec = artifact.durationSec,
            shoutoutId = shoutoutId,
            newsTitle = newsTitle,
            prevTrackName = track?.displayName,
            avoidSummary = artifact.avoidSummary,
        )

    fun toLogEntity(
        armed: ArmedBreak,
        nowEpochMs: Long,
        newTrackName: String?,
    ): BroadcastLogEntity =
        BroadcastLogEntity(
            createdAtEpochMs = nowEpochMs,
            shiftId = armed.personaName.lowercase(),
            personaName = armed.personaName,
            segmentType = armed.segmentType.name,
            prevTrack = armed.prevTrackName ?: newTrackName,
            nextTrack = newTrackName,
            transcript = armed.transcript,
            avoidSummary = armed.avoidSummary,
            llmModel = armed.llmModel,
            llmKeyId = armed.llmKeyId,
            ttsModel = armed.ttsModel,
            ttsKeyId = armed.ttsKeyId,
            llmMs = armed.llmMs,
            ttsMs = armed.ttsMs,
            dspMs = armed.dspMs,
            durationSec = armed.durationSec,
            audioFilePath = armed.filePath,
        )

    suspend fun produceLive(
        decision: FormatClockDecision,
        persona: com.cavefm.domain.model.DjPersona,
        track: com.cavefm.domain.model.TrackInfo?,
        nextTrack: com.cavefm.domain.model.TrackInfo?,
        shoutout: com.cavefm.domain.model.ShoutoutItem?,
        settings: com.cavefm.domain.model.StationSettings,
        allowsAiMetadata: Boolean,
        logDao: BroadcastLogDao,
        context: ContextProvider,
        breaks: BreakFactory,
        breakId: String = "",
        privacyRecheck: () -> Boolean = { allowsAiMetadata },
    ): Pair<BreakArtifact, String?> {
        val allowedNow = allowsAiMetadata && privacyRecheck()
        val history =
            if (allowedNow) {
                recentAvoidHistory(logDao, settings.formatClock.antiRepetitionHistory, settings.timezone)
            } else {
                emptyList()
            }
        val safeShoutout =
            com.cavefm.music.MetadataPrivacyGate
                .shoutoutForAi(shoutout, allowedNow)
        val ctx =
            context.snapshot(
                decision.segment,
                persona.name.lowercase(),
                persona.name,
                if (allowedNow) track?.displayName?.takeIf { it.isNotBlank() && it != " — " } else null,
                if (allowedNow) nextTrack?.displayName?.takeIf { it.isNotBlank() && it != " — " } else null,
                safeShoutout,
                history,
            )
        val plan = decision.plan
        val enriched =
            com.cavefm.music.MetadataPrivacyGate.sanitizeContext(
                ctx.copy(
                    avoidMotifs = if (allowedNow) plan?.avoid.orEmpty() else emptyList(),
                    houseLore = settings.houseLore,
                    behaviorHint = if (allowedNow) plan?.hint else null,
                    handoverNote = if (allowedNow) plan?.note else null,
                ),
                allowedNow,
                shoutout,
            )
        val directed =
            settings.copy(
                customSystemPrompt = listOfNotNull(settings.customSystemPrompt, plan?.direction).joinToString("\n").trim(),
            )
        return breaks.produce(
            BreakRequest(
                decision.segment,
                decision.twoSpeaker || plan?.secondVoice != null,
                persona,
                enriched,
                directed,
                breakId,
                plan?.secondVoice,
                metadataAllowedAtStart = allowedNow,
                privacyRecheck = privacyRecheck,
            ),
        ) to ctx.news
    }
}
