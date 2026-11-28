package com.owindev.gcs.core.mavlink

/**
 * The messages the codec supports: CRC_EXTRA (to validate received frames and checksum sent ones) and full
 * payload length, extension fields included (to zero-fill truncated payloads).
 *
 * Source: the official definitions, `message_definitions/v1.0/minimal.xml` (HEARTBEAT), `standard.xml`
 * (GLOBAL_POSITION_INT) and `common.xml` (the others), which includes both, in
 * https://github.com/mavlink/mavlink, as bundled with pymavlink 2.4.50 and cross-checked against
 * `mavlink/mavlink` master (#8); COMMAND_LONG and COMMAND_ACK (#35), ATTITUDE, GLOBAL_POSITION_INT and
 * VFR_HUD (#37), SYS_STATUS and GPS_RAW_INT (#38), HOME_POSITION (#66), STATUSTEXT (#96), PARAM_REQUEST_READ and
 * PARAM_VALUE (#97), EXTENDED_SYS_STATE (#112) computed with pymavlink's `mavparse` from both. The mission transfer
 * messages (#148) from `common.xml` on master too, whose MISSION_COUNT and MISSION_ACK carry the extension `opaque_id`
 * that pymavlink 2.4.50's bundled copy lacks (same CRC_EXTRA: extensions are not in it). MISSION_CURRENT and
 * MISSION_ITEM_REACHED (#149) from master too, whose MISSION_CURRENT carries `mission_id`, `fence_id` and
 * `rally_points_id`, also missing from 2.4.50's copy. MISSION_CLEAR_ALL (#165) is identical in 2.4.50 and master.
 * SERVO_OUTPUT_RAW and POWER_STATUS are only validated and restored so far. COMMAND_LONG, PARAM_REQUEST_READ,
 * MISSION_REQUEST_LIST and MISSION_CLEAR_ALL are only sent by the codec, so a received one stays undecoded.
 */
object MavlinkMessages : CrcExtraLookup {

    private const val HEARTBEAT_ID = 0
    private const val SYS_STATUS_ID = 1
    private const val PARAM_REQUEST_READ_ID = 20
    private const val PARAM_VALUE_ID = 22
    private const val GPS_RAW_INT_ID = 24
    private const val ATTITUDE_ID = 30
    private const val GLOBAL_POSITION_INT_ID = 33
    private const val SERVO_OUTPUT_RAW_ID = 36
    private const val VFR_HUD_ID = 74
    private const val POWER_STATUS_ID = 125
    private const val COMMAND_LONG_ID = 76
    private const val COMMAND_ACK_ID = 77
    private const val HOME_POSITION_ID = 242
    private const val EXTENDED_SYS_STATE_ID = 245
    private const val STATUSTEXT_ID = 253
    private const val MISSION_REQUEST_ID = 40
    private const val MISSION_CURRENT_ID = 42
    private const val MISSION_REQUEST_LIST_ID = 43
    private const val MISSION_COUNT_ID = 44
    private const val MISSION_CLEAR_ALL_ID = 45
    private const val MISSION_ITEM_REACHED_ID = 46
    private const val MISSION_ACK_ID = 47
    private const val MISSION_REQUEST_INT_ID = 51
    private const val MISSION_ITEM_INT_ID = 73

    private val heartbeat = Definition(crcExtra = 50, fullLength = 9)
    private val paramRequestRead = Definition(crcExtra = 214, fullLength = 20)
    private val paramValue = Definition(crcExtra = 220, fullLength = 25)

    // 31 bytes without its extensions (onboard_control_sensors_present/enabled/health_extended).
    private val sysStatus = Definition(crcExtra = 124, fullLength = 43)

    // 30 bytes without its extensions (alt_ellipsoid, h_acc, v_acc, vel_acc, hdg_acc, yaw).
    private val gpsRawInt = Definition(crcExtra = 24, fullLength = 52)

