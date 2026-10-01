// MISSION_ITEM / MISSION_REQUEST (float variants) are deprecated but still sent by some
// autopilots, so they are accepted on purpose.
@file:Suppress("DEPRECATION")

package com.decouvertes.decoviews.telemetry

import com.decouvertes.decoviews.logging.ProductionLogger
import com.decouvertes.decoviews.model.MissionItem as PlanItem
import com.decouvertes.decoviews.model.MissionTransfer
import io.dronefleet.mavlink.common.MavCmd
import io.dronefleet.mavlink.common.MavFrame
import io.dronefleet.mavlink.common.MavMissionResult
import io.dronefleet.mavlink.common.MavMissionType
import io.dronefleet.mavlink.common.MissionAck
import io.dronefleet.mavlink.common.MissionClearAll
import io.dronefleet.mavlink.common.MissionCount
import io.dronefleet.mavlink.common.MissionItem
import io.dronefleet.mavlink.common.MissionItemInt
import io.dronefleet.mavlink.common.MissionRequest
import io.dronefleet.mavlink.common.MissionRequestInt
import io.dronefleet.mavlink.common.MissionRequestList
import io.dronefleet.mavlink.util.EnumValue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * MAVLink mission protocol (the one Mission Planner uses): download, upload and clear
 * the vehicle's mission. Item 0 is the home position, as ArduPilot expects; planner
 * items start at sequence 1.
 *
 * Every step waits for the vehicle's reply and resends on timeout, because Bluetooth
 * telemetry links drop packets.
 */
