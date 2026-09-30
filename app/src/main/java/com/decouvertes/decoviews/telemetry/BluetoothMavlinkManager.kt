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

    @Volatile
    private var mavlinkConnection: MavlinkConnection? = null

    // One sender at a time: concurrent writes could interleave bytes of different frames
    @OptIn(ExperimentalCoroutinesApi::class)
    private val sendDispatcher = Dispatchers.IO.limitedParallelism(1)

    /** True while a telemetry link is open. */
    val isLinkOpen: Boolean get() = mavlinkConnection != null

    /** Sends any MAVLink message to the vehicle. Returns false if the link is down or the write failed. */
    suspend fun send(payload: Any): Boolean = withContext(sendDispatcher) {
        val connection = mavlinkConnection ?: return@withContext false
        try {
            connection.send2(255, 1, payload)
            outputStream?.flush()
            true
        } catch (e: Exception) {
            logger.logTelemetry("FAILED to send ${payload.javaClass.simpleName}", e)
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun connect() {
        if (connectionJob?.isActive == true) return

        connectionJob = scope.launch {
            val adapter = bluetoothManager.adapter ?: return@launch
            var socket: BluetoothSocket? = null

            try {
                val pairedDevices = adapter.bondedDevices
                val device = pairedDevices.find { it.name?.contains(TARGET_DEVICE_NAME, ignoreCase = true) == true }

                if (device == null) {
                    val pairedNames = pairedDevices.joinToString { it.name ?: "Unknown" }
                    logger.logTelemetry("Target $TARGET_DEVICE_NAME not found. Paired: [$pairedNames]")
                    return@launch
                }

                logger.logTelemetry("Connecting to ${device.name}...")
                socket = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                bluetoothSocket = socket
                adapter.cancelDiscovery()

                socket.connect()
                outputStream = socket.outputStream

                mavlinkConnection = MavlinkConnection.create(socket.inputStream, outputStream)

                logger.logTelemetry("SUCCESS: Bluetooth link to T12 established.")
                telemetryRepository.updateConnectionStatus(true)

                // Request telemetry streams (Common for ArduPilot/PX4)
                requestTelemetryStreams()
                requestHomePosition()

                mavlinkParserWorker.startParsing(socket.inputStream)

                // Parsing only returns when the link is gone (drone off, out of range...)
                logger.logTelemetry("Bluetooth link closed.")
            } catch (e: IOException) {
                logger.logTelemetry("CRITICAL: Bluetooth Connection Failed.", e)
            } catch (e: SecurityException) {
                // Bluetooth permission was denied or revoked
                logger.logTelemetry("Bluetooth permission missing; cannot connect.", e)
            }
            // Only tear down our own link: a newer connection may already have replaced it
            if (socket == null || bluetoothSocket === socket) closeConnection()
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

                // Send to drone with standard system ID 255 (GCS) and component ID 1
                if (send(payload)) logger.logTelemetry("COMMAND SENT: ${command.name}")
            } catch (e: Exception) {
                logger.logTelemetry("FAILED to send MAVLink command: ${command.name}", e)
            }
        }
    }

    private fun requestTelemetryStreams() {
        // Everything at 2Hz as a baseline, then faster rates for the streams the OSD animates
        val rates = listOf(
            MavDataStream.MAV_DATA_STREAM_ALL to 2,
            MavDataStream.MAV_DATA_STREAM_EXTRA1 to 10,  // ATTITUDE (horizon)
            MavDataStream.MAV_DATA_STREAM_EXTRA2 to 5,   // VFR_HUD (speed, heading, climb, throttle)
            MavDataStream.MAV_DATA_STREAM_POSITION to 5  // GLOBAL_POSITION_INT (lat/lon, altitude)
        )
        scope.launch {
            try {
                delay(1000) // Small delay to let the link stabilize
                for ((stream, hz) in rates) {
                    val payload = RequestDataStream.builder()
                        .targetSystem(1)
                        .targetComponent(1)
                        .reqStreamId(EnumValue.of(stream).value())
                        .reqMessageRate(hz)
                        .startStop(1)
                        .build()
                    send(payload)
                    delay(100)
                }
                logger.logTelemetry("Telemetry Streams Requested")
            } catch (e: Exception) {
                logger.logTelemetry("Failed to request streams", e)
            }
        }
    }

    /**
     * The home point is only sent on request or when it changes (e.g. on arming),
     * so keep asking: quickly until we have it, then occasionally to pick up changes.
     */
    private fun requestHomePosition() {
        scope.launch {
            delay(1500)
            // Firmware version for the Vehicle Data screen (answered with AUTOPILOT_VERSION)
            sendCommand(MavCmd.MAV_CMD_REQUEST_AUTOPILOT_CAPABILITIES, param1 = 1f)
            while (isActive && mavlinkConnection != null) {
                sendCommand(MavCmd.MAV_CMD_GET_HOME_POSITION)
                delay(if (telemetryRepository.droneState.value.hasHome) 30_000 else 3_000)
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
