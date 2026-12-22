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

    fun startStation() = dispatch(StationCommand.START, null)

    fun stopStation() = dispatch(StationCommand.STOP, null)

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
                            createdAtEpochMs = clock.epochMillis(),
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