@Singleton
class MissionManager @Inject constructor(
    private val link: BluetoothMavlinkManager,
    private val telemetryRepository: TelemetryRepository,
    private val logger: ProductionLogger
) {
    /** Result of a download: the home position (item 0) and the mission items. */
    data class Downloaded(val homeLat: Double?, val homeLon: Double?, val items: List<PlanItem>)

    private val _transfer = MutableStateFlow<MissionTransfer>(MissionTransfer.Idle)
    val transfer: StateFlow<MissionTransfer> = _transfer.asStateFlow()

    private val mutex = Mutex()
    private val incoming = Channel<Any>(Channel.BUFFERED)

    init {
        // Feed mission replies into a channel read by whichever transfer is running
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            telemetryRepository.missionMessages.collect { incoming.trySend(it) }
        }
    }

    // --- Download ----------------------------------------------------------------

    /**
     * Reads the vehicle's mission ([type] = MISSION, item 0 is home) or its rally points
     * ([type] = RALLY, no home item).
     */
    suspend fun download(type: MavMissionType = MavMissionType.MAV_MISSION_TYPE_MISSION): Downloaded? = mutex.withLock {
        if (!link.isLinkOpen) return fail("Not connected")
        drain()
        val what = noun(type)
        val hasHome = type == MavMissionType.MAV_MISSION_TYPE_MISSION
        _transfer.value = MissionTransfer.InProgress("Reading $what", 0, 0)

        val requestList = MissionRequestList.builder()
            .targetSystem(TARGET_SYSTEM).targetComponent(TARGET_COMPONENT)
            .missionType(type)
            .build()
        val count = exchange(requestList) { (it as? MissionCount)?.takeIf { c -> typeOf(c.missionType()) == type } }?.count()
            ?: return fail("No reply from the drone")

        var homeLat: Double? = null
        var homeLon: Double? = null
        val items = mutableListOf<PlanItem>()
        for (seq in 0 until count) {
            _transfer.value = MissionTransfer.InProgress("Reading $what", seq, count)
            val request = MissionRequestInt.builder()
                .targetSystem(TARGET_SYSTEM).targetComponent(TARGET_COMPONENT)
                .seq(seq)
                .missionType(type)
                .build()
            val item = exchange(request) { msg ->
                when {
                    msg is MissionItemInt && msg.seq() == seq && typeOf(msg.missionType()) == type -> msg.toPlanItem()
                    msg is MissionItem && msg.seq() == seq && typeOf(msg.missionType()) == type -> msg.toPlanItem()
                    else -> null
                }
            } ?: return fail("Timed out reading item $seq of $count")

            if (hasHome && seq == 0) {
                homeLat = item.latitude
                homeLon = item.longitude
            } else {
                items += item
            }
        }
        link.send(ack(MavMissionResult.MAV_MISSION_ACCEPTED, type))
        logger.logTelemetry("Downloaded $what: ${items.size} items")
        _transfer.value = MissionTransfer.Finished(
            if (items.isEmpty()) "The drone has no $what" else "Read ${items.size} ${if (hasHome) "items" else what} from the drone"
        )
        Downloaded(homeLat, homeLon, items)
    }

    // --- Upload ------------------------------------------------------------------

    /**
     * Uploads [items]. For a mission, home is sent as item 0 at [homeLat]/[homeLon] (ArduPilot
     * replaces it with its real home); rally points ([type] = RALLY) have no home item.
     * Returns true when the vehicle accepted the list.
     */
    suspend fun upload(
        items: List<PlanItem>,
        homeLat: Double,
        homeLon: Double,
        type: MavMissionType = MavMissionType.MAV_MISSION_TYPE_MISSION
    ): Boolean = mutex.withLock {
        if (!link.isLinkOpen) return failUpload("Not connected")
        drain()
        val what = noun(type)
        val all = if (type == MavMissionType.MAV_MISSION_TYPE_MISSION) {
            listOf(PlanItem(key = 0, commandId = 16 /* NAV_WAYPOINT */, latitude = homeLat, longitude = homeLon, frame = PlanItem.FRAME_GLOBAL)) + items
        } else items
        val total = all.size
        _transfer.value = MissionTransfer.InProgress("Writing $what", 0, total)

        var lastSent: Any = MissionCount.builder()
            .targetSystem(TARGET_SYSTEM).targetComponent(TARGET_COMPONENT)
            .count(total)
            .missionType(type)
            .build()
        link.send(lastSent)

        var retries = 0
        while (true) {
            val msg = receive(TIMEOUT_MS)
            if (msg == null) {
                // Lost packet: resend whatever we sent last
                if (++retries > MAX_RETRIES) return failUpload("No reply from the drone")
                link.send(lastSent)
                continue
            }
            val seq = when (msg) {
                is MissionRequestInt -> if (typeOf(msg.missionType()) == type) msg.seq() else continue
                is MissionRequest -> if (typeOf(msg.missionType()) == type) msg.seq() else continue
                is MissionAck -> {
                    if (typeOf(msg.missionType()) != type) continue
                    val result = msg.type().entry()
                    return if (result == MavMissionResult.MAV_MISSION_ACCEPTED) {
                        logger.logTelemetry("Uploaded $what: ${items.size} items")
                        val unit = if (type == MavMissionType.MAV_MISSION_TYPE_MISSION) "items" else what
                        _transfer.value = MissionTransfer.Finished("Wrote ${items.size} $unit to the drone")
                        true
                    } else {
                        failUpload("Drone rejected the $what: ${result?.name?.removePrefix("MAV_MISSION_")?.lowercase()?.replace('_', ' ') ?: msg.type().value()}")
                    }
                }
                else -> continue
            }
            if (seq !in all.indices) return failUpload("Drone asked for an invalid item ($seq)")
            retries = 0
            _transfer.value = MissionTransfer.InProgress("Writing $what", seq + 1, total)
            lastSent = all[seq].toMavlink(seq, type)
            link.send(lastSent)
        }
        @Suppress("UNREACHABLE_CODE") false
    }

    // --- Clear -------------------------------------------------------------------

    suspend fun clear(type: MavMissionType = MavMissionType.MAV_MISSION_TYPE_MISSION): Boolean = mutex.withLock {
        if (!link.isLinkOpen) return failUpload("Not connected")
        drain()
        val what = noun(type)
        _transfer.value = MissionTransfer.InProgress("Clearing $what", 0, 0)
        val clear = MissionClearAll.builder()
            .targetSystem(TARGET_SYSTEM).targetComponent(TARGET_COMPONENT)
            .missionType(type)
            .build()
        val ack = exchange(clear) { (it as? MissionAck)?.takeIf { a -> typeOf(a.missionType()) == type } }
            ?: return failUpload("No reply from the drone")
        return if (ack.type().entry() == MavMissionResult.MAV_MISSION_ACCEPTED) {
            _transfer.value = MissionTransfer.Finished("Cleared the $what on the drone")
            true
        } else {
            failUpload("Drone refused to clear the $what")
        }
    }

    fun resetStatus() {
        if (_transfer.value !is MissionTransfer.InProgress) _transfer.value = MissionTransfer.Idle
    }

    // --- Helpers -----------------------------------------------------------------

    /** Sends [request] and waits for a matching reply, resending on timeout. */
    private suspend fun <T> exchange(request: Any, match: (Any) -> T?): T? {
        repeat(MAX_RETRIES + 1) {
            if (!link.send(request)) return null
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            while (true) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) break
                val msg = receive(remaining) ?: break
                match(msg)?.let { return it }
            }
        }
        return null
    }

    private suspend fun receive(timeoutMs: Long): Any? = withTimeoutOrNull(timeoutMs) { incoming.receive() }

    /** Drops stale replies from an earlier transfer. */
    private fun drain() {
        while (incoming.tryReceive().isSuccess) Unit
    }

    private fun ack(result: MavMissionResult, type: MavMissionType) = MissionAck.builder()
        .targetSystem(TARGET_SYSTEM).targetComponent(TARGET_COMPONENT)
        .type(result)
        .missionType(type)
        .build()

    /** Mission type of a message; MAVLink 1 messages have no field and mean MISSION. */
    private fun typeOf(value: EnumValue<MavMissionType>?): MavMissionType =
        value?.entry() ?: MavMissionType.MAV_MISSION_TYPE_MISSION

    private fun noun(type: MavMissionType) = when (type) {
        MavMissionType.MAV_MISSION_TYPE_RALLY -> "rally points"
        MavMissionType.MAV_MISSION_TYPE_FENCE -> "geofence"
        else -> "mission"
    }

    private fun fail(message: String): Downloaded? {
        logger.logTelemetry("Mission download failed: $message")
        _transfer.value = MissionTransfer.Failed(message)
        return null
    }

    private fun failUpload(message: String): Boolean {
        logger.logTelemetry("Mission transfer failed: $message")
        _transfer.value = MissionTransfer.Failed(message)
        return false
    }

    private fun PlanItem.toMavlink(seq: Int, type: MavMissionType): MissionItemInt = MissionItemInt.builder()
        .targetSystem(TARGET_SYSTEM).targetComponent(TARGET_COMPONENT)
        .seq(seq)
        .frame(EnumValue.create<MavFrame>(MavFrame::class.java, if (frame == PlanItem.FRAME_GLOBAL_RELATIVE_ALT) PlanItem.FRAME_GLOBAL_RELATIVE_ALT_INT else frame))
        .command(EnumValue.create<MavCmd>(MavCmd::class.java, commandId))
        .current(if (seq == 0 && type == MavMissionType.MAV_MISSION_TYPE_MISSION) 1 else 0)
        .autocontinue(1)
        .param1(param1).param2(param2).param3(param3).param4(param4)
        .x((latitude * 1e7).roundToInt())
        .y((longitude * 1e7).roundToInt())
        .z(altitude)
        .missionType(type)
        .build()

    private fun MissionItemInt.toPlanItem() = PlanItem(
        key = PlanItem.newKey(),
        commandId = command().value(),
        latitude = x() / 1e7,
        longitude = y() / 1e7,
        altitude = z(),
        param1 = param1(), param2 = param2(), param3 = param3(), param4 = param4(),
        frame = normalizeFrame(frame().value())
    )

    private fun MissionItem.toPlanItem() = PlanItem(
        key = PlanItem.newKey(),
        commandId = command().value(),
        latitude = x().toDouble(),
        longitude = y().toDouble(),
        altitude = z(),
        param1 = param1(), param2 = param2(), param3 = param3(), param4 = param4(),
        frame = normalizeFrame(frame().value())
    )

    /** Stores *_INT frames as their plain equivalents (the planner and .waypoints files use those). */
    private fun normalizeFrame(frame: Int): Int = when (frame) {
        5 -> PlanItem.FRAME_GLOBAL                 // GLOBAL_INT
        6 -> PlanItem.FRAME_GLOBAL_RELATIVE_ALT    // GLOBAL_RELATIVE_ALT_INT
        11 -> 10                                   // GLOBAL_TERRAIN_ALT_INT
        else -> frame
    }

    private companion object {
        const val TARGET_SYSTEM = 1
        const val TARGET_COMPONENT = 1
        const val TIMEOUT_MS = 2_500L
        const val MAX_RETRIES = 4
    }
}
