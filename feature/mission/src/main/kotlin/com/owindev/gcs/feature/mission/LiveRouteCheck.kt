package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.NotJudgedReason
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteLimits
import com.owindev.gcs.core.domain.route.RouteValidator
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.domain.time.atLeastRecheck
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import javax.inject.Inject
import kotlin.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan

/** Why the route cannot be judged on the home the editor draws, if any (REQ-055). */
enum class HomeNote {
    UNKNOWN,

    /** From a replay: not where a live vehicle's home is. */
    RECORDING,

    /** As last received before the link was lost. */
    LINK_LOST,

    /** No home for [RouteLimits.MAX_HOME_AGE]: it may have moved. */
    STALE,
}

/**
 * Judges the route in the editor as it changes (REQ-055), by [validator] and the active vehicle's home: again on each
 * home and when one turns old or the link is lost, with nothing new arriving. Only shown: the upload judges again.
 */
class LiveRouteCheck @Inject constructor(
    private val telemetry: TelemetryRepository,
    private val vehicles: VehicleRepository,
    private val uploads: RouteUploadRepository,
    private val validator: RouteValidator,
    private val linkLoss: LinkLossRule,
) {

    /** Each of [edited] with the active vehicle's home and what is wrong with the route or with that home. */
    internal fun of(edited: Flow<MissionUiState>): Flow<MissionUiState> =
        combine(edited, homes(), uploads.state) { state, source, upload -> Triple(state, source, upload) }
            .scan<_, Shown?>(null) { shown, (state, source, upload) -> judged(state, source, upload, shown?.last) }
            .filterNotNull()
            .map { it.state }

    private fun judged(edited: MissionUiState, source: HomeSource, upload: UploadState?, last: Judgement?): Shown {
        val home = source.home?.value
        val verdict = source.judge(edited.route)
        val note = noteOf(source, verdict)
        // ArduCopter sends home every 4 s while it receives a mission: the notice would come and go (#152).
        val kept = last?.takeIf {
            note == HomeNote.STALE &&
                upload is UploadState.Running &&
                upload.key.systemId == source.systemId &&
                it.isOf(source.systemId, home, edited.route)
        }
        val judgement = if (note == null) {
            val violations = (verdict as? RouteVerdict.Invalid)?.violations.orEmpty()
            Judgement(source.systemId, home, edited.route, violations)
        } else {
            kept
        }
        val state = edited.copy(
            home = home,
            homeNote = note.takeIf { judgement == null },
            violations = judgement?.violations.orEmpty(),
        )
        return Shown(state, last = judgement ?: last)
    }

    private fun HomeSource.judge(route: Route): RouteVerdict = if (systemId == null) {
        RouteVerdict.NotJudged(NotJudgedReason.NO_HOME)
    } else {
        validator.judge(route, systemId, mapOf(systemId to Telemetry(origin = origin, home = home)))
    }

    /** The link outranks the home's age: a home may still arrive once the HEARTBEATs stop. */
    private fun noteOf(source: HomeSource, verdict: RouteVerdict): HomeNote? = when {
        source.home == null || source.systemId == null -> HomeNote.UNKNOWN
        source.origin != DataOrigin.LIVE -> HomeNote.RECORDING
        source.vehicle == null || linkLoss.isLost(source.vehicle) -> HomeNote.LINK_LOST
        verdict is RouteVerdict.NotJudged -> HomeNote.STALE
        else -> null
    }

    /** The active vehicle's home, again when it turns old or its vehicle is lost. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun homes(): Flow<HomeSource> = combine(
        vehicles.activeSystemId,
        vehicles.vehicles,
        telemetry.activeTelemetry,
    ) { systemId, heard, known ->
        HomeSource(systemId, systemId?.let(heard::get), known?.origin ?: DataOrigin.LIVE, known?.home)
    }
        .distinctUntilChanged()
        .flatMapLatest { source ->
            flow {
                while (true) {
                    // Read before the judgement: what turns old in between is then judged again, never missed.
                    val wait = untilNextChange(source)
                    emit(source)
                    delay(wait?.atLeastRecheck() ?: awaitCancellation())
                }
            }
        }

    /** `null` once only something new can change what is shown; a replay's home is never judged. */
    private fun untilNextChange(source: HomeSource): Duration? = listOfNotNull(
        source.home?.let { RouteLimits.MAX_HOME_AGE - it.receivedAt.elapsedNow() },
        source.vehicle?.let { linkLoss.timeout - it.lastHeartbeat.elapsedNow() },
    )
        .filter { it > Duration.ZERO && source.origin == DataOrigin.LIVE }
        .minOrNull()

    private class Shown(val state: MissionUiState, val last: Judgement?)

    /** What [violations] were found on: without all of it the same, the route shown was never judged. */
    private class Judgement(
        private val systemId: SystemId?,
        private val home: Home?,
        private val route: Route,
        val violations: List<RouteViolation>,
    ) {
        fun isOf(systemId: SystemId?, home: Home?, route: Route) =
            this.systemId == systemId && this.home == home && this.route == route
    }

    private data class HomeSource(
        val systemId: SystemId?,
        val vehicle: Vehicle?,
        val origin: DataOrigin,
        val home: Timed<Home>?,
    )
}
