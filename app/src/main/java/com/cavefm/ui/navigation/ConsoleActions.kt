package com.cavefm.ui.navigation

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.net.toUri
import com.cavefm.audio.dsp.BroadcastDspChain
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.brain.BroadcastContext
import com.cavefm.brain.ScriptRequest
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.PrebuiltScript
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.ShoutoutItem
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TrackInfo
import com.cavefm.telemetry.DiagnosticsExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Non-UI side-effect helpers invoked from [CaveFmNavHost] to keep navigation lean. */
internal object ConsoleActions {
    suspend fun auditionPersona(
        container: AppContainer,
        persona: DjPersona,
        settings: StationSettings,
    ): String =
        withContext(Dispatchers.Default) {
            runCatching {
                val script =
                    container.scriptGenerator.generate(
                        ScriptRequest(
                            persona = persona,
                            settings = settings,
                            context =
                                BroadcastContext(
                                    segment = SegmentType.TRACK_BRIDGE,
                                    shiftId = persona.name.lowercase(),
                                    djName = persona.name,
                                    timeLabel = container.contextEngine.timeLabel(),
                                    weather = "",
                                    prevTrack = null,
                                    nextTrack = null,
                                    news = null,
                                    shoutout = null,
                                ),
                            twoSpeaker = false,
                        ),
                    )
                val ttsSel = container.router.selectTts()
                val ttsStart = container.clock.epochMillis()
                val audio =
                    container.ttsClient.synthesize(
                        ttsSel.key.apiKey,
                        ttsSel.model,
                        persona.directorsNote,
                        script.text,
                        persona.voiceName,
                    )
                container.router.recordSuccess(ttsSel.key.keyId, ttsSel.model)
                val ttsMs = container.clock.epochMillis() - ttsStart
                val dspStart = container.clock.epochMillis()
                val mastered = BroadcastDspChain.process(audio.samples, audio.sampleRate, persona.fxPreset)
                val dspMs = container.clock.epochMillis() - dspStart
                container.player.play(mastered, audio.sampleRate)
                "LLM ${script.llmMs}ms • TTS ${ttsMs}ms • DSP ${dspMs}ms — ${script.text.take(72)}"
            }.getOrElse { "Audition failed: ${it.message}" }
        }

    suspend fun playWavFile(
        container: AppContainer,
        file: File,
    ) = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext
        runCatching {
            val wav = WavCodec.decode(file.readBytes())
            val pcm = FloatArray(wav.samples.size) { wav.samples[it] / 32768f }
            container.player.play(pcm, wav.sampleRate)
        }
    }

    fun assetFile(
        context: Context,
        script: PrebuiltScript,
    ): File {
        val folder =
            when (script.segmentType) {
                SegmentType.STINGER -> "jingles/stinger_${script.id}.wav"
                SegmentType.PARODY_SKIT -> "skits/skit_${script.id}.wav"
                else -> "fallback/fallback_${script.id}.wav"
            }
        return File(context.filesDir, "assets/$folder")
    }

    suspend fun playPlaylistOrLaunch(
        context: Context,
        container: AppContainer,
        playlist: SpotifyPlaylist,
    ) {
        val ok = runCatching { container.spotifyApi.play(playlist.uri) }.getOrDefault(false)
        if (!ok) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, playlist.uri.toUri()).setPackage("com.spotify.music"))
            }
        }
    }

    suspend fun dedicateTrack(
        container: AppContainer,
        track: TrackInfo,
    ) {
        runCatching { container.spotifyApi.queue("spotify:track:${track.id}") }
        container.shoutoutSource.insert(
            ShoutoutItem(
                sender = "Listener Dedication",
                message = "Next up by request: ${track.displayName}",
                requestedTrackUri = "spotify:track:${track.id}",
                createdAtEpochMs = container.clock.epochMillis(),
            ),
        )
    }

    fun shareDiagnostics(
        context: Context,
        container: AppContainer,
    ) {
        val text = DiagnosticsExporter.prometheusText(container.telemetry.snapshot.value, container.redactor)
        context.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
                "CaveFM redacted diagnostics",
            ),
        )
    }

    fun openSpotify(context: Context) {
        context.packageManager.getLaunchIntentForPackage("com.spotify.music")?.let { context.startActivity(it) }
    }

    fun requestBatteryExemption(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()),
            )
        }
    }

    fun openAppDetails(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
            )
        }
    }
}
