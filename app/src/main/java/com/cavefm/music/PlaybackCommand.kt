package com.cavefm.music

/** Explicit targets keep a delayed or repeated press from toggling the player twice. */
enum class PlaybackCommand {
    PREVIOUS,
    PLAY,
    PAUSE,
    NEXT,
    SHUFFLE_ON,
    SHUFFLE_OFF,
    REPEAT_ONE,
    REPEAT_ALL,
    REPEAT_OFF,
    ;

    val changesQueue get() = this != PLAY && this != PAUSE
}
