package com.cavefm.radio

import com.cavefm.core.KeyValueStore
import com.cavefm.core.TimeProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class FeedbackProposal(
    val field: String, // "maxScriptWords" | "djBreakMinTracks"
    val oldValue: Int,
    val newValue: Int,
    val direction: String,
)

@Serializable
private data class FeedbackStoreState(
    val votes: Map<String, String> = emptyMap(),
    val lastApplied: FeedbackProposal? = null,
)

/** NEW-13: Listener reactions stored cleanly in JSON; 1 vote per breakId, proposal after 3, with Undo. */
class ListenerFeedbackStore(
    private val store: KeyValueStore,
    private val clock: TimeProvider,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var state: FeedbackStoreState = load()
    private val rev = kotlinx.coroutines.flow.MutableStateFlow(0)
    val revision: kotlinx.coroutines.flow.StateFlow<Int> = rev

    fun vote(
        breakId: String,
        direction: String,
    ): Boolean =
        synchronized(lock) {
            if (breakId.isBlank() || direction !in setOf("liked", "shorter", "sparser")) return false
            if (breakId in state.votes) return false
            state = state.copy(votes = state.votes + (breakId to direction))
            persist()
            true
        }

    fun votes(): Map<String, String> = synchronized(lock) { state.votes.toMap() }

    fun likedBreakIds(): Set<String> = synchronized(lock) { state.votes.filterValues { it == "liked" }.keys }

    fun proposal(config: com.cavefm.domain.model.FormatClockConfig): FeedbackProposal? =
        synchronized(lock) {
            val shorter = state.votes.values.count { it == "shorter" }
            val sparser = state.votes.values.count { it == "sparser" }
            when {
                shorter >= 3 -> {
                    val next = (config.maxScriptWords - 10).coerceIn(config.minScriptWords, 500)
                    if (next == config.maxScriptWords) null else FeedbackProposal("maxScriptWords", config.maxScriptWords, next, "shorter")
                }
                sparser >= 3 -> {
                    val next = (config.djBreakMinTracks + 1).coerceIn(1, config.djBreakMaxTracks)
                    if (next ==
                        config.djBreakMinTracks
                    ) {
                        null
                    } else {
                        FeedbackProposal("djBreakMinTracks", config.djBreakMinTracks, next, "sparser")
                    }
                }
                else -> null
            }
        }

    fun applyProposal(
        proposal: FeedbackProposal,
        current: com.cavefm.domain.model.StationSettings,
    ): com.cavefm.domain.model.StationSettings =
        synchronized(lock) {
            val next =
                when (proposal.field) {
                    "maxScriptWords" ->
                        current.copy(
                            formatClock =
                                current.formatClock.copy(
                                    maxScriptWords = proposal.newValue.coerceIn(current.formatClock.minScriptWords, 500),
                                ),
                        )
                    "djBreakMinTracks" ->
                        current.copy(
                            formatClock =
                                current.formatClock.copy(
                                    djBreakMinTracks = proposal.newValue.coerceIn(1, current.formatClock.djBreakMaxTracks),
                                ),
                        )
                    else -> current
                }
            state = state.copy(votes = state.votes.filterValues { it != proposal.direction }, lastApplied = proposal)
            persist()
            next
        }

    fun undoLastApplied(current: com.cavefm.domain.model.StationSettings): com.cavefm.domain.model.StationSettings =
        synchronized(lock) {
            val last = state.lastApplied ?: return current
            state = state.copy(lastApplied = null)
            persist()
            when (last.field) {
                "maxScriptWords" ->
                    if (current.formatClock.maxScriptWords == last.newValue) {
                        current.copy(formatClock = current.formatClock.copy(maxScriptWords = last.oldValue))
                    } else {
                        current
                    }
                "djBreakMinTracks" ->
                    if (current.formatClock.djBreakMinTracks == last.newValue) {
                        current.copy(formatClock = current.formatClock.copy(djBreakMinTracks = last.oldValue))
                    } else {
                        current
                    }
                else -> current
            }
        }

    fun canUndo(): Boolean = synchronized(lock) { state.lastApplied != null }

    fun dismissDirection(direction: String) =
        synchronized(lock) {
            state = state.copy(votes = state.votes.filterValues { it != direction })
            persist()
        }

    fun clear() =
        synchronized(lock) {
            state = FeedbackStoreState()
            persist()
        }

    private fun load(): FeedbackStoreState =
        runCatching {
            val raw = store.getString(KEY) ?: return FeedbackStoreState()
            json.decodeFromString(FeedbackStoreState.serializer(), raw)
        }.getOrDefault(FeedbackStoreState())

    private fun persist() {
        store.putString(KEY, json.encodeToString(FeedbackStoreState.serializer(), state))
        rev.value++
    }

    companion object {
        const val KEY = "listener_feedback_v1"
    }
}
