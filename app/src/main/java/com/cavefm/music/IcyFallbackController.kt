package com.cavefm.music

import com.cavefm.di.StorageGraph
import com.cavefm.radio.MusicSourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * NEW-17: One-shot ICY -> approved local folder fallback after 15 s of
 * continuous confirmed player failure on an active playing session with valid output.
 * Cancelled immediately on recovery, Stop, user pause, BT/output loss, or offlineStrict.
 */
class IcyFallbackController(
    private val scope: CoroutineScope,
    private val storage: StorageGraph,
    private val isCurrent: (Long) -> Boolean,
    private val currentSource: () -> MusicSourceType,
    private val isOutputValid: () -> Boolean,
    private val isUserPaused: () -> Boolean,
    private val setProblem: (SourceProblem?) -> Unit,
    private val select: (MusicSourceType) -> Unit,
    private val folderReady: () -> Boolean,
    private val onFallback: () -> Unit,
    private val delayMs: Long = FALLBACK_DELAY_MS,
) {
    private var job: Job? = null

    @Volatile private var used = false

    @Synchronized
    fun schedule(id: Long) {
        val settings = storage.settingsRepo.settings.value
        if (currentSource() != MusicSourceType.ICY_STREAM || used) return
        if (!settings.icyFallbackEnabled || settings.offlineStrict) return
        if (!isOutputValid() || isUserPaused()) return
        if (job?.isActive == true) return
        job =
            scope.launch {
                delay(delayMs)
                val s = storage.settingsRepo.settings.value
                if (!isCurrent(id) ||
                    currentSource() != MusicSourceType.ICY_STREAM ||
                    used ||
                    !s.icyFallbackEnabled ||
                    s.offlineStrict ||
                    !isOutputValid() ||
                    isUserPaused()
                ) {
                    return@launch
                }
                if (!folderReady()) {
                    setProblem(
                        SourceProblem(
                            SourceProblemKind.FOLDER_ACCESS,
                            "Stream failed and no approved backup folder is readable.",
                            canRefolder = true,
                        ),
                    )
                    return@launch
                }
                used = true
                onFallback()
                setProblem(
                    SourceProblem(
                        SourceProblemKind.STREAM,
                        "Stream dropped — playing backup folder music.",
                        canRefolder = false,
                    ),
                )
                select(MusicSourceType.LOCAL_FOLDER)
            }
    }

    @Synchronized
    fun cancelPending() {
        job?.cancel()
        job = null
    }

    @Synchronized
    fun returnToStream() {
        cancelPending()
        used = false
        setProblem(null)
        select(MusicSourceType.ICY_STREAM)
    }

    fun active(): Boolean = used

    companion object {
        const val FALLBACK_DELAY_MS = 15_000L
    }
}
