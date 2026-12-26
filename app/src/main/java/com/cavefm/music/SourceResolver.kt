package com.cavefm.music

import android.content.Context
import android.net.Uri
import com.cavefm.di.RadioGraph
import com.cavefm.di.StorageGraph
import com.cavefm.radio.MusicSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** FIX-17: Resolves the active source URI & classifies source problems without leaking paths/URLs. */
internal object SourceResolver {
    suspend fun resolveUri(
        context: Context,
        source: MusicSourceType,
        graph: RadioGraph,
        storage: StorageGraph,
        setProblem: (SourceProblem?) -> Unit,
    ): Uri? {
        val settings = storage.settingsRepo.settings.value
        val local = graph.localFolderSource
        return when (source) {
            MusicSourceType.LOCAL_FOLDER ->
                withContext(Dispatchers.IO) {
                    val st = local.state()
                    if (local.permissionRevoked) {
                        setProblem(SourceProblem(SourceProblemKind.FOLDER_ACCESS, "Χάθηκε η πρόσβαση στον φάκελο.", canRefolder = true))
                        return@withContext null
                    }
                    if (st == null) {
                        setProblem(
                            SourceProblem(
                                SourceProblemKind.EMPTY_FOLDER,
                                "Ο φάκελος δεν περιέχει αναγνώσιμα αρχεία ήχου.",
                                canRefolder = true,
                            ),
                        )
                        return@withContext null
                    }
                    Uri.parse(st.id)
                }
            MusicSourceType.ICY_STREAM -> {
                if (settings.offlineStrict) {
                    setProblem(SourceProblem(SourceProblemKind.STREAM, "Αυστηρή λειτουργία χωρίς δίκτυο.", false))
                    return null
                }
                val url = settings.icyStreamUrl.trim()
                if (!url.startsWith("https://") || Uri.parse(url).host == null) {
                    setProblem(SourceProblem(SourceProblemKind.STREAM, "Μη έγκυρη διεύθυνση ροής HTTPS.", false))
                    return null
                }
                Uri.parse(url)
            }
            MusicSourceType.DEMO -> withContext(Dispatchers.IO) { AndroidLibrary(context).demoBed() }
            else -> null
        }
    }

    fun openFailureProblem(source: MusicSourceType): SourceProblem =
        when (source) {
            MusicSourceType.LOCAL_FOLDER ->
                SourceProblem(SourceProblemKind.FOLDER_ACCESS, "Χάθηκε η πρόσβαση στον φάκελο.", canRefolder = true)
            MusicSourceType.ICY_STREAM ->
                SourceProblem(SourceProblemKind.STREAM, "Stream unreachable. Check the URL and retry.", false)
            else ->
                SourceProblem(SourceProblemKind.PLAYER, "Cannot open source. Check access and retry.", false)
        }

    fun bindPlayer(
        output: android.media.MediaPlayer,
        isCurrent: () -> Boolean,
        source: () -> MusicSourceType,
        graph: RadioGraph,
        storage: StorageGraph,
        wasPlaying: () -> Boolean,
        isUserPaused: () -> Boolean,
        onStarted: () -> Unit,
        onProblem: (SourceProblem?) -> Unit,
        onIcyError: () -> Unit,
        onDemoDone: () -> Unit,
        onLocalNext: () -> Unit,
    ) {
        output.setOnInfoListener { _, what, _ ->
            if (isCurrent() && source() == MusicSourceType.ICY_STREAM) {
                if (what == android.media.MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                    graph.icySource.reportPlayerState(playing = true, buffering = true)
                }
                if (what == android.media.MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                    graph.icySource.reportPlayerState(output.isPlaying, buffering = false)
                }
            }
            false
        }
        output.setOnErrorListener { _, _, _ ->
            if (isCurrent()) {
                val s = source()
                val kind = if (s == MusicSourceType.ICY_STREAM) SourceProblemKind.STREAM else SourceProblemKind.PLAYER
                onProblem(SourceProblem(kind, "Playback unavailable. Check source and retry.", s == MusicSourceType.LOCAL_FOLDER))
                graph.localFolderSource.reportPlayback(null, false)
                if (s == MusicSourceType.ICY_STREAM) {
                    graph.icySource.reportPlayerState(playing = false, buffering = false, error = true)
                    if (wasPlaying()) onIcyError()
                }
            }
            true
        }
        output.setOnCompletionListener {
            if (isCurrent()) {
                if (source() == MusicSourceType.DEMO) {
                    onDemoDone()
                } else if (source() == MusicSourceType.LOCAL_FOLDER) {
                    storage.scheduleController.consumeTrackFinished()
                    onLocalNext()
                }
            }
        }
        output.setOnPreparedListener { mp ->
            if (isCurrent()) {
                if (source() == MusicSourceType.DEMO) graph.demoSource.start()
                if (!graph.director.state.value.outputLost && !isUserPaused()) {
                    mp.start()
                    onStarted()
                }
                if (source() == MusicSourceType.LOCAL_FOLDER) graph.localFolderSource.reportPlayback(0, mp.isPlaying)
                if (source() ==
                    MusicSourceType.ICY_STREAM
                ) {
                    graph.icySource.reportPlayerState(mp.isPlaying, buffering = false, error = false)
                }
                graph.director.wake()
            }
        }
    }

    suspend fun runMediaLoop(
        context: Context,
        output: android.media.MediaPlayer,
        isCurrent: () -> Boolean,
        source: MusicSourceType,
        graph: RadioGraph,
        storage: StorageGraph,
        scope: kotlinx.coroutines.CoroutineScope,
    ) {
        if (source == MusicSourceType.ICY_STREAM) {
            scope.launch(Dispatchers.IO) {
                while (isCurrent() && !storage.settingsRepo.settings.value.offlineStrict) {
                    graph.icySource.pollMetadataOnce()
                    graph.director.wake()
                    kotlinx.coroutines.delay(12_000)
                }
            }
        }
        var index = 0
        val slots = listOf(1500 to "static", 23500 to "vex", 46000 to "echo")
        while (isCurrent()) {
            kotlinx.coroutines.delay(250)
            val pos = runCatching { if (output.isPlaying) output.currentPosition else -1 }.getOrDefault(-1)
            if (source == MusicSourceType.LOCAL_FOLDER && pos >= 0) graph.localFolderSource.reportPlayback(pos.toLong(), true)
            if (source == MusicSourceType.DEMO && index < slots.size && pos >= slots[index].first) {
                val clip = slots[index++].second
                scope.launch(Dispatchers.Default) { DemoIdent.play(context, graph, clip) }
            }
        }
    }

    fun isConfiguredSource(
        type: MusicSourceType,
        graph: RadioGraph,
        storage: StorageGraph,
    ): Boolean =
        when (type) {
            MusicSourceType.SPOTIFY -> graph.spotifyAuth.connected.value
            MusicSourceType.LOCAL_FOLDER -> graph.localFolderSource.treeUri().isNotBlank() && !graph.localFolderSource.permissionRevoked
            MusicSourceType.ICY_STREAM ->
                storage.settingsRepo.settings.value.icyStreamUrl
                    .startsWith("https://")
            MusicSourceType.MEDIA_SESSION -> graph.mediaSessionSensor.isActive
            MusicSourceType.DEMO -> false
        }
}
