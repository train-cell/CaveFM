package com.cavefm.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cavefm.data.db.ShoutoutEntity
import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.StationSettings
import com.cavefm.radio.ShoutoutDisplayStatus
import com.cavefm.radio.ShoutoutStatusResolver
import com.cavefm.ui.theme.ArmedAmber
import com.cavefm.ui.theme.GlacialCyan
import com.cavefm.ui.theme.MonitoringEmerald
import com.cavefm.ui.theme.StoneBorderDark
import com.cavefm.ui.theme.TextMuted
import com.cavefm.ui.viewmodel.StationUiState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable internal fun stationCopy(
    el: String,
    en: String,
) = if (LocalConfiguration.current.locales[0].language == "el")el else en

@Composable internal fun ProgramPreview(
    state: StationUiState,
    settings: StationSettings,
    time: String,
    hour: Int,
    people: List<DjPersona>,
    pending: List<ShoutoutEntity>,
    fallbackCount: Int,
    progress: Long,
    onEdit: (DjPersona) -> Unit,
    onRoute: () -> Unit,
    activeCount: Int = pending.size,
) {
    val enabled = people.filter { it.enabled }
    val active = state.activePersona ?: enabled.firstOrNull { it.isActiveAt(hour) }
    val next = enabled.filter { it.name != active?.name }.minByOrNull { (it.startHour - hour + 24) % 24 }
    val stamp = remember(settings.timezone) { DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of(settings.timezone)) }
    val mono = MaterialTheme.typography.labelMedium
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StageHeader(settings, state.copy(activePersona = active), time)
        HorizontalDivider(color = StoneBorderDark)
        Text(stationCopy("Πρόγραμμα", "Schedule"), fontSize = 29.sp, fontWeight = FontWeight.Bold)
        active?.let { dj ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
                    onEdit(dj)
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("%02d:00".format(dj.startHour), style = mono)
                HorizontalDivider(Modifier.weight(1f), color = GlacialCyan)
                Text(dj.name.uppercase(), style = mono, color = GlacialCyan)
                HorizontalDivider(Modifier.weight(1f), color = GlacialCyan)
                Text("%02d:00".format(dj.endHour), style = mono)
            }
        }
        ShiftStrip(people)
        NextCue(state, progress, settings, activeCount, onRoute)
        HorizontalDivider(color = StoneBorderDark)
        if (pending.isEmpty())Text(stationCopy("Καμία αφιέρωση στην ουρά", "No pending dedications"), color = TextMuted)
        pending.take(3).forEachIndexed { i, item ->
            // FIX-22: Single shared ShoutoutStatusResolver across On Air, Studio & Remote.
            val st =
                ShoutoutStatusResolver.resolve(
                    item = item,
                    armed = state.armed,
                    speaking = state.speaking,
                    outputLost = state.outputLost,
                    muted = state.muted,
                    nowMs = System.currentTimeMillis(),
                )
            val reason = shoutoutStatusLabel(st, item.failure)
            Text(
                stamp.format(Instant.ofEpochMilli(item.createdAtEpochMs)) + "   /   %02d".format(i + 1) + "   ·   " + reason,
                style = mono,
                color = TextMuted,
            )
            Text(item.sender + "  ·  " + item.message, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
        }
        HorizontalDivider(color = StoneBorderDark)
        next?.let { dj ->
            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onEdit(dj) }) {
                Text(stationCopy("ΕΠΟΜΕΝΗ ΒΑΡΔΙΑ", "NEXT SHIFT") + "   /   %02d:00".format(dj.startHour), style = mono, color = TextMuted)
                Text(listOf(dj.name, dj.subtitle).filter { it.isNotBlank() }.joinToString(" · "), fontWeight = FontWeight.Bold)
            }
        }
        Text(
            stationCopy("Τοπικά εφεδρικά", "Local fallback clips") + "   $fallbackCount / 10",
            style = mono,
            color =
                if (fallbackCount >
                    0
                ) {
                    MonitoringEmerald
                } else {
                    ArmedAmber
                },
        )
    }
}

@Composable
internal fun shoutoutStatusLabel(
    status: ShoutoutDisplayStatus,
    failure: String?,
): String =
    when (status) {
        ShoutoutDisplayStatus.SPEAKING -> stationCopy("Στον αέρα", "On air")
        ShoutoutDisplayStatus.ARMED_READY -> stationCopy("Έτοιμη", "Ready")
        ShoutoutDisplayStatus.WAITING_OUTPUT -> stationCopy("Αναμονή εξόδου", "Output unavailable")
        ShoutoutDisplayStatus.WAITING_MUTED -> stationCopy("Μόνο μουσική", "Music only")
        ShoutoutDisplayStatus.FAILED_RETRYABLE -> failure ?: stationCopy("Απέτυχε", "Deferred")
        ShoutoutDisplayStatus.EXPIRED -> stationCopy("Έληξε το παράθυρο", "Expired")
        ShoutoutDisplayStatus.WAITING_WINDOW -> stationCopy("Αναμονή ώρας", "Waiting for window")
        ShoutoutDisplayStatus.WAITING_TARGET -> stationCopy("Περιμένει το τραγούδι", "Waiting for track")
        ShoutoutDisplayStatus.QUEUED -> stationCopy("Αναμονή", "Queued")
        ShoutoutDisplayStatus.CONSUMED -> stationCopy("Εκφωνήθηκε", "Aired")
    }

internal fun Modifier.stationSurface() =
    background(
        androidx.compose.ui.graphics.Brush.linearGradient(
            0f to
                androidx.compose.ui.graphics
                    .Color(0xFF15283A),
            .64f to
                androidx.compose.ui.graphics
                    .Color(0xFF080D14),
        ),
    )
