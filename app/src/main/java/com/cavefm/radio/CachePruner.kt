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
            if ((expired || overLimit) && file.delete()) {
                deleted++
            }
        }
        return deleted
    }
}
