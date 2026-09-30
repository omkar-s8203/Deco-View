package com.decouvertes.decoviews.telemetry

import io.dronefleet.mavlink.MavlinkConnection
import io.dronefleet.mavlink.common.*
import io.dronefleet.mavlink.minimal.Heartbeat
import io.dronefleet.mavlink.minimal.MavModeFlag
import com.decouvertes.decoviews.logging.ProductionLogger
import com.decouvertes.decoviews.serial.UsbSerialManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MavlinkParserWorker @Inject constructor(
    private val telemetryRepository: TelemetryRepository,
    private val usbSerialManager: UsbSerialManager,
    private val logger: ProductionLogger
) {
    suspend fun startParsing(inputStream: InputStream) {
        withContext(Dispatchers.IO) {
            try {
                // Initialize DroneFleet's MAVLink parser
                val connection = MavlinkConnection.create(inputStream, null)
                Timber.i("MAVLink Parser started.")
                logger.logTelemetry("MAVLink Parser Engine Started. Waiting for Heartbeat...")

                while (true) {
                    val message = connection.next() ?: continue

                    when (val payload = message.payload) {
                        is Heartbeat -> {
                            Timber.d("MAVLink Heartbeat received: Mode=${payload.customMode()}")
                            logger.logTelemetry("HEARTBEAT: Sys=${message.originSystemId} Comp=${message.originComponentId} CustomMode=${payload.customMode()}")
                            
                            // Map the customMode to a professional label using our new mapper
                            val modeName = VehicleModeMapper.getModeName(
                                payload.customMode().toInt(),
                                payload.type().value()
                            )
                            
                            val isArmed = payload.baseMode().flagsEnabled(MavModeFlag.MAV_MODE_FLAG_SAFETY_ARMED)
                            telemetryRepository.updateHeartbeat(isArmed, modeName)
                        }
                        is SysStatus -> {
                            Timber.d("MAVLink SysStatus received: Voltage=${payload.voltageBattery()}")
                            val voltage = payload.voltageBattery() / 1000f // MAVLink sends millivolts
                            val percent = payload.batteryRemaining() // 0 to 100 or -1 if unsupported
                            telemetryRepository.updateBattery(voltage, percent)
                        }
                        is VfrHud -> {
                            telemetryRepository.updateVfrHud(payload.alt(), payload.groundspeed())
                        }
                        is GpsRawInt -> {
                            telemetryRepository.updateGps(payload.satellitesVisible(), payload.fixType().value())
                        }
                        is RadioStatus -> {
                            telemetryRepository.updateSignal(payload.rssi())
                            usbSerialManager.updateBitrateBasedOnRssi(payload.rssi())
                        }
                        is Attitude -> {
                            telemetryRepository.updateAttitude(payload.pitch(), payload.roll())
                        }
                        is RcChannels -> {
                            // RSSI is in 0-254 range. ArduPilot standard.
                            if (payload.rssi() != 255) { // 255 = Invalid/Unknown
                                telemetryRepository.updateSignal(payload.rssi())
                            }
                        }
                        is RcChannelsRaw -> {
                            if (payload.rssi() != 255) {
                                telemetryRepository.updateSignal(payload.rssi())
                            }
                        }
                        is Vibration -> {
                            val maxVibe = maxOf(payload.vibrationX(), payload.vibrationY(), payload.vibrationZ())
                            telemetryRepository.updateVibration(maxVibe)
                        }
                    }
                }
            } catch (e: Exception) {
                // EOF or Stream Closed is normal on disconnect
                Timber.w("MAVLink Parsing stopped: ${e.message}")
                logger.logTelemetry("MAVLink Parsing Stopped", e)
            }
        }
    }
}