package com.owindev.gcs.core.domain.route

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionDifference
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.ReadFailure
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.route.readback.VehicleItem
import com.owindev.gcs.core.domain.route.readback.VehicleMission
import com.owindev.gcs.core.domain.telemetry.MissionCurrentItem
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.domain.vehicle.FlightMode
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleState
import com.owindev.gcs.core.domain.vehicle.VehicleType
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-058")
@Tag("REQ-060")
class FlightRouteJudgeTest {

    private val clock = TestTimeSource()

    private lateinit var judge: FlightRouteJudge

    @BeforeEach
    fun setUp() {
        judge = FlightRouteJudge(MissionComparator(), RouteProgressRule(), LinkLossRule())
    }

    @Test
    fun `GIVEN a mission read equal to the route and flown WHEN judging THEN matches with the progress`() {
        val read = readOf(ROUTE)
        val telemetry = missionCurrent(seq = 2, total = ROUTE.items.size)

        val result = judge.judge(ROUTE, vehicle(), telemetry, read, KEY)

        result shouldBeEqualTo FlightRouteStatus.Matches(
            RouteProgress(current = 2, completed = 1, total = RouteTotal.Known(ROUTE.items.size)),
        )
    }

    @Test
    fun `GIVEN a mission read equal to the route and not flown WHEN judging THEN matches without progress`() {
        val read = readOf(ROUTE)

        val result = judge.judge(ROUTE, vehicle(), Telemetry(origin = DataOrigin.LIVE), read, KEY)

        result shouldBeEqualTo FlightRouteStatus.Matches(progress = null)
    }

    @Test
    fun `GIVEN a mission read with another item count WHEN judging THEN differs and says how`() {
        val read = readOf(Route(ROUTE.items.dropLast(1)))

        val result = judge.judge(ROUTE, vehicle(), null, read, KEY)

        result shouldBeEqualTo FlightRouteStatus.Differs(
            listOf(MissionDifference.ItemCount(route = ROUTE.items.size, vehicle = ROUTE.items.size - 1)),
        )
    }

    @Test
    fun `GIVEN no mission read WHEN judging THEN not read, not failed`() {
        val read = MissionRead.Unknown(UnknownReason.Reading)

        val result = judge.judge(ROUTE, vehicle(), null, read, KEY)

        result shouldBeEqualTo FlightRouteStatus.NotRead(failed = false)
    }

    @Test
    fun `GIVEN a read that failed WHEN judging THEN not read and failed`() {
        val read = MissionRead.Unknown(UnknownReason.Failed(ReadFailure.NoAnswer))

        val result = judge.judge(ROUTE, vehicle(), null, read, KEY)

        result shouldBeEqualTo FlightRouteStatus.NotRead(failed = true)
    }

    @Test
    fun `GIVEN a mission read on another key WHEN judging THEN not read`() {
        val read = readOf(ROUTE)

        val result = judge.judge(ROUTE, vehicle(), null, read, CommandKey(SystemId(1), connection = 4))

        result shouldBeEqualTo FlightRouteStatus.NotRead(failed = false)
    }

    @Test
    fun `GIVEN a progress older than the read WHEN judging THEN matches without it`() {
        val telemetry = missionCurrent(seq = 2, total = ROUTE.items.size)
        clock += 1.seconds
        val read = readOf(ROUTE)

        val result = judge.judge(ROUTE, vehicle(), telemetry, read, KEY)

        result shouldBeEqualTo FlightRouteStatus.Matches(progress = null)
    }

    @Test
    fun `GIVEN a vehicle counting other items than the route WHEN judging THEN matches without progress`() {
        val read = readOf(ROUTE)
        val telemetry = missionCurrent(seq = 2, total = ROUTE.items.size + 1)

        val result = judge.judge(ROUTE, vehicle(), telemetry, read, KEY)

        result shouldBeEqualTo FlightRouteStatus.Matches(progress = null)
    }

    @Test
    fun `GIVEN a vehicle whose link is lost WHEN judging THEN nothing is judged`() {
        val read = readOf(ROUTE)
        val telemetry = missionCurrent(seq = 2, total = ROUTE.items.size)
        val heard = vehicle()
        clock += LinkLossRule().timeout

        val result = judge.judge(ROUTE, heard, telemetry, read, KEY)

        result shouldBeEqualTo FlightRouteStatus.Unjudged
    }

    @Test
    fun `GIVEN no route WHEN judging a live vehicle THEN nothing is judged`() {
        val read = readOf(ROUTE)

        val result = judge.judge(route = null, vehicle = vehicle(), telemetry = null, read = read, key = KEY)

        result shouldBeEqualTo FlightRouteStatus.Unjudged
    }

    @Test
    fun `GIVEN a replay WHEN judging THEN gives its own progress, never compared with the route`() {
        val replayed = vehicle(DataOrigin.REPLAY)
        val telemetry = missionCurrent(seq = 3, total = 9, origin = DataOrigin.REPLAY)
        val read = MissionRead.Unknown(UnknownReason.NotRead)

        val result = judge.judge(route = null, vehicle = replayed, telemetry = telemetry, read = read, key = null)

        result shouldBeEqualTo FlightRouteStatus.Replayed(
            RouteProgress(current = 3, completed = 2, total = RouteTotal.Known(9)),
        )
    }

    @Test
    fun `GIVEN a live vehicle and a replay's telemetry WHEN judging THEN gives no progress`() {
        val read = readOf(ROUTE)
        val telemetry = missionCurrent(seq = 2, total = ROUTE.items.size, origin = DataOrigin.REPLAY)

        val result = judge.judge(ROUTE, vehicle(), telemetry, read, KEY)

        result shouldBeEqualTo FlightRouteStatus.Matches(progress = null)
    }

    private fun readOf(route: Route) = MissionRead.Read(
        key = KEY,
        mission = VehicleMission.Items(route.items.map(VehicleItem::Known)),
        startedAt = clock.markNow(),
    )

    private fun vehicle(origin: DataOrigin = DataOrigin.LIVE) = Vehicle(
        VehicleState(SystemId(1), VehicleType.COPTER, FlightMode.Named("Auto"), armed = true),
        VehicleLink.CONNECTED,
        clock.markNow(),
        origin,
    )

    private fun missionCurrent(seq: Int, total: Int, origin: DataOrigin = DataOrigin.LIVE) = Telemetry(
        origin = origin,
        missionCurrent = Timed(MissionCurrentItem(seq, total, active = true), clock.markNow()),
    )
}

private val KEY = CommandKey(SystemId(1), connection = 3)

private val ROUTE = Route(
    listOf(
        RouteItem.TakeOff(altitudeMetres = 20.0),
        RouteItem.Waypoint(latitude = -35.3632, longitude = 149.1652, altitudeMetres = 20.0, holdSeconds = 0.0),
        RouteItem.ReturnToLaunch,
    ),
)
