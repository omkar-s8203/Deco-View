package com.decouvertes.decoviews.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.decouvertes.decoviews.model.DroneState
import com.decouvertes.decoviews.ui.components.StatusChip
import com.decouvertes.decoviews.ui.telemetry.MavlinkViewModel
import com.decouvertes.decoviews.ui.theme.*

enum class VehicleTab(val label: String, val icon: ImageVector) {
    DATA("Data", Icons.Default.Dashboard),
    CONTROL("Control", Icons.Default.Gamepad)
}

/** Full-screen vehicle page with Data (telemetry) and Control (commands) tabs. */
@Composable
fun VehicleScreen(
    tab: VehicleTab,
    onTabChange: (VehicleTab) -> Unit,
    droneState: DroneState,
    mavlinkViewModel: MavlinkViewModel,
    isConnecting: Boolean,
    onConnect: () -> Unit,
    onBack: () -> Unit
) {
    val live = droneState.isConnected
    // Collected here (not on the camera screen) so the HUD doesn't recompose for diagnostics
    val details by mavlinkViewModel.details.collectAsState()

    Surface(modifier = Modifier.fillMaxSize(), color = HudBackground) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to camera", tint = HudText)
                }
                Text(
                    "Vehicle",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = HudText,
                    modifier = Modifier.weight(1f)
                )
                StatusChip(
                    icon = if (live) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                    text = when {
                        live -> "LINK OK"
                        isConnecting -> "CONNECTING…"
                        else -> "CONNECT"
                    },
                    color = if (live) HudOk else HudAccent,
                    loading = isConnecting,
                    onClick = if (live || isConnecting) null else onConnect
                )
            }

            TabRow(
                selectedTabIndex = tab.ordinal,
                containerColor = HudBackground,
                contentColor = HudAccent,
                divider = { HorizontalDivider(color = HudOutline) }
            ) {
                VehicleTab.entries.forEach { t ->
                    Tab(
                        selected = t == tab,
                        onClick = { onTabChange(t) },
                        text = { Text(t.label.uppercase(), fontWeight = FontWeight.Bold) },
                        icon = { Icon(t.icon, contentDescription = null) },
                        selectedContentColor = HudAccent,
                        unselectedContentColor = HudTextMuted
                    )
                }
            }

            if (!live) {
                Text(
                    if (tab == VehicleTab.DATA) "Not connected. Values will appear once the telemetry link is up."
                    else "Not connected. Connect to the drone to send commands.",
                    color = HudWarn,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                )
            }

            when (tab) {
                VehicleTab.DATA -> VehicleDataContent(droneState, details)
                VehicleTab.CONTROL -> DroneControlContent(droneState, details, mavlinkViewModel)
            }
        }
    }
}
