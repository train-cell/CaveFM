package com.cavefm.brain

import com.cavefm.core.KeyValueStore
import com.cavefm.core.TimeProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * TTS-only pronunciation overrides (`A14`): transforms acronyms, station callsigns,
 * and Greek toponyms ONLY on text sent to TTS while keeping on-screen transcripts readable.
 */
class TtsPronunciationDictionary(
    private val overrides: Map<String, String>,
) {
    fun forTts(displayText: String): String {
        if (overrides.isEmpty() || displayText.isBlank()) return displayText
        var result = displayText
        overrides.entries
            .sortedByDescending { it.key.length }
            .forEach { (source, spoken) ->
                if (source.isNotBlank() && spoken.isNotBlank()) {
                    result = result.replace(source, spoken)
                }
            }
        return result
    }
}

@Serializable
private data class MotifRecord(
    val dj: String,
    val motif: String,
    val atMs: Long,
)

@Serializable
private data class ApprovedHandoverNote(
    val fromDj: String,
    val toDj: String,
    val note: String,
    val createdAtMs: Long,
)

@Serializable
private data class DjMemoryState(
    val motifs: List<MotifRecord> = emptyList(),
    val handoverNote: ApprovedHandoverNote? = null,
    val sessionBreaks: Int = 0,
)

/**
 * 3-Tier DJ Memory Engine (`UPG-08`, `A13`, `A15`): per-DJ motif cooldown across
 * recent 20 breaks, session arc counter, and isolated one-shot approved shift
 * handover notes deleted immediately after consumption.
 */
class DjMemoryEngine(
    private val store: KeyValueStore,
    private val clock: TimeProvider,
    private val motifCooldownMs: Long = 6 * 3600_000L,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var state: DjMemoryState = load()

    fun recordAiredBreak(
        djName: String,
        transcript: String,
        explicitMotifs: List<String> = emptyList(),
    ) = synchronized(lock) {
        val now = clock.epochMillis()
        val extracted = (explicitMotifs + extractMotifs(transcript)).map { it.trim().lowercase() }.filter { it.length >= 4 }.distinct()
        val kept = state.motifs.filter { now - it.atMs < motifCooldownMs }
        val appended = extracted.map { MotifRecord(djName.lowercase(), it, now) }
        state = state.copy(motifs = (kept + appended).takeLast(MAX_MOTIFS), sessionBreaks = state.sessionBreaks + 1)
        persist()
    }

    fun activeAvoidMotifs(djName: String): List<String> =
        synchronized(lock) {
            val now = clock.epochMillis()
            val key = djName.lowercase()
            state.motifs
                .filter { it.dj == key && now - it.atMs < motifCooldownMs }
                .map { it.motif }
                .distinct()
        }

    fun saveApprovedHandoverNote(
        fromDj: String,
        toDj: String,
        note: String,
    ) = synchronized(lock) {
        val clean = note.trim().take(200)
        if (clean.isBlank()) return
        state = state.copy(handoverNote = ApprovedHandoverNote(fromDj, toDj, clean, clock.epochMillis()))
        persist()
    }

    /** Returns and deletes the approved handover note ONLY when [targetDj] takes over. */
    fun peekNote(targetDj: String): String? = synchronized(lock) { state.handoverNote?.takeIf { it.toDj.equals(targetDj, true) }?.note }

    fun consumeHandoverNoteFor(targetDj: String): String? =
        synchronized(lock) {
            val note = state.handoverNote ?: return null
            if (!note.toDj.equals(targetDj, ignoreCase = true)) return null
            state = state.copy(handoverNote = null)
            persist()
            note.note
        }

    fun clearAll() =
        synchronized(lock) {
            state = DjMemoryState()
            persist()
        }

    private fun extractMotifs(transcript: String): List<String> =
        transcript
            .lowercase()
            .split(Regex("[^\\p{L}0-9]+"))
            .filter { it.length >= 6 && it !in STOP_WORDS }
            .take(5)

    private fun load(): DjMemoryState =
        runCatching {
            val raw = store.getString(KEY) ?: return DjMemoryState()
            json.decodeFromString(DjMemoryState.serializer(), raw)
        }.getOrDefault(DjMemoryState())

    private fun persist() {
        store.putString(KEY, json.encodeToString(DjMemoryState.serializer(), state))
    }

    companion object {
        const val KEY = "dj_memory_state_v1"
        private const val MAX_MOTIFS = 80
        private val STOP_WORDS = setOf("λοιπόν", "σήμερα", "εδώ", "cavefm", "underground", "music", "track", "playing")
    }
}

