package com.cavefm.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.cavefm.brain.KeyVerifyResult
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.StationSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SystemUiState(
    val verifyResults: List<KeyVerifyResult> = emptyList(),
    val geminiKeys: List<String> = emptyList(),
    val spotifyClientId: String = "",
    val spotifyUserName: String? = null,
    val draftDirty: Boolean = false,
)

/** Owns System cockpit state (Health/Vault/Tuning draft) across configuration changes. */
class SystemViewModel(
    private val container: AppContainer,
) : ViewModel() {
    private val _state =
        MutableStateFlow(
            SystemUiState(
                geminiKeys = container.secureStorage.geminiApiKeys(),
                spotifyClientId = container.secureStorage.spotifyClientId,
            ),
        )
    val state: StateFlow<SystemUiState> = _state.asStateFlow()

    private val _draft = MutableStateFlow(container.settingsRepo.settings.value)
    val draft: StateFlow<StationSettings> = _draft.asStateFlow()

    fun updateDraft(transform: (StationSettings) -> StationSettings) {
        _draft.update(transform)
        _state.update { it.copy(draftDirty = _draft.value != container.settingsRepo.settings.value) }
    }

    fun applyDraft(refreshModels: Boolean = false) {
        val next = _draft.value
        val modelsChanged =
            refreshModels ||
                next.llmModels != container.settingsRepo.settings.value.llmModels ||
                next.ttsModels != container.settingsRepo.settings.value.ttsModels
        container.settingsRepo.update { next }
        if (modelsChanged) container.refreshKeys()
        _state.update { it.copy(draftDirty = false) }
    }

    fun discardDraft() {
        _draft.value = container.settingsRepo.settings.value
        _state.update { it.copy(draftDirty = false) }
    }

    fun refreshSpotifyProfile(connected: Boolean) {
        if (!connected) {
            _state.update { it.copy(spotifyUserName = null) }
            return
        }
        viewModelScope.launch {
            val name = runCatching { container.spotifyApi.currentUserDisplayName() }.getOrNull()
            _state.update { it.copy(spotifyUserName = name) }
        }
    }

    fun verifyKeys() {
        container.refreshKeys()
        viewModelScope.launch {
            val results = container.verifyGeminiKeys()
            _state.update { it.copy(verifyResults = results) }
            _draft.value = container.settingsRepo.settings.value
        }
    }

    fun addGeminiKey(raw: String) {
        container.secureStorage.addGeminiApiKey(raw)
        container.refreshKeys()
        _state.update { it.copy(geminiKeys = container.secureStorage.geminiApiKeys()) }
    }

    fun removeGeminiKey(raw: String) {
        container.secureStorage.removeGeminiApiKey(raw)
        container.refreshKeys()
        _state.update { it.copy(geminiKeys = container.secureStorage.geminiApiKeys()) }
    }

    fun saveSpotifyClientId(raw: String) {
        val cleaned = raw.replace(Regex("\\s+"), "")
        container.secureStorage.spotifyClientId = cleaned
        container.syncRedactorSecrets()
        _state.update { it.copy(spotifyClientId = cleaned) }
    }

    fun disconnectSpotify() {
        container.spotifyAuth.disconnect()
        _state.update { it.copy(spotifyUserName = null) }
    }

    fun clearCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { container.director.maintain(clear = true) }
            container.deviceProbe.poll()
            container.telemetry.updateDevice(container.deviceProbe.health.value)
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { SystemViewModel(container) }
            }
    }
}
