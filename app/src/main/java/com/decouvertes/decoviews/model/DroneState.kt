package com.decouvertes.decoviews.model

data class DroneState(
    val isConnected: Boolean = false,
    val hasHeartbeat: Boolean = false,
    val isArmed: Boolean = false,
    val flightMode: String = "UNKNOWN",
    val batteryVoltage: Float = 0.0f,
    val batteryRemainingPercent: Int = -1,
    val altitude: Float = 0.0f,
    val groundSpeed: Float = 0.0f,
    val satelliteCount: Int = 0,
    val gpsFixType: Int = 0,
    val rssi: Int = 0,
    val pitch: Float = 0.0f,
    val roll: Float = 0.0f,
    val vibrationLevel: Float = 0.0f
)