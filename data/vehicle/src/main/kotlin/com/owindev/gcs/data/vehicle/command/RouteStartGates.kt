package com.owindev.gcs.data.vehicle.command

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.preflight.PreflightAcknowledgements
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteValidator
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionComparison
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.telemetry.GroundPositionRule
import com.owindev.gcs.core.domain.telemetry.LandedRule
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What a route's start needs right before `MAV_CMD_MISSION_START` leaves, read under the sender's lock in ADR 0010's
 * order (REQ-060): each gate reads its source now, never a value a screen observed, and the first that fails names it.
 */
// One collaborator per gate; grouping them would only rename them.
@Suppress("LongParameterList")
internal class RouteStartGates @Inject constructor(
    private val keys: CommandKeys,
    private val vehicles: VehicleRepository,
    private val telemetry: TelemetryStore,
    private val landedRule: LandedRule,
    private val groundRule: GroundPositionRule,
    private val preflight: PreflightVeto,
    private val reads: MissionReadRepository,
    private val comparator: MissionComparator,
    private val validator: RouteValidator,
) {

    /** The routes of a start confirmed on [key] for [route], with the pre-flight [acknowledged] it carries. */
    fun routesFor(key: CommandKey, route: Route, acknowledged: PreflightAcknowledgements): CommandRoutes =
        StartRoutes(key, route, acknowledged, MAX_READ_AGE, waitsForRead = false)

    /**
     * The first gate closed now, the read's age and one still running or failed left out: a start waits for it, or
     * reads the mission again, before it meets them.
     */
    fun refusalNow(key: CommandKey, route: Route, acknowledged: PreflightAcknowledgements): NotSentReason? {
        val routes = StartRoutes(key, route, acknowledged, maxReadAge = Duration.INFINITE, waitsForRead = true)
        return (routes.routeTo(key.systemId) as? CommandRoute.Closed)?.reason
    }

    // A class, not a fun-interface lambda: lint's ExperimentalDetector crashes on one (#99).
    private inner class StartRoutes(
        private val key: CommandKey,
        private val route: Route,
        private val acknowledged: PreflightAcknowledgements,
        private val maxReadAge: Duration,
        private val waitsForRead: Boolean,
    ) : CommandRoutes {

        override fun routeTo(systemId: SystemId): CommandRoute {
            val open = keys.keyedBy(key).routeTo(systemId)
            if (open !is CommandRoute.Open) return open
            val known = telemetry.telemetry.value
            val refusal = armedRefusal(systemId)
                ?: groundRefusal(known[systemId])
                ?: preflight.refusalToArm(systemId, acknowledged)
                ?: missionRefusal()
                ?: validityRefusal(systemId, known)
                ?: firstItemRefusal(known[systemId])
            return refusal?.let(CommandRoute::Closed) ?: open
        }

        /** ArduCopter answers a disarmed start ACCEPTED and clears `auto_armed` at once (`update_auto_armed`). */
        private fun armedRefusal(systemId: SystemId): NotSentReason? {
            val vehicle = vehicles.vehicles.value[systemId]
            val fresh = vehicle?.origin == DataOrigin.LIVE && vehicle.lastHeartbeat.elapsedNow() < MAX_HEARTBEAT_AGE
            return when {
                vehicle == null || !fresh -> NotSentReason.VehicleStateStale
                !vehicle.state.armed -> NotSentReason.NotArmed
                else -> null
            }
        }

        /** The take off's rule (ADR 0008): a route never starts in flight in v0.5. */
        private fun groundRefusal(telemetry: Telemetry?): NotSentReason? {
            val onGround = landedRule.isOnGround(telemetry) && groundRule.isNearGround(telemetry)
            return if (onGround) null else NotSentReason.NotLanded
        }

        /** Only a read on the current key, started at most [maxReadAge] ago, that matches: `Read` never expires. */
        private fun missionRefusal(): NotSentReason? {
            val currentKey = keys.currentKey
            val read = reads.read.value
            return when {
                waitsForRead && read.isAskedFor() -> null

                read !is MissionRead.Read || read.key != currentKey -> NotSentReason.MissionReadMissing

                !(read.startedAt.elapsedNow() <= maxReadAge) -> NotSentReason.MissionReadTooOld

                else -> when (val comparison = comparator.compare(route, read, currentKey)) {
                    MissionComparison.Matches -> null
                    is MissionComparison.Differs -> NotSentReason.MissionDiffers(comparison.differences)
                    MissionComparison.Unknown -> NotSentReason.MissionReadMissing
                }
            }
        }

        private fun MissionRead.isAskedFor(): Boolean =
            this is MissionRead.Unknown && (reason == UnknownReason.Reading || reason is UnknownReason.Failed)

        /** ArduCopter sets home where it arms, so the judgement made on the ground no longer counts (REQ-055). */
        private fun validityRefusal(systemId: SystemId, known: Map<SystemId, Telemetry>): NotSentReason? =
            when (val verdict = validator.judge(route, systemId, known)) {
                is RouteVerdict.Valid -> null
                is RouteVerdict.Invalid, is RouteVerdict.NotJudged -> NotSentReason.RouteNotValidNow(verdict)
            }

        /** With `MIS_RESTART` 0 ArduCopter resumes at its current item, which another GCS may have set. */
        private fun firstItemRefusal(telemetry: Telemetry?): NotSentReason? {
            val current = telemetry?.missionCurrent
            // Replayed telemetry never gets here: the HEARTBEAT gate and the route's judgement (NOT_LIVE) close first.
            val fresh = current != null && current.receivedAt.elapsedNow() < MAX_CURRENT_ITEM_AGE
            return when {
                current == null || !fresh -> NotSentReason.MissionCurrentStale
                current.value.seq !in FIRST_ITEMS -> NotSentReason.NotAtFirstItem(current.value.seq)
                else -> null
            }
        }
    }

    companion object {
        /** 1.5 HEARTBEAT periods (1 Hz): one lost HEARTBEAT closes the gate, as for an upload (ADR 0010). */
        val MAX_HEARTBEAT_AGE: Duration = 1.5.seconds

        /** About twice the 160-item read measured in SITL, 4.86 to 5.10 s (#153, ADR 0010). */
        val MAX_READ_AGE: Duration = 10.seconds

        /** Three periods of the 2 Hz MISSION_CURRENT is requested at: one lost message never closes the gate. */
        val MAX_CURRENT_ITEM_AGE: Duration = 1.5.seconds

        /**
         * 0 is no current item and 1 the route's take off, home being 0 (`AP_Mission`): either starts at item 1. SITL
         * names 0 after a disarm's reset, and 1 when AUTO on the ground ended in a disarm (ADR 0010).
         */
        val FIRST_ITEMS: IntRange = 0..1
    }
}
