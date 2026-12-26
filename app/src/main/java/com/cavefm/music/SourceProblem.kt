package com.cavefm.music

/** FIX-17: bounded, typed source failure with the repair action it implies. */
enum class SourceProblemKind { FOLDER_ACCESS, PERMISSION, PLAYER, STREAM, EMPTY_FOLDER }

data class SourceProblem(
    val kind: SourceProblemKind,
    val message: String,
    val canRefolder: Boolean,
)
