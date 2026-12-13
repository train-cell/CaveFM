package com.cavefm.ui.viewmodel

import androidx.lifecycle.ViewModel
import com.cavefm.core.TimeProvider
import com.cavefm.data.repo.SettingsRepository
import com.cavefm.domain.model.ArmedBreak
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.TrackInfo
import com.cavefm.radio.RadioDirector
import com.cavefm.radio.ShoutoutSource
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
    val shoutoutError: String? = null,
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
    private val scope: CoroutineScope,
    private val stationControl: (Boolean) -> Unit = {},
) : ViewModel() {
    private val _state = MutableStateFlow(StationUiState())
    val state: StateFlow<StationUiState> = _state.asStateFlow()

    init {
        scope.launch {
            director.state.collect { ds ->
                _state.update {
                    it.copy(
                        phase = ds.phase,
                        currentTrack = ds.currentTrack,
                        nextTrack = ds.nextTrack,
                        activePersona = ds.activePersona,
                        armed = ds.armed,
                        lastQuote = ds.lastQuote,
                        muted = ds.muted,
                    )
                }
            }
        }
    }

    fun startStation() {
        stationControl(true)
        director.start()
    }

    fun stopStation() {
        stationControl(false)
        director.stop()
    }

    fun toggleMute() = director.setMuted(!director.state.value.muted)

    fun setBroadcaster(name: String?) {
        director.setBroadcasterOverride(name)
        _state.update { it.copy(broadcasterOverride = name) }
    }

    fun toggleKiosk() = _state.update { it.copy(kiosk = !it.kiosk) }

    fun forceBreak() = director.forceBreak()

    fun dropStinger() = director.dropStinger()

    fun playSkit() = director.playSkit()

    /** Queues a shoutout; rejects empty or >240-char messages. */
    fun sendShoutout(
        sender: String,
        message: String,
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
        scope.launch {
            shoutouts.insert(
                ShoutoutItem(
                    sender = sender.trim().ifBlank { "Anonymous" },
                    message = trimmed,
                    createdAtEpochMs = clock.epochMillis(),
                ),
            )
            _state.update { it.copy(shoutoutError = null) }
        }
        return true
    }
}
