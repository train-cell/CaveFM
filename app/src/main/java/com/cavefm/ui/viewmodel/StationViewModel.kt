package com.cavefm.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cavefm.core.TimeProvider
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.TrackInfo
import com.cavefm.music.PlaybackCommand
import com.cavefm.radio.RadioDirector
import com.cavefm.radio.ShoutoutSource
import com.cavefm.service.StationCommand
import com.cavefm.service.execute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** UI-facing station state derived from the Radio Director. */
data class StationUiState(
    val phase: DirectorPhase = DirectorPhase.STOPPED,
    val currentTrack: TrackInfo? = null,
    val nextTrack: TrackInfo? = null,
    // NEW-02: session-scoped "Πριν" — cleared on skip, queue change or source change.
    val previousTrack: TrackInfo? = null,
    val activePersona: DjPersona? = null,
    val armed: ArmedBreak? = null,
    val lastQuote: String? = null,
    val muted: Boolean = false,
    val kiosk: Boolean = false,
    val broadcasterOverride: String? = null,
    val outputLost: Boolean = false,
    val lastFailure: String? = null,
    val speaking: ArmedBreak? = null,
    val playbackPending: Boolean = false,
    val playbackFailed: Boolean = false,
    val sending: Boolean = false,
    val shoutoutError: String? = null,
    val lastShoutoutId: Long = 0,
)

/**
 * Station console ViewModel: transport, broadcaster lock, mute, kiosk and
 * the 240-char-validated shoutout queue.
 */
