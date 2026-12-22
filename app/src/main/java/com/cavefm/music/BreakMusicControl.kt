package com.cavefm.music

import com.cavefm.audio.playback.MusicControl

/** A voice break may resume only a session it successfully paused. */
internal class BreakMusicControl(
    private val generation: () -> Long,
    private val pausePlaying: suspend () -> Boolean,
    private val resumePlaying: suspend () -> Unit,
) : MusicControl {
    private var paused: Long? = null

    override suspend fun pause() {
        paused = null
        val id = generation()
        if (pausePlaying())paused = id
    }

    override suspend fun resume() {
        val id = paused ?: return
        paused = null
        if (id == generation())resumePlaying()
    }
}
