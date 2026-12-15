package com.cavefm.ui.navigation

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.net.toUri
import com.cavefm.audio.dsp.BroadcastDspChain
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.brain.BroadcastContext
import com.cavefm.brain.ScriptRequest
import com.cavefm.brain.SynthesisPurpose
import com.cavefm.di.AppContainer
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.PrebuiltScript
import com.cavefm.domain.model.SegmentType
import com.cavefm.domain.model.SpotifyPlaylist
import com.cavefm.domain.model.StationSettings
import com.cavefm.domain.model.TrackInfo
import com.cavefm.radio.PipelineStage
import com.cavefm.radio.PipelineStepperState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Non-UI side-effect helpers invoked from [CaveFmNavHost] to keep navigation lean. */
internal object ConsoleActions {
    suspend fun auditionPersona(
        container: AppContainer,
        persona: DjPersona,
        settings: StationSettings,
        drySample: (com.cavefm.brain.TtsAudio) -> Unit = {},
        progress: (PipelineStepperState) -> Unit = {},
        onStatus: (String) -> Unit = {},
    ): String =
        withContext(Dispatchers.Default) {
            runCatching {
                progress(PipelineStepperState("preview", PipelineStage.SCRIPT))
                onStatus("Writing ${persona.name}'s script…")
                val script =
                    container.scriptGenerator.generatePreferred(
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
                        { container.ai.buildProviderRegistry() },
                    )
                onStatus("Rendering ${persona.voiceName} voice (LLM ${script.llmMs}ms)…")
                var step = PipelineStepperState("preview", PipelineStage.VOICE, script.llmModel, script.llmMs)
                progress(step)
                val ttsStart = container.clock.epochMillis()
                val (ttsSel, audio) =
                    container.ai.voices.render(
                        settings.localLanAi,
                        com.cavefm.brain.TtsPrompt(persona.directorsNote, script.text, voiceName = persona.voiceName),
                        SynthesisPurpose.PREVIEW,
                    )
                val ttsMs = container.clock.epochMillis() - ttsStart
                step = step.copy(stage = PipelineStage.DSP, voiceModel = ttsSel.model, voiceMs = ttsMs)
                progress(step)
                val dspStart = container.clock.epochMillis()
                val trimmed = BroadcastDspChain.trimSilenceAndFade(audio.samples, audio.sampleRate)
                drySample(com.cavefm.brain.TtsAudio(trimmed.copyOf(), audio.sampleRate))
                val mastered = BroadcastDspChain.process(trimmed, audio.sampleRate, persona.fxPreset)
                val dspMs = container.clock.epochMillis() - dspStart
                step = step.copy(stage = PipelineStage.PLAY, dspMs = dspMs)
                progress(step)
                val summary =
                    "LLM ${script.llmMs}ms (${script.llmModel}) • TTS ${ttsMs}ms (${ttsSel.model}) • DSP ${dspMs}ms — ${script.text.take(
                        72,
                    )}"
                onStatus(summary)
                container.logger.i("Audition OK: $summary")
                val res = container.priorityGate.playPreview(mastered, audio.sampleRate)
                progress(step.copy(stage = if (res.success)PipelineStage.DONE else PipelineStage.FAILED, errorReason = res.rejectedReason))
                if (!res.success) {
                    "Preview deferred — live DJ is on air"
                } else {
                    summary
                }
            }.getOrElse { err ->
                if (err is kotlinx.coroutines.CancellationException)throw err
                progress(PipelineStepperState("preview", PipelineStage.FAILED, errorReason = err.javaClass.simpleName))
                container.logger.w("Audition failed: ${err.message}", err)
                "Audition failed: ${err.javaClass.simpleName}"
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
            container.priorityGate.playPreview(pcm, wav.sampleRate)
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

    fun diagnostics(
        context: Context,
        container: AppContainer,
        lines: List<String>,
    ): String =
        com.cavefm.telemetry.IssueDiagnosticsBuilder
            .build(
                context.packageManager
                    .getPackageInfo(context.packageName, 0)
                    .versionName
                    .orEmpty(),
                container.radio.musicSource.type,
                container.telemetry.snapshot.value,
                container.settingsRepo.settings.value,
                lines,
                lines.isNotEmpty(),
                container.redactor,
            ).previewText

    fun shareDiagnostics(
        context: Context,
        text: String,
    ) {
        context.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, text),
                "CaveFM diagnostics",
            ),
        )
    }

    fun shareClip(
        context: Context,
        file: File,
    ) {
        runCatching {
            val uri =
                androidx.core.content.FileProvider
                    .getUriForFile(context, context.packageName + ".fileprovider", file)
            val send =
                Intent(Intent.ACTION_SEND)
                    .setType(if (file.extension == "svg")"image/svg+xml" else "audio/wav")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri("CaveFM", uri)
            context.startActivity(Intent.createChooser(send, "Share clip"))
        }.onFailure {
            android.widget.Toast
                .makeText(context, "Clip unavailable", android.widget.Toast.LENGTH_SHORT)
                .show()
        }
    }

    fun openSpotify(context: Context): Boolean {
        val launch =
            context.packageManager.getLaunchIntentForPackage(SPOTIFY_PACKAGE)
                ?: Intent(Intent.ACTION_VIEW, "spotify:".toUri()).setPackage(SPOTIFY_PACKAGE)
        return runCatching {
            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    /**
     * Launches Spotify PKCE OAuth. When [preferSpotifyApp] is true, opens the installed
     * Spotify Android app (`accounts.spotify.com/inapp-authorize`) so the user authorizes
     * with the exact account already signed into the Spotify app, falling back to browser.
     */
    fun launchSpotifyAuth(
        context: Context,
        container: AppContainer,
        preferSpotifyApp: Boolean,
    ) {
        val state =
            UUID
                .randomUUID()
                .toString()
                .replace("-", "")
                .take(24)
        if (preferSpotifyApp) {
            val inAppUrl = container.spotifyAuth.inAppAuthUrl(state = state)
            val appIntent =
                Intent(Intent.ACTION_VIEW, inAppUrl.toUri())
                    .setPackage(SPOTIFY_PACKAGE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (appIntent.resolveActivity(context.packageManager) != null &&
                runCatching { context.startActivity(appIntent) }.isSuccess
            ) {
                container.logger.i("Launched Spotify in-app OAuth via $SPOTIFY_PACKAGE")
                return
            }
            container.logger.w("Spotify in-app OAuth unavailable; falling back to browser")
        }
        val webUrl = container.spotifyAuth.authUrl(state = state)
        container.logger.i("Launched Spotify OAuth via browser")
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, webUrl.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private const val SPOTIFY_PACKAGE = "com.spotify.music"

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
