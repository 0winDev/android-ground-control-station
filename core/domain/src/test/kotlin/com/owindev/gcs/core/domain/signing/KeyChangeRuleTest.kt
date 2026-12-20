package com.owindev.gcs.core.domain.signing

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.vehicle.FlightMode
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleState
import com.owindev.gcs.core.domain.vehicle.VehicleType
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-067")
class KeyChangeRuleTest {

    private val clock = TestTimeSource()

    private lateinit var rule: KeyChangeRule

    @BeforeEach
    fun setUp() {
        rule = KeyChangeRule(LinkLossRule())
    }

    @Test
    fun `GIVEN every live vehicle heard and disarmed WHEN judging THEN a key change is allowed`() {
        val vehicles = listOf(vehicle(SYSTEM_1), vehicle(SYSTEM_2))

        val result = rule.verdictOf(vehicles, hold = null)

        result shouldBeEqualTo KeyChangeVerdict.ALLOWED
    }

    @Test
    fun `GIVEN every live vehicle heard and disarmed WHEN a mission transfer runs THEN it is refused`() {
        val vehicles = listOf(vehicle(SYSTEM_1))

        val result = rule.verdictOf(vehicles, hold = KeyChangeHold.TRANSFER)

        result shouldBeEqualTo KeyChangeVerdict.TRANSFER_RUNNING
    }

    @Test
    fun `GIVEN every live vehicle heard and disarmed WHEN an arm, take off or start is in flight THEN it is refused`() {
        val vehicles = listOf(vehicle(SYSTEM_1))

        val result = rule.verdictOf(vehicles, hold = KeyChangeHold.COMMAND)

        result shouldBeEqualTo KeyChangeVerdict.COMMAND_RUNNING
    }

    @Test
    fun `GIVEN a live vehicle armed WHEN a command is in flight too THEN it is refused as armed`() {
        val vehicles = listOf(vehicle(SYSTEM_1, armed = true))

        val result = rule.verdictOf(vehicles, hold = KeyChangeHold.COMMAND)

        result shouldBeEqualTo KeyChangeVerdict.VEHICLE_ARMED
    }

    @Test
    fun `GIVEN no vehicle heard WHEN a command is in flight THEN it is refused, not left to the operator`() {
        val vehicles = emptyList<Vehicle>()

        val result = rule.verdictOf(vehicles, hold = KeyChangeHold.COMMAND)

        result shouldBeEqualTo KeyChangeVerdict.COMMAND_RUNNING
    }

    @Test
    fun `GIVEN a live vehicle armed WHEN a mission transfer runs too THEN it is refused as armed`() {
        val vehicles = listOf(vehicle(SYSTEM_1, armed = true))

        val result = rule.verdictOf(vehicles, hold = KeyChangeHold.TRANSFER)

        result shouldBeEqualTo KeyChangeVerdict.VEHICLE_ARMED
    }

    @Test
    fun `GIVEN no vehicle heard WHEN a mission transfer runs THEN it is refused, not left to the operator`() {
        val vehicles = emptyList<Vehicle>()

        val result = rule.verdictOf(vehicles, hold = KeyChangeHold.TRANSFER)

        result shouldBeEqualTo KeyChangeVerdict.TRANSFER_RUNNING
    }

    @Test
    fun `GIVEN a live vehicle armed WHEN judging THEN it is refused`() {
        val vehicles = listOf(vehicle(SYSTEM_1), vehicle(SYSTEM_2, armed = true))

        val result = rule.verdictOf(vehicles, hold = null)

        result shouldBeEqualTo KeyChangeVerdict.VEHICLE_ARMED
    }

    @Test
    fun `GIVEN a live vehicle lost while armed WHEN judging THEN it is refused`() {
        val vehicles = listOf(vehicle(SYSTEM_1, armed = true, link = VehicleLink.LOST))

        val result = rule.verdictOf(vehicles, hold = null)

        result shouldBeEqualTo KeyChangeVerdict.VEHICLE_ARMED
    }

    @Test
    fun `GIVEN no vehicle heard WHEN judging THEN the app cannot tell`() {
        val vehicles = emptyList<Vehicle>()

        val result = rule.verdictOf(vehicles, hold = null)

        result shouldBeEqualTo KeyChangeVerdict.CANNOT_TELL
    }

    @Test
    fun `GIVEN a live vehicle lost while disarmed beside one heard WHEN judging THEN the app cannot tell`() {
        val vehicles = listOf(vehicle(SYSTEM_1), vehicle(SYSTEM_2, link = VehicleLink.LOST))

        val result = rule.verdictOf(vehicles, hold = null)

        result shouldBeEqualTo KeyChangeVerdict.CANNOT_TELL
    }

    @Test
    fun `GIVEN a live vehicle silent past the timeout before the watchdog WHEN judging THEN the app cannot tell`() {
        val vehicles = listOf(vehicle(SYSTEM_1))
        clock += 3.seconds

        val result = rule.verdictOf(vehicles, hold = null)

        result shouldBeEqualTo KeyChangeVerdict.CANNOT_TELL
    }

    @Test
    fun `GIVEN only a replay's armed vehicle WHEN judging THEN the app cannot tell`() {
        val vehicles = listOf(vehicle(SYSTEM_1, armed = true, origin = DataOrigin.REPLAY))

        val result = rule.verdictOf(vehicles, hold = null)

        result shouldBeEqualTo KeyChangeVerdict.CANNOT_TELL
    }

    @Test
    fun `GIVEN a replay's armed vehicle beside a live one heard WHEN judging THEN a key change is allowed`() {
        val vehicles = listOf(vehicle(SYSTEM_1), vehicle(SYSTEM_2, armed = true, origin = DataOrigin.REPLAY))

        val result = rule.verdictOf(vehicles, hold = null)

        result shouldBeEqualTo KeyChangeVerdict.ALLOWED
    }

    private fun vehicle(
        systemId: SystemId,
        armed: Boolean = false,
        link: VehicleLink = VehicleLink.CONNECTED,
        origin: DataOrigin = DataOrigin.LIVE,
    ) = Vehicle(
        state = VehicleState(systemId, VehicleType.COPTER, FlightMode.Named("Loiter"), armed = armed),
        link = link,
        lastHeartbeat = clock.markNow(),
        origin = origin,
    )

    private companion object {
        val SYSTEM_1 = SystemId(1)
        val SYSTEM_2 = SystemId(2)
    }
}
