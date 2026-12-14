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
import kotlinx.coroutines.CancellationException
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
        val triedPairs = mutableSetOf<Pair<String, String>>()
        while (true) {
            val sel = container.router.selectTts(excludePairs = triedPairs)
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: com.cavefm.brain.GeminiHttpError) {
                triedPairs += sel.key.keyId to sel.model
                container.router.recordError(sel.key.keyId, sel.model, e.code, e.body)
                container.logger.w("Audition TTS HTTP ${e.code} on ${sel.model}; failing over")
            } catch (e: Exception) {
                triedPairs += sel.key.keyId to sel.model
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
