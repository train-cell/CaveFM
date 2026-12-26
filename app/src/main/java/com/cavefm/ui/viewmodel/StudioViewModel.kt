package com.cavefm.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.PrebuiltScript
import com.cavefm.domain.model.StationSettings
import com.cavefm.radio.AssetCounts
import com.cavefm.ui.navigation.ConsoleActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class StudioUiState(
    val assetCounts: AssetCounts = AssetCounts(0, 0, 0, 0),
    val building: Boolean = false,
    val buildProgress: Pair<String, Float>? = null,
    val inspections: Map<String, String> = emptyMap(),
    val auditioning: Boolean = false,
    val pipeline: com.cavefm.radio.PipelineStepperState = com.cavefm.radio.PipelineStepperState(),
    val auditionResult: String? = null,
)

/** Survives Activity recreation so Studio asset builds and auditions never get cancelled on rotation. */
class StudioViewModel(
    private val container: AppContainer,
) : ViewModel() {
    private val _state = MutableStateFlow(StudioUiState())
    val state: StateFlow<StudioUiState> = _state.asStateFlow()

    private var buildJob: Job? = null
    private var dry: Pair<DjPersona, com.cavefm.brain.TtsAudio>? = null

    init {
        refreshCounts()
    }

    fun compare(persona: DjPersona) {
        if (_state.value.auditioning)return
        val sample = dry
        if (sample == null || sample.first.copy(fxPreset = persona.fxPreset) != persona) {
            _state.update { it.copy(auditionResult = "Use Test Voice first, then change only FX.") }
            return
        }
        _state.update { it.copy(auditioning = true) }
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val audio = sample.second
                val pcm =
                    com.cavefm.audio.dsp.BroadcastDspChain
                        .process(audio.samples.copyOf(), audio.sampleRate, persona.fxPreset)
                val result = container.priorityGate.playPreview(pcm, audio.sampleRate)
                _state.update {
                    it.copy(
                        auditionResult = if (result.success)"Same take · " + persona.fxPreset.name else "Preview deferred",
                    )
                }
            } finally {
                _state.update { it.copy(auditioning = false) }
            }
        }
    }

    fun repair() {
        if (state.value.building)return
        _state.update { it.copy(building = true) }
        buildJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val n = container.assetFactory.rebuildUnhealthy(container.assetFactory.scripts())
                    _state.update { it.copy(buildProgress = "Repaired $n clips" to 1f) }
                } finally {
                    _state.update { it.copy(building = false) }
                    refreshCounts()
                }
            }
    }

    fun refreshCounts() {
        viewModelScope.launch(Dispatchers.IO) {
            val counts = container.assetFactory.counts()
            val checks = container.assetFactory.inspectAll().associate { it.id to it.health.name }
            _state.update { it.copy(assetCounts = counts, inspections = checks) }
        }
    }

    fun buildMissing(maxClips: Int? = null) {
        if (_state.value.building) return
        _state.update { it.copy(building = true) }
        buildJob =
            viewModelScope.launch(Dispatchers.Default) {
                val counts =
                    container.assetFactory.buildMissing(
                        onProgress = { label, done, total ->
                            _state.update { it.copy(buildProgress = label to (done.toFloat() / total.coerceAtLeast(1))) }
                        },
                        isCancelled = { !_state.value.building },
                        maxClips = maxClips,
                    )
                _state.update { it.copy(assetCounts = counts, building = false) }
                refreshCounts()
            }
    }

    fun cancelBuild() {
        _state.update { it.copy(building = false) }
        buildJob?.cancel()
    }

    fun regenerate(script: PrebuiltScript) {
        viewModelScope.launch(Dispatchers.Default) {
            container.assetFactory.regenerate(script)
            val counts = container.assetFactory.counts()
            val checks = container.assetFactory.inspectAll().associate { it.id to it.health.name }
            _state.update { it.copy(assetCounts = counts, inspections = checks) }
        }
    }

    fun previewScript(
        filesDir: File,
        script: PrebuiltScript,
    ) {
        viewModelScope.launch {
            val sub =
                when (script.segmentType) {
                    com.cavefm.domain.model.SegmentType.STINGER -> "jingles/stinger_${script.id}.wav"
                    com.cavefm.domain.model.SegmentType.PARODY_SKIT -> "skits/skit_${script.id}.wav"
                    else -> "fallback/fallback_${script.id}.wav"
                }
            ConsoleActions.playWavFile(container, File(filesDir, "assets/$sub"))
        }
    }

    fun audition(
        persona: DjPersona,
        settings: StationSettings,
    ) {
        if (_state.value.auditioning) return
        _state.update { it.copy(auditioning = true, auditionResult = "Writing ${persona.name}'s script…") }
        viewModelScope.launch {
            val res =
                ConsoleActions.auditionPersona(
                    container,
                    persona,
                    settings,
                    { sample -> dry = persona to sample },
                    { step -> _state.update { it.copy(pipeline = step) } },
                ) { status ->
                    _state.update { it.copy(auditionResult = status) }
                }
            _state.update { it.copy(auditioning = false, auditionResult = res) }
        }
    }

    fun savePersona(persona: DjPersona) {
        viewModelScope.launch { container.personaRepo.upsert(persona) }
    }

    fun deletePersona(persona: DjPersona) {
        viewModelScope.launch { container.personaRepo.delete(persona) }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { StudioViewModel(container) }
            }
    }
}
