package com.decouvertes.decoviews.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.decouvertes.decoviews.ui.telemetry.MavlinkViewModel

@Composable
fun MavlinkScreen(
    viewModel: MavlinkViewModel = hiltViewModel()
) {
    val droneState by viewModel.droneState.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("MAVLink Telemetry", style = MaterialTheme.typography.headlineMedium)

        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                StatusRow("Bluetooth Status", if (droneState.isConnected) "CONNECTED" else "DISCONNECTED", if (droneState.isConnected) Color.Green else Color.Red)
                StatusRow("MAVLink Heartbeat", if (droneState.hasHeartbeat) "OK" else "WAITING", if (droneState.hasHeartbeat) Color.Green else Color.Gray)
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                StatusRow("Armed", if (droneState.isArmed) "ARMED" else "DISARMED", if (droneState.isArmed) Color.Red else Color.Gray)
                StatusRow("Flight Mode", droneState.flightMode)
                StatusRow("Battery", "${"%.1f".format(droneState.batteryVoltage)}V (${droneState.batteryRemainingPercent}%)")
                StatusRow("Altitude", "${"%.1f".format(droneState.altitude)}m")
                StatusRow("Ground Speed", "${"%.1f".format(droneState.groundSpeed)}m/s")
                StatusRow("Satellites", "${droneState.satelliteCount}", if (droneState.satelliteCount >= 6) Color.Green else Color.Yellow)
                StatusRow("GPS Fix", when(droneState.gpsFixType) {
                    3 -> "3D FIX"
                    2 -> "2D FIX"
                    else -> "NO FIX"
                }, if (droneState.gpsFixType >= 3) Color.Green else Color.Red)
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                StatusRow("Signal RSSI", "${droneState.rssi}", if (droneState.rssi > 30) Color.Green else Color.Red)
                StatusRow("Pitch", "${"%.1f".format(Math.toDegrees(droneState.pitch.toDouble()))}°")
                StatusRow("Roll", "${"%.1f".format(Math.toDegrees(droneState.roll.toDouble()))}°")
                StatusRow("Vibration", "${"%.2f".format(droneState.vibrationLevel)}", if (droneState.vibrationLevel < 30) Color.Green else Color.Red)
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Button(
            onClick = { if (droneState.isConnected) viewModel.disconnect() else viewModel.connect() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (droneState.isConnected) "Disconnect T12_778" else "Connect T12_778")
        }
    }
}

@Composable
fun StatusRow(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = valueColor)
    }
}
