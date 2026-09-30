package com.decouvertes.decoviews.model

import androidx.compose.runtime.Immutable

/**
 * Detailed vehicle telemetry for the Vehicle Data screen. Complements [DroneState]
 * (which drives the flight HUD) with diagnostics a pilot checks before and during a flight.
 * A null field means that value has not been received yet.
 */
@Immutable
data class VehicleDetails(
    // Vehicle
    val autopilot: String? = null,
    val firmwareVersion: String? = null,
    val vehicleType: String? = null,
    val mavType: Int? = null,
    val systemId: Int? = null,
    val componentId: Int? = null,
    val systemState: String? = null,
    val lastHeartbeatMs: Long = 0L,
    val cpuLoadPercent: Float? = null,

    // Position / GPS
    val altitudeMsl: Float? = null,
    val hdop: Float? = null,
    val vdop: Float? = null,

    // Attitude / navigation
    val yawDeg: Float? = null,
    val airSpeed: Float? = null,

    // Battery
    val batteryCurrentA: Float? = null,
    val batteryConsumedMah: Int? = null,
    val batteryTimeRemainingS: Int? = null,
    val batteryType: String? = null,

    // Health
    val sensorsPresent: Int? = null,
    val sensorsEnabled: Int? = null,
    val sensorsHealthy: Int? = null,
    val ekfFlags: Int? = null,
    val ekfVelVar: Float? = null,
    val ekfPosHorizVar: Float? = null,
    val ekfPosVertVar: Float? = null,
    val ekfCompassVar: Float? = null,
    val vibeX: Float? = null,
    val vibeY: Float? = null,
    val vibeZ: Float? = null,
    val vibeClipping: Long? = null,

    // Sensors & link
    val magFieldMgauss: Float? = null,
    val baroTempC: Float? = null,
    val baroPressureHpa: Float? = null,
    val radioRssi: Int? = null,
    val radioRemoteRssi: Int? = null,
    val radioNoise: Int? = null,
    val radioRemoteNoise: Int? = null,
    val windSpeed: Float? = null,
    val windDirection: Float? = null,
    val windVertical: Float? = null,

    // RC input
    val rcChannels: List<Int> = emptyList(),
    val rcRssi: Int? = null,
    val lastRcMs: Long = 0L,

    // Mission
    val missionSeq: Int? = null,
    val missionTotal: Int? = null,
    val wpDistance: Int? = null,

    // ADS-B traffic, keyed by ICAO address
    val traffic: Map<Long, AdsbContact> = emptyMap(),

    // Recent autopilot status messages (newest first)
    val messages: List<StatusMessage> = emptyList()
)

@Immutable
data class AdsbContact(
    val icao: Long,
    val callsign: String,
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Float,
    val headingDeg: Float,
    val speedMs: Float,
    val lastSeenMs: Long
)

@Immutable
data class StatusMessage(val severity: Int, val text: String, val timeMs: Long) {
    /** MAV_SEVERITY: 0-3 are errors, 4 warning, 5+ info. */
    val isError get() = severity <= 3
    val isWarning get() = severity == 4
}

/** Names for MAV_SYS_STATUS_SENSOR bits, used to list failing sensors. */
val SYS_STATUS_SENSOR_NAMES: Map<Int, String> = mapOf(
    1 to "Gyro", 2 to "Accel", 4 to "Compass", 8 to "Baro", 16 to "Airspeed",
    32 to "GPS", 64 to "Optical flow", 128 to "Vision", 256 to "Rangefinder",
    512 to "Ground truth", 1024 to "Rate control", 2048 to "Attitude control",
    4096 to "Yaw control", 8192 to "Alt control", 16384 to "XY control",
    32768 to "Motors", 65536 to "RC receiver", (1 shl 17) to "Gyro 2",
    (1 shl 18) to "Accel 2", (1 shl 19) to "Compass 2", (1 shl 20) to "Geofence",
    (1 shl 21) to "AHRS", (1 shl 22) to "Terrain", (1 shl 23) to "Reverse motor",
    (1 shl 24) to "Logging", (1 shl 25) to "Battery", (1 shl 26) to "Proximity",
    (1 shl 27) to "Satcom", (1 shl 28) to "Pre-arm", (1 shl 29) to "Avoidance",
    (1 shl 30) to "Propulsion"
)
