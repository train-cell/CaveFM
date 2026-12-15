package com.cavefm.features

import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FxPreset
import com.cavefm.domain.model.LanguageMode
import com.cavefm.domain.model.StationSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Hall of Fame Clip Saver & Quote Card exporter (`FEA-09` / `A05`).
 * Copies bookmarked WAV files into `filesDir/saved_clips/` (exempt from
 * `CachePruner`) and exports clean multi-line Greek dark quote cards.
 */
class HallOfFameManager(
    private val savedDir: File,
) {
    fun bookmarkClip(
        breakId: String,
        sourceFile: File?,
    ): File? {
        if (sourceFile == null || !sourceFile.exists()) return null
        savedDir.mkdirs()
        val safeId = breakId.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "clip_${System.currentTimeMillis()}" }
        val target = File(savedDir, "$safeId.wav")
        val tmp = File(savedDir, "$safeId.tmp")
        return try {
            sourceFile.copyTo(tmp, overwrite = true)
            if (target.exists()) target.delete()
            tmp.renameTo(target)
            target
        } finally {
            tmp.delete()
        }
    }

    fun removeBookmark(savedPath: String?): Boolean {
        if (savedPath.isNullOrBlank()) return false
        val f = File(savedPath)
        return if (f.exists() && f.parentFile?.canonicalPath == savedDir.canonicalPath) f.delete() else false
    }

    fun exportQuoteCardSvg(
        breakId: String,
        djName: String,
        quote: String,
        stationTitle: String = "CAVE FM 108.8",
    ): File {
        savedDir.mkdirs()
        val safeId = breakId.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "quote" }
        val out = File(savedDir, "${safeId}_quote.svg")
        val wrapped = wrapLines(quote, maxChars = 42).take(5)
        val svg =
            buildString {
                appendLine("""<svg xmlns="http://www.w3.org/2000/svg" width="800" height="440" viewBox="0 0 800 440">""")
                appendLine(
                    """<defs><linearGradient id="bg" x1="0" y1="0" x2="1" y2="1"><stop stop-color="#15283A"/><stop offset="1" stop-color="#080D14"/></linearGradient></defs>""",
                )
                appendLine("""<rect width="800" height="440" rx="24" fill="url(#bg)"/>""")
                appendLine("""<rect x="44" y="44" width="6" height="352" fill="#76DCFF"/>""")
                appendLine(
                    """<text x="72" y="88" fill="#76DCFF" font-family="monospace" font-size="18" font-weight="bold">${xmlEsc(
                        stationTitle,
                    )} · ${xmlEsc(djName)}</text>""",
                )
                wrapped.forEachIndexed { idx, line ->
                    val y = 160 + idx * 44
                    appendLine("""<text x="72" y="$y" fill="#EDF4FA" font-family="sans-serif" font-size="28">${xmlEsc(line)}</text>""")
                }
                appendLine("""</svg>""")
            }
        out.writeText(svg, Charsets.UTF_8)
        return out
    }

    private fun wrapLines(
        text: String,
        maxChars: Int,
    ): List<String> {
        val words = text.trim().split(Regex("\\s+"))
        val lines = mutableListOf<String>()
        var current = StringBuilder()
        for (w in words) {
            if (current.isNotEmpty() && current.length + 1 + w.length > maxChars) {
                lines += current.toString()
                current = StringBuilder(w)
            } else {
                if (current.isNotEmpty()) current.append(' ')
                current.append(w)
            }
        }
        if (current.isNotEmpty()) lines += current.toString()
        return lines
    }

    private fun xmlEsc(s: String): String =
        s
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
}

@Serializable
data class PackPersona(
    val name: String,
    val subtitle: String,
    val startHour: Int,
    val endHour: Int,
    val voiceName: String,
    val fxPreset: FxPreset = FxPreset.FM_BROADCAST,
    val directorsNote: String,
    val styleRules: String,
    val languageOverride: LanguageMode? = null,
)

@Serializable
data class StationPack(
    val schemaVersion: Int = 1,
    val id: String,
    val title: String,
    val license: String = "MIT",
    val stationName: String,
    val frequency: String,
    val language: LanguageMode,
    val edginess: Int = 8,
    val customSystemPrompt: String = "",
    val personas: List<PackPersona>,
    val sampleScripts: List<String> = emptyList(),
)

data class StationPackDiff(
    val stationIdentityChanged: Boolean,
    val personaChanges: List<String>,
)

data class PackUndoSnapshot(
    val settings: StationSettings,
    val personas: List<DjPersona>,
)

