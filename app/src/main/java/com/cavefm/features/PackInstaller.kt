package com.cavefm.features

import androidx.room.withTransaction
import com.cavefm.di.StorageGraph
import com.cavefm.domain.model.StationSettings
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Undo is session-scoped. Refuse to overwrite subsequent operator changes. */
class PackInstaller(
    private val storage: StorageGraph,
) {
    private val lock = Mutex()
    private var undo: Pair<PackUndoSnapshot, PackUndoSnapshot>? = null
    val undoAvailable = MutableStateFlow(false)
    private val repo = storage.personaRepo
    private val settings = storage.settingsRepo

    private fun StationSettings.identity(s: StationSettings) =
        copy(
            stationName = s.stationName,
            frequency = s.frequency,
            language = s.language,
            edginess = s.edginess,
            customSystemPrompt = s.customSystemPrompt,
        )

    private suspend fun snapshot() = PackUndoSnapshot(settings.settings.value, repo.observePersonas().first().sortedBy { it.id })

    private suspend fun replace(
        expected: PackUndoSnapshot,
        target: PackUndoSnapshot,
    ): PackUndoSnapshot =
        withContext(NonCancellable) {
            val before = settings.settings.value
            check(before.identity(expected.settings) == before) { "Station details changed" }
            val next = before.identity(target.settings)
            var wrote = false
            try {
                storage.db.withTransaction {
                    check(snapshot().personas == expected.personas.sortedBy { it.id }) { "Roster changed" }
                    expected.personas.filter { p -> target.personas.none { it.id == p.id } }.forEach { repo.delete(it) }
                    target.personas.forEach { repo.upsert(it) }
                    settings.update {
                        check(it.identity(before) == it)
                        it.identity(next)
                    }
                    wrote = true
                    snapshot()
                }
            } catch (e: Exception) {
                if (wrote)settings.update { if (it.identity(next) == it)it.identity(before) else it }
                throw e
            }
        }

    suspend fun apply(
        pack: StationPack,
        reviewed: PackUndoSnapshot,
        identity: Boolean,
        roster: Boolean,
    ) = lock.withLock {
        require(identity || roster)
        val result = StationPackManager.applyWithUndo(reviewed.settings, reviewed.personas, pack)
        val people =
            if (!roster) {
                reviewed.personas
            } else {
                val updated =
                    result.personas.map { p ->
                        val old = reviewed.personas.find { it.name.equals(p.name, true) }
                        p.copy(
                            id = old?.id ?: 0,
                            assignedPlaylistName = old?.assignedPlaylistName,
                            assignedPlaylistUri = old?.assignedPlaylistUri,
                        )
                    }
                val inactive =
                    reviewed.personas
                        .filter { old ->
                            updated.none { it.id == old.id }
                        }.map { it.copy(enabled = false, isDefault = false) }
                updated + inactive
            }
        val target = PackUndoSnapshot(if (identity)result.settings else reviewed.settings, people)
        undo = reviewed to replace(reviewed, target)
        undoAvailable.value = true
    }

    suspend fun revert() =
        lock.withLock {
            val (before, after) = requireNotNull(undo)
            replace(after, before)
            undo = null
            undoAvailable.value = false
        }
}
