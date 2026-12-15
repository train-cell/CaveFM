package com.cavefm.service

import com.cavefm.radio.RadioDirector

enum class StationCommand { START, STOP, FORCE_BREAK, DROP_STINGER, SKIT, SKIP_BREAK, TOGGLE_MUTE, BROADCASTER, CONFIRM_OUTPUT }

fun RadioDirector.execute(
    command: StationCommand,
    value: String? = null,
) {
    when (command) {
        StationCommand.START -> start()
        StationCommand.STOP -> stop()
        StationCommand.FORCE_BREAK -> forceBreak()
        StationCommand.DROP_STINGER -> dropStinger()
        StationCommand.SKIP_BREAK -> skipCurrentBreak()
        StationCommand.SKIT -> playSkit()
        StationCommand.TOGGLE_MUTE -> setMuted(!state.value.muted)
        StationCommand.BROADCASTER -> setBroadcasterOverride(value)
        StationCommand.CONFIRM_OUTPUT -> setOutputLost(false)
    }
}