data class AppliedPackResult(
    val settings: StationSettings,
    val personas: List<DjPersona>,
    val undoSnapshot: PackUndoSnapshot,
)

/** Versioned Community Station Bible Packs (`FEA-10` / `A28`) with diff, privacy preservation & Undo. */
object StationPackManager {
    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
            encodeDefaults = true
        }

    fun encode(pack: StationPack): String = json.encodeToString(StationPack.serializer(), pack)

    fun decode(raw: String): StationPack? =
        runCatching {
            require(raw.length in 2..262144)
            val p = json.decodeFromString(StationPack.serializer(), raw)
            require(p.schemaVersion == 1 && p.id.isNotBlank() && p.personas.size in 1..24)
            require(p.stationName.isNotBlank() && p.frequency.isNotBlank() && p.license.isNotBlank() && p.edginess in 1..10)
            require(
                p.personas
                    .map { it.name.trim().lowercase() }
                    .distinct()
                    .size == p.personas.size,
            )
            val hours = IntArray(24)
            p.personas.forEach { dj ->
                require(dj.name.isNotBlank() && dj.voiceName.isNotBlank() && dj.startHour in 0..23 && dj.endHour in 0..23)
                val span = (dj.endHour - dj.startHour + 24) % 24
                repeat(if (span == 0)24 else span) { hours[(dj.startHour + it) % 24]++ }
            }
            require(hours.all { it == 1 })
            p
        }.getOrNull()

    fun loadBuiltInPacks(dir: File?): List<StationPack> {
        val fromDisk =
            dir
                ?.listFiles { f -> f.extension == "json" }
                ?.sortedBy { it.name }
                ?.mapNotNull { runCatching { decode(it.readText()) }.getOrNull() }
                .orEmpty()
        return fromDisk.ifEmpty { defaultPacks() }
    }

    fun previewDiff(
        currentSettings: StationSettings,
        currentPersonas: List<DjPersona>,
        pack: StationPack,
    ): StationPackDiff {
        val idChanged = currentSettings.stationName != pack.stationName || currentSettings.frequency != pack.frequency
        val existing = currentPersonas.map { it.name }.toSet()
        val changes =
            pack.personas.map { p ->
                if (p.name in existing) "Update ${p.name} (${p.startHour}–${p.endHour})" else "Add ${p.name} (${p.startHour}–${p.endHour})"
            }
        return StationPackDiff(idChanged, changes)
    }

    /** Applies a pack while strictly preserving user's private city, coordinates, timezone, and keys. */
    fun applyWithUndo(
        currentSettings: StationSettings,
        currentPersonas: List<DjPersona>,
        pack: StationPack,
    ): AppliedPackResult {
        val nextSettings =
            currentSettings.copy(
                stationName = pack.stationName,
                frequency = pack.frequency,
                language = pack.language,
                edginess = pack.edginess.coerceIn(1, 10),
                customSystemPrompt = pack.customSystemPrompt,
            )
        val nextPersonas =
            pack.personas.mapIndexed { idx, p ->
                DjPersona(
                    name = p.name,
                    subtitle = p.subtitle,
                    startHour = p.startHour,
                    endHour = p.endHour,
                    voiceName = p.voiceName,
                    fxPreset = p.fxPreset,
                    directorsNote = p.directorsNote,
                    styleRules = p.styleRules,
                    languageOverride = p.languageOverride,
                    isDefault = idx == 0,
                )
            }
        return AppliedPackResult(nextSettings, nextPersonas, PackUndoSnapshot(currentSettings, currentPersonas))
    }

    private fun defaultPacks(): List<StationPack> =
        listOf(
            StationPack(
                id = "athens-1088-underground",
                title = "Athens 108.8 Underground",
                stationName = "Cave FM",
                frequency = "108.8 Underground",
                language = LanguageMode.BILINGUAL,
                personas =
                    listOf(
                        PackPersona(
                            "Static",
                            "Morning Burnout",
                            7,
                            15,
                            "Charon",
                            FxPreset.FM_BROADCAST,
                            "Deadpan Athenian pirate.",
                            "Roast traffic and overpriced coffee.",
                        ),
                        PackPersona(
                            "Echo",
                            "Late Night",
                            23,
                            7,
                            "Enceladus",
                            FxPreset.LATE_NIGHT_INTIMATE,
                            "Husky 3AM whisper.",
                            "Nocturnal Athens reflections.",
                        ),
                    ),
            ),
        )
}
