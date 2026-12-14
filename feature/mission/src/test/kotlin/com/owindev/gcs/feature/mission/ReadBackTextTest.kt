package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.ReadFailure
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.route.readback.VehicleItem
import com.owindev.gcs.core.domain.route.readback.VehicleMission
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import kotlin.time.TestTimeSource
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-058")
class ReadBackTextTest {

    private lateinit var comparator: MissionComparator

    @BeforeEach
    fun setUp() {
        comparator = MissionComparator()
    }

    @Test
    fun `GIVEN a mission not known WHEN shown THEN it says why and never that it matches`() {
        val reasons = listOf(
            UnknownReason.NotRead,
            UnknownReason.Reading,
            UnknownReason.Uploading,
            UnknownReason.Failed(ReadFailure.NoAnswer),
            UnknownReason.Failed(ReadFailure.Refused(MissionResult.DENIED)),
            UnknownReason.Failed(ReadFailure.Changed),
            UnknownReason.Failed(ReadFailure.NotSent(NotSentReason.LinkLost)),
        )

        val result = reasons.map { comparator.words(ROUTE, MissionRead.Unknown(it), KEY) }

        val failures = listOf(
            R.string.mission_read_no_answer,
            R.string.mission_result_denied,
            R.string.mission_read_changed,
            R.string.mission_not_sent_link_lost,
        )
        result shouldBeEqualTo listOf(
            Words(R.string.mission_read_not_read),
            Words(R.string.mission_read_reading),
            Words(R.string.mission_read_uploading),
        ) + failures.map { Words(R.string.mission_read_failed, listOf(Words(it))) }
    }

    @Test
    fun `GIVEN a mission read on another key or with none now WHEN shown THEN it has not been read`() {
        val keys = listOf(CommandKey(SystemId(1), connection = 2), null)

        val result = keys.map { comparator.words(ROUTE, read(ROUTE.items), it) }

        result shouldBeEqualTo List(2) { Words(R.string.mission_read_not_read) }
    }

    @Test
    fun `GIVEN a mission read WHEN it is the route or there is none THEN it says so`() {
        val held = listOf(ROUTE.items, emptyList())

        val result = held.map { comparator.words(ROUTE, read(it), KEY) }

        result shouldBeEqualTo listOf(Words(R.string.mission_read_matches), Words(R.string.mission_read_none))
    }

    @Test
    fun `GIVEN one difference WHEN shown THEN the item has the name the list gives it`() {
        val held = listOf(
            listOf(TAKE_OFF.copy(altitudeMetres = 11.0), WAYPOINT, WAYPOINT, RouteItem.ReturnToLaunch),
            listOf(TAKE_OFF, WAYPOINT.copy(latitude = 41.0), WAYPOINT, RouteItem.ReturnToLaunch),
            listOf(TAKE_OFF, WAYPOINT, WAYPOINT.copy(holdSeconds = 5.0), RouteItem.ReturnToLaunch),
            listOf(TAKE_OFF, WAYPOINT, WAYPOINT, RouteItem.Land),
            listOf(TAKE_OFF, WAYPOINT, WAYPOINT),
        )

        val result = held.map { comparator.words(ROUTE, read(it), KEY) }

        result shouldBeEqualTo listOf(
            Words(R.string.mission_difference_altitude, listOf(Words(R.string.mission_item_take_off))),
            Words(
                R.string.mission_difference_position,
                listOf(Words(R.string.mission_item_waypoint_number, listOf(1))),
            ),
            Words(R.string.mission_difference_hold, listOf(Words(R.string.mission_item_waypoint_number, listOf(2)))),
            Words(R.string.mission_difference_kind, listOf(Words(R.string.mission_end_rtl))),
            Words(R.string.mission_difference_count, listOf(3, 4)),
        ).map { Words(R.string.mission_read_differs, listOf(it)) }
    }

    @Test
    fun `GIVEN several differences WHEN shown THEN it names the first and how many more`() {
        val held = listOf(WAYPOINT, TAKE_OFF, WAYPOINT, RouteItem.Land)

        val result = comparator.words(ROUTE, read(held), KEY)

        val first = Words(R.string.mission_difference_kind, listOf(Words(R.string.mission_item_take_off)))
        result shouldBeEqualTo Words(R.string.mission_read_differs_more, listOf(first, 2))
    }

    private fun read(items: List<RouteItem>) = MissionRead.Read(
        key = KEY,
        mission = VehicleMission.Items(items.map { VehicleItem.Known(it) }),
        startedAt = TestTimeSource().markNow(),
    )

    private companion object {
        val KEY = CommandKey(SystemId(1), connection = 1)
        val TAKE_OFF = RouteItem.TakeOff(altitudeMetres = 10.0)
        val WAYPOINT = RouteItem.Waypoint(40.0, -3.0, altitudeMetres = 30.0, holdSeconds = 0.0)
        val ROUTE = Route(items = listOf(TAKE_OFF, WAYPOINT, WAYPOINT, RouteItem.ReturnToLaunch))
    }
}