    private val attitude = Definition(crcExtra = 39, fullLength = 28)
    private val globalPositionInt = Definition(crcExtra = 104, fullLength = 28)
    private val servoOutputRaw = Definition(crcExtra = 222, fullLength = 37)
    private val vfrHud = Definition(crcExtra = 20, fullLength = 20)
    private val powerStatus = Definition(crcExtra = 203, fullLength = 6)
    private val commandLong = Definition(crcExtra = 152, fullLength = 33)

    // 3 bytes without its extensions (progress, result_param2, target_system, target_component).
    private val commandAck = Definition(crcExtra = 143, fullLength = 10)

    // 52 bytes without its extension (time_usec).
    private val homePosition = Definition(crcExtra = 104, fullLength = 60)
    private val extendedSysState = Definition(crcExtra = 130, fullLength = 2)

    // 51 bytes without its extensions (id, chunk_seq).
    private val statusText = Definition(crcExtra = 83, fullLength = 54)

    // Without their extensions: MISSION_REQUEST and MISSION_REQUEST_INT 4 bytes (mission_type), MISSION_REQUEST_LIST
    // and MISSION_CLEAR_ALL 2 (mission_type), MISSION_COUNT 4 and MISSION_ACK 3 (mission_type, opaque_id),
    // MISSION_ITEM_INT 37 (mission_type).
    private val missionRequest = Definition(crcExtra = 230, fullLength = 5)
    private val missionRequestList = Definition(crcExtra = 132, fullLength = 3)
    private val missionCount = Definition(crcExtra = 221, fullLength = 9)
    private val missionClearAll = Definition(crcExtra = 232, fullLength = 3)
    private val missionAck = Definition(crcExtra = 153, fullLength = 8)
    private val missionRequestInt = Definition(crcExtra = 196, fullLength = 5)
    private val missionItemInt = Definition(crcExtra = 38, fullLength = 38)

    // 2 bytes without its extensions (total, mission_state, mission_mode, mission_id, fence_id, rally_points_id).
    private val missionCurrent = Definition(crcExtra = 28, fullLength = 18)
    private val missionItemReached = Definition(crcExtra = 11, fullLength = 2)

    override fun crcExtraFor(msgId: Int): Int? = definitionOf(msgId)?.crcExtra

    /** Full payload length of [msgId] in bytes, extension fields included, or `null` if not supported. */
    fun fullLengthOf(msgId: Int): Int? = definitionOf(msgId)?.fullLength

    // A `when` over constants, not a map: the parser calls this for every frame and it must not box. One flat branch
    // per message, so its complexity grows with the table, not with any logic.
    @Suppress("CyclomaticComplexMethod")
    private fun definitionOf(msgId: Int): Definition? = when (msgId) {
        HEARTBEAT_ID -> heartbeat
        SYS_STATUS_ID -> sysStatus
        PARAM_REQUEST_READ_ID -> paramRequestRead
        PARAM_VALUE_ID -> paramValue
        GPS_RAW_INT_ID -> gpsRawInt
        ATTITUDE_ID -> attitude
        GLOBAL_POSITION_INT_ID -> globalPositionInt
        SERVO_OUTPUT_RAW_ID -> servoOutputRaw
        VFR_HUD_ID -> vfrHud
        POWER_STATUS_ID -> powerStatus
        COMMAND_LONG_ID -> commandLong
        COMMAND_ACK_ID -> commandAck
        HOME_POSITION_ID -> homePosition
        EXTENDED_SYS_STATE_ID -> extendedSysState
        STATUSTEXT_ID -> statusText
        MISSION_REQUEST_ID -> missionRequest
        MISSION_REQUEST_LIST_ID -> missionRequestList
        MISSION_COUNT_ID -> missionCount
        MISSION_CLEAR_ALL_ID -> missionClearAll
        MISSION_ACK_ID -> missionAck
        MISSION_REQUEST_INT_ID -> missionRequestInt
        MISSION_ITEM_INT_ID -> missionItemInt
        MISSION_CURRENT_ID -> missionCurrent
        MISSION_ITEM_REACHED_ID -> missionItemReached
        else -> null
    }

    private class Definition(val crcExtra: Int, val fullLength: Int)
}