/** Rolling 30-minute voice-seconds cap (`A16`) summing actual aired clip durations. */
class VoiceSecondsBudget(
    private val clock: TimeProvider,
    private val maxSecondsPer30Min: Float = 180f,
    private val windowMs: Long = 30 * 60_000L,
) {
    private val lock = Any()
    private val aired = ArrayDeque<Pair<Long, Float>>()

    fun usedSeconds(): Float =
        synchronized(lock) {
            prune()
            aired.sumOf { it.second.toDouble() }.toFloat()
        }

    fun canSpeak(estimatedSec: Float): Boolean =
        synchronized(lock) {
            prune()
            val used = aired.sumOf { it.second.toDouble() }.toFloat()
            used + estimatedSec <= maxSecondsPer30Min
        }

    fun recordSpoken(durationSec: Float) =
        synchronized(lock) {
            if (durationSec <= 0f) return
            prune()
            aired.addLast(clock.epochMillis() to durationSec)
        }

    private fun prune() {
        val cutoff = clock.epochMillis() - windowMs
        while (aired.isNotEmpty() && aired.first().first < cutoff) aired.removeFirst()
    }
}

data class CallerEpisode(
    val djName: String,
    val episodeNumber: Int,
    val callerAlias: String,
    val premise: String,
    val reminder: String,
)

@Serializable
private data class CallerSeriesState(
    val completedByDj: Map<String, Int> = emptyMap(),
    val lastUsedMsByDj: Map<String, Long> = emptyMap(),
)

/** Three-episode recurring caller arcs per DJ (`A17`), unlocking next episode ONLY after confirmed playback. */
class CallerSeriesTracker(
    private val store: KeyValueStore,
    private val clock: TimeProvider,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var state: CallerSeriesState = load()

    fun nextEpisodeFor(djName: String): CallerEpisode? =
        synchronized(lock) {
            val key = djName.lowercase()
            val done = state.completedByDj[key] ?: 0
            val nextNum = done + 1
            episodesFor(djName).firstOrNull { it.episodeNumber == nextNum }
        }

    fun markEpisodeAired(
        djName: String,
        episodeNumber: Int,
    ) = synchronized(lock) {
        val key = djName.lowercase()
        val prev = state.completedByDj[key] ?: 0
        if (episodeNumber == prev + 1) {
            state =
                state.copy(
                    completedByDj = state.completedByDj + (key to episodeNumber),
                    lastUsedMsByDj = state.lastUsedMsByDj + (key to clock.epochMillis()),
                )
            persist()
        }
    }

    fun reset() =
        synchronized(lock) {
            state = CallerSeriesState()
            persist()
        }

    private fun episodesFor(djName: String): List<CallerEpisode> =
        listOf(
            CallerEpisode(djName, 1, "Νίκος από το υπόγειο", "Κόλλησε στο τελευταίο λεωφορείο με σβηστό κινητό.", ""),
            CallerEpisode(
                djName,
                2,
                "Νίκος από το υπόγειο",
                "Βρήκε το νυχτερινό τρένο αλλά πήρε λάθος κατεύθυνση.",
                "Προηγούμενη κλήση: έχασε το τελευταίο λεωφορείο.",
            ),
            CallerEpisode(
                djName,
                3,
                "Νίκος από το υπόγειο",
                "Έφτασε σπίτι στις 4 το πρωί και ξέχασε τα κλειδιά μέσα.",
                "Προηγούμενη κλήση: πήρε λάθος νυχτερινό τρένο.",
            ),
        )

    private fun load(): CallerSeriesState =
        runCatching {
            val raw = store.getString(KEY) ?: return CallerSeriesState()
            json.decodeFromString(CallerSeriesState.serializer(), raw)
        }.getOrDefault(CallerSeriesState())

    private fun persist() {
        store.putString(KEY, json.encodeToString(CallerSeriesState.serializer(), state))
    }

    companion object {
        const val KEY = "caller_series_state_v1"
    }
}
