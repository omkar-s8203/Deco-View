# MAVLink ProGuard Rules
-keep class io.dronefleet.mavlink.** { *; }
-keep interface io.dronefleet.mavlink.** { *; }
-keep enum io.dronefleet.mavlink.** { *; }
-dontwarn io.dronefleet.mavlink.common.MavComponent

# USB Serial for Android
-keep class com.hoho.android.usbserial.** { *; }
