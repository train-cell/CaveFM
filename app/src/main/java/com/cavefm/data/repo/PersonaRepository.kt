package com.cavefm.data.repo

import com.cavefm.data.db.PersonaDao
import com.cavefm.data.db.PersonaEntity
import com.cavefm.domain.defaults.DefaultStationBible
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FxPreset
import com.cavefm.domain.model.LanguageMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** CRUD for DJs, shift windows, assigned playlists and studio scripts. */
class PersonaRepository(
    private val dao: PersonaDao,
) {
    fun observePersonas(): Flow<List<DjPersona>> = dao.observeAll().map { rows -> rows.map { it.toDomain() } }

    suspend fun upsert(persona: DjPersona): Long = dao.upsert(persona.toEntity())

    suspend fun delete(persona: DjPersona) = dao.delete(persona.toEntity())

    suspend fun getById(id: Long): DjPersona? = dao.getById(id)?.toDomain()

    /** Seeds the three default DJs on first launch only. */
    suspend fun seedDefaultsIfEmpty() {
        if (dao.count() > 0) return
        DefaultStationBible.defaultPersonas.forEach { dao.upsert(it.toEntity()) }
    }

    private fun DjPersona.toEntity() =
        PersonaEntity(
            id = id,
            name = name,
            subtitle = subtitle,
            startHour = startHour,
            endHour = endHour,
            voiceName = voiceName,
            fallbackVoiceName = fallbackVoiceName,
            fxPreset = fxPreset.name,
            directorsNote = directorsNote,
            styleRules = styleRules,
            languageOverride = languageOverride?.name,
            assignedPlaylistUri = assignedPlaylistUri,
            assignedPlaylistName = assignedPlaylistName,
            isDefault = isDefault,
            enabled = enabled,
        )

    private fun PersonaEntity.toDomain() =
        DjPersona(
            id = id,
            name = name,
            subtitle = subtitle,
            startHour = startHour,
            endHour = endHour,
            voiceName = voiceName,
            fallbackVoiceName = fallbackVoiceName,
            fxPreset = runCatching { FxPreset.valueOf(fxPreset) }.getOrDefault(FxPreset.FM_BROADCAST),
            directorsNote = directorsNote,
            styleRules = styleRules,
            languageOverride = languageOverride?.let { runCatching { LanguageMode.valueOf(it) }.getOrNull() },
            assignedPlaylistUri = assignedPlaylistUri,
            assignedPlaylistName = assignedPlaylistName,
            isDefault = isDefault,
            enabled = enabled,
        )
}
