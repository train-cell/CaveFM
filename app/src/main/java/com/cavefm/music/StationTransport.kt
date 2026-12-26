package com.cavefm.music

import android.content.Context
import android.media.MediaPlayer
import com.cavefm.di.RadioGraph
import com.cavefm.di.StorageGraph
import com.cavefm.domain.model.DirectorPhase
import com.cavefm.radio.MusicSourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owned by the station service. MediaPlayer lives on Main. Scanning and ICY reads run on IO. */
class StationTransport(
    private val context: Context,
    private val graph: RadioGraph,
    private val storage: StorageGraph,
    private val scope: CoroutineScope,
    private val clock: com.cavefm.core.TimeProvider,
) {
    private var player: MediaPlayer? = null
    private val local get() = graph.localFolderSource
    private var job: Job? = null

    @Volatile private var generation = 0L
    internal val sessionId get() = generation
    private var returnTo: MusicSourceType? = null
    private var source = MusicSourceType.SPOTIFY

    @Volatile private var running = false

    @Volatile private var userPaused = false
    val isUserPaused: Boolean get() = userPaused

    @Volatile private var systemPausedForLoss = false

    @Volatile private var systemPausedGen = -1L

    @Volatile private var wasPlayingBeforeError = false

    private val problemFlow = MutableStateFlow<SourceProblem?>(null)
    val problemState: StateFlow<SourceProblem?> = problemFlow.asStateFlow()

    @Volatile private var lastSuccessEpochMs = 0L

    fun lastSuccess(): Long = lastSuccessEpochMs

    fun setProblem(p: SourceProblem?) {
        problemFlow.value = p
    }

    fun select(type: MusicSourceType) {
        if (type == MusicSourceType.DEMO && source != type) {
            returnTo = if (SourceResolver.isConfiguredSource(source, graph, storage)) source else null
        }
        if (type != MusicSourceType.DEMO) returnTo = null
        source = type
        userPaused = false
        systemPausedForLoss = false
        icyFallback.cancelPending()
        release()
        graph.activate(type)
        if (!running) return
        startMedia()
    }

    fun start() {
        if (running) return
        running = true
        userPaused = false
        systemPausedForLoss = false
        val requested =
            runCatching {
                MusicSourceType.valueOf(storage.settingsRepo.settings.value.musicSource)
            }.getOrDefault(MusicSourceType.SPOTIFY)
        select(requested)
    }

    fun stop() {
        running = false
        userPaused = false
        systemPausedForLoss = false
        icyFallback.cancelPending()
        release()
        graph.musicSource.close()
        if (source == MusicSourceType.DEMO) restoreAfterDemo()
    }

    private fun restoreAfterDemo() {
        val previous = returnTo
        returnTo = null
        if (previous != null) {
            storage.settingsRepo.update { it.copy(musicSource = previous.name) }
            select(previous)
        } else {
            graph.demoSource.markCompleted()
        }
    }

    private fun release() {
        generation++
        job?.cancel()
        job = null
        player?.release()
        player = null
        wasPlayingBeforeError = false
        setProblem(null)
        local.reportPlayback(null, false)
        graph.icySource.reportPlayerState(playing = false, buffering = false, error = false)
    }

    suspend fun control(command: PlaybackCommand): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val id = generation
            val selected = source
            val state = graph.director.state.value
            if (!running || state.outputLost || state.phase == DirectorPhase.ON_AIR) return@withContext false
            if (command == PlaybackCommand.PAUSE) {
                userPaused = true
                systemPausedForLoss = false
                icyFallback.cancelPending()
            } else if (command == PlaybackCommand.PLAY) {
                userPaused = false
            }
            val ok =
                when (source) {
                    MusicSourceType.SPOTIFY -> graph.spotifyApi.control(command)
                    MusicSourceType.LOCAL_FOLDER -> controlFolder(command)
                    else -> false
                }
            if (!ok || source != selected || (source == MusicSourceType.SPOTIFY && id != generation)) return@withContext false
            if (command.changesQueue) graph.director.queueChanged() else graph.director.wake()
            true
        }

    private fun controlFolder(command: PlaybackCommand): Boolean {
        val output = player ?: return false
        when (command) {
            PlaybackCommand.NEXT, PlaybackCommand.PREVIOUS -> {
                val target = if (command == PlaybackCommand.NEXT) local.advanceNext() else local.advancePrevious()
                if (target == null) return false
                userPaused = false
                release()
                startMedia()
            }
            PlaybackCommand.PLAY, PlaybackCommand.PAUSE -> {
                if (command == PlaybackCommand.PLAY) output.start() else output.pause()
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
            if (!local.repeatOne) local.advanceNext()
            release()
            startMedia()
        }
    }

    private fun startMedia() {
        val id = generation
        job =
            scope.launch(Dispatchers.Main.immediate) {
                try {
                    val uri = SourceResolver.resolveUri(context, source, graph, storage, ::setProblem) ?: return@launch
                    if (generation != id) return@launch
                    val output = MediaPlayer()
                    player = output
                    bindPlayer(output, id)
                    output.setDataSource(context, uri)
                    output.prepareAsync()
                    SourceResolver.runMediaLoop(context, output, { id == generation }, source, graph, storage, this)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (id == generation) setProblem(SourceResolver.openFailureProblem(source))
                }
            }
    }

    private fun bindPlayer(
        output: MediaPlayer,
        id: Long,
    ) = SourceResolver.bindPlayer(
        output,
        { id == generation },
        { source },
        graph,
        storage,
        { wasPlayingBeforeError },
        { userPaused },
        {
            lastSuccessEpochMs = clock.epochMillis()
            setProblem(null)
            icyFallback.cancelPending()
            wasPlayingBeforeError = true
        },
        ::setProblem,
        { icyFallback.schedule(id) },
        ::restoreAfterDemo,
        ::next,
    )

    private val icyFallback by lazy {
        IcyFallbackController(
            scope,
            storage,
            { it == generation },
            { source },
            { !graph.director.state.value.outputLost },
            { userPaused },
            ::setProblem,
            ::select,
            { local.treeUri().isNotBlank() && !local.permissionRevoked && local.catalog().isNotEmpty() },
            { returnTo = MusicSourceType.ICY_STREAM },
        )
    }

    fun returnToStream() = icyFallback.returnToStream()

    fun icyFallbackActive(): Boolean = icyFallback.active()

    fun demoReturnSource(): MusicSourceType? = returnTo

    /** NEW-16: Immediately terminates active ICY stream and pending fallback when strict offline activates. */
    fun stopIfNetworkSource() {
        icyFallback.cancelPending()
        if (source == MusicSourceType.ICY_STREAM) {
            release()
            graph.icySource.close()
        }
    }

    suspend fun pauseForOutputLoss(): Boolean =
        withContext(Dispatchers.Main.immediate) {
            icyFallback.cancelPending()
            val output = player
            if (output == null || !output.isPlaying || userPaused) {
                systemPausedForLoss = false
                return@withContext false
            }
            output.pause()
            systemPausedForLoss = true
            systemPausedGen = generation
            local.reportPlayback(output.currentPosition.toLong(), false)
            true
        }

    suspend fun pause(): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val output = player?.takeIf { it.isPlaying } ?: return@withContext false
            output.pause()
            local.reportPlayback(output.currentPosition.toLong(), false)
            true
        }

    suspend fun resumeAfterOutputRestored(auto: Boolean) =
        withContext(Dispatchers.Main.immediate) {
            val sameSession = systemPausedForLoss && systemPausedGen == generation
            systemPausedForLoss = false
            // FIX-15: Never start music that was paused by the user or not actively playing before loss.
            if (!running || userPaused || !sameSession || graph.director.state.value.outputLost) return@withContext
            player?.let { runCatching { it.start() } }
        }

    suspend fun resume() =
        withContext(Dispatchers.Main.immediate) {
            if (running && !userPaused && !graph.director.state.value.outputLost) player?.let { runCatching { it.start() } }
        }

    fun volume(gain: Float) = gain.coerceIn(0f, 1f).let { v -> player?.setVolume(v, v) }
}
