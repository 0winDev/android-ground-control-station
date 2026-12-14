package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteValidator
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.route.upload.UploadProgress
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import io.mockk.every
import io.mockk.mockk
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-055")
class LiveRouteCheckTest {

    private val scope = TestScope(UnconfinedTestDispatcher())
    private val clock = scope.testScheduler.timeSource
    private val telemetry: TelemetryRepository = mockk()
    private val vehicles: VehicleRepository = mockk()
    private val uploads: RouteUploadRepository = mockk()
    private val edited = MutableStateFlow(MissionUiState(route = INSIDE))
    private val known = MutableStateFlow<Telemetry?>(null)
    private val heard = MutableStateFlow(emptyMap<SystemId, Vehicle>())
    private val active = MutableStateFlow<SystemId?>(null)
    private val upload = MutableStateFlow<UploadState?>(null)
    private val shown = mutableListOf<MissionUiState>()

    private lateinit var check: LiveRouteCheck

    @BeforeEach
    fun setUp() {
        every { telemetry.activeTelemetry } returns known
        every { vehicles.vehicles } returns heard
        every { vehicles.activeSystemId } returns active
        every { uploads.state } returns upload
        check = LiveRouteCheck(telemetry, vehicles, uploads, RouteValidator(clock), LinkLossRule())
    }

    @Test
    fun `GIVEN a live home WHEN a waypoint is dragged outside and back THEN its violations come and go`() =
        scope.runTest {
            hear()
            observe()

            edited.value = MissionUiState(route = OUTSIDE)
            val outside = kinds()
            edited.value = MissionUiState(route = INSIDE)
            val result = outside to kinds()

            result shouldBeEqualTo (listOf("OutsideGeofence", "LegOutsideGeofence") to emptyList())
            shown.last().homeNote shouldBeEqualTo null
            shown.last().home shouldBeEqualTo HOME
        }

    @Test
    fun `GIVEN a valid route WHEN the vehicle's home moves away THEN it is not valid any more`() = scope.runTest {
        hear()
        observe()

        hear(home = FAR_HOME)
        val result = kinds()

        result shouldBeEqualTo listOf("OutsideGeofence", "LegOutsideGeofence")
        shown.last().home shouldBeEqualTo FAR_HOME
    }

    @Test
    fun `GIVEN no vehicle or one without home WHEN shown THEN the home is unknown`() = scope.runTest {
        observe()
        val without = shown.last().homeNote

        hear(home = null)
        val result = listOf(without, shown.last().homeNote)

        result shouldBeEqualTo listOf(HomeNote.UNKNOWN, HomeNote.UNKNOWN)
    }

