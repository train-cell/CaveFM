package com.cavefm.music

import kotlin.random.Random

/**
 * NEW-08: Deterministic smart local shuffle.
 * Prefers tracks outside the last 10 and artists outside the last 2.
 * Relaxes in order: first the artist rule, then the oldest track exclusions one by one.
 * Unknown/blank artists are treated as distinct so they never block unrelated tracks.
 */
object SmartShuffle {
    private val UNKNOWN_ARTISTS = setOf("", "unknown", "unknown artist", "various artists", "—")

    fun normalizedArtist(artist: String): String? {
        val clean = artist.trim().lowercase()
        return clean.takeIf { it !in UNKNOWN_ARTISTS }
    }

    /** Picks the next track index cleanly, always terminating even for 0/1/2 tracks or 1 artist. */
    fun pickNext(
        tracks: List<LocalAudioTrack>,
        currentIndex: Int,
        recentTrackIds: List<String>,
        recentArtists: List<String>,
        rng: Random = Random.Default,
    ): Int {
        if (tracks.isEmpty()) return 0
        if (tracks.size == 1) return 0
        val others = tracks.indices.filter { it != currentIndex }
        val normRecentArtists = recentArtists.mapNotNull(::normalizedArtist).takeLast(2).toSet()
        val recent10 = recentTrackIds.takeLast(10)

        // 1. Strict: exclude last 10 tracks AND last 2 known artists
        val strict =
            others.filter { idx ->
                val t = tracks[idx]
                val art = normalizedArtist(t.artist)
                t.uri !in recent10 && (art == null || art !in normRecentArtists)
            }
        if (strict.isNotEmpty()) return strict[rng.nextInt(strict.size)]

        // 2. Relax artist rule first (keep last 10 track exclusions)
        val noArtistRule = others.filter { idx -> tracks[idx].uri !in recent10 }
        if (noArtistRule.isNotEmpty()) return noArtistRule[rng.nextInt(noArtistRule.size)]

        // 3. Gradually relax oldest track exclusions one by one (keep newest exclusions longest)
        for (drop in 1..recent10.size) {
            val remaining = recent10.drop(drop).toSet()
            val relaxed = others.filter { idx -> tracks[idx].uri !in remaining }
            if (relaxed.isNotEmpty()) return relaxed[rng.nextInt(relaxed.size)]
        }
        return others[rng.nextInt(others.size)]
    }

    /** Legacy helper returning a full smart sequence starting with [current]. */
    fun smartOrder(
        tracks: List<LocalAudioTrack>,
        recentIdx: List<Int>,
        artists: List<String>,
        current: Int,
        rng: Random = Random.Default,
    ): List<Int> {
        if (tracks.size <= 1) return tracks.indices.toList()
        val result = mutableListOf(current)
        val simIds = recentIdx.mapNotNull { tracks.getOrNull(it)?.uri }.toMutableList()
        val simArtists = artists.toMutableList()
        var cur = current
        val used = mutableSetOf(current)
        while (result.size < tracks.size) {
            val next = pickNext(tracks, cur, simIds, simArtists, rng)
            if (!used.add(next)) {
                val fallback = tracks.indices.firstOrNull { it !in used } ?: break
                used.add(fallback)
                result.add(fallback)
                cur = fallback
            } else {
                result.add(next)
                cur = next
            }
            simIds.add(tracks[cur].uri)
            if (simIds.size > 10) simIds.removeAt(0)
            normalizedArtist(tracks[cur].artist)?.let {
                simArtists.add(it)
                if (simArtists.size > 2) simArtists.removeAt(0)
            }
        }
        return result
    }
}
