package com.decouvertes.decoviews.model

import androidx.compose.runtime.Immutable
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@Immutable
data class DroneState(
    val isConnected: Boolean = false,
    val hasHeartbeat: Boolean = false,
    val isArmed: Boolean = false,
    val flightMode: String = "UNKNOWN",
    val batteryVoltage: Float = 0.0f,
    val batteryRemainingPercent: Int = -1,
    val altitude: Float = 0.0f,          // metres above home when GPS position is available
    val groundSpeed: Float = 0.0f,       // m/s
    val climbRate: Float = 0.0f,         // m/s, positive = up
    val heading: Int = 0,                // degrees 0..359
    val throttle: Int = 0,               // percent
    val satelliteCount: Int = 0,
    val gpsFixType: Int = 0,
    val hasPosition: Boolean = false,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val hasHome: Boolean = false,
    val homeLatitude: Double = 0.0,
    val homeLongitude: Double = 0.0,
    val rssi: Int = 0,
    val pitch: Float = 0.0f,
    val roll: Float = 0.0f,
    val vibrationLevel: Float = 0.0f
) {
    /** Straight-line ground distance to home in metres, or null if unknown. */
    val distanceToHome: Double?
        get() = if (hasHome && hasPosition) haversine(latitude, longitude, homeLatitude, homeLongitude) else null

    /** True bearing from the vehicle to home in degrees 0..359, or null if unknown. */
    val bearingToHome: Double?
        get() = if (hasHome && hasPosition) bearing(latitude, longitude, homeLatitude, homeLongitude) else null

    private companion object {
        const val EARTH_RADIUS_M = 6_371_000.0

        fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
            return 2 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt(1 - a))
        }

        fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val phi1 = Math.toRadians(lat1)
            val phi2 = Math.toRadians(lat2)
            val dLon = Math.toRadians(lon2 - lon1)
            val y = sin(dLon) * cos(phi2)
            val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
            return (Math.toDegrees(atan2(y, x)) + 360) % 360
        }
    }
}
