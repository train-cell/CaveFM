package com.cavefm.ui

import com.cavefm.domain.model.DjPersona

fun validShift(dj: DjPersona) = dj.name.isNotBlank() && dj.startHour in 0..23 && dj.endHour in 0..24 && dj.startHour != dj.endHour

fun shiftMap(roster: List<DjPersona>) = List(24) { h -> roster.filter { it.enabled && it.isActiveAt(h) } }
