package com.decouvertes.decoviews.telemetry

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import com.decouvertes.decoviews.logging.ProductionLogger
import io.dronefleet.mavlink.MavlinkConnection
import io.dronefleet.mavlink.common.CommandLong
import io.dronefleet.mavlink.common.MavCmd
import io.dronefleet.mavlink.common.MavDataStream
import io.dronefleet.mavlink.common.RequestDataStream
import io.dronefleet.mavlink.util.EnumValue
import kotlinx.coroutines.*
import java.io.IOException
import java.io.OutputStream
import java.util.*
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BluetoothMavlinkManager @Inject constructor(
    private val bluetoothManager: BluetoothManager,
    private val mavlinkParserWorker: MavlinkParserWorker,
    private val telemetryRepository: TelemetryRepository,
    private val logger: ProductionLogger
) {
    private val SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val TARGET_DEVICE_NAME = "t12_778"
    
    private var bluetoothSocket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null
    private var connectionJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var mavlinkConnection: MavlinkConnection? = null

    @SuppressLint("MissingPermission")
    fun connect() {
        if (connectionJob?.isActive == true) return

        connectionJob = scope.launch {
            val adapter = bluetoothManager.adapter ?: return@launch
            
            val pairedDevices = adapter.bondedDevices
            val device = pairedDevices.find { it.name?.contains(TARGET_DEVICE_NAME, ignoreCase = true) == true }
            
            if (device == null) {
                val pairedNames = pairedDevices.joinToString { it.name ?: "Unknown" }
                logger.logTelemetry("Target $TARGET_DEVICE_NAME not found. Paired: [$pairedNames]")
                return@launch
            }

            try {
                logger.logTelemetry("Connecting to ${device.name}...")
                bluetoothSocket = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                adapter.cancelDiscovery()
                
                bluetoothSocket?.connect()
                outputStream = bluetoothSocket?.outputStream
                
                mavlinkConnection = MavlinkConnection.create(bluetoothSocket?.inputStream, outputStream)
                
                logger.logTelemetry("SUCCESS: Bluetooth link to T12 established.")
                telemetryRepository.updateConnectionStatus(true)
                
                // Request telemetry streams (Common for ArduPilot/PX4)
                requestTelemetryStreams()

                bluetoothSocket?.inputStream?.let {
                    mavlinkParserWorker.startParsing(it)
                }

            } catch (e: IOException) {
                logger.logTelemetry("CRITICAL: Bluetooth Connection Failed.", e)
                closeConnection()
            }
        }
    }

    fun sendCommand(command: MavCmd, param1: Float = 0f, param2: Float = 0f, param3: Float = 0f, param4: Float = 0f, param5: Float = 0f, param6: Float = 0f, param7: Float = 0f) {
        scope.launch {
            try {
                val payload = CommandLong.builder()
                    .targetSystem(1)
                    .targetComponent(1)
                    .command(command)
                    .param1(param1)
                    .param2(param2)
                    .param3(param3)
                    .param4(param4)
                    .param5(param5)
                    .param6(param6)
                    .param7(param7)
                    .build()

                logger.logTelemetry("SENDING COMMAND: ${command.name}")
                
                withContext(Dispatchers.IO) {
                    // Send to drone with standard system ID 255 (GCS) and component ID 1
                    mavlinkConnection?.send2(255, 1, payload)
                    outputStream?.flush()
                }
                
                logger.logTelemetry("COMMAND SENT: ${command.name}")
            } catch (e: Exception) {
                logger.logTelemetry("FAILED to send MAVLink command: ${command.name}", e)
            }
        }
    }

    private fun requestTelemetryStreams() {
        // Request all data streams at 2Hz to ensure UI updates
        scope.launch {
            try {
                val payload = RequestDataStream.builder()
                    .targetSystem(1)
                    .targetComponent(1)
                    .reqStreamId(EnumValue.of(MavDataStream.MAV_DATA_STREAM_ALL).value())
                    .reqMessageRate(2)
                    .startStop(1)
                    .build()
                
                delay(1000) // Small delay to let the link stabilize
                withContext(Dispatchers.IO) {
                    mavlinkConnection?.send2(255, 1, payload)
                    outputStream?.flush()
                }
                logger.logTelemetry("Telemetry Streams Requested (2Hz)")
            } catch (e: Exception) {
                logger.logTelemetry("Failed to request streams", e)
            }
        }
    }

    private fun closeConnection() {
        try {
            outputStream?.close()
            bluetoothSocket?.close()
        } catch (e: Exception) { }
        outputStream = null
        bluetoothSocket = null
        mavlinkConnection = null
        telemetryRepository.updateConnectionStatus(false)
    }

    fun disconnect() {
        logger.logTelemetry("Manual disconnect requested.")
        connectionJob?.cancel()
        closeConnection()
    }
}
