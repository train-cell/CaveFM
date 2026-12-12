package com.cavefm.radio

import java.io.File

/**
 * Evicts ephemeral live-generated breaks from `cacheDir/breaks/` so disk
 * usage stays bounded indefinitely on a 24/7 host.
 */
object CachePruner {
    fun prune(
        dir: File,
        maxFiles: Int,
        maxAgeHours: Int,
        nowEpochMs: Long,
        protectedPaths: Set<String> = emptySet(),
        clear: Boolean = false,
    ): Int {
        if (!dir.exists() || !dir.isDirectory) return 0
        val cutoff = nowEpochMs - maxAgeHours.coerceAtLeast(1) * 3_600_000L
        val files =
            dir
                .listFiles { f -> f.isFile && f.extension.equals("wav", ignoreCase = true) }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()
        var deleted = 0
        files.forEachIndexed { index, file ->
            val expired = file.lastModified() in 1 until cutoff
            val overLimit = index >= maxFiles.coerceAtLeast(1)
            if (file.path !in protectedPaths && (clear || expired || overLimit) && file.delete()) {
                deleted++
            }
        }
        return deleted
    }
}

internal fun maintainCache(
    snapshot: DirectorState,
    cfg: com.cavefm.domain.model.AudioSettings,
    dir: File?,
    now: Long,
    clear: Boolean,
) {
    if (dir == null || snapshot.phase == com.cavefm.domain.model.DirectorPhase.PRE_GENERATING)return
    CachePruner.prune(
        dir,
        cfg.cacheMaxFiles,
        cfg.cacheMaxAgeHours,
        now,
        setOfNotNull(snapshot.armed?.filePath, snapshot.speaking?.filePath),
        clear,
    )
}
