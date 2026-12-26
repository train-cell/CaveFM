package com.cavefm.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.cavefm.R
import com.cavefm.ui.components.MiniOnAirBar
import com.cavefm.ui.theme.CavernNavyDeep
import com.cavefm.ui.viewmodel.StationUiState

internal const val ROUTE_ONBOARDING = "Onboarding"

internal enum class Destination(
    @param:StringRes val labelRes: Int,
    @param:StringRes val descRes: Int,
    val icon: ImageVector,
) {
    OnAir(R.string.tab_on_air, R.string.tab_on_air_desc, Icons.Default.Mic),
    Playlists(R.string.tab_playlists, R.string.tab_playlists_desc, Icons.Default.LibraryMusic),
    Studio(R.string.tab_studio, R.string.tab_studio_desc, Icons.Default.GraphicEq),
    Transcripts(R.string.tab_logs, R.string.tab_logs_desc, Icons.AutoMirrored.Filled.ReceiptLong),
    Settings(R.string.tab_system, R.string.tab_system_desc, Icons.Default.Settings),
}

@Composable
internal fun CaveFmBottomBar(
    currentRoute: String?,
    stationState: StationUiState,
    onSelect: (Destination) -> Unit,
    onStop: () -> Unit,
) {
    Column {
        if (currentRoute != Destination.OnAir.name) {
            MiniOnAirBar(stationState, onOpenOnAir = { onSelect(Destination.OnAir) }, onStop = onStop)
        }
        NavigationBar(containerColor = CavernNavyDeep) {
            Destination.entries.forEach { dest ->
                val label = stringResource(dest.labelRes)
                val desc = stringResource(dest.descRes)
                NavigationBarItem(
                    selected = currentRoute == dest.name,
                    onClick = { onSelect(dest) },
                    icon = { Icon(dest.icon, contentDescription = null) },
                    label = { Text(label, fontSize = 10.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.semantics { contentDescription = desc },
                )
            }
        }
    }
}
