package com.owindev.gcs.core.domain.cot

import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.RouteAddress
import com.owindev.gcs.core.domain.vehicle.command.VehicleRoute
import kotlin.time.TestTimeSource
import org.amshove.kluent.shouldBeFalse
import org.amshove.kluent.shouldBeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-070")
@Tag("REQ-071")
class CotDestinationOnRouteTest {

    private lateinit var destination: CotDestination

    @BeforeEach
    fun setUp() {
        destination = checkNotNull(CotDestination.of(HOST, PORT))
    }

    @Test
    fun `GIVEN the pinned address WHEN comparing THEN is on the route, heard or not`() {
        val result = destination.isOn(route(pinned = VEHICLE, heard = emptyList()))

        result.shouldBeTrue()
    }

    @Test
    fun `GIVEN another address the vehicle was heard from WHEN comparing THEN is on the route`() {
        val result = destination.isOn(route(pinned = ELSEWHERE, heard = listOf(ELSEWHERE, VEHICLE)))

        result.shouldBeTrue()
    }

    @Test
    fun `GIVEN the vehicle's address with another port WHEN comparing THEN is not on the route`() {
        val other = VEHICLE.copy(port = 14550)

        val result = destination.isOn(route(pinned = other, heard = listOf(other)))

        result.shouldBeFalse()
    }

    @Test
    fun `GIVEN another address with the vehicle's port WHEN comparing THEN is not on the route`() {
        val result = destination.isOn(route(pinned = ELSEWHERE, heard = listOf(ELSEWHERE)))

        result.shouldBeFalse()
    }

    private fun route(pinned: RouteAddress, heard: List<RouteAddress>) = VehicleRoute(
        key = CommandKey(SystemId(1), connection = 1),
        pinned = pinned,
        heard = heard.associateWith { TestTimeSource().markNow() },
    )

    private companion object {
        const val HOST = "192.168.1.20"
        const val PORT = 4242
        val VEHICLE = RouteAddress(HOST, PORT)
        val ELSEWHERE = RouteAddress("192.168.1.30", PORT)
    }
}
