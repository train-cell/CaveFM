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
        onStatus: (String) -> Unit = {},
    ): String =
        withContext(Dispatchers.Default) {
            runCatching {
                onStatus("Writing ${persona.name}'s script…")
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
                onStatus("Rendering ${persona.voiceName} voice (LLM ${script.llmMs}ms)…")
                val ttsStart = container.clock.epochMillis()
                val (ttsSel, audio) = synthesizeAuditionWithFailover(container, persona, script.text)
                val ttsMs = container.clock.epochMillis() - ttsStart
                val dspStart = container.clock.epochMillis()
                val trimmed = BroadcastDspChain.trimSilenceAndFade(audio.samples, audio.sampleRate)
                val mastered = BroadcastDspChain.process(trimmed, audio.sampleRate, persona.fxPreset)
                val dspMs = container.clock.epochMillis() - dspStart
                val summary =
                    "LLM ${script.llmMs}ms (${script.llmModel}) • TTS ${ttsMs}ms (${ttsSel.model}) • DSP ${dspMs}ms — ${script.text.take(
                        72,
                    )}"
                onStatus(summary)
                container.logger.i("Audition OK: $summary")
                container.player.play(mastered, audio.sampleRate)
                summary
            }.getOrElse { err ->
                container.logger.w("Audition failed: ${err.message}", err)
                "Audition failed: ${err.message}"
            }
        }

    private suspend fun synthesizeAuditionWithFailover(
        container: AppContainer,
        persona: DjPersona,
        scriptText: String,
    ): Pair<com.cavefm.brain.RouterSelection, com.cavefm.brain.TtsAudio> {
        while (true) {
            val sel = container.router.selectTts()
            try {
                val audio =
                    container.ttsClient.synthesize(
                        sel.key.apiKey,
                        sel.model,
                        persona.directorsNote,
                        scriptText,
                        persona.voiceName,
                    )
                container.router.recordSuccess(sel.key.keyId, sel.model)
                return sel to audio
            } catch (e: com.cavefm.brain.GeminiHttpError) {
                container.router.recordError(sel.key.keyId, sel.model, e.code, e.body)
                container.logger.w("Audition TTS HTTP ${e.code} on ${sel.model}; failing over")
            } catch (e: Exception) {
                container.router.recordIoError(sel.key.keyId, sel.model)
                container.logger.w("Audition TTS error on ${sel.model}: ${e.message}; failing over")
            }
        }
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

    suspend fun playTracksOrLaunch(
        context: Context,
        container: AppContainer,
        tracks: List<TrackInfo>,
    ) {
        val uris = tracks.map { "spotify:track:${it.id}" }
        val ok = runCatching { container.spotifyApi.playUris(uris) }.getOrDefault(false)
        if (!ok) {
            uris.firstOrNull()?.let { firstUri ->
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, firstUri.toUri()).setPackage("com.spotify.music"))
                }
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
        val prom = DiagnosticsExporter.prometheusText(container.telemetry.snapshot.value, container.redactor)
        val logs =
            container.logger
                .recentLines()
                .takeLast(80)
                .joinToString("\n")
        val text = "$prom\n\n# RECENT REDACTED LOGS\n$logs"
        context.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
                "CaveFM redacted diagnostics & logs",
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
