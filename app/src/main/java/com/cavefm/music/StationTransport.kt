package com.cavefm.music

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import com.cavefm.audio.dsp.WavCodec
import com.cavefm.di.RadioGraph
import com.cavefm.di.StorageGraph
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.radio.MusicSourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owned by the station service. MediaPlayer lives on Main. Scanning and ICY reads run on IO. */
class StationTransport(
    private val context: Context,
    private val graph: RadioGraph,
    private val storage: StorageGraph,
    private val scope: CoroutineScope,
) {
    private var player: MediaPlayer? = null
    private val local get() = graph.localFolderSource
    private var job: Job? = null

    @Volatile private var generation = 0L
    internal val sessionId get() = generation
    private var returnTo: MusicSourceType? = null
    private var source = MusicSourceType.SPOTIFY

    @Volatile private var running = false

    @Volatile var problem: String? = null
        private set

    fun select(type: MusicSourceType) {
        if (type == MusicSourceType.DEMO && source != type)returnTo = source
        if (type != MusicSourceType.DEMO)returnTo = null
        source = type
        release()
        graph.activate(type)
        if (!running)return
        startMedia()
    }

    fun start() {
        if (running)return
        running = true
        val requested =
            runCatching {
                MusicSourceType.valueOf(storage.settingsRepo.settings.value.musicSource)
            }.getOrDefault(MusicSourceType.SPOTIFY)
        select(requested)
    }

    fun stop() {
        running = false
        release()
        graph.musicSource.close()
        if (source == MusicSourceType.DEMO) restore()
    }

    private fun restore() {
        val previous = returnTo ?: MusicSourceType.SPOTIFY
        storage.settingsRepo.update { it.copy(musicSource = previous.name) }
        select(previous)
    }

    private fun release() {
        generation++
        job?.cancel()
        job = null
        player?.release()
        player = null
        problem = null
        local.reportPlayback(null, false)
    }

    suspend fun control(command: PlaybackCommand): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val id = generation
            val selected = source
            val state = graph.director.state.value
            if (!running || state.outputLost || state.phase == DirectorPhase.ON_AIR)return@withContext false
            val ok =
                when (source) {
                    MusicSourceType.SPOTIFY -> graph.spotifyApi.control(command)
                    MusicSourceType.LOCAL_FOLDER -> controlFolder(command)
                    else -> false
                }
            if (!ok || source != selected || (source == MusicSourceType.SPOTIFY && id != generation))return@withContext false
            if (command.changesQueue)graph.director.queueChanged() else graph.director.wake()
            true
        }

    private fun controlFolder(command: PlaybackCommand): Boolean {
        val output = player ?: return false
        when (command) {
            PlaybackCommand.NEXT, PlaybackCommand.PREVIOUS -> {
                val target = if (command == PlaybackCommand.NEXT)local.advanceNext() else local.advancePrevious()
                if (target == null)return false
                release()
                startMedia()
            }
            PlaybackCommand.PLAY, PlaybackCommand.PAUSE -> {
                if (command == PlaybackCommand.PLAY)output.start() else output.pause()
                local.reportPlayback(output.currentPosition.toLong(), output.isPlaying)
            }
            PlaybackCommand.SHUFFLE_ON, PlaybackCommand.SHUFFLE_OFF -> local.setShuffle(command == PlaybackCommand.SHUFFLE_ON)
            PlaybackCommand.REPEAT_ONE, PlaybackCommand.REPEAT_ALL -> local.setRepeatOne(command == PlaybackCommand.REPEAT_ONE)
            PlaybackCommand.REPEAT_OFF -> return false
        }
        return true
    }

    fun next() {
        if (running && source == MusicSourceType.LOCAL_FOLDER) {
            if (!local.repeatOne)local.advanceNext()
            release()
            startMedia()
        }
    }

    private fun startMedia() {
        val id = generation
        job =
            scope.launch(Dispatchers.Main.immediate) {
                try {
                    val uri =
                        when (source) {
                            MusicSourceType.LOCAL_FOLDER ->
                                withContext(Dispatchers.IO) {
                                    local.state()?.id?.let(Uri::parse) ?: error("Choose a readable music folder")
                                }
                            MusicSourceType.ICY_STREAM -> {
                                val url =
                                    storage.settingsRepo.settings.value.icyStreamUrl
                                        .trim()
                                require(url.startsWith("https://") && Uri.parse(url).host != null)
                                Uri.parse(url)
                            }
                            MusicSourceType.DEMO -> withContext(Dispatchers.IO) { AndroidLibrary(context).demoBed() }
                            else -> return@launch
                        }
                    if (generation != id)return@launch
                    val output = MediaPlayer()
                    player = output
                    output.setOnErrorListener { _, _, _ ->
                        if (id == generation) {
                            problem = "Playback unavailable. Check source and retry."
                            local.reportPlayback(null, false)
                        }
                        true
                    }
                    output.setOnCompletionListener {
                        if (id == generation) {
                            if (source == MusicSourceType.DEMO) {
                                restore()
                            } else if (source == MusicSourceType.LOCAL_FOLDER) {
                                next()
                            }
                        }
                    }
                    output.setOnPreparedListener {
                        if (id == generation) {
                            if (source == MusicSourceType.DEMO)graph.demoSource.start()
                            if (!graph.director.state.value.outputLost)it.start()
                            if (source == MusicSourceType.LOCAL_FOLDER)local.reportPlayback(0, it.isPlaying)
                            graph.director.wake()
                        }
                    }
                    output.setDataSource(context, uri)
                    output.prepareAsync()
                    if (source == MusicSourceType.ICY_STREAM) {
                        launch(Dispatchers.IO) {
                            while (id == generation) {
                                graph.icySource.pollMetadataOnce()
                                graph.director.wake()
                                delay(12000)
                            }
                        }
                    }
                    var index = 0
                    val slots = listOf(1500 to "static", 23500 to "vex", 46000 to "echo")
                    while (id == generation) {
                        delay(250)
                        val pos = runCatching { if (output.isPlaying)output.currentPosition else -1 }.getOrDefault(-1)
                        if (source == MusicSourceType.LOCAL_FOLDER && pos >= 0)local.reportPlayback(pos.toLong(), true)
                        if (source == MusicSourceType.DEMO && index < slots.size && pos >= slots[index].first) {
                            val clip = slots[index++].second
                            launch(Dispatchers.Default) { playIdent(clip) }
                        }
                    }
                } catch (
                    e: CancellationException,
                ) {
                    throw e
                } catch (_: Exception) {
                    if (id == generation)problem = "Cannot open source. Check access and retry."
                }
            }
    }

    private suspend fun playIdent(name: String) {
        val wav = context.assets.open("demo/$name.wav").use { WavCodec.decode(it.readBytes()) }
        val state = graph.director.state.value
        if (state.muted || state.outputLost || state.phase == DirectorPhase.STOPPED)return
        val pcm = FloatArray(wav.samples.size) { wav.samples[it] / 32768f }
        graph.player.play(pcm, wav.sampleRate)
    }

    suspend fun pause() =
        withContext(Dispatchers.Main.immediate) {
            val output = player ?: return@withContext false
            if (!output.isPlaying)return@withContext false
            val pos = output.currentPosition
            output.pause()
            local.reportPlayback(pos.toLong(), false)
            true
        }

    suspend fun resume() =
        withContext(Dispatchers.Main.immediate) {
            if (running && !graph.director.state.value.outputLost)player?.let { runCatching { it.start() } }
        }

    fun volume(gain: Float) {
        val v = gain.coerceIn(0f, 1f)
        player?.setVolume(v, v)
    }
}