class StationViewModel(
    private val director: RadioDirector,
    private val settingsRepo: SettingsRepository,
    private val shoutouts: ShoutoutSource,
    private val clock: TimeProvider,
    scope: CoroutineScope? = null,
    private val control: suspend (PlaybackCommand) -> Boolean = { false },
    private val dispatch: (StationCommand, String?) -> Unit = director::execute,
) : ViewModel() {
    private val worker = scope ?: viewModelScope
    private val _state = MutableStateFlow(StationUiState())
    val state: StateFlow<StationUiState> = _state.asStateFlow()

    init {
        worker.launch {
            director.state.collect { ds ->
                _state.update {
                    it.copy(
                        phase = ds.phase,
                        playbackFailed = it.playbackFailed && ds.phase != DirectorPhase.STOPPED && !ds.outputLost,
                        // NEW-02: keep the last confirmed track as session "Πριν"; clear on stop/source change.
                        previousTrack =
                            when {
                                ds.phase == DirectorPhase.STOPPED || ds.currentTrack == null -> null
                                it.currentTrack != null && it.currentTrack.id != ds.currentTrack.id -> it.currentTrack
                                else -> it.previousTrack
                            },
                        currentTrack = ds.currentTrack,
                        nextTrack = ds.nextTrack,
                        activePersona = ds.activePersona,
                        armed = ds.armed,
                        speaking = ds.speaking,
                        outputLost = ds.outputLost,
                        lastFailure = ds.lastFailure,
                        lastQuote = ds.lastQuote,
                        muted = ds.muted,
                    )
                }
            }
        }
    }

    /** NEW-01: Listener/Producer view persists per device. */
    fun setProducerView(producer: Boolean) = settingsRepo.update { it.copy(producerView = producer) }

    /** NEW-03: shared-screen privacy toggle. */
    fun kioskPrivate(enable: Boolean) = settingsRepo.update { it.copy(kioskPrivate = enable) }

    /** NEW-04: per-view shortcut lists, max three, with reorder and reset. */
    fun setShortcutsListener(keys: List<String>) = settingsRepo.update { it.copy(shortcutsListener = keys.distinct().take(3)) }

    fun setShortcutsProducer(keys: List<String>) = settingsRepo.update { it.copy(shortcutsProducer = keys.distinct().take(3)) }

    fun moveShortcut(
        producer: Boolean,
        key: String,
        delta: Int,
    ) = settingsRepo.update { s ->
        val list = (if (producer) s.shortcutsProducer else s.shortcutsListener).toMutableList()
        val idx = list.indexOf(key)
        val target = (idx + delta).coerceIn(0, (list.size - 1).coerceAtLeast(0))
        if (idx >= 0 && idx != target) {
            list.removeAt(idx)
            list.add(target, key)
        }
        if (producer) s.copy(shortcutsProducer = list) else s.copy(shortcutsListener = list)
    }

    fun resetShortcuts(producer: Boolean) =
        settingsRepo.update { s ->
            if (producer) s.copy(shortcutsProducer = emptyList()) else s.copy(shortcutsListener = emptyList())
        }

    /** NEW-02: clears session "Πριν" when queue/source changes or station stops. */
    fun clearPreviousTrack() = _state.update { it.copy(previousTrack = null) }

    fun startStation() = dispatch(StationCommand.START, null)

    fun stopStation() {
        _state.update { it.copy(previousTrack = null) }
        dispatch(StationCommand.STOP, null)
    }

    fun toggleMute() = dispatch(StationCommand.TOGGLE_MUTE, null)

    fun playback(command: PlaybackCommand) {
        val snapshot = state.value
        if (snapshot.outputLost ||
            snapshot.playbackPending ||
            snapshot.phase == DirectorPhase.STOPPED ||
            snapshot.phase == DirectorPhase.ON_AIR
        ) {
            return
        }
        if (command == PlaybackCommand.NEXT || command == PlaybackCommand.PREVIOUS) {
            _state.update { it.copy(previousTrack = null) }
        }
        _state.update { it.copy(playbackPending = true, playbackFailed = false) }
        worker.launch {
            try {
                val ok = control(command)
                if (!ok)_state.update { it.copy(playbackFailed = true) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(playbackFailed = true) }
            } finally {
                _state.update { it.copy(playbackPending = false) }
            }
        }
    }

    fun skip() = dispatch(StationCommand.SKIP_BREAK, null)

    fun confirmOutput() = dispatch(StationCommand.CONFIRM_OUTPUT, null)

    fun setBroadcaster(name: String?) {
        dispatch(StationCommand.BROADCASTER, name)
        _state.update { it.copy(broadcasterOverride = name) }
    }

    fun toggleKiosk() = _state.update { it.copy(kiosk = !it.kiosk) }

    fun forceBreak() = dispatch(StationCommand.FORCE_BREAK, null)

    fun dropStinger() = dispatch(StationCommand.DROP_STINGER, null)

    fun playSkit() = dispatch(StationCommand.SKIT, null)

    fun classic(enable: Boolean) = settingsRepo.update { it.copy(classic = enable) }

    fun night(enable: Boolean) = settingsRepo.update { it.copy(nightDim = enable) }

    /** Queues a shoutout; rejects empty or >240-char messages. */
    fun sendShoutout(
        sender: String,
        message: String,
        onSaved: () -> Unit = {},
        // NEW-14: optional air window [start, end) in station-zone epoch millis + optional track target.
        windowStartMs: Long? = null,
        windowEndMs: Long? = null,
        requestedTrackUri: String? = null,
    ): Boolean {
        val trimmed = message.trim()
        when {
            trimmed.isEmpty() -> {
                _state.update { it.copy(shoutoutError = "Message required") }
                return false
            }
            trimmed.length > ShoutoutItem.MAX_MESSAGE_CHARS -> {
                _state.update { it.copy(shoutoutError = "Max ${ShoutoutItem.MAX_MESSAGE_CHARS} characters") }
                return false
            }
        }
        if (state.value.sending) return false
        _state.update { it.copy(sending = true, shoutoutError = null) }
        worker.launch {
            try {
                val id =
                    shoutouts.insert(
                        ShoutoutItem(
                            sender = sender.trim().ifBlank { "Anonymous" },
                            message = trimmed,
                            requestedTrackUri = requestedTrackUri?.trim()?.takeIf { it.isNotBlank() },
                            createdAtEpochMs = clock.epochMillis(),
                            windowStartMs = windowStartMs,
                            windowEndMs = windowEndMs,
                        ),
                    )
                _state.update { it.copy(lastShoutoutId = id) }
                onSaved()
            } catch (
                e: kotlinx.coroutines.CancellationException,
            ) {
                throw e
            } catch (
                _: Exception,
            ) {
                _state.update { it.copy(shoutoutError = "Could not save. Retry.") }
            } finally {
                _state.update { it.copy(sending = false) }
            }
        }
        return true
    }

    /** R03: cancels the most recently queued shoutout and clears the undo handle. */
    fun undoLastShoutout() {
        val id = state.value.lastShoutoutId
        if (id <= 0L) return
        worker.launch {
            runCatching { shoutouts.undo(id) }
            _state.update { it.copy(lastShoutoutId = 0L) }
        }
    }
}
