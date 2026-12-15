package com.owindev.gcs.core.domain.vehicle.command

import com.owindev.gcs.core.domain.preflight.PreflightAcknowledgements
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.vehicle.SystemId
import kotlinx.coroutines.flow.StateFlow

/**
 * Sends commands to the active vehicle one at a time, each ending in exactly one [CommandResult] (REQ-042, REQ-043).
 * Each goes to its key's vehicle only while that key is still [commandKey], checked under the sender's lock before every
 * attempt (REQ-050). Cancelling the caller stops only its wait for the result, never the command or its retries.
 */
interface CommandRepository {

    /** The key a command confirmed now would carry, `null` while no live vehicle is active. */
    val commandKey: StateFlow<CommandKey?>

    /** The command waiting for its answer, `null` when none is. */
    val pending: StateFlow<PendingCommand?>

    /**
     * Sent once, never re-sent, and only while no pre-flight item is red and every amber one is in [acknowledged]
     * (REQ-048), checked again right before it leaves. Once accepted, the vehicle's mission is read for [startRoute].
     */
    suspend fun arm(key: CommandKey, acknowledged: PreflightAcknowledgements): CommandResult

    /** Supersedes a pending RTL or land. */
    suspend fun returnToLaunch(key: CommandKey): CommandResult

    /** Supersedes a pending RTL or land. */
    suspend fun land(key: CommandKey): CommandResult

    /**
     * Puts the vehicle in GUIDED first when it is not, then takes off to [altitudeMetres] above home (REQ-044), only
     * while armed and no pre-flight item is red (REQ-048); neither step is re-sent, and RTL or land supersedes it at
     * any step. RTL and land are never refused by the pre-flight check.
     */
    suspend fun takeOff(key: CommandKey, altitudeMetres: Float): CommandResult

    /**
     * Starts the vehicle's mission with `MAV_CMD_MISSION_START`, sent once and never re-sent (REQ-060, ADR 0008), only
     * while the vehicle is armed on the ground, the pre-flight verdict with [acknowledged] is Clear, a read of its
     * mission started at most 10 s before on [key] matches [route], [route] is valid against its fresh home and it
     * would start at item 1: all checked under the sender's lock right before it leaves. It first waits for a read
     * running, or reads again when the last one is older; RTL or land meanwhile supersede it. It is accepted only once
     * a HEARTBEAT after the vehicle's answer shows it armed. After no answer, [onLateAnswer] gets the late one, if any.
     */
    suspend fun startRoute(
        key: CommandKey,
        route: Route,
        acknowledged: PreflightAcknowledgements,
        onLateAnswer: (CommandResult) -> Unit = {},
    ): CommandResult

    /**
     * Why [startRoute] would send nothing now, by the checks it passes itself, `null` if it would send. Only the age of
     * the mission's read, or one still running or failed, is left out, since [startRoute] waits for it or reads again.
     * It decides what to offer, never what to send.
     */
    fun startRefusalNow(key: CommandKey, route: Route, acknowledged: PreflightAcknowledgements): NotSentReason?
}

enum class VehicleCommand {
    ARM,
    RETURN_TO_LAUNCH,
    LAND,
    TAKE_OFF,
    START_ROUTE,
}

data class PendingCommand(val systemId: SystemId, val command: VehicleCommand, val state: PendingState)

sealed interface PendingState {

    /** Not sent yet: what it is sent on is still being read from the vehicle, as a route's mission before its start. */
    data object Preparing : PendingState

    /** Sent for the [attempt]th time (from 1), with no answer yet. */
    data class Waiting(val attempt: Int) : PendingState

    /** The vehicle said it started; [percent] is its progress, `null` when it gave none. */
    data class InProgress(val percent: Int?) : PendingState
}
