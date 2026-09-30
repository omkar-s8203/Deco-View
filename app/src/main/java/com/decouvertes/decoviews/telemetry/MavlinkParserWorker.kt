package com.decouvertes.decoviews.telemetry

import io.dronefleet.mavlink.MavlinkConnection
import io.dronefleet.mavlink.ardupilotmega.EkfStatusReport
import io.dronefleet.mavlink.ardupilotmega.Wind
import io.dronefleet.mavlink.common.*
import io.dronefleet.mavlink.minimal.Heartbeat
import io.dronefleet.mavlink.minimal.MavAutopilot
import io.dronefleet.mavlink.minimal.MavModeFlag
import com.decouvertes.decoviews.logging.ProductionLogger
import com.decouvertes.decoviews.model.AdsbContact
import com.decouvertes.decoviews.model.CommandResult
import com.decouvertes.decoviews.model.CompassCalProgress
import com.decouvertes.decoviews.model.StatusMessage
import com.decouvertes.decoviews.serial.UsbSerialManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.InputStream
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

@Singleton
class MavlinkParserWorker @Inject constructor(
    private val telemetryRepository: TelemetryRepository,
    private val usbSerialManager: UsbSerialManager,
    private val logger: ProductionLogger
) {
    // Accepts deprecated MISSION_ITEM / MISSION_REQUEST too (some autopilots still send them)
    @Suppress("DEPRECATION")
    suspend fun startParsing(inputStream: InputStream) {
        withContext(Dispatchers.IO) {
            try {
                // Initialize DroneFleet's MAVLink parser
                val connection = MavlinkConnection.create(inputStream, null)
                Timber.i("MAVLink Parser started.")
                logger.logTelemetry("MAVLink Parser Engine Started. Waiting for Heartbeat...")

                var lastLoggedState: String? = null
                while (true) {
                    // null = end of stream (link closed); stop instead of spinning at 100% CPU
                    val message = connection.next() ?: break

                    when (val payload = message.payload) {
                        is Heartbeat -> {
                            // Ignore heartbeats from GCSs, gimbals, ADS-B receivers etc.
                            // so they can't overwrite the autopilot's mode/armed state.
                            if (payload.autopilot().entry() == MavAutopilot.MAV_AUTOPILOT_INVALID) continue

                            // Map the customMode to a professional label using our new mapper
                            val modeName = VehicleModeMapper.getModeName(
                                payload.customMode().toInt(),
                                payload.type().value()
                            )

                            val isArmed = payload.baseMode().flagsEnabled(MavModeFlag.MAV_MODE_FLAG_SAFETY_ARMED)

                            // Log only changes, not every 1 Hz heartbeat
                            val stateKey = "$modeName/${if (isArmed) "ARMED" else "DISARMED"}"
                            if (stateKey != lastLoggedState) {
                                lastLoggedState = stateKey
                                logger.logTelemetry("HEARTBEAT: Sys=${message.originSystemId} Comp=${message.originComponentId} Mode=$modeName Armed=$isArmed")
                            }
                            telemetryRepository.updateHeartbeat(isArmed, modeName)
                            telemetryRepository.updateDetails {
                                it.copy(
                                    autopilot = enumLabel(payload.autopilot().entry()?.name, "MAV_AUTOPILOT_"),
                                    vehicleType = enumLabel(payload.type().entry()?.name, "MAV_TYPE_"),
                                    mavType = payload.type().value(),
                                    systemState = enumLabel(payload.systemStatus().entry()?.name, "MAV_STATE_"),
                                    systemId = message.originSystemId,
                                    componentId = message.originComponentId,
                                    lastHeartbeatMs = System.currentTimeMillis()
                                )
                            }
                        }
                        is SysStatus -> {
                            val voltage = payload.voltageBattery() / 1000f // MAVLink sends millivolts
                            val percent = payload.batteryRemaining() // 0 to 100 or -1 if unsupported
                            telemetryRepository.updateBattery(voltage, percent)
                            telemetryRepository.updateDetails {
                                it.copy(
                                    cpuLoadPercent = payload.load() / 10f,
                                    batteryCurrentA = payload.currentBattery().takeIf { c -> c >= 0 }?.let { c -> c / 100f },
                                    sensorsPresent = payload.onboardControlSensorsPresent().value(),
                                    sensorsEnabled = payload.onboardControlSensorsEnabled().value(),
                                    sensorsHealthy = payload.onboardControlSensorsHealth().value()
                                )
                            }
                        }
                        is BatteryStatus -> {
                            telemetryRepository.updateDetails {
                                it.copy(
                                    batteryConsumedMah = payload.currentConsumed().takeIf { c -> c >= 0 },
                                    batteryTimeRemainingS = payload.timeRemaining().takeIf { t -> t > 0 },
                                    batteryType = enumLabel(payload.type().entry()?.name, "MAV_BATTERY_TYPE_")
                                )
                            }
                        }
                        is VfrHud -> {
                            telemetryRepository.updateVfrHud(
                                altitude = payload.alt(),
                                groundSpeed = payload.groundspeed(),
                                heading = payload.heading(),
                                throttle = payload.throttle(),
                                climbRate = payload.climb()
                            )
                            telemetryRepository.updateDetails { it.copy(airSpeed = payload.airspeed()) }
                        }
                        is GlobalPositionInt -> {
                            // lat/lon in degE7, relative altitude in millimetres
                            if (payload.lat() != 0 || payload.lon() != 0) {
                                telemetryRepository.updateGlobalPosition(
                                    latitude = payload.lat() / 1e7,
                                    longitude = payload.lon() / 1e7,
                                    relativeAltitude = payload.relativeAlt() / 1000f
                                )
                                telemetryRepository.updateDetails { it.copy(altitudeMsl = payload.alt() / 1000f) }
                            }
                        }
                        is HomePosition -> {
                            telemetryRepository.updateHome(payload.latitude() / 1e7, payload.longitude() / 1e7)
                        }
                        is GpsRawInt -> {
                            telemetryRepository.updateGps(payload.satellitesVisible(), payload.fixType().value())
                            // eph/epv are DOP * 100; 65535 = unknown
                            telemetryRepository.updateDetails {
                                it.copy(
                                    hdop = payload.eph().takeIf { v -> v != 65535 }?.let { v -> v / 100f },
                                    vdop = payload.epv().takeIf { v -> v != 65535 }?.let { v -> v / 100f }
                                )
                            }
                        }
                        is RadioStatus -> {
                            telemetryRepository.updateSignal(payload.rssi())
                            usbSerialManager.updateBitrateBasedOnRssi(payload.rssi())
                            telemetryRepository.updateDetails {
                                it.copy(
                                    radioRssi = payload.rssi(),
                                    radioRemoteRssi = payload.remrssi(),
                                    radioNoise = payload.noise(),
                                    radioRemoteNoise = payload.remnoise()
                                )
                            }
                        }
                        is Attitude -> {
                            telemetryRepository.updateAttitude(payload.pitch(), payload.roll())
                            telemetryRepository.updateDetails {
                                it.copy(yawDeg = ((Math.toDegrees(payload.yaw().toDouble()) + 360) % 360).toFloat())
                            }
                        }
                        is RcChannels -> {
                            // RSSI is in 0-254 range. ArduPilot standard.
                            if (payload.rssi() != 255) { // 255 = Invalid/Unknown
                                telemetryRepository.updateSignal(payload.rssi())
                            }
                            val channels = listOf(
                                payload.chan1Raw(), payload.chan2Raw(), payload.chan3Raw(), payload.chan4Raw(),
                                payload.chan5Raw(), payload.chan6Raw(), payload.chan7Raw(), payload.chan8Raw(),
                                payload.chan9Raw(), payload.chan10Raw(), payload.chan11Raw(), payload.chan12Raw(),
                                payload.chan13Raw(), payload.chan14Raw(), payload.chan15Raw(), payload.chan16Raw(),
                                payload.chan17Raw(), payload.chan18Raw()
                            ).take(payload.chancount().coerceIn(0, 18))
                            telemetryRepository.updateDetails {
                                it.copy(
                                    rcChannels = channels,
                                    rcRssi = payload.rssi().takeIf { r -> r != 255 },
                                    lastRcMs = if (channels.isNotEmpty()) System.currentTimeMillis() else it.lastRcMs
                                )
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
                            telemetryRepository.updateDetails {
                                it.copy(
                                    vibeX = payload.vibrationX(),
                                    vibeY = payload.vibrationY(),
                                    vibeZ = payload.vibrationZ(),
                                    vibeClipping = payload.clipping0() + payload.clipping1() + payload.clipping2()
                                )
                            }
                        }
                        is EkfStatusReport -> {
                            telemetryRepository.updateDetails {
                                it.copy(
                                    ekfFlags = payload.flags().value(),
                                    ekfVelVar = payload.velocityVariance(),
                                    ekfPosHorizVar = payload.posHorizVariance(),
                                    ekfPosVertVar = payload.posVertVariance(),
                                    ekfCompassVar = payload.compassVariance()
                                )
                            }
                        }
                        is ScaledImu -> {
                            val field = magnitude(payload.xmag(), payload.ymag(), payload.zmag())
                            telemetryRepository.updateDetails { it.copy(magFieldMgauss = field) }
                        }
                        is RawImu -> {
                            // Fallback when SCALED_IMU isn't streamed (ArduPilot reports mag in mGauss here too)
                            val field = magnitude(payload.xmag(), payload.ymag(), payload.zmag())
                            telemetryRepository.updateDetails { if (it.magFieldMgauss == null) it.copy(magFieldMgauss = field) else it }
                        }
                        is ScaledPressure -> {
                            telemetryRepository.updateDetails {
                                it.copy(baroTempC = payload.temperature() / 100f, baroPressureHpa = payload.pressAbs())
                            }
                        }
                        is Wind -> {
                            telemetryRepository.updateDetails {
                                it.copy(windSpeed = payload.speed(), windDirection = payload.direction(), windVertical = payload.speedZ())
                            }
                        }
                        is MissionCurrent -> {
                            telemetryRepository.updateDetails {
                                it.copy(missionSeq = payload.seq(), missionTotal = payload.total().takeIf { t -> t in 1 until 65535 })
                            }
                        }
                        is NavControllerOutput -> {
                            telemetryRepository.updateDetails { it.copy(wpDistance = payload.wpDist()) }
                        }
                        is AutopilotVersion -> {
                            telemetryRepository.updateDetails { it.copy(firmwareVersion = formatVersion(payload.flightSwVersion())) }
                        }
                        is Statustext -> {
                            val entry = StatusMessage(payload.severity().value(), payload.text().trimEnd('\u0000'), System.currentTimeMillis())
                            telemetryRepository.updateDetails { it.copy(messages = (listOf(entry) + it.messages).take(MAX_MESSAGES)) }
                        }
                        is MissionCount, is MissionRequestInt, is MissionRequest,
                        is MissionItemInt, is MissionItem, is MissionAck -> {
                            telemetryRepository.reportMissionMessage(payload)
                        }
                        is CommandAck -> {
                            telemetryRepository.reportCommandResult(
                                CommandResult(commandId = payload.command().value(), result = payload.result().value())
                            )
                        }
                        is CommandLong -> {
                            // During accelerometer calibration the autopilot asks the GCS for each position
                            if (payload.command().entry() == MavCmd.MAV_CMD_ACCELCAL_VEHICLE_POS) {
                                val position = payload.param1().toInt()
                                telemetryRepository.updateCalibration { it.copy(accelPosition = position) }
                            }
                        }
                        is io.dronefleet.mavlink.ardupilotmega.MagCalProgress -> {
                            telemetryRepository.updateCalibration { cal ->
                                cal.copy(
                                    compass = cal.compass + (payload.compassId() to CompassCalProgress(
                                        percent = payload.completionPct(),
                                        status = payload.calStatus().value()
                                    ))
                                )
                            }
                        }
                        is MagCalReport -> {
                            telemetryRepository.updateCalibration { cal ->
                                cal.copy(
                                    compass = cal.compass + (payload.compassId() to CompassCalProgress(
                                        percent = 100,
                                        status = payload.calStatus().value(),
                                        fitness = payload.fitness()
                                    ))
                                )
                            }
                        }
                        is io.dronefleet.mavlink.ardupilotmega.MagCalReport -> {
                            telemetryRepository.updateCalibration { cal ->
                                cal.copy(
                                    compass = cal.compass + (payload.compassId() to CompassCalProgress(
                                        percent = 100,
                                        status = payload.calStatus().value(),
                                        fitness = payload.fitness()
                                    ))
                                )
                            }
                        }
                        is AdsbVehicle -> {
                            val now = System.currentTimeMillis()
                            val contact = AdsbContact(
                                icao = payload.icaoAddress(),
                                callsign = payload.callsign()?.trim()?.trimEnd('\u0000').orEmpty(),
                                latitude = payload.lat() / 1e7,
                                longitude = payload.lon() / 1e7,
                                altitudeM = payload.altitude() / 1000f,
                                headingDeg = payload.heading() / 100f,
                                speedMs = payload.horVelocity() / 100f,
                                lastSeenMs = now
                            )
                            telemetryRepository.updateDetails { d ->
                                // Keep contacts heard from in the last minute
                                val fresh = d.traffic.filterValues { now - it.lastSeenMs < 60_000 }
                                d.copy(traffic = fresh + (contact.icao to contact))
                            }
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

    private companion object {
        const val MAX_MESSAGES = 30

        fun magnitude(x: Int, y: Int, z: Int): Float =
            sqrt((x.toFloat() * x + y.toFloat() * y + z.toFloat() * z))

        /** "MAV_TYPE_QUADROTOR" -> "Quadrotor" */
        fun enumLabel(name: String?, prefix: String): String? =
            name?.removePrefix(prefix)?.replace('_', ' ')?.lowercase(Locale.US)
                ?.replaceFirstChar { it.titlecase(Locale.US) }

        /** Decodes AUTOPILOT_VERSION.flight_sw_version (major.minor.patch-type). */
        fun formatVersion(v: Long): String {
            val major = (v shr 24) and 0xff
            val minor = (v shr 16) and 0xff
            val patch = (v shr 8) and 0xff
            val type = when ((v and 0xff).toInt()) {
                in 0..63 -> "-dev"
                in 64..127 -> "-alpha"
                in 128..191 -> "-beta"
                in 192..254 -> "-rc"
                else -> ""
            }
            return "$major.$minor.$patch$type"
        }
    }
}
