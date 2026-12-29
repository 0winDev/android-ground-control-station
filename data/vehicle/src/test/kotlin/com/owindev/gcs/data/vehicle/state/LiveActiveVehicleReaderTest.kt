package com.owindev.gcs.data.vehicle.state

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.vehicle.ActiveVehicleReading
import com.owindev.gcs.core.domain.vehicle.FlightMode
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.VehicleState
import com.owindev.gcs.core.domain.vehicle.VehicleType
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandRouteRepository
import com.owindev.gcs.core.domain.vehicle.command.RouteAddress
import com.owindev.gcs.core.domain.vehicle.command.VehicleRoute
import com.owindev.gcs.data.vehicle.link.FIRST_SESSION
import com.owindev.gcs.data.vehicle.link.REPLAY_SESSION
import com.owindev.gcs.data.vehicle.link.sessionOn
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import io.mockk.every
import io.mockk.mockk
import kotlin.time.TestTimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-070")
class LiveActiveVehicleReaderTest {

    private val session = MutableStateFlow(FIRST_SESSION)
    private val vehicles = MutableStateFlow(mapOf(ACTIVE to vehicle(ACTIVE), OTHER to vehicle(OTHER)))
    private val activeSystemId = MutableStateFlow<SystemId?>(ACTIVE)
    private val telemetry = MutableStateFlow(mapOf(ACTIVE to TELEMETRY, OTHER to Telemetry(DataOrigin.LIVE)))
    private val vehicleRepository: VehicleRepository = mockk()
    private val store: TelemetryStore = mockk()
    private val route = MutableStateFlow<VehicleRoute?>(ROUTE)
    private val routes: CommandRouteRepository = mockk()

    private lateinit var reader: LiveActiveVehicleReader

    @BeforeEach
    fun setUp() {
        every { vehicleRepository.vehicles } returns vehicles
        every { vehicleRepository.activeSystemId } returns activeSystemId
        every { store.telemetry } returns telemetry
        every { store.session } returns FIRST_SESSION
        every { routes.route } returns route
        reader = LiveActiveVehicleReader(sessionOn(session), vehicleRepository, store, routes)
    }

    @Test
    fun `GIVEN two live vehicles WHEN reading THEN is the active one, and nothing was subscribed to`() {
        val result = reader.read()

        result shouldBeEqualTo ActiveVehicleReading(vehicle(ACTIVE), TELEMETRY, ROUTE)
        vehicles.subscriptionCount.value shouldBeEqualTo 0
        route.subscriptionCount.value shouldBeEqualTo 0
    }

    @Test
    fun `GIVEN no active vehicle WHEN reading THEN there is none`() {
        activeSystemId.value = null

        val result = reader.read()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN an active vehicle without telemetry WHEN reading THEN there is none`() {
        telemetry.value -= ACTIVE

        val result = reader.read()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN an active vehicle whose route is not known WHEN reading THEN there is none`() {
        route.value = null

        val result = reader.read()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN the route of another vehicle WHEN reading THEN there is none`() {
        route.value = ROUTE.copy(key = CommandKey(OTHER, connection = 1))

        val result = reader.read()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a replay the store has moved to WHEN reading THEN there is none`() {
        session.value = REPLAY_SESSION
        every { store.session } returns REPLAY_SESSION

        val result = reader.read()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a new live session the store has not moved to WHEN reading THEN there is none`() {
        session.value = NEXT_LIVE_SESSION

        val result = reader.read()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a session that changes while the vehicle is read WHEN reading THEN there is none`() {
        every { vehicleRepository.vehicles } answers {
            session.value = REPLAY_SESSION
            vehicles
        }

        val result = reader.read()

        result.shouldBeNull()
    }

    private companion object {
        val ACTIVE = SystemId(1)
        val OTHER = SystemId(2)
        val NEXT_LIVE_SESSION = FIRST_SESSION.copy(epoch = 1)
        val NOW = TestTimeSource().markNow()
        val TELEMETRY = Telemetry(origin = DataOrigin.LIVE, home = null)
        val ROUTE = VehicleRoute(
            key = CommandKey(ACTIVE, connection = 1),
            pinned = RouteAddress("192.168.1.30", 14550),
            heard = emptyMap(),
        )

        fun vehicle(systemId: SystemId) = Vehicle(
            state = VehicleState(systemId, VehicleType.COPTER, FlightMode.Named("GUIDED"), armed = true),
            link = VehicleLink.CONNECTED,
            lastHeartbeat = NOW,
            origin = DataOrigin.LIVE,
        )
    }
}