    @Test
    fun `GIVEN a home from a recording WHEN shown THEN it is said and nothing is judged on it`() = scope.runTest {
        edited.value = MissionUiState(route = OUTSIDE)
        observe()

        hear(origin = DataOrigin.REPLAY)
        val result = shown.last()

        result.homeNote shouldBeEqualTo HomeNote.RECORDING
        result.home shouldBeEqualTo HOME
        result.violations shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN homes still arriving WHEN the HEARTBEATs stop for 3 s THEN the link is lost`() = scope.runTest {
        hear()
        observe()
        advanceTimeBy(2.seconds)
        known.value = telemetry()

        val notes = listOf(999.milliseconds, 1.milliseconds).map {
            advanceTimeBy(it)
            runCurrent()
            shown.last().homeNote
        }

        notes shouldBeEqualTo listOf(null, HomeNote.LINK_LOST)
    }

    @Test
    fun `GIVEN a fresh HEARTBEAT WHEN the watchdog says the link is lost THEN so does the screen`() = scope.runTest {
        hear()
        observe()

        heard.value = mapOf(VEHICLE to vehicle(link = VehicleLink.LOST))
        val result = shown.last()

        result.homeNote shouldBeEqualTo HomeNote.LINK_LOST
    }

    @Test
    fun `GIVEN a home WHEN its vehicle is not among those heard THEN the link is lost`() = scope.runTest {
        hear()
        observe()

        heard.value = emptyMap()
        val result = shown.last().homeNote

        result shouldBeEqualTo HomeNote.LINK_LOST
    }

    @Test
    fun `GIVEN a vehicle heard WHEN no home arrives for 3 s THEN it is said and the violations go`() = scope.runTest {
        edited.value = MissionUiState(route = OUTSIDE)
        hear()
        observe()

        val notes = staleHome()

        notes shouldBeEqualTo listOf(null, HomeNote.STALE)
        shown.last().violations shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN an upload running WHEN home turns old THEN the last judgement stays without a notice`() = scope.runTest {
        edited.value = MissionUiState(route = OUTSIDE)
        upload.value = running(VEHICLE)
        hear()
        observe()

        val notes = staleHome()

        notes shouldBeEqualTo listOf(null, null)
        kinds() shouldBeEqualTo listOf("OutsideGeofence", "LegOutsideGeofence")
    }

    @Test
    fun `GIVEN an old home while uploading WHEN the route changes and is put back THEN only the judged one is clean`() =
        scope.runTest {
            edited.value = MissionUiState(route = OUTSIDE)
            upload.value = running(VEHICLE)
            hear()
            observe()
            staleHome()

            edited.value = MissionUiState(route = INSIDE)
            val notJudged = shown.last().homeNote to kinds()
            edited.value = MissionUiState(route = OUTSIDE)
            val result = listOf(notJudged, shown.last().homeNote to kinds())

            result shouldBeEqualTo listOf(
                HomeNote.STALE to emptyList(),
                null to listOf("OutsideGeofence", "LegOutsideGeofence"),
            )
        }

    @Test
    fun `GIVEN an upload running WHEN the link comes back before a home THEN the judgement is back`() = scope.runTest {
        edited.value = MissionUiState(route = OUTSIDE)
        upload.value = running(VEHICLE)
        hear()
        observe()
        staleHome()

        heard.value = mapOf(VEHICLE to vehicle(link = VehicleLink.LOST))
        val lost = shown.last().homeNote to kinds()
        heard.value = mapOf(VEHICLE to vehicle())
        val result = listOf(lost, shown.last().homeNote to kinds())

        result shouldBeEqualTo listOf(
            HomeNote.LINK_LOST to emptyList(),
            null to listOf("OutsideGeofence", "LegOutsideGeofence"),
        )
    }

    @Test
    fun `GIVEN an upload running WHEN the editor opens on an old home THEN it says the route is not judged`() =
        scope.runTest {
            upload.value = running(VEHICLE)
            hear()
            staleHome(observed = false)

            observe()
            val result = shown.last().homeNote

            result shouldBeEqualTo HomeNote.STALE
        }

    @Test
    fun `GIVEN an upload running WHEN an old home is not the one judged THEN it says the route is not judged`() =
        scope.runTest {
            upload.value = running(VEHICLE)
            hear()
            observe()
            val old = telemetry(home = FAR_HOME)
            staleHome()

            known.value = old
            val result = shown.last().homeNote

            result shouldBeEqualTo HomeNote.STALE
        }

    @Test
    fun `GIVEN an upload to another vehicle at the same home WHEN it becomes active THEN it is not judged`() =
        scope.runTest {
            hear()
            observe()
            upload.value = running(OTHER)
            staleHome()

            heard.value = mapOf(OTHER to vehicle())
            active.value = OTHER
            val result = shown.last().homeNote

            result shouldBeEqualTo HomeNote.STALE
        }

    @Test
    fun `GIVEN an old home while uploading WHEN the upload ends THEN the notice is back`() = scope.runTest {
        upload.value = running(VEHICLE)
        hear()
        observe()
        staleHome()

        upload.value = UploadState.Ended(CommandKey(VEHICLE, connection = 1), INSIDE, UploadResult.Accepted)
        val result = shown.last()

        result.homeNote shouldBeEqualTo HomeNote.STALE
    }

    @Test
    fun `GIVEN an upload to another vehicle WHEN home turns old THEN it is said`() = scope.runTest {
        upload.value = running(OTHER)
        hear()
        observe()

        val result = staleHome()

        result shouldBeEqualTo listOf(null, HomeNote.STALE)
    }

    @Test
    fun `GIVEN an upload running WHEN the link is lost THEN it is said`() = scope.runTest {
        upload.value = running(VEHICLE)
        hear()
        observe()

        heard.value = mapOf(VEHICLE to vehicle(link = VehicleLink.LOST))
        val result = shown.last()

        result.homeNote shouldBeEqualTo HomeNote.LINK_LOST
    }

    private fun observe() {
        scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) {
            check.of(edited).collect { shown += it }
        }
    }

    private fun hear(home: Home? = HOME, origin: DataOrigin = DataOrigin.LIVE) {
        heard.value = mapOf(VEHICLE to vehicle(origin = origin))
        active.value = VEHICLE
        known.value = telemetry(home, origin)
    }

    /** The notes 1 ms before the home is 3 s old and then, with the vehicle still heard. */
    private fun staleHome(observed: Boolean = true): List<HomeNote?> {
        scope.advanceTimeBy(2.seconds)
        heard.value = mapOf(VEHICLE to vehicle())
        return listOf(999.milliseconds, 1.milliseconds).map {
            scope.advanceTimeBy(it)
            scope.runCurrent()
            if (observed) shown.last().homeNote else null
        }
    }

    private fun kinds() = shown.last().violations.map { it::class.simpleName }

    private fun telemetry(home: Home? = HOME, origin: DataOrigin = DataOrigin.LIVE) =
        Telemetry(origin = origin, home = home?.let { Timed(it, clock.markNow()) })

    private fun vehicle(link: VehicleLink = VehicleLink.CONNECTED, origin: DataOrigin = DataOrigin.LIVE) =
        Vehicle(state = mockk(), link = link, lastHeartbeat = clock.markNow(), origin = origin)

    private fun running(systemId: SystemId) =
        UploadState.Running(CommandKey(systemId, connection = 1), INSIDE, UploadProgress.Starting)

    private companion object {
        val VEHICLE = SystemId(1)
        val OTHER = SystemId(2)
        val HOME = Home(latitude = -35.3632621, longitude = 149.1652374, altitudeMsl = 584.0)
        val FAR_HOME = HOME.copy(latitude = -35.0)

        /** 400 m from home, then about 1.6 km. */
        val INSIDE = routeTo(longitude = 149.1690489)
        val OUTSIDE = routeTo(longitude = 149.1830)

        fun routeTo(longitude: Double) = Route(
            items = listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(-35.3614594, longitude, altitudeMetres = 30.0, holdSeconds = 0.0),
                RouteItem.ReturnToLaunch,
            ),
        )
    }
}
